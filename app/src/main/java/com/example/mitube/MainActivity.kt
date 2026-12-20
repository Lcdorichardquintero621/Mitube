package com.example.mitube

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.focus.onFocusChanged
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject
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
    var related by mutableStateOf<List<StreamInfoItem>>(emptyList())
    val played = mutableSetOf<String>()
    var homeSections by mutableStateOf<List<HomeSection>>(emptyList())
    var homeLoading by mutableStateOf(false)
    var title by mutableStateOf("")
    var link by mutableStateOf("")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NewPipe.init(AppDownloader())

        // Guarda el último error que cierre la app, para mostrarlo al volver a abrirla
        val prefs = getSharedPreferences("mitube", MODE_PRIVATE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                prefs.edit()
                    .putString("last_crash", Log.getStackTraceString(e).take(1800))
                    .commit()
            } catch (x: Throwable) {
                // nada
            }
            previous?.uncaughtException(t, e)
        }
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

private class HomeSection(val title: String, val items: List<StreamInfoItem>)

private suspend fun loadHomeSections(): List<HomeSection> = coroutineScope {
    val year = Calendar.getInstance().get(Calendar.YEAR)
    topics(year).map { t ->
        async(Dispatchers.IO) { HomeSection(t.title, loadSectionItems(t.keys, t.queries)) }
    }.awaitAll().filter { it.items.isNotEmpty() }
}

private class Topic(val title: String, val keys: List<String>, val queries: List<String>)

// Varias búsquedas por tema: cada vez se eligen otras, así el contenido cambia
private fun topics(year: Int): List<Topic> = listOf(
    Topic(
        "Música", listOf("music"),
        listOf(
            "música más escuchada $year", "salsa $year", "reguetón $year", "cumbia $year",
            "baladas románticas $year", "pop hits $year", "bachata $year", "rock en español",
            "música para bailar $year", "mix música latina $year"
        )
    ),
    Topic(
        "Juegos", listOf("gaming", "game"),
        listOf(
            "videojuegos gameplay $year", "minecraft $year", "fortnite $year", "gta gameplay",
            "roblox $year", "free fire $year", "ea fc $year", "call of duty gameplay",
            "mejores juegos $year", "gameplay en español"
        )
    ),
    Topic(
        "Humor", listOf("comed", "funny", "humor"),
        listOf(
            "videos graciosos $year", "comedia stand up español", "bromas graciosas",
            "memes videos $year", "mejores momentos graciosos", "chistes y humor",
            "videos de risa", "caídas graciosas", "parodias $year", "humor en español"
        )
    )
)

private fun loadSectionItems(keys: List<String>, queries: List<String>): List<StreamInfoItem> {
    val pool = ArrayList<StreamInfoItem>()
    // 1) Si YouTube ofrece una lista oficial con ese tema, se suma
    try {
        val kl = ServiceList.YouTube.kioskList
        val id = kl.availableKiosks.firstOrNull { k -> keys.any { k.contains(it, ignoreCase = true) } }
        if (id != null) {
            val ex = kl.getExtractorById(id, null)
            ex.fetchPage()
            pool.addAll(ex.initialPage.items.filterIsInstance<StreamInfoItem>())
        }
    } catch (e: Throwable) {
        // sigue con las búsquedas
    }
    // 2) Dos búsquedas elegidas al azar entre muchas
    for (query in queries.shuffled().take(2)) {
        try {
            val se = ServiceList.YouTube.getSearchExtractor(query)
            se.fetchPage()
            pool.addAll(se.initialPage.items.filterIsInstance<StreamInfoItem>())
        } catch (e: Throwable) {
            // si una búsqueda falla, se usan las demás
        }
    }
    // De lo más visto, se muestran 12 al azar
    return pool.distinctBy { it.url }
        .sortedByDescending { it.viewCount }
        .take(24)
        .shuffled()
        .take(12)
}

private fun viewsText(n: Long): String = when {
    n < 0 -> ""
    n >= 1_000_000_000 -> " · %.1f mil M vistas".format(n / 1e9)
    n >= 1_000_000 -> " · %.1f M vistas".format(n / 1e6)
    n >= 1_000 -> " · %.0f K vistas".format(n / 1e3)
    else -> " · $n vistas"
}

private class Playable(val stream: String, val related: List<StreamInfoItem>)

private suspend fun loadPlayable(videoUrl: String): Playable = withContext(Dispatchers.IO) {
    val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
    val stream = info.videoStreams.maxByOrNull { it.height }?.content
        ?: info.hlsUrl.takeIf { it.isNotEmpty() }
        ?: error("No hay stream reproducible")
    Playable(stream, info.relatedItems.filterIsInstance<StreamInfoItem>())
}

private data class HistoryItem(
    val title: String,
    val url: String,
    val thumb: String?,
    val uploader: String
)

