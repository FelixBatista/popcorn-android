package org.popcorntime.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.darkColors
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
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
import org.popcorntime.shared.StreamingResolution
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.DiscoveryFilter
import org.popcorntime.shared.CatalogTitle
import org.popcorntime.ui.StreamingAction
import org.popcorntime.ui.StreamingHero
import org.popcorntime.ui.StreamingPalette
import org.popcorntime.ui.StreamingPosterCard
import org.popcorntime.ui.CatalogMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val background = StreamingPalette.background
private val surface = StreamingPalette.surface
private val accent = StreamingPalette.accent
private val foreground = StreamingPalette.text
private val muted = StreamingPalette.muted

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
    StreamingAction(text, onClick, primary = selected)
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(12.dp)
    Box(modifier.clip(shape).background(surface).border(1.dp, StreamingPalette.border, shape).padding(12.dp)) {
        if (value.isEmpty()) Label(placeholder, 15, muted)
        BasicTextField(value, onChange, Modifier.fillMaxWidth(), singleLine = true,
            textStyle = TextStyle(color = foreground, fontSize = 16.sp), cursorBrush = SolidColor(accent))
    }
}

@Composable
private fun Navigation(c: AppController, horizontal: Boolean) {
    val entries = listOf("Explorar", "Filmes", "Séries", "Biblioteca", "Perfis", "Abrir mídia", "Downloads", "Configurações")
    val section = when (c.screen) {
        Screen.CATALOG -> if (c.exploring) "Explorar" else if (c.type == TitleType.MOVIE) "Filmes" else "Séries"
        Screen.LIBRARY -> "Biblioteca"
        Screen.PROFILES -> "Perfis"
        Screen.OPEN -> "Abrir mídia"
        Screen.DOWNLOADS -> "Downloads"
        Screen.SETTINGS -> "Configurações"
        else -> ""
    }
    fun open(name: String) {
        when (name) {
            "Explorar" -> c.explore()
            "Filmes", "Séries" -> c.browse(if (name == "Filmes") TitleType.MOVIE else TitleType.SERIES)
            "Biblioteca" -> c.navigate(Screen.LIBRARY)
            "Perfis" -> c.navigate(Screen.PROFILES)
            "Abrir mídia" -> c.navigate(Screen.OPEN)
            "Downloads" -> c.navigate(Screen.DOWNLOADS)
            "Configurações" -> c.navigate(Screen.SETTINGS)
        }
    }
    if (horizontal) {
        Row(Modifier.fillMaxWidth().background(StreamingPalette.raised).horizontalScroll(rememberScrollState()).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            entries.forEach { Action(it, { open(it) }, section == it) }
        }
    } else {
        Column(Modifier.width(200.dp).fillMaxHeight().background(StreamingPalette.raised).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Popcorn Time", 21, foreground, true)
            Label("DESKTOP", 11, accent, true)
            Spacer(Modifier.height(20.dp))
            entries.forEach { name ->
                StreamingAction(name, { open(name) }, primary = section == name, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun App(c: AppController) {
    if (c.screen == Screen.DETAILS) {
        DetailsScreen(c)
        return
    }
    if (c.screen == Screen.PLAYER) {
        Column(Modifier.fillMaxSize().background(background).padding(16.dp)) {
            Action("Voltar", { c.back() })
            Spacer(Modifier.height(8.dp))
            c.error?.let { Label("Erro · " + it, 15, Color(0xFFFF9D9D)) }
            PlayerScreen(c)
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
        val compact = maxWidth < 820.dp
        Column {
            if (compact) Navigation(c, horizontal = true)
            Row(Modifier.fillMaxSize()) {
                if (!compact) Navigation(c, horizontal = false)
                Column(Modifier.fillMaxHeight().weight(1f).padding(20.dp)) {
                    if (c.screen in setOf(Screen.STREAMS, Screen.DISCOVERY)) {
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
                        Screen.STREAMS -> StreamsScreen(c)
                        Screen.DOWNLOADS -> DownloadsScreen(c)
                        Screen.LIBRARY -> LibraryScreen(c)
                        Screen.PROFILES -> ProfilesScreen(c)
                        Screen.DISCOVERY -> DiscoveryScreen(c)
                        Screen.OPEN -> OpenScreen(c)
                        Screen.SETTINGS -> SettingsScreen(c)
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun artwork(title: CatalogTitle, hero: Boolean = false): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, title.id, title.background, title.poster, hero) {
        value = withContext(Dispatchers.IO) {
            val preferred = if (hero) title.background.ifBlank { title.poster } else title.poster
            val result = preferred.takeIf { it.isNotBlank() }?.let { PosterLoader.load(it) }
            result ?: title.poster.takeIf { hero && it.isNotBlank() && it != preferred }?.let { PosterLoader.load(it) }
        }
    }
    return image
}

@Composable
private fun Poster(title: CatalogTitle, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val image = artwork(title)
    StreamingPosterCard(title.title, title.year, image, onClick, modifier)
}

@Composable
private fun PosterSection(label: String, titles: List<CatalogTitle>, c: AppController, all: (() -> Unit)? = null) {
    if (titles.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(label, 22, foreground, true)
            Spacer(Modifier.weight(1f))
            if (all != null) StreamingAction("Ver todos", all)
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(titles, key = { it.id }) { title ->
                Poster(title, { c.details(title) }, Modifier.width(144.dp))
            }
        }
    }
}

@Composable
private fun CatalogScreen(c: AppController) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(c.query, c::search, "Buscar filmes e séries", Modifier.weight(1f))
            Action("Filtros", { DesktopDialogs.filters(c.searchFilter)?.let(c::filterSearch) })
            if (c.searchFilter != DiscoveryFilter()) Action("Limpar", { c.filterSearch(DiscoveryFilter()) })
        }
        val suggestions = c.suggestions()
        if (suggestions.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.forEach { Action(it, { c.search(it) }) }
        }
        if (c.exploring && c.query.isBlank()) {
            val featured = c.titles.firstOrNull { it.background.isNotBlank() } ?: c.titles.firstOrNull()
            val recent = remember(c.libraryRevision, c.library.activeId) {
                c.library.entries().filter { it.record.continueWatching }.sortedByDescending { it.record.updatedAt }
                    .map { it.title }.distinctBy { it.id }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(26.dp)) {
                if (featured != null) item {
                    val art = artwork(featured, hero = true)
                    StreamingHero(art, Modifier.height(300.dp)) {
                        Label("CINEMA EM CASA", 11, accent, true)
                        Spacer(Modifier.height(10.dp))
                        Label(featured.title, 36, foreground, true)
                        if (featured.year.isNotBlank()) Label(featured.year, 15, muted)
                        Spacer(Modifier.height(14.dp))
                        BasicText(featured.description.take(170), maxLines = 2,
                            style = TextStyle(color = StreamingPalette.secondary, fontSize = 15.sp))
                        Spacer(Modifier.height(18.dp))
                        StreamingAction("Ver detalhes", { c.details(featured) }, primary = true)
                    }
                }
                item { PosterSection("Continuar assistindo", recent, c) }
                item { PosterSection("Filmes em destaque", c.titles.take(24), c) { c.browse(TitleType.MOVIE) } }
                item { PosterSection("Séries em destaque", c.homeSeries.toList().take(24), c) { c.browse(TitleType.SERIES) } }
                if (c.recommendations.isNotEmpty()) item {
                    PosterSection("Para você", c.recommendations.toList(), c)
                }
            }
        } else {
            Label(if (c.query.isNotBlank()) "Resultados da busca" else if (c.type == TitleType.MOVIE) "Filmes" else "Séries", 24, foreground, true)
            LazyVerticalGrid(GridCells.Adaptive(140.dp), modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                gridItems(c.titles, key = { it.id }) { title -> Poster(title, { c.details(title) }) }
                item { StreamingAction("Carregar mais", { c.loadCatalog(next = true) }) }
            }
        }
    }
}

@Composable
private fun Choice(label: String, value: String, options: List<String>, onChoose: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        StreamingAction("$label · $value", { expanded = true })
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
            modifier = Modifier.background(StreamingPalette.raised)) {
            options.forEach { option ->
                DropdownMenuItem(onClick = { expanded = false; onChoose(option) }) {
                    Label(option, 15, if (option == value) accent else foreground, option == value)
                }
            }
        }
    }
}

@Composable
private fun DetailsScreen(c: AppController) {
    val title = c.selected ?: return
    val art = artwork(title, hero = true)
    val revision = c.libraryRevision
    val marks = remember(revision, title.id) { c.library.entries().filter { it.title.id == title.id } }
    val later = marks.any { it.record.watchLater }
    val favorite = marks.any { it.record.favorite }
    var resolution by remember(title.id, c.detailVideoId) { mutableStateOf("Automática") }
    var showVersions by remember(title.id, c.detailVideoId) { mutableStateOf(false) }
    val resolutions = c.detailStreams.mapNotNull { StreamingResolution.height(it.label) }
        .distinct().sortedDescending().mapNotNull { StreamingResolution.fromHeight(it) }
    Column(Modifier.fillMaxSize().background(background).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height(365.dp)) {
            if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                listOf(background.copy(alpha = .94f), background.copy(alpha = .61f), background.copy(alpha = .1f)))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(Color.Transparent, background.copy(alpha = .18f), background))))
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Action("Voltar", { c.back() })
                Spacer(Modifier.weight(1f))
                Action(if (later) "Na minha lista" else "Minha lista", { c.mark(title, later = !later) }, later)
            }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth(.7f).padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(listOf(if (title.type == TitleType.MOVIE) "Filme" else "Série", title.year, title.runtime)
                    .filter(String::isNotBlank).joinToString("  ·  "), 15, accent, true)
                Label(title.title, 42, foreground, true)
                if (title.genres.isNotEmpty()) Label(title.genres.take(3).joinToString("  ·  "), 15, StreamingPalette.secondary)
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (title.type == TitleType.SERIES) {
                val episodes = title.episodes.sortedWith(compareBy(org.popcorntime.shared.Episode::season,
                    org.popcorntime.shared.Episode::number))
                val current = episodes.firstOrNull { it.id == c.detailVideoId }
                if (current != null) {
                    val seasons = episodes.map { it.season }.distinct()
                    val seasonLabel: (Int) -> String = { if (it == 0) "Especiais" else "Temporada $it" }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Choice("Temporada", seasonLabel(current.season), seasons.map(seasonLabel)) { selected ->
                            val n = seasons.firstOrNull { seasonLabel(it) == selected }
                            episodes.firstOrNull { it.season == n }?.let { c.loadDetailStreams(it.id) }
                        }
                        val seasonEpisodes = episodes.filter { it.season == current.season }
                        val episodeLabel: (org.popcorntime.shared.Episode) -> String = {
                            "E" + it.number + if (it.title.isBlank()) "" else " · " + it.title
                        }
                        Choice("Episódio", episodeLabel(current), seasonEpisodes.map(episodeLabel)) { selected ->
                            seasonEpisodes.firstOrNull { episodeLabel(it) == selected }?.let { c.loadDetailStreams(it.id) }
                        }
                    }
                } else CatalogMessage(if (c.busy) "Carregando episódios…" else "Nenhum episódio disponível.")
            }
            if (c.detailStreamsLoading || (c.busy && c.detailVideoId.isBlank())) {
                CatalogMessage("Preparando opções de reprodução…")
            } else if (c.detailStreams.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val continuing = marks.any { it.videoId == c.detailVideoId && it.record.positionMs > 5_000 && !it.record.completed }
                    StreamingAction(if (continuing) "Continuar" else "Assistir",
                        { c.playDetail(if (resolution == "Automática") null else resolution) }, primary = true)
                    if (resolutions.isNotEmpty()) Choice("Resolução", resolution, listOf("Automática") + resolutions) {
                        resolution = it
                    }
                }
            } else if (c.detailStreamsError != null) {
                CatalogMessage(c.detailStreamsError.orEmpty())
                if (c.detailVideoId.isNotBlank()) Action("Tentar novamente", { c.loadDetailStreams(c.detailVideoId) })
            }
            if (title.description.isNotBlank()) {
                Label("Sinopse", 21, foreground, true)
                Label(title.description, 16, StreamingPalette.secondary)
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Action(if (favorite) "Remover favorito" else "Favoritar", { c.mark(title, favorite = !favorite) }, favorite)
                Action("Similares", { c.showSimilar(title) })
                Action("Coleção", { DesktopDialogs.text("Nome da coleção")?.let { c.collectTitle(it, title) } })
            }
            if (c.detailStreams.size > 1) {
                Action(if (showVersions) "Ocultar versões" else "Outras versões", { showVersions = !showVersions })
                if (showVersions) c.detailStreams.forEach { stream ->
                    Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(13.dp)).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label(stream.label, 15, foreground, true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Action("Assistir", { c.playDetail(chosen = stream) }, true)
                            Action("Baixar", { c.addDownload(stream.location, title.title, stream.fileIndex, stream.sizeBytes) })
                        }
                    }
                }
            }
            c.error?.let { Label("Erro · " + it, 15, Color(0xFFFF9D9D)) }
        }
    }
}

