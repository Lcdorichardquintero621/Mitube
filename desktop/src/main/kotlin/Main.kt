import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent
import java.io.File
import java.net.URL
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

private val PlayGreen = Color(0xFF1DB954)
private const val UA = "Mozilla/5.0"

// ---------- VLC (reproductor) ----------
object Vlc {
    private val found: Boolean = try {
        NativeDiscovery().discover()
    } catch (e: Throwable) {
        false
    }

    val component: EmbeddedMediaPlayerComponent? by lazy {
        if (found) {
            try {
                EmbeddedMediaPlayerComponent()
            } catch (e: Throwable) {
                null
            }
        } else {
            null
        }
    }
}

// ---------- Historial (se guarda en C:\Users\TU_USUARIO\.mitube\history.tsv) ----------
private data class HistoryItem(
    val title: String,
    val url: String,
    val thumb: String?,
    val uploader: String
)

private val historyFile = File(System.getProperty("user.home"), ".mitube/history.tsv")

private fun loadHistory(): List<HistoryItem> = try {
    if (!historyFile.exists()) {
        emptyList()
    } else {
        historyFile.readLines().mapNotNull { line ->
            val p = line.split("\t")
            if (p.size >= 4) {
                HistoryItem(p[0], p[1], p[2].takeIf { it.isNotEmpty() }, p[3])
            } else {
                null
            }
        }
    }
} catch (e: Exception) {
    emptyList()
}

private fun saveHistory(list: List<HistoryItem>) {
    try {
        historyFile.parentFile.mkdirs()
        val text = list.joinToString("\n") { h ->
            listOf(h.title, h.url, h.thumb ?: "", h.uploader)
                .joinToString("\t") { s -> s.replace("\t", " ").replace("\n", " ") }
        }
        historyFile.writeText(text)
    } catch (e: Exception) {
        // si no se puede guardar, no pasa nada
    }
}

// ---------- NewPipeExtractor ----------
private suspend fun search(q: String): List<StreamInfoItem> = withContext(Dispatchers.IO) {
    val ex = ServiceList.YouTube.getSearchExtractor(q)
    ex.fetchPage()
    ex.initialPage.items.filterIsInstance<StreamInfoItem>()
}

private class Playable(val stream: String, val related: List<StreamInfoItem>)

private suspend fun loadPlayable(videoUrl: String): Playable = withContext(Dispatchers.IO) {
    val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)
    val stream = info.videoStreams.maxByOrNull { it.height }?.content
        ?: info.hlsUrl.takeIf { it.isNotEmpty() }
        ?: error("No hay stream reproducible")
    Playable(stream, info.relatedItems.filterIsInstance<StreamInfoItem>())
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

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

