package com.freeiptv.players.ui

import android.view.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import kotlinx.coroutines.flow.map
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import coil.compose.AsyncImage
import com.freeiptv.players.BuildConfig
import com.freeiptv.players.FreeIptvApp
import com.freeiptv.players.data.*
import com.freeiptv.players.service.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable private fun DeckLogo(ch:ChannelEntity,side:Int) {
    Box(Modifier.size(side.dp).clip(RoundedCornerShape(12.dp)).background(GeminiColors.Raised),contentAlignment=Alignment.Center) {
        MediaArtwork(ch.logoUrl,ch.kind,Modifier.fillMaxSize())
    }
}

@Composable internal fun LiveDeck87(
    modifier:Modifier, categories:List<String>, category:String, choose:(String)->Unit,
    query:String, search:(String)->Unit, channels:List<ChannelEntity>, history:List<WatchHistoryEntity>,
    current:ChannelEntity?, browse:TvBrowseFocus, grid:androidx.compose.foundation.lazy.grid.LazyGridState,
    en:Boolean, play:(ChannelEntity)->Unit, star:(ChannelEntity)->Unit, manage:()->Unit,
    expand:()->Unit, edit:(()->Unit)?=null, sports:Boolean=false, preview:@Composable BoxScope.()->Unit
){
    val app=LocalContext.current.applicationContext as FreeIptvApp
    val prefs=remember{app.getSharedPreferences("liveDeck",0)}
    var rows by remember{mutableStateOf(prefs.getBoolean("rows",false))}
    var marquee by remember{mutableStateOf(prefs.getBoolean("motion",true))}
    var menu by remember{mutableStateOf(false)}
    var picker by remember{mutableStateOf(false)}
    val compact=current!=null || rows
    val groupScroll=rememberLazyListState()
    LaunchedEffect(category,categories){val n=categories.indexOf(category);if(n>=0)groupScroll.scrollToItem(n)}
    val target=browse.target(channels){grid.scrollToItem(it)}
    val recent=remember(history,channels,query,category){
        if(query.isNotEmpty() || category!="Tümü") emptyList() else {
            val ids=history.asSequence().filter{it.kind==MediaKind.LIVE}.take(10).map{it.streamUrl}.toList()
            if(ids.isEmpty()) emptyList() else {
                val map=channels.asSequence().filter{it.streamUrl in ids}.associateBy{it.streamUrl}
                ids.mapNotNull{map[it]}
            }
        }
    }
    var time by remember{mutableLongStateOf(System.currentTimeMillis())}
    LaunchedEffect(Unit){while(true){kotlinx.coroutines.delay(30000);time=System.currentTimeMillis()}}
    if(picker){
        var q by remember{mutableStateOf("")}
        AlertDialog(onDismissRequest={picker=false},containerColor=GeminiColors.Panel,
            title={Text(if(en)"Categories" else "Kategoriler",color=focusGold)},
            text={Column{
                OutlinedTextField(q,{q=it},singleLine=true,placeholder={Text(if(en)"Find category" else "Kategori ara")})
                LazyColumn(Modifier.heightIn(max=330.dp)){
                    items(categories.filter{foldSearch(it).contains(foldSearch(q))}){g->
                        Text(g,Modifier.fillMaxWidth().tvOutline().clickable{choose(g);picker=false; browse.enter()}.padding(13.dp),color=if(category==g)focusGold else Color.White)
                    }
                }
            }},confirmButton={TextButton(onClick={picker=false}){Text(if(en)"Close" else "Kapat")}})
    }
    Column(modifier.padding(horizontal=10.dp,vertical=5.dp),verticalArrangement=Arrangement.spacedBy(7.dp)){
        if(current!=null) Box(Modifier.fillMaxWidth().heightIn(max=(LocalConfiguration.current.screenHeightDp*.29f).dp).aspectRatio(16f/9f).clip(RoundedCornerShape(12.dp)).background(Color.Black),content=preview)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)){
            if(tvMode) Text((if(en)"Channels" else "Kanallar")+" · "+channels.size+"   "+query,Modifier.weight(1f),color=Color.White,fontSize=17.sp,fontWeight=FontWeight.Bold,maxLines=1)
            else OutlinedTextField(query,search,Modifier.weight(1f).heightIn(min=53.dp),singleLine=true,
                placeholder={Text(if(en)"Search channels" else "Kanal ara",fontSize=14.sp,color=GeminiColors.Muted)},
                leadingIcon={Icon(Icons.Rounded.Search,null,tint=GeminiColors.Muted)},
                textStyle=LocalTextStyle.current.copy(color=Color.White,fontSize=14.sp),shape=RoundedCornerShape(13.dp),
                colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=focusGold,unfocusedBorderColor=GeminiColors.Line,focusedContainerColor=GeminiColors.CardBg,unfocusedContainerColor=GeminiColors.CardBg))
            ActionPill(if(en)"Categories" else "Kategoriler"){picker=true}
            Box{
                ActionPill("☰"){menu=true}
                DropdownMenu(expanded=menu,onDismissRequest={menu=false},containerColor=GeminiColors.Panel){
                    DropdownMenuItem(text={Text(if(rows) (if(en)"Logo cards" else "Logo kartları") else (if(en)"List" else "Liste"),color=Color.White)},onClick={rows=!rows;prefs.edit().putBoolean("rows",rows).apply();menu=false})
                    DropdownMenuItem(text={Text((if(marquee)"✓ " else "")+(if(en)"Scrolling names" else "Kayan kanal adı"),color=Color.White)},onClick={marquee=!marquee;prefs.edit().putBoolean("motion",marquee).apply();menu=false})
                    DropdownMenuItem(text={Text(if(en)"Edit categories" else "Kategorileri düzenle",color=Color.White)},onClick={menu=false;manage()})
                }
            }
        }
        if(edit!=null) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            val label=if(sports)(if(en)"Sports" else "Spor") else (if(en)"Live TV" else "Canlı TV")
            Text(label+"  ·  "+channels.size,Modifier.weight(1f),fontWeight=FontWeight.Bold,fontSize=16.sp,color=Color.White)
            Text(if(en)"Edit channels" else "Kanalları düzenle",Modifier.tvOutline().clickable{edit()}.padding(7.dp),fontWeight=FontWeight.SemiBold,color=focusGold,fontSize=13.sp)
        }
        if(!compact && recent.isNotEmpty() && LocalConfiguration.current.screenHeightDp>480){
            Text(if(en)"Recently watched" else "Son izlenenler",color=Color.White,fontWeight=FontWeight.Bold,fontSize=15.sp)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){items(recent){c->
                Column(Modifier.width(74.dp).tvOutline().clickable{play(c)}.padding(3.dp),horizontalAlignment=Alignment.CenterHorizontally){
                    DeckLogo(c,43)
                    Text(c.name,modifier=if(marquee&&!tvMode)Modifier.fillMaxWidth().scrollingMediaTitle() else Modifier,softWrap=false,fontSize=11.sp,color=Color.White,maxLines=1,overflow=TextOverflow.Clip)
                }
            }}
        }
        LazyRow(state=groupScroll,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            items(categories){g->
                val active=g==category
                Text(if(en && g=="Tümü")"All" else g,Modifier.clip(RoundedCornerShape(20.dp)).background(if(active)focusGold else GeminiColors.CardBg)
                    .tvOutline().clickable{choose(g);browse.enter()}.padding(horizontal=15.dp,vertical=9.dp),
                    color=if(active)GeminiColors.Ink else Color.White,fontSize=13.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
            }
        }
        if(channels.isEmpty())Text(if(en)"No matching channels" else "Kanal bulunamadı",color=GeminiColors.Muted,modifier=Modifier.padding(12.dp))
        LazyVerticalGrid(columns=if(compact)GridCells.Fixed(1) else GridCells.Adaptive(if(tvMode) 142.dp else 97.dp),state=grid,
            modifier=Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            items(channels,key={it.id}){c->
                var focused by remember{mutableStateOf(false)}
                val active=c.id==current?.id
                val show=remember(c.id,time){app.syncEngine.getCurrentEpg(c.epgId.ifBlank{c.streamId})}
                val shape=RoundedCornerShape(14.dp)
                val moving=marquee && (!tvMode || focused)
                val title:@Composable ()->Unit={
                    Text(c.name,modifier=if(moving)Modifier.scrollingMediaTitle() else Modifier,
                        maxLines=1,softWrap=false,overflow=if(moving)TextOverflow.Clip else TextOverflow.Ellipsis,
                        color=if(active)focusGold else Color.White,fontSize=if(compact || tvMode)15.sp else 13.sp,fontWeight=FontWeight.Bold)
                    Text(show?.title ?: c.groupName,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=if(focused)Color.White else GeminiColors.Muted)
                    if(compact && show!=null && show.endMs>show.startMs){
                        val elapsed=((time-show.startMs).toFloat()/(show.endMs-show.startMs)).coerceIn(0f,1f)
                        LinearProgressIndicator(progress={elapsed},modifier=Modifier.fillMaxWidth().height(3.dp),color=focusGold)
                    }
                }
                Box(Modifier.fillMaxWidth().clip(shape).then(browse.item(c.id,target,false)).onFocusChanged{focused=it.isFocused}
                    .background(if(focused)focusBlue else if(active)focusGold.copy(alpha=.14f) else GeminiColors.CardBg)
                    .border(if(focused)3.dp else 1.dp,if(focused||active)focusGold else GeminiColors.Line,shape)){
                    Box(Modifier.fillMaxWidth().clickable{if(active)expand() else play(c)}){
                    if(compact)Row(Modifier.fillMaxWidth().padding(start=10.dp,end=49.dp,top=10.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        DeckLogo(c,46);Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){title()}
                    } else Column(Modifier.fillMaxWidth().padding(start=7.dp,end=7.dp,top=34.dp,bottom=13.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)){
                        DeckLogo(c,if(tvMode)60 else 50);title()
                    }
                    }
                    Box(Modifier.align(if(compact)Alignment.CenterEnd else Alignment.TopEnd).size(44.dp).tvOutline().clickable{star(c)},contentAlignment=Alignment.Center){
                        Icon(if(c.isFavorite)Icons.Rounded.Star else Icons.Rounded.StarBorder,if(en)"Favorite" else "Favori",tint=if(c.isFavorite)focusGold else GeminiColors.Muted,modifier=Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

internal fun visibilityKey(url:String):String {
    val bytes=java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
    return "station:"+android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP)
}
internal fun ChannelEntity.stationHidden(keys:Set<String>)=keys.isNotEmpty() && kind==MediaKind.LIVE && visibilityKey(streamUrl) in keys

@Composable internal fun EditStations88(dao:ChannelDao,playlistId:Long,settings:PlayerSettings,sportsOnly:Boolean,done:()->Unit){
    val app=LocalContext.current.applicationContext as FreeIptvApp
    val en=settings.language==AppLang.EN
    val all by remember(playlistId){dao.visibilityRows(playlistId)}.collectAsState(initial=emptyList())
    var draft by remember{mutableStateOf(settings.hiddenGroups.filter{it.startsWith("station:")}.toSet())}
    var hiddenOnly by remember{mutableStateOf(false)}
    var q by remember{mutableStateOf("")}
    val rows by produceState<List<Pair<ChannelEntity,String>>>(emptyList(),all,sportsOnly,settings.hiddenGroups){
        value=withContext(Dispatchers.Default){
            all.asSequence().filter{("LIVE:"+it.groupName) !in settings.hiddenGroups && it.groupName !in settings.lockedGroups &&
              (!sportsOnly || SPORTS_REGEX.containsMatchIn(it.name+" "+it.groupName))}
              .map{it to visibilityKey(it.streamUrl)}.toList()
        }
    }
    val results=remember(rows,q,hiddenOnly,if(hiddenOnly)draft else emptySet<String>()){
        val key=foldSearch(q)
        rows.filter{(c,k)->(!hiddenOnly || k in draft) && (key.isBlank() || c.searchName.contains(key) || foldSearch(c.groupName).contains(key))}
    }
    AlertDialog(onDismissRequest=done,containerColor=GeminiColors.Panel,
        title={Text(if(en)"Edit channels" else "Kanalları düzenle",color=focusGold,fontSize=19.sp)},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedTextField(q,{q=it},singleLine=true,placeholder={Text(if(en)"Search channels" else "Kanal ara")})
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                ActionPill(if(en)"All" else "Tümü",highlighted=!hiddenOnly){hiddenOnly=false}
                ActionPill(if(en)"Hidden" else "Gizlenenler",highlighted=hiddenOnly){hiddenOnly=true}
            }
            if(results.isEmpty())Text(if(en)"No channels here" else "Gösterilecek kanal yok",color=GeminiColors.Muted)
            LazyColumn(Modifier.heightIn(max=365.dp)){
                items(results,key={it.first.id}){(c,k)->
                    val off=k in draft
                    Row(Modifier.fillMaxWidth().tvOutline().clickable{draft=if(off)draft-k else draft+k}.padding(vertical=10.dp,horizontal=5.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text(c.name,color=Color.White,fontWeight=FontWeight.Bold)
                            Text(c.groupName,fontSize=11.sp,color=GeminiColors.Muted)
                        }
                        Text(if(off)(if(en)"Show" else "Göster") else (if(en)"Hide" else "Gizle"),color=if(off)focusGold else GeminiColors.Muted)
                    }
                }
            }
        }},
        dismissButton={TextButton(onClick=done){Text(if(en)"Cancel" else "İptal")}},
        confirmButton={TextButton(onClick={app.prefs.saveStationVisibility(draft);done()}){Text(if(en)"Save" else "Kaydet",color=focusGold)}})
}
