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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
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

private enum class CatalogSection(val label: String, val type: TitleType) {
    EXPLORE("Explorar", TitleType.MOVIE),
    MOVIES("Filmes", TitleType.MOVIE),
    SERIES("Séries", TitleType.SERIES),
}

fun main() = application {
    val controller = remember { AppController(AppStore(AppStore.defaultDirectory())) }
    LaunchedEffect(controller) { controller.initialize() }
    Window(
        onCloseRequest = { controller.close(); exitApplication() },
        title = "Popcorn Time",
        state = rememberWindowState(width = 1280.dp, height = 800.dp),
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
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.clip(shape)
        .background(if (selected) CinemaColors.primary else CinemaColors.raised)
        .border(1.dp, if (selected) CinemaColors.primary else Color(0xFF3C4964), shape)
        .clickable(onClick = onClick).padding(horizontal = 15.dp, vertical = 10.dp)) {
        Label(text, 14, if (selected) CinemaColors.primaryText else foreground, true)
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
    val searchFocus = remember { FocusRequester() }
    var searchFocused by remember { mutableStateOf(false) }
    var section by remember { mutableStateOf(CatalogSection.EXPLORE) }
    fun openSection(value: CatalogSection) {
        val keepSearch = c.screen == Screen.CATALOG && c.query.isNotBlank() && value != CatalogSection.EXPLORE
        section = value
        c.navigate(Screen.CATALOG)
        if (keepSearch) {
            if (c.type != value.type) c.changeType(value.type) else c.loadCatalog()
        } else c.browseCatalog(value.type)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(background).onPreviewKeyEvent {
        if (c.screen == Screen.CATALOG && !searchFocused && it.key == Key.Slash && it.type == KeyEventType.KeyDown) {
            searchFocus.requestFocus()
            true
        } else false
    }) {
        val compact = maxWidth <= 1050.dp
        Row(Modifier.fillMaxSize()) {
            CinemaNavigation(c, compact, section, ::openSection)
            Column(Modifier.fillMaxHeight().weight(1f)) {
                WebTopBar(c, section, searchFocus, searchFocused, { searchFocused = it })
                Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 32.dp, vertical = 26.dp)) {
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
                    Screen.CATALOG -> CatalogScreen(c, section, ::openSection)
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
}

@Composable
private fun WebTopBar(c: AppController, catalogSection: CatalogSection, searchFocus: FocusRequester, focused: Boolean, onFocus: (Boolean) -> Unit) {
    val section = when (c.screen) {
        Screen.CATALOG -> if (c.query.isBlank()) catalogSection.label else "Busca"
        Screen.DETAILS -> c.selected?.title ?: "Detalhes"
        Screen.STREAMS -> "Fontes"
        Screen.PLAYER -> "Reprodução"
        Screen.DOWNLOADS -> "Downloads"
        Screen.LIBRARY -> "Biblioteca"
        Screen.PROFILES -> "Perfis"
        Screen.DISCOVERY -> "Similares"
        Screen.OPEN -> "Abrir mídia"
        Screen.SETTINGS -> "Configurações"
    }
    Row(Modifier.fillMaxWidth().height(76.dp).background(Color(0xFF121622)).drawBehind {
        drawLine(CinemaColors.border, Offset(0f, size.height - .5f), Offset(size.width, size.height - .5f))
    }.padding(horizontal = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("Biblioteca", 14, CinemaColors.subtle)
        Spacer(Modifier.width(6.dp))
        CinemaIcon("chevron", CinemaColors.subtle, Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        BasicText(section, style = TextStyle(color = foreground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Row(Modifier.width(300.dp).height(42.dp).clip(RoundedCornerShape(12.dp))
            .background(surface).border(1.dp, if (focused) accent else CinemaColors.border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            CinemaIcon("search", muted, Modifier.size(19.dp))
            BasicTextField(
                value = if (c.screen == Screen.CATALOG) c.query else "",
                onValueChange = {
                    if (c.screen != Screen.CATALOG) c.navigate(Screen.CATALOG)
                    c.search(it)
                },
                modifier = Modifier.weight(1f).focusRequester(searchFocus).onFocusChanged { onFocus(it.isFocused) },
                singleLine = true,
                textStyle = TextStyle(color = foreground, fontSize = 14.sp),
                cursorBrush = SolidColor(accent),
                decorationBox = { input ->
                    Box {
                        if (c.screen != Screen.CATALOG || c.query.isEmpty()) Label("Buscar filmes e séries", 14, muted)
                        input()
                    }
                },
            )
            Box(Modifier.clip(RoundedCornerShape(5.dp)).background(CinemaColors.raised)
                .padding(horizontal = 6.dp, vertical = 2.dp)) { Label("/", 12, CinemaColors.subtle) }
        }
    }
}

@Composable
private fun CinemaNavigation(c: AppController, compact: Boolean, section: CatalogSection, openSection: (CatalogSection) -> Unit) {
    data class Item(val screen: Screen, val icon: String, val label: String, val section: CatalogSection? = null)
    val items = listOf(
        Item(Screen.CATALOG, "catalog", "Explorar", CatalogSection.EXPLORE),
        Item(Screen.CATALOG, "movie", "Filmes", CatalogSection.MOVIES),
        Item(Screen.CATALOG, "series", "Séries", CatalogSection.SERIES),
        Item(Screen.LIBRARY, "library", "Biblioteca"),
        Item(Screen.OPEN, "open", "Abrir mídia"),
        Item(Screen.PROFILES, "profiles", "Perfis"),
        Item(Screen.DOWNLOADS, "download", "Downloads"),
        Item(Screen.SETTINGS, "settings", "Configurações"),
    )
    Column(Modifier.fillMaxHeight().width(if (compact) 76.dp else 228.dp)
        .background(CinemaColors.sidebar).drawBehind {
            drawLine(CinemaColors.border, Offset(size.width - .5f, 0f), Offset(size.width - .5f, size.height))
        }.padding(horizontal = if (compact) 10.dp else 16.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (compact) Arrangement.Center else Arrangement.spacedBy(11.dp)) {
            val mark = DesktopBrand.mark
            if (mark != null) Image(mark, "Popcorn Time", Modifier.size(42.dp))
            else CinemaIcon("brand", accent, Modifier.size(36.dp).semantics { contentDescription = "Popcorn Time" })
            if (!compact) Column {
                Label("Popcorn Time", 19, foreground, true)
                Label("DESKTOP", 10, CinemaColors.subtle, true)
            }
        }
        Spacer(Modifier.height(39.dp))
        if (!compact) {
            Box(Modifier.fillMaxWidth().padding(start = 12.dp)) { Label("BIBLIOTECA", 10, CinemaColors.subtle, true) }
            Spacer(Modifier.height(12.dp))
        }
        items.forEach { item ->
            val catalogActive = c.screen in setOf(Screen.CATALOG, Screen.DETAILS, Screen.STREAMS, Screen.PLAYER, Screen.DISCOVERY)
            val selected = if (item.section != null) catalogActive && section == item.section else c.screen == item.screen
            val color = if (selected) CinemaColors.accent else muted
            Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(11.dp))
                .background(if (selected) CinemaColors.selected else Color.Transparent)
                .clickable { item.section?.let(openSection) ?: c.navigate(item.screen) }
                .semantics { contentDescription = item.label },
                contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart) {
                Row(Modifier.padding(horizontal = if (compact) 0.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    CinemaIcon(item.icon, color, Modifier.size(22.dp))
                    if (!compact) Label(item.label, 14, color, selected)
                }
            }
            Spacer(Modifier.height(5.dp))
        }
        Spacer(Modifier.weight(1f))
        if (!compact) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(CinemaColors.border))
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth().clickable { c.navigate(Screen.PROFILES) }.padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(Color(0xFF57D69F)))
                Column {
                    Label("Perfil ativo", 13, foreground, true)
                    Label(c.library.activeProfile().name, 12, muted)
                }
            }
        }
    }
}

@Composable
private fun PosterArtwork(title: CatalogTitle, modifier: Modifier = Modifier) {
    val backgroundUrl = DesktopArtwork.background(title.id)
    val image by produceState<ImageBitmap?>(null, backgroundUrl, title.poster) {
        value = withContext(Dispatchers.IO) {
            val poster = title.poster.takeIf(String::isNotBlank)?.let { PosterLoader.load(it) }
            poster ?: backgroundUrl?.let { PosterLoader.load(it) }
        }
    }
    Box(modifier.background(Brush.linearGradient(listOf(CinemaColors.selected, surface, background))),
        contentAlignment = Alignment.Center) {
        if (image != null) Image(image!!, contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop)
        else CinemaIcon("brand", CinemaColors.subtle, Modifier.size(32.dp))
    }
}

@Composable
private fun FeaturedArtwork(title: CatalogTitle?, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val panelWidth = maxWidth
        val height = (panelWidth * .34f).coerceIn(264.dp, 370.dp)
        val posterInset = panelWidth * .08f
        val shape = RoundedCornerShape(22.dp)
        Box(Modifier.fillMaxWidth().height(height).clip(shape).background(CinemaColors.selected)
            .border(1.dp, Color(0xFF43517C), shape)) {
            DesktopBrand.feature?.let {
                Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } ?: Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                listOf(Color(0xFF18223E), Color(0xFF283D74), Color(0xFF575193)))))
            if (title != null) {
                Box(Modifier.align(Alignment.CenterEnd).offset(x = -posterInset)
                    .fillMaxHeight(if (panelWidth < 560.dp) .58f else .83f).aspectRatio(2f / 3f).rotate(5f)
                    .shadow(18.dp, RoundedCornerShape(13.dp)).clip(RoundedCornerShape(13.dp))
                    .border(1.dp, Color(0x66AEBEFF), RoundedCornerShape(13.dp))) {
                    PosterArtwork(title, Modifier.fillMaxSize())
                }
            }
            Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(.65f)
                .padding(start = if (panelWidth < 560.dp) 18.dp else 32.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable
private fun Eyebrow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Box(Modifier.size(19.dp, 2.dp).clip(RoundedCornerShape(2.dp)).background(accent))
        Label(text, 11, Color(0xFFB7C5FF), true)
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
    modifier: Modifier = Modifier.width(150.dp),
    onClick: () -> Unit,
) {
    Column(modifier.clickable(onClick = onClick)) {
        val shape = RoundedCornerShape(12.dp)
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(shape).border(1.dp, Color(0xFF343B50), shape)) {
            PosterArtwork(title, Modifier.fillMaxSize())
            if (progress != null) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp)
                    .background(Color.White.copy(alpha = .28f))) {
                    Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp).background(accent))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        BasicText(title.title, style = TextStyle(color = foreground, fontSize = 15.sp,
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
    description: String = "",
    onSeeAll: (() -> Unit)? = null,
    onClick: (CatalogTitle) -> Unit,
) {
    if (titles.isEmpty()) return
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column {
                Label(label, 22, foreground, true)
                if (description.isNotBlank()) Label(description, 14, muted)
            }
            Spacer(Modifier.weight(1f))
            onSeeAll?.let {
                Row(Modifier.clickable(onClick = it), verticalAlignment = Alignment.CenterVertically) {
                    Label("Ver todos", 14, accent, true)
                    CinemaIcon("chevron", accent, Modifier.size(16.dp))
                }
            }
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
private fun FilterControls(c: AppController) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
private fun CatalogScreen(c: AppController, section: CatalogSection, openSection: (CatalogSection) -> Unit) {
    var featuredIndex by remember(c.type, c.query) { mutableStateOf(0) }
    val browsing = c.query.isBlank() && c.searchFilter == DiscoveryFilter()
    val exploring = browsing && section == CatalogSection.EXPLORE
    val featured = if (exploring) c.titles.getOrNull(featuredIndex.coerceIn(0, (c.titles.size - 1).coerceAtLeast(0))) else null
    val inList = remember(c.libraryRevision, featured?.id) {
        featured != null && c.library.entries().any { it.title.id == featured.id && it.record.watchLater }
    }
    val continuing = remember(c.libraryRevision, c.library.activeId) {
        c.library.entries().filter { it.record.continueWatching }.sortedByDescending { it.record.watchedAt }.take(12)
    }
    if (exploring) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(28.dp)) {
            item {
                FeaturedArtwork(featured) {
                    Eyebrow(if (featured == null) "CINEMA EM CASA" else "DESTAQUE DO CATÁLOGO")
                    BasicText(featured?.title ?: "Seu catálogo no desktop",
                        style = TextStyle(color = foreground, fontSize = 34.sp, fontWeight = FontWeight.Bold),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    BasicText(featured?.description?.takeIf(String::isNotBlank)
                        ?: "Explore filmes e séries, escolha uma fonte e assista na sua tela.",
                        style = TextStyle(color = Color(0xFFD3DBF3), fontSize = 15.sp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (featured != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Action("Ver detalhes", { c.details(featured) }, true)
                            Action(if (inList) "✓ Minha lista" else "+ Minha lista", { c.mark(featured, later = !inList) })
                            if (c.titles.size > 1) {
                                Action("‹", { featuredIndex = (featuredIndex + c.titles.size - 1) % c.titles.size })
                                Action("›", { featuredIndex = (featuredIndex + 1) % c.titles.size })
                            }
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
            if (c.titles.isNotEmpty()) item {
                TitleShelf("Filmes em destaque", c.titles.toList(), "Uma seleção do catálogo de filmes.",
                    onSeeAll = { openSection(CatalogSection.MOVIES) }) { c.details(it) }
            }
            if (c.exploreSeries.isNotEmpty()) item {
                TitleShelf("Séries em destaque", c.exploreSeries.toList(), "Encontre sua próxima série.",
                    onSeeAll = { openSection(CatalogSection.SERIES) }) { c.details(it) }
            }
            if (c.recommendations.isNotEmpty()) item {
                TitleShelf("Para você", c.recommendations.toList()) { c.details(it) }
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Label(if (!browsing) "Resultados" else section.label, 27, foreground, true)
            Spacer(Modifier.height(12.dp))
            FilterControls(c)
            Spacer(Modifier.height(16.dp))
            LazyVerticalGrid(columns = GridCells.Adaptive(150.dp), modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                items(c.titles, key = { it.id }) { title ->
                    ArtworkCard(title, modifier = Modifier.fillMaxWidth(), onClick = { c.details(title) })
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    if (c.busy) Label("Carregando…", 14, muted)
                    else Action("Carregar mais", { c.loadCatalog(next = true) })
                }
            }
        }
    }
}

@Composable
private fun DetailsScreen(c: AppController) {
    val title = c.selected ?: return
    val revision = c.libraryRevision
    val marks = remember(revision, title.id) { c.library.entries().filter { it.title.id == title.id } }
    val favorite = marks.any { it.record.favorite }
    val later = marks.any { it.record.watchLater }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        val shape = RoundedCornerShape(20.dp)
        Row(Modifier.fillMaxWidth().clip(shape).background(Color(0xFF181D2B))
            .border(1.dp, Color(0xFF3A435B), shape).padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Box(Modifier.size(120.dp, 180.dp).clip(RoundedCornerShape(11.dp))) {
                PosterArtwork(title, Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                BasicText(title.title, style = TextStyle(color = foreground, fontSize = 28.sp,
                    fontWeight = FontWeight.Bold))
                TitleMeta(title)
                if (title.description.isNotBlank()) Label(title.description, 15, muted)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (title.type == TitleType.MOVIE) Action("Ver fontes", { c.findStreams(title.id) }, true)
                    Action(if (favorite) "Remover favorito" else "Favoritar", { c.mark(title, favorite = !favorite) }, favorite)
                    Action(if (later) "Remover da lista" else "Minha lista", { c.mark(title, later = !later) }, later)
                    Action("Similares", { c.showSimilar(title) })
                    Action("Coleção", { DesktopDialogs.text("Nome da coleção")?.let { c.collectTitle(it, title) } })
                }
            }
        }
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
