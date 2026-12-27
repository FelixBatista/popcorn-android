package org.popcorntime.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Slider
import androidx.compose.material.darkColors
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.popcorntime.shared.DownloadPhase
import org.popcorntime.shared.PlaybackPhase
import org.popcorntime.shared.TitleType
import org.popcorntime.shared.LibraryKind
import org.popcorntime.shared.DiscoveryFilter
import org.popcorntime.shared.CatalogTitle
import org.popcorntime.ui.CinemaColors
import org.popcorntime.ui.CatalogMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private val background = CinemaColors.background
private val surface = CinemaColors.surface
private val accent = CinemaColors.accent
private val foreground = CinemaColors.text
private val muted = CinemaColors.secondary

fun main() = application {
    val controller = remember { AppController(AppStore(AppStore.defaultDirectory())) }
    LaunchedEffect(controller) {
        controller.initialize()
        while (true) {
            controller.refreshDevice()
            kotlinx.coroutines.delay(3000)
        }
    }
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
    Box(Modifier.clip(RoundedCornerShape(12.dp))
        .background(if (selected) CinemaColors.primary else surface)
        .clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 10.dp)) {
        Label(text, 14, if (selected) CinemaColors.primaryText else muted, true)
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
    BoxWithConstraints(Modifier.fillMaxSize().background(background)) {
        val compact = maxWidth < 920.dp
        Row(Modifier.fillMaxSize()) {
            CinemaNavigation(c, compact)
            Column(Modifier.fillMaxHeight().weight(1f).padding(horizontal = 22.dp, vertical = 18.dp)) {
                if (c.screen in setOf(Screen.DETAILS, Screen.STREAMS, Screen.PLAYER, Screen.DISCOVERY)) {
                    Action("‹  Voltar", { c.back() })
                    Spacer(Modifier.height(12.dp))
                }
                c.error?.let { Label("Erro · " + it, 15, Color(0xFFFF9D9D)); Spacer(Modifier.height(8.dp)) }
                c.notice?.let { CatalogMessage(it); Spacer(Modifier.height(8.dp)) }
                if (c.busy) {
                    Box(Modifier.fillMaxWidth().height(2.dp).background(accent))
                    Spacer(Modifier.height(8.dp))
                }
                when (c.screen) {
                    Screen.CATALOG -> CatalogScreen(c)
                    Screen.DETAILS -> DetailsScreen(c)
                    Screen.STREAMS -> StreamsScreen(c)
                    Screen.PLAYER -> PlayerScreen(c)
                    Screen.DOWNLOADS -> DownloadsScreen(c)
                    Screen.LIBRARY -> LibraryScreen(c)
                    Screen.PROFILES -> ProfilesScreen(c)
                    Screen.DISCOVERY -> DiscoveryScreen(c)
                    Screen.OPEN -> OpenScreen(c)
                    Screen.SETTINGS -> SettingsScreen(c)
                }
            }
        }
    }
}

@Composable
private fun CinemaNavigation(c: AppController, compact: Boolean) {
    val items = listOf(
        Triple(Screen.CATALOG, "catalog", "Catálogo"),
        Triple(Screen.LIBRARY, "library", "Biblioteca"),
        Triple(Screen.PROFILES, "profiles", "Perfis"),
        Triple(Screen.OPEN, "open", "Abrir mídia"),
        Triple(Screen.DOWNLOADS, "download", "Downloads"),
        Triple(Screen.SETTINGS, "settings", "Configurações"),
    )
    Column(Modifier.fillMaxHeight().width(if (compact) 72.dp else 184.dp)
        .background(CinemaColors.sidebar).padding(horizontal = 10.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(9.dp)) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(CinemaColors.glass),
                contentAlignment = Alignment.Center) {
                CinemaIcon("brand", accent, Modifier.size(25.dp).semantics { contentDescription = "Popcorn Time" })
            }
            if (!compact) Label("Popcorn Time", 17, foreground, true)
        }
        Spacer(Modifier.height(36.dp))
        items.forEach { (screen, icon, label) ->
            val selected = c.screen == screen || screen == Screen.CATALOG &&
                c.screen in setOf(Screen.DETAILS, Screen.STREAMS, Screen.PLAYER, Screen.DISCOVERY)
            val color = if (selected) foreground else muted
            Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(13.dp))
                .background(if (selected) CinemaColors.accentBackground else Color.Transparent)
                .clickable { c.navigate(screen); if (screen == Screen.CATALOG) c.loadCatalog() }
                .semantics { contentDescription = label },
                contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) {
                Row(Modifier.padding(horizontal = if (compact) 0.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    CinemaIcon(icon, if (selected) accent else color, Modifier.size(22.dp))
                    if (!compact) Label(label, 14, color, selected)
                }
            }
            Spacer(Modifier.height(5.dp))
        }
        Spacer(Modifier.weight(1f))
        if (!compact) Label(c.library.activeProfile().name, 13, muted, true)
    }
}