private fun loadHistory(ctx: Context): List<HistoryItem> {
    return try {
        val raw = ctx.getSharedPreferences("mitube", Context.MODE_PRIVATE)
            .getString("history", "[]") ?: "[]"
        val arr = JSONArray(raw)
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            HistoryItem(
                title = o.getString("t"),
                url = o.getString("u"),
                thumb = o.optString("i").takeIf { it.isNotEmpty() },
                uploader = o.optString("a")
            )
        }
    } catch (e: Exception) {
        emptyList()
    }
}

private fun saveHistory(ctx: Context, list: List<HistoryItem>) {
    val arr = JSONArray()
    list.forEach {
        arr.put(
            JSONObject()
                .put("t", it.title)
                .put("u", it.url)
                .put("i", it.thumb ?: "")
                .put("a", it.uploader)
        )
    }
    ctx.getSharedPreferences("mitube", Context.MODE_PRIVATE)
        .edit().putString("history", arr.toString()).apply()
}

@Composable
private fun VideoRow(title: String, uploader: String, thumb: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = thumb,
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
                title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                uploader,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    Divider()
}

@Composable
private fun TvCard(title: String, sub: String, thumb: String?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .then(if (focused) Modifier.border(4.dp, PlayGreen, shape) else Modifier)
            .padding(8.dp)
    ) {
        AsyncImage(
            model = thumb,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape)
        )
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            sub,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun AppLogo(onClick: () -> Unit) {
    Row(
        Modifier.clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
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
    var history by remember { mutableStateOf(loadHistory(ctx)) }
    // Los "más vistos" solo se muestran si no hay historial o si se pulsa el logo
    var showTrending by rememberSaveable { mutableStateOf(history.isEmpty()) }
    val trendingVisible = showTrending || history.isEmpty()
    var autoplay by rememberSaveable { mutableStateOf(true) }
    val appVersion = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
        } catch (e: Throwable) {
            "?"
        }
    }
    var tvPlayerOpen by rememberSaveable { mutableStateOf(false) }
    // Detecta Smart TV / TV box: modo televisión, leanback o equipo sin pantalla táctil
    val isTv = remember {
        val ui = ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val pm = ctx.packageManager
        ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }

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
            } catch (e: Throwable) {
                "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    fun playVideo(title: String, url: String, thumb: String?, uploader: String) {
        scope.launch {
            status = "Cargando vídeo…"
            status = try {
                val p = loadPlayable(url)
                exo.setMediaItem(MediaItem.fromUri(p.stream))
                exo.prepare()
                exo.play()
                PlayerState.title = title
                PlayerState.link = url
                PlayerState.hasVideo = true
                PlayerState.related = p.related
                PlayerState.played.add(url)
                if (isTv) tvPlayerOpen = true
                val entry = HistoryItem(title, url, thumb, uploader)
                history = (listOf(entry) + history.filter { it.url != url }).take(30)
                saveHistory(ctx, history)
                ""
            } catch (e: Throwable) {
                "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
        }
    }

    fun loadHomeNow() {
        scope.launch {
            PlayerState.homeLoading = true
            PlayerState.homeSections = try {
                loadHomeSections()
            } catch (e: Throwable) {
                emptyList()
            }
            PlayerState.homeLoading = false
        }
    }

    fun goHome() {
        showTrending = true
        query = ""
        PlayerState.results = emptyList()
        status = ""
        loadHomeNow()
    }

    LaunchedEffect(Unit) {
        if (PlayerState.homeSections.isEmpty()) loadHomeNow()
    }

    fun playNext() {
        val next = PlayerState.related.firstOrNull { it.url !in PlayerState.played && it.duration > 0 }
        if (next == null) {
            status = "No hay más vídeos relacionados"
            return
        }
        playVideo(
            next.name,
            next.url,
            next.thumbnails.maxByOrNull { it.height }?.url,
            next.uploaderName ?: ""
        )
    }

    // Al terminar un vídeo, pasa al siguiente relacionado (si "Auto" está activado)
    DisposableEffect(exo) {
        val endListener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && autoplay) playNext()
            }
        }
        exo.addListener(endListener)
        onDispose { exo.removeListener(endListener) }
    }

    BackHandler(enabled = full && !isTv) { exitFull() }
    BackHandler(enabled = isTv && tvPlayerOpen) {
        exo.stop()
        tvPlayerOpen = false
    }

    // Si la app se cerró por un error la vez anterior, lo muestra aquí
    val crashPrefs = remember { ctx.getSharedPreferences("mitube", Context.MODE_PRIVATE) }
    var crashText by remember { mutableStateOf(crashPrefs.getString("last_crash", null)) }
    if (crashText != null) {
        AlertDialog(
            onDismissRequest = { },
            confirmButton = {
                TextButton(onClick = {
                    crashPrefs.edit().remove("last_crash").apply()
                    crashText = null
                }) { Text("Entendido") }
            },
            title = { Text("La app se cerró por este error") },
            text = {
                Text(
                    crashText ?: "",
                    fontSize = 12.sp,
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                )
            }
        )
    }

    if (isTv) {
        if (tvPlayerOpen) {
            // Reproductor a pantalla completa; el mando controla con las flechas y OK
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            this.player = exo
                            isFocusable = true
                            isFocusableInTouchMode = true
                            post { requestFocus() }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            val tvShowHome = PlayerState.results.isEmpty() || query.isBlank()
            Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppLogo { goHome() }
                    Spacer(Modifier.width(32.dp))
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
                    Spacer(Modifier.width(12.dp))
                    Text("v$appVersion", fontSize = 11.sp)
                }
                if (status.isNotEmpty()) Text(status, Modifier.padding(8.dp))
                Spacer(Modifier.height(12.dp))

                val tvTrendingPart: LazyGridScope.() -> Unit = {
                        run {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    if (PlayerState.homeLoading) "Tendencias (cargando…)" else "Tendencias",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (!PlayerState.homeLoading && PlayerState.homeSections.isEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text("No se pudieron cargar las tendencias.")
                                }
                            }
                            PlayerState.homeSections.forEach { sec ->
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        sec.title,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = PlayGreen
                                    )
                                }
                                gridItems(sec.items) { v ->
                                    val thumb = v.thumbnails.maxByOrNull { it.height }?.url
                                    val up = v.uploaderName ?: ""
                                    TvCard(v.name, up + viewsText(v.viewCount), thumb) {
                                        playVideo(v.name, v.url, thumb, up)
                                    }
                                }
                            }
                        }
                }
                val tvHistoryPart: LazyGridScope.() -> Unit = {
                        if (history.isNotEmpty()) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "Visto recientemente",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    TextButton(onClick = {
                                        history = emptyList()
                                        saveHistory(ctx, history)
                                    }) { Text("Borrar") }
                                }
                            }
                            gridItems(history) { h ->
                                TvCard(h.title, h.uploader, h.thumb) {
                                    playVideo(h.title, h.url, h.thumb, h.uploader)
                                }
                            }
                        }
                }

                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 260.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (tvShowHome) {
                        if (trendingVisible) {
                            tvTrendingPart(this)
                            tvHistoryPart(this)
                        } else {
                            tvHistoryPart(this)
                            tvTrendingPart(this)
                        }
                    } else {
                        gridItems(PlayerState.results) { r ->
                            val thumb = r.thumbnails.maxByOrNull { it.height }?.url
                            val up = r.uploaderName ?: ""
                            TvCard(r.name, up + viewsText(r.viewCount), thumb) {
                                playVideo(r.name, r.url, thumb, up)
                            }
                        }
                    }
                }
            }
        }
    } else if (full) {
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
            AppLogo { goHome() }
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
                    Text("Auto", fontSize = 12.sp)
                    Switch(checked = autoplay, onCheckedChange = { autoplay = it })
                    IconButton(onClick = { shareLink() }) {
                        Icon(Icons.Filled.Share, contentDescription = "Compartir enlace")
                    }
                }
                Divider()
            }

            // Inicio (más vistos solo si no hay historial o al pulsar el logo) o resultados de búsqueda
            val showHome = PlayerState.results.isEmpty() || query.isBlank()
            if (showHome) {
                val trendingPart: LazyListScope.() -> Unit = {
                    run {
                        item {
                            Text(
                                if (PlayerState.homeLoading) "Tendencias (cargando…)" else "Tendencias",
                                modifier = Modifier.padding(vertical = 6.dp),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!PlayerState.homeLoading && PlayerState.homeSections.isEmpty()) {
                            item {
                                Text("No se pudieron cargar las tendencias.", Modifier.padding(8.dp))
                            }
                        }
                        PlayerState.homeSections.forEach { sec ->
                            item {
                                Text(
                                    sec.title,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = PlayGreen
                                )
                            }
                            items(sec.items) { v ->
                                val thumb = v.thumbnails.maxByOrNull { it.height }?.url
                                val up = v.uploaderName ?: ""
                                VideoRow(v.name, up + viewsText(v.viewCount), thumb) {
                                    playVideo(v.name, v.url, thumb, up)
                                }
                            }
                        }
                    }
                }
                val historyPart: LazyListScope.() -> Unit = {
                    if (history.isNotEmpty()) {
                        item {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "Visto recientemente",
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                TextButton(onClick = {
                                    history = emptyList()
                                    saveHistory(ctx, history)
                                }) { Text("Borrar") }
                            }
                        }
                        items(history) { h ->
                            VideoRow(h.title, h.uploader, h.thumb) {
                                playVideo(h.title, h.url, h.thumb, h.uploader)
                            }
                        }
                    }
                }
                LazyColumn {
                    if (trendingVisible) {
                        trendingPart(this)
                        historyPart(this)
                    } else {
                        historyPart(this)
                        trendingPart(this)
                    }
                }
            } else {
                LazyColumn {
                    items(PlayerState.results) { item ->
                        val thumb = item.thumbnails.maxByOrNull { it.height }?.url
                        val uploader = item.uploaderName ?: ""
                        VideoRow(item.name, uploader + viewsText(item.viewCount), thumb) {
                            playVideo(item.name, item.url, thumb, uploader)
                        }
                    }
                }
            }
        }
    }
}
