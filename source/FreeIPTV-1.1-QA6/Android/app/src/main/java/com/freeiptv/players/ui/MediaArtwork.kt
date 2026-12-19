package com.freeiptv.players.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.freeiptv.players.data.MediaKind
import com.freeiptv.players.data.artworkUrl

/** Only display the provider's artwork; keep a neutral fallback on missing/failed requests. */
@Composable internal fun MediaArtwork(raw:String,kind:MediaKind,modifier:Modifier=Modifier){
    val url=remember(raw){artworkUrl(raw)}
    var loaded by remember(url){mutableStateOf(false)}
    Box(modifier.background(GeminiColors.Raised),contentAlignment=Alignment.Center){
        if(!loaded)Icon(when(kind){MediaKind.LIVE->Icons.Rounded.Tv;MediaKind.MOVIE->Icons.Rounded.Movie;MediaKind.SERIES->Icons.Rounded.VideoLibrary},
            contentDescription=null,tint=GeminiColors.Muted,modifier=Modifier.size(20.dp))
        if(url.isNotEmpty())AsyncImage(model=url,contentDescription=null,
            contentScale=if(kind==MediaKind.LIVE)ContentScale.Fit else ContentScale.Crop,
            modifier=Modifier.fillMaxSize().then(if(kind==MediaKind.LIVE)Modifier.padding(3.dp) else Modifier),
            onSuccess={loaded=true},onError={loaded=false},onLoading={loaded=false})
    }
}