/** Use a provider backdrop when available and keep posters as an offline fallback. */
@Composable
private fun TitleArtwork(title: CatalogTitle, modifier: Modifier = Modifier, featured: Boolean = false) {
    val backgroundUrl = DesktopArtwork.background(title.id)
    val result by produceState<Pair<ImageBitmap?, Boolean>>(null to false, backgroundUrl, title.poster) {
        value = null to false
        val backdrop = backgroundUrl?.let { withContext(Dispatchers.IO) { PosterLoader.load(it) } }
        if (backdrop != null) value = backdrop to true
        else if (title.poster.isNotBlank()) {
            value = withContext(Dispatchers.IO) { PosterLoader.load(title.poster) } to false
        }
    }
    Box(modifier.background(Brush.linearGradient(listOf(CinemaColors.glass, surface, background)))) {
        val image = result.first
        if (image != null) {
            val imageModifier = if (featured && !result.second) Modifier.align(Alignment.CenterEnd)
                .fillMaxHeight().fillMaxWidth(.45f) else Modifier.fillMaxSize()
            Image(image, contentDescription = null, modifier = imageModifier, contentScale = ContentScale.Crop)
        }
    }
}

@Composable
private fun FeaturedArtwork(title: CatalogTitle, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().height(315.dp).clip(RoundedCornerShape(20.dp)).background(surface)) {
        TitleArtwork(title, Modifier.fillMaxSize(), featured = true)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to background.copy(alpha = .99f), .38f to background.copy(alpha = .91f),
            .67f to background.copy(alpha = .22f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .66f to Color.Transparent, 1f to background.copy(alpha = .66f))))
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.62f).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun TitleMeta(title: CatalogTitle) {
    val parts = listOf(title.year, title.genres.firstOrNull().orEmpty(), title.certification)
        .filter(String::isNotBlank)
    if (parts.isNotEmpty()) Label(parts.joinToString("  ·  "), 14, accent, true)
}

@Composable
private fun ArtworkCard(
    title: CatalogTitle,
    subtitle: String = title.year,
    progress: Float? = null,
    modifier: Modifier = Modifier.width(214.dp),
    onClick: () -> Unit,
) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp))) {
            TitleArtwork(title, Modifier.fillMaxSize())
            if (progress != null) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp)
                    .background(Color.White.copy(alpha = .28f))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(accent))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        BasicText(title.title, style = TextStyle(color = foreground, fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) BasicText(subtitle, style = TextStyle(color = muted, fontSize = 13.sp),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ShelfHeading(label: String) {
    Label(label, 22, foreground, true)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun TitleShelf(
    label: String,
    titles: List<CatalogTitle>,
    onSeeAll: (() -> Unit)? = null,
    onClick: (CatalogTitle) -> Unit,
) {
    if (titles.isEmpty()) return
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Label(label, 22, foreground, true)
            Spacer(Modifier.weight(1f))
            onSeeAll?.let { Action("Ver tudo  ›", it) }
        }
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(titles, key = { it.id }) { title ->
                ArtworkCard(title, onClick = { onClick(title) })
            }
        }
    }
}

@Composable
private fun CatalogControls(c: AppController) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Explorar", 27, foreground, true)
            Spacer(Modifier.weight(1f))
            Action("Filmes", { c.changeType(TitleType.MOVIE) }, c.type == TitleType.MOVIE)
            Action("Séries", { c.changeType(TitleType.SERIES) }, c.type == TitleType.SERIES)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(c.query, c::search, "Buscar título, ator, diretor ou gênero", Modifier.weight(1f))
            Action("Filtros", { DesktopDialogs.filters(c.searchFilter)?.let(c::filterSearch) })
            if (c.searchFilter != DiscoveryFilter()) Action("Limpar", { c.filterSearch(DiscoveryFilter()) })
        }
        val suggestions = c.suggestions()
        if (suggestions.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            suggestions.forEach { Action(it, { c.search(it) }) }
        }
    }
}

