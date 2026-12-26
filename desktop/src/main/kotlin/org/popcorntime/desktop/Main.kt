package org.popcorntime.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.darkColors
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.popcorntime.shared.DownloadPhase
import org.popcorntime.shared.PlaybackPhase
import org.popcorntime.shared.TitleType
import org.popcorntime.ui.CatalogCard
import org.popcorntime.ui.CatalogMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val background = Color(0xFF10131B)
private val surface = Color(0xFF202632)
private val accent = Color(0xFF81A8FF)
private val foreground = Color(0xFFF1F4FA)
private val muted = Color(0xFFADB5C4)

fun main() = application {
    val controller = remember { AppController(AppStore(AppStore.defaultDirectory())) }
    LaunchedEffect(controller) { controller.initialize() }
    Window(
        onCloseRequest = { controller.close(); exitApplication() },
        title = "Popcorn Time",
        state = rememberWindowState(width = 1120.dp, height = 760.dp),
        onPreviewKeyEvent = {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                controller.back()
                true
            } else false
        },
    ) {
        MaterialTheme(colors = darkColors(primary = accent, background = background, surface = surface)) {
            App(controller)
        }
    }
}

@Composable
private fun Label(text: String, size: Int = 16, color: Color = foreground, bold: Boolean = false) {
    BasicText(text, style = TextStyle(color = color, fontSize = size.sp,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal))
}

@Composable
private fun Action(text: String, onClick: () -> Unit, selected: Boolean = false) {
    Box(Modifier.background(if (selected) Color(0xFF344C7C) else surface, RoundedCornerShape(8.dp))
        .clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 10.dp)) {
        Label(text, 14, if (selected) foreground else muted, true)
    }
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    Box(modifier.background(surface, RoundedCornerShape(8.dp)).padding(12.dp)) {
        if (value.isEmpty()) Label(placeholder, 15, muted)
        BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true,
            textStyle = TextStyle(color = foreground, fontSize = 16.sp), cursorBrush = SolidColor(accent))
    }
}

@Composable
private fun App(c: AppController) {
    Column(Modifier.fillMaxSize().background(background).padding(20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Popcorn Time", 24, foreground, true)
            Spacer(Modifier.weight(1f))
            Action("Catálogo", { c.navigate(Screen.CATALOG); c.loadCatalog() }, c.screen == Screen.CATALOG)
            Action("Abrir", { c.navigate(Screen.OPEN) }, c.screen == Screen.OPEN)
            Action("Downloads", { c.navigate(Screen.DOWNLOADS) }, c.screen == Screen.DOWNLOADS)
            Action("Configurações", { c.navigate(Screen.SETTINGS) }, c.screen == Screen.SETTINGS)
        }
        Spacer(Modifier.height(16.dp))
        if (c.screen in setOf(Screen.DETAILS, Screen.STREAMS, Screen.PLAYER)) {
            Action("Voltar", { c.back() })
            Spacer(Modifier.height(12.dp))
        }
        c.error?.let { Label("Erro · " + it, 15, Color(0xFFFF9D9D)); Spacer(Modifier.height(8.dp)) }
        c.notice?.let { CatalogMessage(it); Spacer(Modifier.height(8.dp)) }
        if (c.busy) {
            Box(Modifier.fillMaxWidth().height(3.dp).background(accent))
            Spacer(Modifier.height(10.dp))
        }
        when (c.screen) {
            Screen.CATALOG -> CatalogScreen(c)
            Screen.DETAILS -> DetailsScreen(c)
            Screen.STREAMS -> StreamsScreen(c)
            Screen.PLAYER -> PlayerScreen(c)
            Screen.DOWNLOADS -> DownloadsScreen(c)
            Screen.OPEN -> OpenScreen(c)
            Screen.SETTINGS -> SettingsScreen(c)
        }
    }
}

@Composable
private fun CatalogScreen(c: AppController) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Filmes", { c.changeType(TitleType.MOVIE) }, c.type == TitleType.MOVIE)
        Action("Séries", { c.changeType(TitleType.SERIES) }, c.type == TitleType.SERIES)
    }
    Spacer(Modifier.height(12.dp))
    Field(c.query, c::search, "Buscar títulos", Modifier.fillMaxWidth())
    Spacer(Modifier.height(12.dp))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(c.titles, key = { it.id }) { title ->
            val poster by produceState<ImageBitmap?>(null, title.poster) {
                if (title.poster.isNotBlank()) value = withContext(Dispatchers.IO) { PosterLoader.load(title.poster) }
            }
            CatalogCard(title.title, title.year, poster) { c.details(title) }
        }
        item { Action("Carregar mais", { c.loadCatalog(next = true) }) }
    }
}

@Composable
private fun DetailsScreen(c: AppController) {
    val title = c.selected ?: return
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Label(title.title, 28, foreground, true)
        CatalogMessage(title.year)
        Label(title.description, 16, muted)
        if (title.type == TitleType.MOVIE) Action("Ver fontes", { c.findStreams(title.id) }, true)
        else title.episodes.forEach { episode ->
            Action("T" + episode.season + " E" + episode.number + "  " + episode.title,
                { c.findStreams(episode.id) })
        }
    }
}