// ---------- Miniaturas ----------
private val imageCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
private fun NetImage(url: String?, modifier: Modifier) {
    val image by produceState<ImageBitmap?>(url?.let { imageCache[it] }, url) {
        if (url != null && value == null) {
            value = withContext(Dispatchers.IO) {
                try {
                    URL(url).openStream().use { loadImageBitmap(it) }
                        .also { imageCache[url] = it }
                } catch (e: Exception) {
                    null
                }
            }
        }
    }
    Box(modifier.background(Color(0xFFDDDDDD))) {
        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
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
        NetImage(
            thumb,
            Modifier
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
    HorizontalDivider()
}

@Composable
private fun AppLogo(onClick: () -> Unit) {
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

// ---------- Pantalla principal ----------
@Composable
fun App(windowState: WindowState) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val comp = remember { Vlc.component }

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StreamInfoItem>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var hasVideo by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var link by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(loadHistory()) }
    // Los "más vistos" solo se muestran si no hay historial o si se pulsa el logo
    var showTrending by remember { mutableStateOf(history.isEmpty()) }
    val trendingVisible = showTrending || history.isEmpty()
    var playing by remember { mutableStateOf(false) }
    var timeMs by remember { mutableStateOf(0L) }
    var lengthMs by remember { mutableStateOf(0L) }
    var seeking by remember { mutableStateOf(false) }
    var volume by remember { mutableStateOf(100) }
    var related by remember { mutableStateOf<List<StreamInfoItem>>(emptyList()) }
    var autoplay by remember { mutableStateOf(true) }
    var copied by remember { mutableStateOf(false) }
    val played = remember { mutableSetOf<String>() }
    var homeSections by remember { mutableStateOf<List<HomeSection>>(emptyList()) }
    var homeLoading by remember { mutableStateOf(false) }

    val full = windowState.placement == WindowPlacement.Fullscreen

    // Lee el tiempo y estado del reproductor cada medio segundo
    LaunchedEffect(comp, hasVideo) {
        while (comp != null && hasVideo) {
            val st = comp.mediaPlayer().status()
            playing = st.isPlaying
            if (!seeking) {
                timeMs = st.time()
                lengthMs = st.length()
            }
            delay(500)
        }
    }

    fun doSearch() {
        if (query.isBlank()) return
        scope.launch {
            status = "Buscando…"
            status = try {
                results = search(query)
                ""
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
        }
    }

    fun playVideo(t: String, url: String, thumb: String?, uploader: String) {
        scope.launch {
            status = "Cargando vídeo…"
            status = try {
                val p = loadPlayable(url)
                if (comp == null) error("VLC no está instalado")
                // 1) mostrar el panel del reproductor y esperar a que exista en pantalla
                title = t
                link = url
                hasVideo = true
                var tries = 0
                while (!comp.isDisplayable && tries < 50) {
                    delay(100)
                    tries++
                }
                if (!comp.isDisplayable) error("No se pudo preparar el reproductor")
                // 2) ahora sí, reproducir
                comp.mediaPlayer().media().play(p.stream, ":http-user-agent=$UA")
                comp.mediaPlayer().audio().setVolume(volume)
                related = p.related
                played.add(url)
                val entry = HistoryItem(t, url, thumb, uploader)
                history = (listOf(entry) + history.filter { it.url != url }).take(30)
                saveHistory(history)
                ""
            } catch (e: Exception) {
                "Error: ${e.message}"
            }
        }
    }

    fun togglePause() {
        comp?.mediaPlayer()?.controls()?.setPause(playing)
    }

    fun toggleFull() {
        windowState.placement = if (full) WindowPlacement.Floating else WindowPlacement.Fullscreen
    }

    fun loadHomeNow() {
        scope.launch {
            homeLoading = true
            homeSections = try {
                loadHomeSections()
            } catch (e: Exception) {
                emptyList()
            }
            homeLoading = false
        }
    }

    fun goHome() {
        showTrending = true
        query = ""
        results = emptyList()
        status = ""
        loadHomeNow()
    }

    LaunchedEffect(Unit) {
        if (homeSections.isEmpty()) loadHomeNow()
    }

    fun playNext() {
        val next = related.firstOrNull { it.url !in played && it.duration > 0 }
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

    // Cuando termina un vídeo, pasa al siguiente relacionado (si "Auto" está activado)
    DisposableEffect(comp) {
        val listener = object : MediaPlayerEventAdapter() {
            override fun finished(mediaPlayer: MediaPlayer) {
                scope.launch {
                    delay(300)
                    if (autoplay) playNext()
                }
            }
        }
        comp?.mediaPlayer()?.events()?.addMediaPlayerEventListener(listener)
        onDispose { comp?.mediaPlayer()?.events()?.removeMediaPlayerEventListener(listener) }
    }

    val contentColor = if (full) Color.White else MaterialTheme.colorScheme.onBackground

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            Modifier
                .fillMaxSize()
                .background(if (full) Color.Black else MaterialTheme.colorScheme.background)
                .padding(if (full) 0.dp else 16.dp)
        ) {
            // ----- Columna izquierda: logo, buscador, historial/resultados -----
            if (!full) {
                Column(Modifier.width(440.dp).fillMaxHeight()) {
                    AppLogo { goHome() }
                    Spacer(Modifier.height(10.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier
                                .weight(1f)
                                .onPreviewKeyEvent { e ->
                                    if (e.key == Key.Enter && e.type == KeyEventType.KeyDown) {
                                        doSearch()
                                        true
                                    } else {
                                        false
                                    }
                                },
                            singleLine = true,
                            label = { Text("Buscar") }
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { doSearch() }) { Text("Ir") }
                    }
                    if (status.isNotEmpty()) Text(status, Modifier.padding(8.dp))
                    Spacer(Modifier.height(8.dp))

                    // Inicio (más vistos solo si no hay historial o al pulsar el logo) o resultados de búsqueda
                    val showHome = results.isEmpty() || query.isBlank()
                    if (showHome) {
                        val trendingPart: LazyListScope.() -> Unit = {
                            run {
                                item {
                                    Text(
                                        if (homeLoading) "Tendencias (cargando…)" else "Tendencias",
                                        modifier = Modifier.padding(vertical = 6.dp),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (!homeLoading && homeSections.isEmpty()) {
                                    item {
                                        Text("No se pudieron cargar las tendencias.", Modifier.padding(8.dp))
                                    }
                                }
                                homeSections.forEach { sec ->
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
                                            saveHistory(history)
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
                            items(results) { item ->
                                val thumb = item.thumbnails.maxByOrNull { it.height }?.url
                                val uploader = item.uploaderName ?: ""
                                VideoRow(item.name, uploader + viewsText(item.viewCount), thumb) {
                                    playVideo(item.name, item.url, thumb, uploader)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(16.dp))
            }

            // ----- Columna derecha: reproductor, controles, título + compartir -----
            Column(Modifier.weight(1f).fillMaxHeight()) {
                if (comp == null) {
                    Text(
                        "VLC no está instalado. Instala VLC de 64 bits desde videolan.org y reinicia MiTube.",
                        color = Color(0xFFB00020),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                val playerMod = if (full) {
                    Modifier.fillMaxWidth().weight(1f)
                } else {
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                }
                Box(playerMod.background(Color.Black), contentAlignment = Alignment.Center) {
                    if (hasVideo && comp != null) {
                        SwingPanel(factory = { comp }, modifier = Modifier.fillMaxSize())
                    } else {
                        Text("Elige un vídeo de la lista", color = Color.White)
                    }
                }

                if (hasVideo) {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { togglePause() }) {
                            Icon(
                                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = "Pausa / Reproducir"
                            )
                        }
                        IconButton(onClick = { playNext() }) {
                            Icon(Icons.Filled.SkipNext, contentDescription = "Siguiente vídeo")
                        }
                        Text("${fmt(timeMs)} / ${fmt(lengthMs)}", fontSize = 13.sp)
                        val maxValue = maxOf(lengthMs, 1L).toFloat()
                        Slider(
                            value = timeMs.toFloat().coerceIn(0f, maxValue),
                            onValueChange = {
                                seeking = true
                                timeMs = it.toLong()
                            },
                            onValueChangeFinished = {
                                comp?.mediaPlayer()?.controls()?.setTime(timeMs)
                                seeking = false
                            },
                            valueRange = 0f..maxValue,
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                        )
                        Icon(Icons.Filled.VolumeUp, contentDescription = "Volumen")
                        Slider(
                            value = volume.toFloat(),
                            onValueChange = {
                                volume = it.toInt()
                                comp?.mediaPlayer()?.audio()?.setVolume(volume)
                            },
                            valueRange = 0f..100f,
                            modifier = Modifier.width(110.dp)
                        )
                        IconButton(onClick = { toggleFull() }) {
                            Icon(
                                if (full) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                contentDescription = "Pantalla completa"
                            )
                        }
                    }

                    if (!full) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                title,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text("Auto", fontSize = 12.sp)
                            Switch(checked = autoplay, onCheckedChange = { autoplay = it })
                            Spacer(Modifier.width(8.dp))
                            if (copied) {
                                Text("Enlace copiado ✓", color = PlayGreen, fontSize = 13.sp)
                            }
                            IconButton(onClick = {
                                clipboard.setText(AnnotatedString(link))
                                copied = true
                                scope.launch {
                                    delay(2500)
                                    copied = false
                                }
                            }) {
                                Icon(Icons.Filled.Share, contentDescription = "Copiar enlace")
                            }
                        }
                    }
                }
            }
        }
    }
}

fun main() {
    NewPipe.init(DesktopDownloader())
    application {
        val windowState = rememberWindowState(size = DpSize(1150.dp, 760.dp))
        Window(
            onCloseRequest = {
                Vlc.component?.release()
                exitApplication()
            },
            title = "MiTube",
            icon = painterResource("mitube.png"),
            state = windowState,
            onKeyEvent = { e ->
                if (e.key == Key.Escape && e.type == KeyEventType.KeyDown &&
                    windowState.placement == WindowPlacement.Fullscreen
                ) {
                    windowState.placement = WindowPlacement.Floating
                    true
                } else {
                    false
                }
            }
        ) {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { App(windowState) }
            }
        }
    }
}
