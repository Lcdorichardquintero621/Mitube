package com.example.mitube

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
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

// Estado que sobrevive a girar la pantalla (Android recrea la Activity al girar).
private object PlayerState {
    var player: ExoPlayer? = null
    var results by mutableStateOf<List<StreamInfoItem>>(emptyList())
    var hasVideo by mutableStateOf(false)
    var title by mutableStateOf("")
    var link by mutableStateOf("")
}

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

    override fun onDestroy() {
        if (isFinishing) {
            PlayerState.player?.release()
            PlayerState.player = null
            PlayerState.hasVideo = false
        }
        super.onDestroy()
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
fun AppLogo() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = Icons.Filled.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .size(44.dp)
                .background(PlayGreen, RoundedCornerShape(12.dp))
                .padding(6.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = Color.Black)) { append("Mi") }
                withStyle(SpanStyle(color = PlayGreen)) { append("Tube") }
            },
            fontSize = 30.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun OverlayButton(icon: ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp).background(Color(0x66000000), CircleShape)
    ) {
        Icon(icon, contentDescription = desc, tint = Color.White)
    }
}

@Composable
private fun PlayerBox(
    exo: ExoPlayer,
    full: Boolean,
    modifier: Modifier,
    onCast: () -> Unit,
    onRotate: () -> Unit,
    onFullscreen: () -> Unit
) {
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { PlayerView(it).apply { this.player = exo } },
            modifier = Modifier.fillMaxSize()
        )
        Row(
            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OverlayButton(Icons.Filled.Cast, "Transmitir a otra pantalla", onCast)
            OverlayButton(Icons.Filled.ScreenRotation, "Girar", onRotate)
            OverlayButton(
                if (full) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                "Pantalla completa",
                onFullscreen
            )
        }
    }
}

@Composable
fun App() {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val exo = remember {
        PlayerState.player
            ?: ExoPlayer.Builder(ctx.applicationContext).build().also { PlayerState.player = it }
    }

    var query by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var fullscreenFlag by rememberSaveable { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(exo.isPlaying) }

    val full = PlayerState.hasVideo && (fullscreenFlag || isLandscape)

    // Saber si está reproduciendo
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }

    // Pantalla encendida mientras se reproduce
    DisposableEffect(isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }

    // Ocultar barras del sistema en pantalla completa
    DisposableEffect(full) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowInsetsControllerCompat(window, view)
            if (full) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    fun exitFull() {
        fullscreenFlag = false
        if (isLandscape) {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    fun onFullscreenClick() {
        if (full) {
            exitFull()
        } else {
            fullscreenFlag = true
        }
    }

    fun onRotateClick() {
        activity?.requestedOrientation =
            if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    fun onCastClick() {
        try {
            ctx.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(ctx, "Tu teléfono no tiene el panel de transmitir pantalla", Toast.LENGTH_LONG).show()
        }
    }

    fun shareLink() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, PlayerState.title)
            putExtra(Intent.EXTRA_TEXT, PlayerState.link)
        }
        ctx.startActivity(Intent.createChooser(send, "Compartir enlace"))
    }

    fun doSearch() {
        scope.launch {
            status = "Buscando…"
            status = try {
                PlayerState.results = search(query)
                ""
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
        }
    }

    fun playItem(item: StreamInfoItem) {
        scope.launch {
            status = "Cargando vídeo…"
            status = try {
                val url = streamUrl(item.url)
                exo.setMediaItem(MediaItem.fromUri(url))
                exo.prepare()
                exo.play()
                PlayerState.title = item.name
                PlayerState.link = item.url
                PlayerState.hasVideo = true
                ""
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
        }
    }

    BackHandler(enabled = full) { exitFull() }

    if (full) {
        PlayerBox(
            exo = exo,
            full = true,
            modifier = Modifier.fillMaxSize(),
            onCast = { onCastClick() },
            onRotate = { onRotateClick() },
            onFullscreen = { onFullscreenClick() }
        )
    } else {
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(12.dp)) {
            // 1) Logo arriba a la izquierda
            AppLogo()
            Spacer(Modifier.height(10.dp))

            // 2) Buscador
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Buscar") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() })
                )
                Spacer(Modifier.width(8.dp))
                Button(onClick = { doSearch() }) { Text("Ir") }
            }
            if (status.isNotEmpty()) Text(status, Modifier.padding(8.dp))
            Spacer(Modifier.height(8.dp))

            // 3) Reproductor con Cast / Girar / Pantalla completa
            if (PlayerState.hasVideo) {
                PlayerBox(
                    exo = exo,
                    full = false,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    onCast = { onCastClick() },
                    onRotate = { onRotateClick() },
                    onFullscreen = { onFullscreenClick() }
                )

                // 4) Título del vídeo + compartir enlace
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        PlayerState.title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(onClick = { shareLink() }) {
                        Icon(Icons.Filled.Share, contentDescription = "Compartir enlace")
                    }
                }
                Divider()
            }

            // Resultados con miniaturas
            LazyColumn {
                items(PlayerState.results) { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { playItem(item) }
                            .padding(vertical = 8.dp),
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
}