@Composable
private fun StreamsScreen(c: AppController) {
    Label("Fontes disponíveis", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    val recommendation = c.recommendation(c.streams)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(c.streams) { stream ->
            val recommended = recommendation?.source?.id?.toIntOrNull()?.let { c.streams.getOrNull(it) } == stream
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(8.dp)).padding(12.dp)) {
                if (recommended) {
                    Label("Recomendada · " + recommendation?.reasons?.joinToString(", ").orEmpty() +
                        if (recommendation?.uncertain == true) " · dados incompletos" else "", 13, accent)
                }
                Label(stream.label, 15)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Action("Reproduzir", { c.play(stream.location, c.selected?.title.orEmpty(), c.streamVideoId,
                        stream.fileIndex, stream = stream) }, true)
                    Action("Baixar", { c.addDownload(stream.location, c.selected?.title.orEmpty(),
                        stream.fileIndex, stream.sizeBytes) })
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
    if (duration > 0 && state?.seekable == true) {
        if (slider != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                c.previewImage?.let { image ->
                    Image(image, contentDescription = "Prévia", modifier = Modifier.size(160.dp, 90.dp)
                        .background(Color.Black), contentScale = ContentScale.Fit)
                }
                Label(time(((slider ?: 0f) * duration).toLong()), 14, muted)
            }
        }
        Slider(value = slider ?: (state.positionMs).coerceIn(0, duration).toFloat() / duration,
            onValueChange = { slider = it; c.previewAt((it * duration).toLong()) },
            onValueChangeFinished = {
                c.cancelPreview()
                slider?.let { c.seek((it * duration).toLong()) }
                slider = null
            }, modifier = Modifier.fillMaxWidth())
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action("−10 s", { c.jump(-10_000) })
        Action(if (state?.wantsPlayback == true) "Pausar" else "Reproduzir", c::togglePlayback, true)
        Action("+10 s", { c.jump(10_000) })
        Label(time(state?.positionMs ?: 0) + " / " + if (duration > 0) time(duration) else "—", 14, muted)
        if (state?.phase == PlaybackPhase.BUFFERING || state?.phase == PlaybackPhase.PREPARING) Label("Carregando…", 14, muted)
        Spacer(Modifier.weight(1f))

    }
    var menu by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Selecionar áudio", { menu = if (menu == "audio") "" else "audio" })
        Action("Selecionar legenda", { menu = if (menu == "sub") "" else "sub" })
        Action("Arquivo de legenda", { c.chooseFile(false) { player.subtitleFile(it) } })
        Action("Controles", { menu = if (menu == "controls") "" else "controls" })
        Action("Estatísticas", { menu = if (menu == "stats") "" else "stats" })
        Action("Trocar fonte", c::loadSwitchSources)
    }
    if (menu == "audio" || menu == "sub") {
        val tracks = runCatching { if (menu == "audio") player.audioTracks() else player.subtitleTracks() }.getOrDefault(emptyList())
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (menu == "sub") Action("Desativar", { c.selectTrack("subtitle", -1); menu = "" })
            tracks.forEach { (id, name) ->
                Action(name.ifBlank { id.toString() }, {
                    c.selectTrack(if (menu == "audio") "audio" else "subtitle", id)
                    menu = ""
                })
            }
        }
    }
    if (menu == "controls") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(.5f, 1f, 1.25f, 1.5f, 2f).forEach { rate -> Action("${rate}×", { c.setRate(rate) }) }
            listOf(null, "4:3", "16:9", "16:10", "21:9").forEach { aspect ->
                Action(aspect ?: "Original", { c.setAspect(aspect) })
            }
            listOf(0, 15, 30, 60).forEach { minutes -> Action("Timer ${minutes}m", { c.sleepAfter(minutes) }) }
            listOf(-500L, 0L, 500L).forEach { delay ->
                Action("Legenda ${delay}ms", { c.setSubtitleDelay(delay) })
                Action("Áudio ${delay}ms", { c.setAudioDelay(delay) })
            }
        }
    }
    if (menu == "stats") Label(player.statistics().joinToString(" · ") { it.first + " " + it.second }
        .ifBlank { "Estatísticas indisponíveis." }, 13, muted)
    for ((type, label) in listOf("intro" to "Pular abertura", "credits" to "Pular créditos")) {
        if (c.availableMarker(type) != null) Action(label, { c.skipMarker(type) })
    }
    c.nextCountdown?.let { seconds ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Próximo episódio em ${seconds}s", 14)
            Action("Cancelar", c::cancelNext)
        }
    }
    if (c.switchingSource) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Escolher outra fonte", 16, foreground, true)
            Action("Fechar", c::closeSwitchSources)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            c.switchSources.forEach { source ->
                Action(source.label.ifBlank { "Fonte" }, {
                    if (c.canPreserve(source)) c.switchSource(source)
                    else if (DesktopDialogs.confirm("A equivalência temporal é desconhecida. Reiniciar do zero?"))
                        c.switchSource(source, restartConfirmed = true)
                })
            }
        }
    }
}

