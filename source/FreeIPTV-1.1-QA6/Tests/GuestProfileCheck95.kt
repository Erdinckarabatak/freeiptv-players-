package com.freeiptv.players

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.freeiptv.players.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.File

class GuestProfileCheck95:ComponentActivity(){
 override fun onCreate(saved:Bundle?){
  super.onCreate(saved)
  check(BuildConfig.DEBUG && BuildConfig.SYNC_LAB && BuildConfig.APPLICATION_ID.endsWith(".lab91"))
  val app=application as FreeIptvApp
  val log=File(filesDir,"qa95-profile")
  log.writeText("")
  lifecycleScope.launch{
   try{
    val raw=app.getSharedPreferences("freeiptv_prefs",0)
    check(raw.edit().remove("saved_profiles").remove("profile_owners").remove("sync_profiles").remove("profile_pins").putString("active_profile","Misafir").putString("app_lang","TR").commit())
    app.prefs.reloadAfterRestore()
    check(app.prefs.settings.value.editableProfileNames()==listOf("Misafir"))
    val rows=listOf(ChannelEntity(id=1,playlistId=1,kind=MediaKind.LIVE,streamId="1",name="QA",searchName="qa",groupName="QA",streamUrl="http://10.0.2.2:18994/live/1.mp4",isFavorite=true))
    withContext(Dispatchers.IO){
     app.db.playlistDao().insert(PlaylistEntity(id=1,name="QA95",type=SourceType.M3U,url="http://10.0.2.2:18994/list",isActive=true,lastSyncMs=1))
     app.db.channelDao().insertAll(rows)
    }
    val order=FavoriteOrder.update("{}", "Misafir", rows)
    raw.edit().putString("favorite_orders",order).commit()
    app.prefs.rememberViewingList("Misafir",1)
    check(app.prefs.renameProfile("Misafir","QA Erdinch"))
    check(app.prefs.settings.value.activeProfile=="QA Erdinch")
    check(app.prefs.settings.value.savedProfiles.contains("QA Erdinch"))
    check(app.prefs.profileOwner("QA Erdinch")=="Misafir")
    check(app.prefs.viewingList("QA Erdinch")==1L)
    check(FavoriteOrder.read(raw.getString("favorite_orders","{}")!!,app.prefs.profileOwner("QA Erdinch"))==rows.map(FavoriteOrder::key))
    check(!app.prefs.renameProfile("QA Erdinch","") && !app.prefs.renameProfile("QA Erdinch","Kids"))
    app.prefs.reloadAfterRestore()
    check(app.prefs.settings.value.activeProfile=="QA Erdinch")
    val uri=android.net.Uri.fromFile(File(cacheDir,"qa95-profile.fiptv"))
    withContext(Dispatchers.IO){PersonalBackup.write(app,uri,"only-test-95")}
    app.prefs.renameProfile("QA Erdinch","Temp")
    withContext(Dispatchers.IO){PersonalBackup.restore(app,uri,"only-test-95")}
    check(app.prefs.settings.value.activeProfile=="QA Erdinch" && app.prefs.profileOwner("QA Erdinch")=="Misafir")
    log.appendText("PASS implicit guest rename, stable history owner and favorites, active list, validation, persistence and encrypted restore\n")
    check(raw.edit().remove("saved_profiles").remove("profile_owners").remove("sync_profiles").remove("profile_pins").putString("active_profile","Profil Ekle").putString("app_lang","EN").commit())
    app.prefs.reloadAfterRestore()
    check(app.prefs.settings.value.editableProfileNames()==listOf("Guest"))
    check(app.prefs.renameProfile("Guest","QA English"))
    check(app.prefs.settings.value.activeProfile=="QA English" && app.prefs.profileOwner("QA English")=="Guest")
    log.appendText("PASS implicit unselected English guest rename\n")
    val converted=File(cacheDir,"qa95-mac-transfer.fiptv")
    assets.open("qa95-mac-transfer.fiptv").use{input->converted.outputStream().use{input.copyTo(it)}}
    withContext(Dispatchers.IO){
     PersonalBackup.restore(app,android.net.Uri.fromFile(converted),"")
     val lists=app.db.playlistDao().observeAll().first()
     check(lists.size==2 && lists.count{it.isActive}==1)
     val active=lists.single{it.isActive}
     check(app.db.channelDao().observeByKind(active.id,MediaKind.LIVE).first().size==1)
     check(app.db.channelDao().observeByKind(active.id,MediaKind.MOVIE).first().size==1)
     check(app.db.channelDao().observeByKind(active.id,MediaKind.SERIES).first().size==1)
     check(app.db.channelDao().observeFavorites(active.id).first().size==1)
     check(app.db.watchHistoryDao().forProfile("QA Mac").first().single().positionMs==88000L)
     check(app.prefs.settings.value.activeProfile=="QA Mac")
    }
    converted.delete()
    log.appendText("PASS Mac/Web conversion restored two lists, three kinds, favorite and 88-second movie position through Android PersonalBackup\nFINISHED\n")
   } catch(t:Throwable){log.appendText("FAIL "+t.javaClass.simpleName+" "+t.stackTrace.filter{it.className.contains("com.freeiptv")}.take(5).joinToString{it.fileName+":"+it.lineNumber})}
   finish()
  }
 }
}