@Composable
private fun StreamsScreen(c: AppController) {
    Label("Fontes disponíveis", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(c.streams) { stream ->
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(8.dp)).padding(12.dp)) {
                Label(stream.label, 15)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Reproduzir", { c.play(stream.location, c.selected?.title.orEmpty(), c.streamVideoId, stream.fileIndex) }, true)
                    Action("Baixar", { c.addDownload(stream.location, c.selected?.title.orEmpty(), stream.fileIndex) })
                }
            }
        }
    }
}

private fun time(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
private fun ColumnScope.PlayerScreen(c: AppController) {
    Label(c.playingTitle, 22, foreground, true)
    Spacer(Modifier.height(8.dp))
    val player = c.player
    if (player == null) {
        CatalogMessage(if (c.busy) "Preparando reprodução…" else "Reprodução indisponível.")
        return
    }
    SwingPanel(factory = { player.component }, modifier = Modifier.fillMaxWidth().weight(1f), background = Color.Black)
    val state = c.playback
    val duration = state?.durationMs ?: 0L
    var slider by remember(state?.sessionId) { mutableStateOf<Float?>(null) }
    if (duration > 0) {
        Slider(value = slider ?: (state?.positionMs ?: 0).coerceIn(0, duration).toFloat() / duration,
            onValueChange = { slider = it },
            onValueChangeFinished = { slider?.let { c.seek((it * duration).toLong()) }; slider = null },
            modifier = Modifier.fillMaxWidth())
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action(if (state?.wantsPlayback == true) "Pausar" else "Reproduzir", c::togglePlayback, true)
        Label(time(state?.positionMs ?: 0) + " / " + if (duration > 0) time(duration) else "—", 14, muted)
        if (state?.phase == PlaybackPhase.BUFFERING || state?.phase == PlaybackPhase.PREPARING) Label("Carregando…", 14, muted)
        Spacer(Modifier.weight(1f))

    }
    var menu by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Selecionar áudio", { menu = if (menu == "audio") "" else "audio" })
        Action("Selecionar legenda", { menu = if (menu == "sub") "" else "sub" })
        Action("Arquivo de legenda", { c.chooseFile(false) { player.subtitleFile(it) } })
    }
    if (menu.isNotEmpty()) {
        val tracks = runCatching { if (menu == "audio") player.audioTracks() else player.subtitleTracks() }.getOrDefault(emptyList())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tracks.forEach { (id, name) ->
                Action(name.ifBlank { id.toString() }, {
                    if (menu == "audio") player.audioTrack(id) else player.subtitleTrack(id)
                    menu = ""
                })
            }
        }
    }
}

@Composable
private fun DownloadsScreen(c: AppController) {
    Label("Fila de downloads", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    if (c.downloads.isEmpty()) CatalogMessage("A fila está vazia.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(c.downloads, key = { it.id }) { item ->
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(8.dp)).padding(12.dp)) {
                Label(item.title, 17, foreground, true)
                Label(item.phase.name + " · " + (item.progress * 100).toInt() + "%", 14, muted)
                item.error?.let { Label(it, 14, Color(0xFFFF9D9D)) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (item.phase) {
                        DownloadPhase.DOWNLOADING, DownloadPhase.QUEUED -> Action("Pausar", { c.pauseDownload(item.id) })
                        DownloadPhase.PAUSED, DownloadPhase.ERROR -> Action("Retomar", { c.resumeDownload(item.id) })
                        DownloadPhase.COMPLETE -> item.path?.let { path -> Action("Abrir", { c.openFile(File(path)) }) }
                    }
                    Action("Remover da fila", { c.removeDownload(item.id) })
                }
            }
        }
    }
}

@Composable
private fun OpenScreen(c: AppController) {
    var input by remember { mutableStateOf("") }
    Label("Abrir mídia", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    Field(input, { input = it }, "Link magnet", Modifier.fillMaxWidth())
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Reproduzir", { c.openInput(input, false) }, true)
        Action("Adicionar à fila", { c.openInput(input, true) })
        Action("Selecionar arquivo", { c.chooseFile(false, c::openFile) })
    }
}

@Composable
private fun SettingsScreen(c: AppController) {
    Label("Serviços", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    Label("Catálogo HTTPS", 14, muted)
    Field(c.catalogUrl, { c.catalogUrl = it }, "URL do catálogo", Modifier.fillMaxWidth())
    Spacer(Modifier.height(12.dp))
    Label("Fontes HTTPS", 14, muted)
    Field(c.streamsUrl, { c.streamsUrl = it }, "URL das fontes", Modifier.fillMaxWidth())
    Spacer(Modifier.height(12.dp))
    Action("Salvar", c::saveSettings, true)
}
