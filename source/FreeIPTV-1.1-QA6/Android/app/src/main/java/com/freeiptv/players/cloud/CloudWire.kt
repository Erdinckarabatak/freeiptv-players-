package com.freeiptv.players.cloud

import android.util.Base64
import com.freeiptv.players.BuildConfig
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.text.Normalizer
import java.util.concurrent.TimeUnit
import javax.crypto.*
import javax.crypto.spec.*

internal fun b64(data:ByteArray)=Base64.encodeToString(data,Base64.NO_WRAP)
internal fun bytes(s:String)=Base64.decode(s,Base64.NO_WRAP)
internal class Issue(val reason:String):Exception()
internal data class Node(val data:ByteArray?,val rev:String,val tag:String)
// This is shown after the owner approves. Unlike the QR prefix it depends on
// which verified account actually claimed the request.
internal fun linkCode(link:String,owner:String):String {
    val nonce=UUID.fromString(link.substringAfter('#').substringBefore('.')).toString()
    val digest=MessageDigest.getInstance("SHA-256").digest("freeiptv/confirm/$nonce/$owner".toByteArray())
    return digest.take(3).joinToString(""){"%02X".format(java.util.Locale.ROOT,it)}
}
internal object CipherBox {
    fun derive(mail:String,pw:String):Pair<String,ByteArray>{
        val chars=Normalizer.normalize(pw,Normalizer.Form.NFC).toCharArray()
        val salt=("FreeIPTV/1/"+mail).toByteArray()
        val master=if(android.os.Build.VERSION.SDK_INT>=26){
            val spec=PBEKeySpec(chars,salt,600000,256)
            try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
        }else{
            val m=Mac.getInstance("HmacSHA256")
            m.init(SecretKeySpec(String(chars).toByteArray(),"HmacSHA256"))
            var u=m.doFinal(salt+byteArrayOf(0,0,0,1));val out=u.clone()
            repeat(599999){u=m.doFinal(u);for(i in u.indices)out[i]=(out[i].toInt() xor u[i].toInt()).toByte()}
            out
        }
        chars.fill(0.toChar())
        fun branch(name:String)=Mac.getInstance("HmacSHA256").apply{init(SecretKeySpec(master,"HmacSHA256"))}.doFinal(name.toByteArray())
        return try {b64(branch("firebase-login")) to branch("device-vault")}finally{master.fill(0)}
    }
    fun seal(data:ByteArray,key:ByteArray,ctx:String):String{
        require(key.size==32)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(key,"AES"))
        c.updateAAD(ctx.toByteArray())
        return b64(c.iv+c.doFinal(data)).also{if(it.length>10485760) throw Issue("tooLarge")}
    }
    fun open(box:String,key:ByteArray,ctx:String):ByteArray{
        val raw=bytes(box);require(raw.size>=28 && key.size==32)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,raw,0,12))
        c.updateAAD(ctx.toByteArray())
        return c.doFinal(raw,12,raw.size-12)
    }
}
internal class CloudWire(var state:JSONObject=JSONObject()){
    private val lab=BuildConfig.DEBUG && BuildConfig.SYNC_LAB
    private val api=if(lab)"demo-key" else BuildConfig.SYNC_API_KEY
    private val endpoint=if(lab)"http://10.0.2.2:19000" else BuildConfig.SYNC_DB
    val ready=lab || (api.isNotEmpty() && endpoint.startsWith("https://") && (endpoint.endsWith(".firebasedatabase.app") || endpoint.endsWith(".firebaseio.com")))
    private val idBase=if(lab)"http://10.0.2.2:19099/identitytoolkit.googleapis.com" else "https://identitytoolkit.googleapis.com"
    private val tokenBase=if(lab)"http://10.0.2.2:19099/securetoken.googleapis.com" else "https://securetoken.googleapis.com"
    private var idToken=""
    private var expires=0L
    val uid:String get()=state.optString("uid")
    val owner:String get()=state.optString("owner")
    val paired:Boolean get()=uid!=owner
    val rev:String get()=state.optString("rev")
    private val key get()=bytes(state.getString("key"))
    private val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).connectTimeout(15,TimeUnit.SECONDS).readTimeout(45,TimeUnit.SECONDS).writeTimeout(45,TimeUnit.SECONDS).build()
    private fun request(r:Request):Pair<String,String>{
        if(!ready)throw Issue("config")
        client.newCall(r).execute().use{resp->
            if(resp.code==412)throw Issue("conflict")
            val database=r.url.host==endpoint.toHttpUrl().host && r.url.encodedPath.endsWith(".json")
            if(resp.code==429)throw Issue("rate")
            if(resp.code==413)throw Issue("tooLarge")
            if(resp.code==401 || resp.code==403)throw Issue(when{
                database && r.url.encodedPath.startsWith("/pair/") -> if(r.method=="GET") "expired" else "pairService"
                database && paired && owner.isNotEmpty() -> "revoked"
                else -> "access"
            })
            if(resp.code==400){
                val detail=resp.body?.string().orEmpty()
                throw Issue(when{
                    database -> "cloud"
                    "CONFIGURATION_NOT_FOUND" in detail || "API_KEY_INVALID" in detail -> "config"
                    "OPERATION_NOT_ALLOWED" in detail || "ADMIN_ONLY_OPERATION" in detail || "PASSWORD_LOGIN_DISABLED" in detail -> "authDisabled"
                    "EMAIL_EXISTS" in detail -> "used"
                    "TOO_MANY_ATTEMPTS" in detail -> "rate"
                    "USER_DISABLED" in detail -> "access"
                    "INVALID_REFRESH_TOKEN" in detail || "TOKEN_EXPIRED" in detail -> "expiredSession"
                    "INVALID_PASSWORD" in detail || "EMAIL_NOT_FOUND" in detail || "INVALID_LOGIN_CREDENTIALS" in detail || "INVALID_EMAIL" in detail -> "login"
                    else -> "authService"
                })
            }
            if(!resp.isSuccessful)throw Issue(if(database)"cloud" else "authService")
            require((resp.body?.contentLength()?:0)<12*1024*1024)
            return (resp.body?.string()?:"") to (resp.header("ETag")?:"")
        }
    }
    private fun json(o:JSONObject)=o.toString().toRequestBody("application/json".toMediaType())
    private fun auth(action:String,payload:JSONObject):JSONObject{
        val u=(idBase+"/v1/accounts:"+action).toHttpUrl().newBuilder().addQueryParameter("key",api).build()
        return JSONObject(request(Request.Builder().url(u).post(json(payload)).build()).first)
    }
    private fun session(r:JSONObject,addr:String,secret:ByteArray,paired:Boolean){
        idToken=r.getString("idToken");expires=System.currentTimeMillis()+3000000
        state=JSONObject().put("uid",r.getString("localId")).put("owner",if(paired)"" else r.getString("localId"))
            .put("refresh",r.getString("refreshToken")).put("mail",addr).put("key",b64(secret)).put("rev","").put("tag","null_etag")
    }
    fun login(email:String,password:String,create:Boolean,resend:Boolean=false){
        val address=email.trim{it.isWhitespace() || it=='\u200B'}.lowercase(java.util.Locale.ROOT)
        if(!address.contains("@") || password.length<10)throw Issue("login")
        val (proof,secret)=CipherBox.derive(address,password)
        val result=auth(if(create)"signUp" else "signInWithPassword",JSONObject().put("email",address).put("password",proof).put("returnSecureToken",true))
        val token=result.getString("idToken")
        val u=auth("lookup",JSONObject().put("idToken",token)).getJSONArray("users").getJSONObject(0)
        require(result.getString("localId")==u.getString("localId") && u.getString("email").lowercase(java.util.Locale.ROOT)==address)
        if(!u.optBoolean("emailVerified")){
            if(create || resend) auth("sendOobCode",JSONObject().put("requestType","VERIFY_EMAIL").put("idToken",token))
            throw Issue("verify")
        }
        session(result,address,secret,false)
    }
    private fun token():String{
        if(idToken.isNotEmpty() && expires>System.currentTimeMillis())return idToken
        val form=FormBody.Builder().add("grant_type","refresh_token").add("refresh_token",state.getString("refresh")).build()
        val u=(tokenBase+"/v1/token").toHttpUrl().newBuilder().addQueryParameter("key",api).build()
        val r=JSONObject(request(Request.Builder().url(u).post(form).build()).first)
        require(r.getString("user_id")==uid)
        idToken=r.getString("id_token");expires=System.currentTimeMillis()+3000000
        if(r.optString("refresh_token").isNotEmpty())state.put("refresh",r.getString("refresh_token"))
        return idToken
    }
    private fun db(path:String,method:String="GET",o:JSONObject?=null,tag:String?=null):Pair<String,String>{
        val u=(endpoint+"/"+path+".json").toHttpUrl().newBuilder().addQueryParameter("auth",token())
        if(lab)u.addQueryParameter("ns","demo-freeiptv-default-rtdb")
        val r=Request.Builder().url(u.build()).method(method,o?.let(::json))
        if(tag!=null)r.header("X-Firebase-ETag","true")
        if(!tag.isNullOrEmpty())r.header("if-match",tag)
        return request(r.build())
    }
    fun revision()=db("vaults/"+owner+"/id").first.trim().trim('"').let{if(it=="null")"" else it}
    fun fetch():Node{
        val (text,tag)=db("vaults/"+owner,tag="")
        if(text.trim()=="null")return Node(null,"",tag.ifBlank { "null_etag" })
        if(tag.isBlank())throw Issue("cloud")
        val obj=JSONObject(text);require(obj.getInt("v")==1)
        val id=UUID.fromString(obj.getString("id")).toString()
        return Node(CipherBox.open(obj.getString("box"),key,"freeiptv/1/"+owner+"/"+id),id,tag)
    }
    fun accept(r:Node){state.put("rev",r.rev).put("tag",r.tag)}
    fun push(data:ByteArray){
        if(data.size>7864250)throw Issue("tooLarge")
        val id=UUID.randomUUID().toString()
        val box=CipherBox.seal(data,key,"freeiptv/1/"+owner+"/"+id)
        val value=JSONObject().put("v",1).put("id",id).put("box",box)
        val (_,tag)=db("vaults/"+owner,"PUT",value,state.getString("tag"))
        if(tag.isEmpty()){val r=fetch();if(r.rev!=id)throw Issue("conflict");accept(r)}
        else accept(Node(null,id,tag))
    }
    fun pairStart():String{
        check(uid.isEmpty())
        val key=ByteArray(32).also{SecureRandom().nextBytes(it)}
        session(auth("signUp",JSONObject().put("returnSecureToken",true)),"",key,true)
        val code=UUID.randomUUID().toString()
        try{
            db("pair/"+code,"PUT",JSONObject().put("device",uid).put("expires",System.currentTimeMillis()+300000))
        }catch(t:Exception){
            runCatching{auth("delete",JSONObject().put("idToken",idToken))}
            throw t
        }
        return "freeiptv://pair#"+code+"."+uid+"."+key.joinToString(""){"%02x".format(it)}
    }
    // Only for the temporary anonymous receiver, before it becomes a saved session.
    fun cancelReceiver(url:String){
        val (code,device,_)=parts(url)
        if(uid!=device || uid.isEmpty() || !paired || state.optString("mail").isNotEmpty() || state.optBoolean("confirmed"))return
        if(owner.isNotEmpty())runCatching{revoke(uid)}
        runCatching{db("pair/"+code,"DELETE")}
        runCatching{auth("delete",JSONObject().put("idToken",idToken))}
    }
    private fun parts(url:String):Triple<String,String,ByteArray>{
        require(url.startsWith("freeiptv://pair#"))
        val p=url.substringAfter('#').split('.')
        require(p.size==3 && p[1].matches(Regex("[A-Za-z0-9_-]{10,128}")) && p[2].matches(Regex("[0-9a-f]{64}")))
        return Triple(UUID.fromString(p[0]).toString(),p[1],p[2].chunked(2).map{it.toInt(16).toByte()}.toByteArray())
    }
    fun approve(url:String,label:String){
        require(!paired)
        val (code,device,secret)=parts(url)
        val (text,tag)=db("pair/"+code,tag="")
        val o=JSONObject(text)
        require(tag.isNotEmpty() && !o.has("box") && o.getString("device")==device)
        o.put("box",CipherBox.seal(key,secret,"pair/"+code+"/"+device+"/"+owner)).put("owner",owner)
        db("pair/"+code,"PUT",o,tag)
        db("links/"+owner+"/"+device,"PUT",JSONObject().put("active",true).put("label",label.take(50)))
    }
    fun finishPair(url:String):Boolean{
        val (code,device,secret)=parts(url)
        require(uid==device)
        val o=JSONObject(db("pair/"+code).first)
        if(!o.has("box"))return false
        val owner=o.getString("owner")
        val k=CipherBox.open(o.getString("box"),secret,"pair/"+code+"/"+device+"/"+owner)
        val linked=db("links/"+owner+"/"+uid).first
        if(linked=="null" || !JSONObject(linked).optBoolean("active"))return false
        require(k.size==32)
        state.put("owner",owner).put("key",b64(k))
        runCatching{db("pair/"+code,"DELETE")}
        return true
    }
    fun devices():Map<String,String>{
        if(paired)return emptyMap()
        val text=db("links/"+owner).first
        if(text.trim()=="null")return emptyMap()
        val obj=JSONObject(text)
        return obj.keys().asSequence().associateWith{obj.getJSONObject(it).getString("label")}
    }
    fun revoke(device:String){
        require((device==uid || !paired) && device.matches(Regex("[A-Za-z0-9_-]+")))
        db("links/"+owner+"/"+device,"DELETE")
    }
}
