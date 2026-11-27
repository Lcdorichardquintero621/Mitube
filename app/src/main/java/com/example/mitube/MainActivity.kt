package com.example.mitube

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem

private val PlayGreen = Color(0xFF1DB954)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NewPipe.init(AppDownloader())
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { App() }
            }
        }
    }
}

private suspend fun search(q: String): List<StreamInfoItem> = withContext(Dispatchers.IO) {
    val ex = ServiceList.YouTube.getSearchExtractor(q)
    ex.fetchPage()
    ex.initialPage.items.filterIsInstance<StreamInfoItem>()
}

private suspend fun streamUrl(videoUrl: String): String = withContext(Dispatchers.IO) {
    val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
    info.videoStreams.maxByOrNull { it.height }?.content
        ?: info.hlsUrl.takeIf { it.isNotEmpty() }
        ?: error("No hay stream reproducible")
}

@Composable
fun AppTitle() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .size(36.dp)
                .background(PlayGreen, RoundedCornerShape(8.dp))
                .padding(4.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            "MiTube",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StreamInfoItem>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var playing by remember { mutableStateOf(false) }

    // Mantiene la pantalla encendida mientras hay un vídeo en reproducción.
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp)) {
        AppTitle()
        Spacer(Modifier.height(8.dp))
        if (playing) {
            AndroidView(
                factory = { PlayerView(it).apply { this.player = player } },
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            )
            Spacer(Modifier.height(8.dp))
        }
        Row {
            OutlinedTextField(
                value = query, onValueChange = { query = it },
                modifier = Modifier.weight(1f), singleLine = true,
                label = { Text("Buscar") }
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                scope.launch {
                    status = "Buscando…"
                    status = try {
                        results = search(query); ""
                    } catch (e: Exception) { "Error: ${e.message}" }
                }
            }) { Text("Ir") }
        }
        if (status.isNotEmpty()) Text(status, Modifier.padding(8.dp))
        LazyColumn {
            items(results) { item ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        scope.launch {
                            status = "Cargando vídeo…"
                            status = try {
                                val url = streamUrl(item.url)
                                player.setMediaItem(MediaItem.fromUri(url))
                                player.prepare(); player.play()
                                playing = true; ""
                            } catch (e: Exception) { "Error: ${e.message}" }
                        }
                    }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = item.thumbnails.maxByOrNull { it.height }?.url,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(128.dp)
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            item.uploaderName ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Divider()
            }
        }
    }
}
