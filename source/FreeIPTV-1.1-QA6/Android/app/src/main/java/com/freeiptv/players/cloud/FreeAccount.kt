package com.freeiptv.players.cloud

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.room.InvalidationTracker
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.data.PersonalBackup
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

internal class AccountStorage(val context:Context){
    private val key:SecretKey by lazy {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        val id="freeiptv.sync.1"
        (ks.getKey(id,null) as? SecretKey) ?: KeyGenerator.getInstance("AES","AndroidKeyStore").apply{
            init(KeyGenParameterSpec.Builder(id,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }
    private fun path(name:String)=AtomicFile(File(context.noBackupFilesDir,"sync-"+name))
    fun write(name:String,data:ByteArray){
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,key)
        c.updateAAD(name.toByteArray())
        val blob=c.iv+c.doFinal(data)
        val f=path(name);val out=f.startWrite()
        try{out.write(blob);f.finishWrite(out)}catch(t:Throwable){f.failWrite(out);throw t}
    }
    fun remove(name:String)=path(name).delete()
    fun date(name:String):Long=path(name).baseFile.lastModified()
    fun read(name:String):ByteArray?{
        val file=path(name)
        if(!file.baseFile.exists())return null
        val raw=file.readFully()
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,raw,0,12))
        c.updateAAD(name.toByteArray())
        return c.doFinal(raw,12,raw.size-12)
    }
}
internal data class AccountStatus(val signed:Boolean=false,val paired:Boolean=false,val mail:String="",val busy:Boolean=false,
    val note:String="",val qr:String="",val devices:Map<String,String> = emptyMap(),val conflict:Boolean=false,val initializing:Boolean=false,val compact:Boolean=false,
    val matchCode:String="",val localCount:Int=0,val cloudCount:Int?=null,
    val cloudVerifiedAt:Long=0L,val cloudBoxBytes:Long=0L,val recoveryAt:Long=0L,val recoveryPaused:Boolean=false)