@Composable
private fun CatalogScreen(c: AppController) {
    var featuredIndex by remember(c.type, c.query) { mutableStateOf(0) }
    var showAll by remember { mutableStateOf(false) }
    val browsing = c.query.isBlank() && c.searchFilter == DiscoveryFilter()
    val featured = if (browsing) c.titles.getOrNull(featuredIndex.coerceIn(0, (c.titles.size - 1).coerceAtLeast(0))) else null
    val revision = c.libraryRevision
    val continuing = remember(revision, c.library.activeId) {
        c.library.entries().filter { it.record.continueWatching }.sortedByDescending { it.record.watchedAt }.take(12)
    }
    Column(Modifier.fillMaxSize()) {
        CatalogControls(c)
        Spacer(Modifier.height(16.dp))
        if (showAll || !browsing) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(if (browsing) "Todos os títulos" else "Resultados", 22, foreground, true)
                Spacer(Modifier.weight(1f))
                if (browsing) Action("Voltar aos destaques", { showAll = false })
            }
            Spacer(Modifier.height(12.dp))
            LazyVerticalGrid(columns = GridCells.Adaptive(190.dp), modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                items(c.titles, key = { it.id }) { title ->
                    ArtworkCard(title, modifier = Modifier.fillMaxWidth(), onClick = { c.details(title) })
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    if (c.busy) Label("Carregando…", 14, muted)
                    else Action("Carregar mais", { c.loadCatalog(next = true) })
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                item { AdaptivePlaybackCard(c) }
                if (featured != null) item {
                    FeaturedArtwork(featured) {
                        Label(if (featured.type == TitleType.MOVIE) "FILME EM DESTAQUE" else "SÉRIE EM DESTAQUE", 11, accent, true)
                        BasicText(featured.title, style = TextStyle(color = foreground, fontSize = 34.sp,
                            fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        TitleMeta(featured)
                        if (featured.description.isNotBlank()) BasicText(featured.description,
                            style = TextStyle(color = foreground, fontSize = 15.sp),
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Action("Ver detalhes", { c.details(featured) }, true)
                            if (c.titles.size > 1) {
                                Action("‹", { featuredIndex = (featuredIndex + c.titles.size - 1) % c.titles.size })
                                Action("›", { featuredIndex = (featuredIndex + 1) % c.titles.size })
                            }
                        }
                    }
                }
                if (continuing.isNotEmpty()) item {
                    Column {
                        ShelfHeading("Continuar assistindo")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(continuing, key = { it.record.key.storageId }) { entry ->
                                val duration = entry.record.durationMs
                                ArtworkCard(entry.title,
                                    if (duration != null && duration > 0) time(entry.record.positionMs) + " / " + time(duration)
                                    else "Retomar", duration?.takeIf { it > 0 }?.let { entry.record.positionMs.toFloat() / it }) {
                                    c.resume(entry)
                                }
                            }
                        }
                    }
                }
                if (c.recommendations.isNotEmpty()) item {
                    TitleShelf("Para você", c.recommendations) { c.details(it) }
                }
                if (c.titles.isNotEmpty()) item {
                    TitleShelf("Em alta", c.titles.toList(), onSeeAll = { showAll = true }) { c.details(it) }
                }
                if (c.titles.isNotEmpty()) item { Action("Carregar mais", { c.loadCatalog(next = true) }) }
            }
        }
    }
}

private fun resolutionLabel(height: Int): String = when (height) {
    1440 -> "2K"
    2160 -> "4K"
    4320 -> "8K"
    0 -> "Indisponível"
    else -> "${height}p"
}

private fun automaticResolutionLabel(ceiling: Int): String =
    if (ceiling > 0) "Automático · ${resolutionLabel(ceiling)}" else "Automático"

@Composable
private fun ResolutionInfo(c: AppController, height: Int? = null) {
    val ceiling = c.adaptiveWarningCeiling()
    val warning = height != null && height > ceiling
    val description = if (warning) "Atenção à resolução" else "Como funciona a resolução automática"
    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(surface)
        .semantics { contentDescription = description }
        .clickable {
            val message = if (warning) {
                if (ceiling > 0) "Você escolheu ${resolutionLabel(height)}. A estimativa para este aparelho e conexão é de até ${resolutionLabel(ceiling)}. A reprodução pode apresentar pausas."
                else "Você escolheu ${resolutionLabel(height)}. A estimativa atual do aparelho e da conexão fica abaixo da menor resolução. A reprodução pode apresentar pausas."
            } else c.adaptiveExplanation()
            DesktopDialogs.info(message)
        }.padding(horizontal = 15.dp, vertical = 10.dp)) {
        Label(if (warning) "⚠︎" else "ⓘ", 18, if (warning) Color(0xFFFFC857) else muted, true)
    }
}