@Composable
private fun DownloadsScreen(c: AppController) {
    Label("Fila de downloads", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    val downloads = c.visibleDownloads
    if (downloads.isEmpty()) CatalogMessage("A fila está vazia.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(downloads, key = { it.id }) { item ->
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(8.dp)).padding(12.dp)) {
                Label(item.title, 17, foreground, true)
                Label(item.phase.name + " · " + (item.progress * 100).toInt() + "%", 14, muted)
                item.error?.let { Label(it, 14, Color(0xFFFF9D9D)) }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (item.phase) {
                        DownloadPhase.DOWNLOADING, DownloadPhase.QUEUED -> Action("Pausar", { c.pauseDownload(item.id) })
                        DownloadPhase.PAUSED, DownloadPhase.ERROR -> Action("Retomar", { c.resumeDownload(item.id) })
                        DownloadPhase.COMPLETE -> {
                            if (item.path?.let { File(it).isFile } == true)
                                Action("Abrir offline", { c.openDownload(item) })
                            else Label("Arquivo indisponível", 14, muted)
                        }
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
    var height by remember { mutableStateOf(c.setting("preferredHeight", "720")) }
    var bandwidth by remember { mutableStateOf(c.setting("availableKbps", "")) }
    var maximum by remember { mutableStateOf(c.setting("maximumKbps", "")) }
    var quota by remember { mutableStateOf(c.setting("smartQuotaMb", "2048")) }
    var metered by remember { mutableStateOf(c.setting("metered", "false") == "true") }
    var allowMetered by remember { mutableStateOf(c.setting("allowMetered", "false") == "true") }
    val profile = c.library.activeId
    var audio by remember(profile) { mutableStateOf(c.setting("language:" + profile + ":audio", "")) }
    var subtitle by remember(profile) { mutableStateOf(c.setting("language:" + profile + ":subtitle", "")) }
    var size by remember { mutableStateOf(c.setting("subtitleSize", "16")) }
    var color by remember { mutableStateOf(c.setting("subtitleColor", "16777215")) }
    var subBackground by remember { mutableStateOf(c.setting("subtitleBackground", "false") == "true") }
    var outline by remember { mutableStateOf(c.setting("subtitleOutline", "true") == "true") }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("Serviços", 23, foreground, true)
        Field(c.catalogUrl, { c.catalogUrl = it }, "URL do catálogo", Modifier.fillMaxWidth())
        Field(c.streamsUrl, { c.streamsUrl = it }, "URL das fontes", Modifier.fillMaxWidth())
        Label("Reprodução", 20, foreground, true)
        Action(if (c.autoplay) "Reprodução automática ativada" else "Reprodução automática desativada",
            { c.updateAutoplay(!c.autoplay) }, c.autoplay)
        Field(audio, { audio = it }, "Idioma de áudio do perfil, ex. pt-BR", Modifier.fillMaxWidth())
        Field(subtitle, { subtitle = it }, "Idioma de legenda do perfil ou off", Modifier.fillMaxWidth())
        Field(size, { size = it }, "Tamanho da legenda, 8 a 48", Modifier.fillMaxWidth())
        Field(color, { color = it }, "Cor da legenda em decimal", Modifier.fillMaxWidth())
        Action(if (subBackground) "Fundo ativado" else "Fundo desativado", { subBackground = !subBackground }, subBackground)
        Action(if (outline) "Contorno ativado" else "Contorno desativado", { outline = !outline }, outline)
        Label("Fontes e downloads", 20, foreground, true)
        Field(height, { height = it }, "Resolução preferida", Modifier.fillMaxWidth())
        Field(bandwidth, { bandwidth = it }, "Taxa disponível em kbps", Modifier.fillMaxWidth())
        Field(maximum, { maximum = it }, "Taxa máxima em kbps", Modifier.fillMaxWidth())
        Action(if (c.smartDownloads) "Downloads inteligentes ativados" else "Downloads inteligentes desativados",
            { c.updateSmartDownloads(!c.smartDownloads) }, c.smartDownloads)
        Action(if (metered) "Conexão medida" else "Conexão não medida", { metered = !metered }, metered)
        Action(if (allowMetered) "Permitir automação em conexão medida" else "Bloquear automação em conexão medida",
            { allowMetered = !allowMetered }, allowMetered)
        Field(quota, { quota = it }, "Cota automática em MiB", Modifier.fillMaxWidth())
        Action("Salvar", {
            c.saveSettings()
            c.saveLanguage("audio", audio); c.saveLanguage("subtitle", subtitle)
            listOf("preferredHeight" to height, "availableKbps" to bandwidth, "maximumKbps" to maximum,
                "smartQuotaMb" to quota, "metered" to metered.toString(), "allowMetered" to allowMetered.toString(),
                "subtitleSize" to size, "subtitleColor" to color, "subtitleBackground" to subBackground.toString(),
                "subtitleOutline" to outline.toString()).forEach { (key, value) -> c.setSetting(key, value) }
        }, true)
    }
}

@Composable
private fun LibraryScreen(c: AppController) {
    var tab by remember { mutableStateOf("Continuar") }
    var filter by remember { mutableStateOf(DiscoveryFilter()) }
    val revision = c.libraryRevision
    val entries = remember(revision, c.library.activeId) { c.library.entries() }
    val tabs = listOf("Continuar", "Minha lista", "Favoritos", "Histórico", "Assistidos", "Coleções", "Offline")
    Label("Biblioteca · " + c.library.activeProfile().name, 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tabs.forEach { Action(it, { tab = it }, tab == it) }
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Filtrar", { DesktopDialogs.filters(filter)?.let { filter = it } })
        if (filter != DiscoveryFilter()) Action("Limpar filtros", { filter = DiscoveryFilter() })
        if (tab == "Histórico") Action("Limpar histórico", {
            if (DesktopDialogs.confirm("Limpar o histórico deste perfil?")) c.clearHistory()
        })
        if (tab == "Coleções") Action("Adicionar coleção", {
            DesktopDialogs.text("Nome da coleção")?.let(c::createCollection)
        })
    }
    Spacer(Modifier.height(8.dp))
    if (tab == "Offline") {
        val offline = c.visibleDownloads.filter { it.phase == DownloadPhase.COMPLETE && it.path?.let { path -> File(path).isFile } == true }
        if (offline.isEmpty()) CatalogMessage("Nenhum download disponível offline.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(offline, key = { it.id }) { item ->
                Action(item.title + " · Abrir offline", { c.openDownload(item) })
            }
        }
        return
    }
    var collection by remember { mutableStateOf<String?>(null) }
    if (tab == "Coleções" && collection == null) {
        val names = remember(revision) { c.library.collectionNames() }
        if (names.isEmpty()) CatalogMessage("Crie uma coleção nos detalhes de um título.")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            names.forEach { Action(it, { collection = it }) }
        }
        return
    }
    if (tab == "Coleções") Action("Voltar às coleções", { collection = null })
    val selected = when (tab) {
        "Continuar" -> entries.filter { it.record.continueWatching }
        "Minha lista" -> entries.filter { it.record.watchLater }
        "Favoritos" -> entries.filter { it.record.favorite }
        "Histórico" -> entries.filter { it.record.watchedAt > 0 }.sortedByDescending { it.record.watchedAt }
        "Assistidos" -> entries.filter { it.record.completed }
        else -> c.library.collection(collection.orEmpty())
    }.filter { entry ->
        (filter.genre == null || entry.title.genres.any { it.equals(filter.genre, true) }) &&
            (filter.year == null || entry.title.year == filter.year) &&
            (filter.certification == null || entry.title.certification.equals(filter.certification, true))
    }
    if (selected.isEmpty()) CatalogMessage("Nenhum título nesta lista.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(selected, key = { it.record.key.storageId }) { entry ->
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(8.dp)).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(entry.title.title, 18, foreground, true)
                val record = entry.record
                if (record.key.kind == LibraryKind.EPISODE) Label("Episódio · " + entry.videoId, 14, muted)
                val duration = record.durationMs
                if (duration != null && duration > 0) {
                    Label(time(record.positionMs) + " / " + time(duration), 14, muted)
                    Box(Modifier.fillMaxWidth().height(3.dp).background(background)) {
                        Box(Modifier.fillMaxWidth((record.positionMs.toFloat() / duration).coerceIn(0f, 1f))
                            .height(3.dp).background(accent))
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (record.positionMs > 0 || record.completed) {
                        Action("Retomar", { c.resume(entry) }, true)
                        Action("Reiniciar", { c.resume(entry, restart = true) })
                    }
                    Action("Detalhes", { c.details(entry.title) })
                    if (record.continueWatching) Action("Remover de Continuar", { c.removeFromContinue(record.key) })
                    Action("Coleção", { DesktopDialogs.text("Nome da coleção")?.let { c.addCollection(it, entry) } })
                }
            }
        }
    }
}