internal class FreeAccount(private val app:FreeIptvApp){
    val status=MutableStateFlow(AccountStatus())
    val incoming=MutableStateFlow("")
    val visible=MutableStateFlow(false)
    val libraryChange=MutableStateFlow(0L)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val lock=Mutex()
    private val store=AccountStorage(app)
    private var wire=CloudWire()
    private val flags=app.getSharedPreferences("sync_flags",Context.MODE_PRIVATE)
    @Volatile private var applying=false
    @Volatile private var active=false
    private var action:Job?=null
    private val initial get()=wire.state.optBoolean("initial")
    private val compact get()=wire.state.optBoolean("compact")
    private val parked get()=wire.state.optBoolean("parked")
    private val recoveryPaused get()=wire.state.optBoolean("recoveryPaused")
    private fun recoverySlot():String {
        check(wire.owner.isNotBlank())
        val hash=java.security.MessageDigest.getInstance("SHA-256").digest(wire.owner.toByteArray())
        return "cloud-restore-"+hash.joinToString(""){ "%02x".format(it.toInt() and 255) }
    }
    private var conflictRevision:String?=null
    @Volatile private var pairDecision:CompletableDeferred<Boolean>?=null
    private var approvalUntil=0L
    private val pendingReasons=setOf("tooLarge","stillLarge","conflict","storage","expiredSession","access","invalidData","verifyPair")
    private fun blocked()=recoveryPaused || status.value.note in pendingReasons
    private inline fun <T> securely(f:()->T):T=try{f()}catch(e:CancellationException){throw e}catch(e:Exception){throw Issue("storage")}
    private suspend fun snapshot(light:Boolean=false):ByteArray=try{
        PersonalBackup.snapshot(app,omitArtwork=light)
    }catch(e:CancellationException){throw e}catch(e:Exception){throw Issue("snapshot")}
    private suspend fun compactSnapshot(light:Boolean=false):ByteArray=try{
        PersonalBackup.snapshot(app,omitArtwork=light,rebuildCatalog=true)
    }catch(e:CancellationException){throw e}catch(e:Exception){throw Issue("snapshot")}
    private suspend fun uploadData():ByteArray{
        val reduced=compactSnapshot()
        if(reduced.size<=7864250)return reduced
        val lighter=compactSnapshot(true)
        if(lighter.size>7864250)throw Issue("stillLarge")
        return lighter
    }
    private fun listCount()=app.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM playlists").use{it.moveToFirst();it.getInt(0)}
    private fun ensureReady(){
        // One unavailable provider must never block all other playlists.
        // Wait only for a completely empty, not-yet-loaded collection.
        val missing=app.db.openHelper.readableDatabase.query(
            "SELECT 1 WHERE EXISTS (SELECT 1 FROM playlists WHERE TRIM(url)='') AND NOT EXISTS (SELECT 1 FROM channels) AND NOT EXISTS (SELECT 1 FROM playlists WHERE lastSyncMs>0)"
        ).use{it.moveToFirst()}
        if(missing)throw Issue("loadingLists")
    }
    private fun conflict(rev:String,count:Int?=null):Nothing{
        conflictRevision=rev
        status.value=status.value.copy(localCount=listCount(),cloudCount=count)
        throw Issue("conflict")
    }
    private fun verifyChoice(choice:String,rev:String){
        if(choice.isNotEmpty() && conflictRevision!=rev)conflict(rev)
    }
    private fun remoteInfo(bytes:ByteArray):PersonalBackup.CloudInfo = try{
        PersonalBackup.cloudInfo(bytes)
    }catch(e:Exception){throw Issue("invalidData")}
    private val observer=object:InvalidationTracker.Observer("playlists","channels","watch_history"){
        override fun onInvalidated(tables:Set<String>){changed()}
    }
    private val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,k->
        if(k!=null && PersonalBackup.portablePreference(k))changed()
    }
    private fun changed(){
        if(applying || !status.value.signed)return
        flags.edit().putLong("dirty",System.nanoTime()).apply()
        action?.cancel()
        action=scope.launch{
            delay(4200)
            if(active && !blocked())sync(automatic=true)
            else if(active && status.value.note=="stillLarge")sync()
        }
    }
    private fun persist(){securely { store.write("session",wire.state.toString().toByteArray()) }}
    private fun recordCloud(payloadBytes:Int){
        val bytes=4L*((payloadBytes.toLong()+30L)/3L)
        if(wire.owner.isNotBlank() && bytes in 1L..10_485_760L)
            flags.edit().putLong("cloudDate."+wire.owner,System.currentTimeMillis()).putLong("cloudBox."+wire.owner,bytes).apply()
    }
    private fun report(note:String){
        val ok=wire.owner.isNotBlank()
        status.value=AccountStatus(ok,ok && wire.paired,wire.state.optString("mail"),true,note,
            devices=if(ok)status.value.devices else emptyMap(),conflict=note=="conflict",initializing=ok && initial,compact=ok && compact,
            matchCode=if(ok && !wire.paired && visible.value && android.os.SystemClock.elapsedRealtime()<approvalUntil)status.value.matchCode else "",
            localCount=if(ok)runCatching{listCount()}.getOrDefault(0) else 0,
            cloudCount=if(note=="conflict")status.value.cloudCount else null,
            cloudVerifiedAt=if(ok)flags.getLong("cloudDate."+wire.owner,0) else 0,
            cloudBoxBytes=if(ok)flags.getLong("cloudBox."+wire.owner,0) else 0,
            recoveryAt=if(ok)store.date(recoverySlot()) else 0,recoveryPaused=ok && recoveryPaused)
    }
    private suspend fun applySnapshot(data:ByteArray,local:Boolean=false){
        applying=true
        try{
            if(local)PersonalBackup.restoreLocalGuest(app,data) else PersonalBackup.loadSnapshot(app,data,preserveArtwork=!initial)
            libraryChange.value=libraryChange.value+1
            delay(150)
            flags.edit().remove("dirty").commit()
        }
        finally{applying=false}
    }
    private fun run(job:suspend ()->Unit){
        scope.launch{lock.withLock{
            status.value=status.value.copy(busy=true)
            try{job()}catch(t:Throwable){
                if(t is CancellationException)throw t
                val reason=when(t){
                    is Issue->t.reason
                    is java.net.SocketTimeoutException->"timeout"
                    is java.io.IOException->"network"
                    is java.security.GeneralSecurityException->if(wire.owner.isNotEmpty())"invalidData" else "security"
                    else->if(wire.owner.isNotEmpty())"syncFailed" else "authService"
                }
                if(reason=="revoked" && wire.paired && wire.owner.isNotEmpty()){
                    runCatching{detach()};report("revoked")
                }else report(reason)
            }finally{status.value=status.value.copy(busy=false)}
        }}
    }
    fun setup(){
        app.db.invalidationTracker.addObserver(observer)
        app.getSharedPreferences("freeiptv_prefs",Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(listener)
        run{
            val data=securely{store.read("session")}
            if(data!=null){wire=CloudWire(JSONObject(String(data)));report(if(initial) "pending" else "saved")}
        }
        scope.launch{
            while(isActive){
                delay(if(status.value.initializing || !status.value.signed)12000L else 30000L)
                if(active && status.value.signed && !status.value.busy && !blocked())sync(automatic=true)
            }
        }
    }
    fun foreground(value:Boolean){
        active=value
        if(value)scope.launch{delay(1200);if(status.value.signed && !blocked())sync(automatic=true)}
        else if(status.value.signed && flags.contains("dirty") && !blocked())sync(automatic=true)
    }
    // A verified device session is independent of downloading or uploading a library.
    private suspend fun join(new:CloudWire){
        check(!status.value.signed && new.owner.isNotEmpty())
        check(!new.paired || new.state.optBoolean("confirmed"))
        new.state.put("initial",true)
        securely{store.write("session",new.state.toString().toByteArray())}
        wire=new
        flags.edit().remove("dirty").commit()
        report("signed")
        conflictRevision=null
        if(com.freeiptv.players.service.SharedPlayerHolder.uiState.value.currentUrl.isNotBlank())throw Issue("playing")
        firstSync("")
    }
    private suspend fun firstSync(choice:String){
        val dirty=flags.getLong("dirty",0L)
        val remote=wire.fetch()
        verifyChoice(choice,remote.rev)
        val hasLocal=listCount()>0
        // Only locally confirmed links may publish the first catalog, even when
        // restoring an unfinished pairing from an older version.
        if(wire.paired && !wire.state.optBoolean("confirmed") && (remote.data==null || choice=="local"))throw Issue("verifyPair")
        if(remote.data==null && choice=="cloud")conflict(remote.rev)
        if(!hasLocal && choice=="local")conflict(remote.rev)
        // A new phone signed in first must not seed the account with an empty catalog.
        if(remote.data==null && !hasLocal){
            report("waitingForLists")
            return
        }
        if(hasLocal && (remote.data==null || choice=="local"))ensureReady()
        val local=snapshot()
        val info=remote.data?.let(::remoteInfo)
        val pull=remote.data!=null && choice!="local"
        val identical=pull && (local.contentEquals(remote.data) ||
            (info?.compact==true && (compactSnapshot().contentEquals(remote.data) || compactSnapshot(true).contentEquals(remote.data) || snapshot(true).contentEquals(remote.data))))
        if(pull && hasLocal && !identical && choice!="cloud")conflict(remote.rev,info?.count)
        val upload=if(pull)null else uploadData()
        if(flags.getLong("dirty",0L)!=dirty)conflict(remote.rev)
        if(!parked){
            securely{store.write("guest",local)}
            if(pull && !identical){
                // Persist the guest checkpoint before a destructive restore. A process
                // restart must not re-save downloaded account data over the guest.
                val checkpoint=JSONObject(wire.state.toString()).put("parked",true)
                securely{store.write("session",checkpoint.toString().toByteArray())}
                wire.state=checkpoint
            }
        }
        wire.accept(remote)
        if(upload!=null)wire.push(upload)
        else if(!identical){
            if(flags.getLong("dirty",0L)!=dirty)conflict(remote.rev)
            applySnapshot(requireNotNull(remote.data))
        }
        val completed=JSONObject(wire.state.toString()).apply{
            remove("initial")
            remove("parked")
            put("compact",if(pull)info?.compact==true else true)
        }
        try{securely{store.write("session",completed.toString().toByteArray())}}
        catch(e:Exception){if(pull && !identical)applySnapshot(local,true);throw e}
        wire.state=completed
        conflictRevision=null
        if(dirty==flags.getLong("dirty",0L))flags.edit().remove("dirty").commit()
        (upload ?: remote.data)?.let{recordCloud(it.size)}
        report("synced")
    }
    fun login(email:String,pw:String,create:Boolean,resend:Boolean=false)=run{
        check(!status.value.signed)
        report("authenticating")
        val c=CloudWire()
        c.login(email,pw,create,resend)
        join(c)
    }
    @Suppress("UNUSED_PARAMETER")
    fun sync(force:String="",light:Boolean=false,automatic:Boolean=false,backupNow:Boolean=false,resumeRecovery:Boolean=false)=run{
        if(wire.owner.isBlank() || (automatic && blocked()))return@run
        if(recoveryPaused){
            if(!resumeRecovery){report("recoveryPaused");return@run}
            if(com.freeiptv.players.service.SharedPlayerHolder.uiState.value.currentUrl.isNotBlank())throw Issue("playing")
            if(!flags.edit().putLong("dirty",System.nanoTime()).commit())throw Issue("storage")
            wire.state.remove("recoveryPaused")
            try{persist()}catch(t:Throwable){wire.state.put("recoveryPaused",true);throw t}
        }
        if(initial){
            if(com.freeiptv.players.service.SharedPlayerHolder.uiState.value.currentUrl.isNotBlank())throw Issue("playing")
            if(status.value.note!="waitingForLists")report("signed")
            firstSync(force)
            return@run
        }
        if(backupNow && !flags.contains("dirty"))flags.edit().putLong("dirty",System.nanoTime()).commit()
        var dirty=flags.getLong("dirty",0L)
        var confirmedBytes:Int?=null
        val remote=wire.revision()
        if(remote!=wire.rev){
            if(com.freeiptv.players.service.SharedPlayerHolder.uiState.value.currentUrl.isNotBlank())return@run
            if(dirty!=0L && force.isEmpty())conflict(remote)
            val row=wire.fetch()
            verifyChoice(force,row.rev)
            if(force!="local"){
                val data=row.data?:throw Issue("failed")
                val incoming=remoteInfo(data)
                if(incoming.count<listCount() && force!="cloud")conflict(row.rev,incoming.count)
                if(flags.getLong("dirty",0L)!=dirty)conflict(row.rev)
                if(dirty!=0L || force=="cloud")securely{store.write("conflict",snapshot())}
                applySnapshot(data)
                confirmedBytes=data.size
                wire.state.put("compact",incoming.compact)
            }else if(!flags.contains("dirty")){
                dirty=System.nanoTime()
                flags.edit().putLong("dirty",dirty).commit()
            }
            wire.accept(row)
        }
        if(flags.contains("dirty")){
            ensureReady()
            val value=uploadData()
            wire.push(value)
            confirmedBytes=value.size
            wire.state.put("compact",true)
            if(flags.getLong("dirty",0L)==dirty)flags.edit().remove("dirty").commit()
        }
        persist();conflictRevision=null;confirmedBytes?.let(::recordCloud);report("synced")
    }
    fun restoreCloud()=run{
        if(wire.owner.isBlank() || initial || status.value.conflict || recoveryPaused)return@run
        if(com.freeiptv.players.service.SharedPlayerHolder.uiState.value.currentUrl.isNotBlank())throw Issue("playing")
        val dirty=flags.getLong("dirty",0L)
        val row=wire.fetch()
        val data=row.data?:throw Issue("invalidData")
        val info=remoteInfo(data)
        val recovery=snapshot()
        securely{store.write(recoverySlot(),recovery)}
        if(flags.getLong("dirty",0L)!=dirty)conflict(row.rev)
        applySnapshot(data)
        wire.accept(row)
        wire.state.put("compact",info.compact)
        persist();conflictRevision=null;recordCloud(data.size);report("synced")
    }
    fun undoCloudRestore()=run{
        if(wire.owner.isBlank() || initial)return@run
        if(com.freeiptv.players.service.SharedPlayerHolder.uiState.value.currentUrl.isNotBlank())throw Issue("playing")
        val dirty=flags.getLong("dirty",0L)
        val data=securely{store.read(recoverySlot())}?:throw Issue("invalidData")
        val current=snapshot()
        // Keep the current local copy safe too; neither copy is sent automatically.
        securely{store.write("before-undo-"+recoverySlot(),current)}
        if(flags.getLong("dirty",0L)!=dirty)throw Issue("conflict")
        wire.state.put("recoveryPaused",true)
        try{persist()}catch(t:Throwable){wire.state.remove("recoveryPaused");throw t}
        applySnapshot(data,true)
        if(!flags.edit().putLong("dirty",System.nanoTime()).commit())throw Issue("storage")
        conflictRevision=null;report("recoveryPaused")
    }
    private suspend fun detach(){
        if(!initial || parked){
            val guest=securely{store.read("guest")}?:throw Issue("storage")
            if(flags.contains("dirty"))securely{store.write("conflict",snapshot())}
            applySnapshot(guest,true)
        }
        flags.edit().remove("dirty").commit()
        store.remove("session");store.remove("guest");wire=CloudWire()
        conflictRevision=null;incoming.value="";report("guest")
    }
    fun signOut()=run{
        if(wire.paired)runCatching{wire.revoke(wire.uid)}
        detach()
    }
    fun startQR()=run{
        if(status.value.signed || !visible.value)return@run
        val decision=CompletableDeferred<Boolean>()
        pairDecision=decision
        val c=CloudWire()
        var link:String?=null
        try{
            report("pairing")
            val url=try{c.pairStart()}catch(e:Issue){if(e.reason=="authDisabled")throw Issue("pairDisabled") else throw e}
            link=url
            if(decision.isCompleted || !visible.value){report("");return@run}
            status.value=status.value.copy(qr=url,note="waiting")
            val deadline=android.os.SystemClock.elapsedRealtime()+300000L
            while(android.os.SystemClock.elapsedRealtime()<deadline){
                delay(2500)
                if(decision.isCompleted || !visible.value){report("");return@run}
                if(!c.finishPair(url))continue
                if(decision.isCompleted || !visible.value){report("");return@run}
                // No credentials or local data can leave this device before its user
                // verifies the owner who scanned the QR, even after an app restart.
                val code=linkCode(url,c.owner)
                status.value=AccountStatus(note="match",matchCode=code,localCount=listCount())
                val accepted=withTimeoutOrNull(300000L){decision.await()}
                if(accepted!=true || !visible.value){report(if(accepted==null)"expired" else "");return@run}
                c.state.put("confirmed",true)
                report("authenticating")
                join(c)
                return@run
            }
            report("expired")
        }finally{
            pairDecision=null
            if(wire!==c)link?.let{url->
                c.state.remove("confirmed")
                scope.launch{c.cancelReceiver(url)}
            }
        }
    }
    fun confirmPair(code:String){
        if(code.isNotEmpty() && status.value.note=="match" && code==status.value.matchCode && visible.value)pairDecision?.complete(true)
    }
    fun cancelQR(){
        pairDecision?.complete(false)
        if(status.value.signed)status.value=status.value.copy(matchCode="")
    }
    fun listDevices()=run{status.value=status.value.copy(devices=wire.devices())}
    fun approve(label:String)=run{
        val url=incoming.value
        wire.approve(url,label)
        incoming.value=""
        approvalUntil=android.os.SystemClock.elapsedRealtime()+300000L
        status.value=status.value.copy(note="paired",matchCode=linkCode(url,wire.owner))
        status.value=status.value.copy(devices=runCatching{wire.devices()}.getOrDefault(status.value.devices))
    }
    fun revoke(id:String)=run{wire.revoke(id);status.value=status.value.copy(devices=wire.devices(),note="removed")}
    fun receive(link:String?){
        if(link!=null && link.startsWith("freeiptv://pair#") && link.length<300){
            incoming.value=link;visible.value=true
        }
    }
}