@Composable
private fun SpeedChart(samples: List<Long>) {
    if (samples.isEmpty()) {
        Label("Sem amostras", 13, muted)
        return
    }
    val description = samples.joinToString(", ") { "%.1f Mb/s".format(it / 1000.0) }
    val maximum = samples.maxOrNull()?.coerceAtLeast(1) ?: 1
    Row(Modifier.semantics { contentDescription = "Amostras da conexão: $description" }.height(40.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        samples.forEach { sample ->
            val barHeight = (sample.toDouble() / maximum * 36).coerceIn(2.0, 36.0).dp
            Box(Modifier.width(10.dp).height(barHeight).background(accent, RoundedCornerShape(3.dp)))
        }
    }
}

@Composable
private fun AdaptivePlaybackCard(c: AppController) {
    var selector by remember { mutableStateOf(false) }
    val device = c.deviceInfo
    val speed = if (c.testingConnection) "Medindo conexão…" else
        c.measuredKbps?.let { "%.1f Mb/s".format(it / 1000.0) } ?: "Conexão ainda não medida"
    val display = if (device.width != null && device.height != null) "${device.width} × ${device.height}" else "desconhecida"
    val memory = device.ramMb?.let { "%.1f GB".format(it / 1024.0) } ?: "desconhecida"
    val ceiling = resolutionLabel(c.adaptiveCeiling())
    Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("Seu cinema, no ritmo da sua conexão", 19, foreground, true)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val chart: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SpeedChart(c.speedSamples)
                    Label(speed, 15, muted)
                }
            }
            val recommendation: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Label("Até $ceiling", 18, foreground, true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Action("Alterar", { selector = true }, true)
                        ResolutionInfo(c, c.preferredResolution().toIntOrNull())
                    }
                }
            }
            val details: @Composable () -> Unit = {
                Label("Tela $display · ${device.logicalCores} núcleos lógicos · RAM $memory · Decodificação desconhecida",
                    14, muted)
            }
            if (maxWidth < 400.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { chart(); recommendation(); details() }
            } else if (maxWidth < 620.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { chart(); recommendation() }
                    details()
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.weight(1f)) { chart() }
                    Box(Modifier.weight(1f)) { details() }
                    Box(Modifier.weight(1f)) { recommendation() }
                }
            }
        }
    }
    if (selector) ResolutionSelector(c) { selector = false }
}

@Composable
private fun ResolutionSelector(c: AppController, dismiss: () -> Unit) {
    var pending by remember { mutableStateOf(c.preferredResolution()) }
    val ceiling = c.adaptiveCeiling()
    Dialog(onDismissRequest = dismiss) {
        Column(Modifier.widthIn(min = 260.dp, max = 420.dp).background(background, RoundedCornerShape(18.dp))
            .verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label("Resolução de reprodução", 21, foreground, true)
                ResolutionInfo(c, pending.toIntOrNull())
            }
            Label("Limite recomendado · ${resolutionLabel(ceiling)}", 15, muted)
            listOf("auto", "4320", "2160", "1440", "1080", "720", "480", "360").forEach { value ->
                Action(if (value == "auto") automaticResolutionLabel(ceiling) else resolutionLabel(value.toInt()),
                    { pending = value }, pending == value)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Action("Aplicar", { c.setResolution(pending); dismiss() }, true)
                Action("Voltar ao automático", { c.setResolution("auto"); dismiss() })
            }
            Action("Cancelar", dismiss)
        }
    }
}

@Composable
private fun DetailsScreen(c: AppController) {
    val title = c.selected ?: return
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FeaturedArtwork(title) {
            Label(if (title.type == TitleType.MOVIE) "FILME" else "SÉRIE", 11, accent, true)
            BasicText(title.title, style = TextStyle(color = foreground, fontSize = 34.sp,
                fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            TitleMeta(title)
        }
        val revision = c.libraryRevision
        val marks = remember(revision, title.id) { c.library.entries().filter { it.title.id == title.id } }
        val favorite = marks.any { it.record.favorite }
        val later = marks.any { it.record.watchLater }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title.type == TitleType.MOVIE) Action("Ver fontes", { c.findStreams(title.id) }, true)
            Action(if (favorite) "Remover favorito" else "Favoritar", { c.mark(title, favorite = !favorite) }, favorite)
            Action(if (later) "Remover da lista" else "Minha lista", { c.mark(title, later = !later) }, later)
            Action("Similares", { c.showSimilar(title) })
            Action("Coleção", { DesktopDialogs.text("Nome da coleção")?.let { c.collectTitle(it, title) } })
        }
        if (title.description.isNotBlank()) Label(title.description, 16, muted)
        if (title.type == TitleType.SERIES) {
            Label("Episódios", 22, foreground, true)
            title.episodes.sortedWith(compareBy(org.popcorntime.shared.Episode::season,
                org.popcorntime.shared.Episode::number)).forEach { episode ->
                val watched = marks.any { it.videoId == episode.id && it.record.completed }
                Action("T" + episode.season + " E" + episode.number + "  " + episode.title + if (watched) " · Assistido" else "",
                    { c.findStreams(episode.id) })
            }
        }
    }
}