@Composable
private fun ProfilesScreen(c: AppController) {
    val revision = c.libraryRevision
    val profiles = remember(revision) { c.library.profiles() }
    Label("Perfis", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        profiles.forEach { profile ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(profile.name + if (profile.child) " · Infantil" else "", 17, foreground, true)
                if (profile.id == c.library.activeId) Label("Ativo", 14, accent)
                else {
                    Action("Trocar", {
                        val pin = if (c.library.activeProfile().child) DesktopDialogs.pin() else charArrayOf()
                        if (pin != null) try { c.switchProfile(profile.id, pin) } finally { pin.fill('\u0000') }
                    })
                    if (profile.id != DesktopLibrary.DEFAULT_PROFILE) Action("Excluir", {
                        val pin = DesktopDialogs.pin()
                        if (pin != null) try {
                            if (DesktopDialogs.confirm("Excluir este perfil e seus dados?")) c.deleteProfile(profile.id, pin)
                        } finally { pin.fill('\u0000') }
                    })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("Criar perfil", {
                val details = DesktopDialogs.profile()
                if (details != null) {
                    val pin = if (details.second != null || c.library.activeProfile().child) DesktopDialogs.pin() else charArrayOf()
                    if (pin != null) try { c.createProfile(details.first, details.second != null, details.second, pin) }
                    finally { pin.fill('\u0000') }
                }
            })
            Action(if (c.library.hasPin()) "Alterar PIN" else "Definir PIN", {
                val old = if (c.library.hasPin()) DesktopDialogs.pin("PIN atual") else charArrayOf()
                if (old != null) {
                    val new = DesktopDialogs.pin("Novo PIN")
                    try { if (new != null) c.setPin(new, old) } finally { old.fill('\u0000'); new?.fill('\u0000') }
                }
            })
        }
    }
}

@Composable
private fun DiscoveryScreen(c: AppController) {
    Label("Similares a " + c.selected?.title.orEmpty(), 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    if (c.titles.isEmpty()) CatalogMessage("Nenhum título semelhante disponível.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(c.titles, key = { it.id }) { title ->
            Action(title.title + " · " + title.year, { c.details(title) })
        }
    }
}