@Composable
private fun StreamsScreen(c: AppController) {
    Label("Fontes disponíveis", 23, foreground, true)
    Spacer(Modifier.height(12.dp))
    val recommendation = c.recommendation(c.streams)
    val best = recommendation.source?.id?.toIntOrNull()?.let { c.streams.getOrNull(it) }
    if (best != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action("Assistir · Automático" + (recommendation.height?.let { " · ${resolutionLabel(it)}" } ?: ""), {
                c.play(best.location, c.selected?.title.orEmpty(), c.streamVideoId, best.fileIndex, stream = best,
                    automaticCandidates = c.automaticSources(c.streams))
            }, true)
            Action("ⓘ Detalhes", { DesktopDialogs.info(recommendation.reason) })
        }
        Spacer(Modifier.height(8.dp))
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(c.streams) { stream ->
            val recommended = recommendation?.source?.id?.toIntOrNull()?.let { c.streams.getOrNull(it) } == stream
            Column(Modifier.fillMaxWidth().background(surface, RoundedCornerShape(8.dp)).padding(12.dp)) {
                if (recommended) {
                    val resolution = recommendation.height?.let { "${it}p" } ?: "resolução desconhecida"
                    Label("Automático · $resolution · " + (stream.seeds?.let { "$it seeders" } ?: "seeders desconhecidos"), 13, accent)
                }
                Label(stream.label, 15)
                Label((stream.seeds?.takeIf { it >= 0 }?.let { "$it seeders" } ?: "Seeders desconhecidos") +
                    if (c.canPlay(stream)) "" else " · Incompatível", 13, muted)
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
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action("−10 s", { c.jump(-10_000) })
        Action(if (state?.wantsPlayback == true) "Pausar" else "Reproduzir", c::togglePlayback, true)
        Action("+10 s", { c.jump(10_000) })
        Label(time(state?.positionMs ?: 0) + " / " + if (duration > 0) time(duration) else "—", 14, muted)
        if (state?.phase == PlaybackPhase.BUFFERING || state?.phase == PlaybackPhase.PREPARING) Label("Carregando…", 14, muted)
    }
    var menu by remember { mutableStateOf("") }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Action("Reproduzir", { c.openInput(input, false) }, true)
        Action("Adicionar à fila", { c.openInput(input, true) })
        Action("Selecionar arquivo", { c.chooseFile(false, c::openFile) })
    }
}

@Composable
private fun SettingsScreen(c: AppController) {
    var resolutionSelector by remember { mutableStateOf(false) }
    var height by remember { mutableStateOf(c.preferredResolution()) }
    var adaptiveTest by remember { mutableStateOf(c.setting("adaptiveTest", "true") == "true") }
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
        Label("Resolução", 17, foreground, true)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(if (height == "auto") automaticResolutionLabel(c.adaptiveCeiling()) else resolutionLabel(height.toIntOrNull() ?: 0),
                { resolutionSelector = true }, true)
            ResolutionInfo(c, height.toIntOrNull())
        }
        if (resolutionSelector) ResolutionSelector(c) {
            height = c.preferredResolution()
            resolutionSelector = false
        }
        Action(if (adaptiveTest) "Teste de conexão ativado" else "Teste de conexão desativado",
            { adaptiveTest = !adaptiveTest }, adaptiveTest)
        Action("Testar novamente", { c.testConnection(true) })
        Field(bandwidth, { bandwidth = it }, "Taxa disponível legada em kbps", Modifier.fillMaxWidth())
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
            listOf("adaptiveTest" to adaptiveTest.toString(), "availableKbps" to bandwidth, "maximumKbps" to maximum,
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
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        profiles.forEach { profile ->
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
