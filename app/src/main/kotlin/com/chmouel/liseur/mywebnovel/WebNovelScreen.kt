package com.chmouel.liseur.mywebnovel

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.mymoxhimt.MoxhiPreferences
import com.chmouel.liseur.myqt.QtPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private sealed interface WebNovelNavState {
    data object Home : WebNovelNavState
    data class BrowseSource(val sourceId: String) : WebNovelNavState
    data class BookDetail(
        val sourceId: String,
        val bookPath: String,
        val summary: WebNovelSummary? = null,
    ) : WebNovelNavState
}

private data class FederatedSourceResult(
    val source: WebNovelSource,
    val items: List<WebNovelSummary> = emptyList(),
    val error: String? = null,
)

private class WebNovelHomeState {
    var selectedTab by mutableIntStateOf(0)
    var searchInput by mutableStateOf("")
    var activeSearchQuery by mutableStateOf<String?>(null)
    var searchInFlight by mutableStateOf(false)
    var searchCompletedCount by mutableIntStateOf(0)
    var searchTargetTotal by mutableIntStateOf(0)
    var searchResults by mutableStateOf<List<FederatedSourceResult>>(emptyList())
    var translatedTerms by mutableStateOf<Map<SourceLanguage, String>>(emptyMap())
    var translateNoticeRes by mutableStateOf<Int?>(null)
    var searchJob: Job? = null
    var collapsedGroupIds by mutableStateOf(emptySet<String>())
}

private class BrowseSourceState {
    var sectionIndex by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var searchMode by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var items by mutableStateOf<List<WebNovelSummary>>(emptyList())
    var translatedTerm by mutableStateOf<String?>(null)
    var translateNoticeRes by mutableStateOf<Int?>(null)
    var loadedSectionIndex by mutableIntStateOf(-1)
    var loadJob: Job? = null
}

/** Activity-scoped UI state so rotation keeps search progress and browse state. */
private class WebNovelUiViewModel : ViewModel() {
    val homeState = WebNovelHomeState()
    val browseStates = HashMap<String, BrowseSourceState>()
    val jobs = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var cachedSummary by mutableStateOf<WebNovelSummary?>(null)

    override fun onCleared() {
        jobs.cancel()
    }

    companion object {
        val Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = WebNovelUiViewModel() as T
        }
    }
}

/**
 * Self-contained navigation host for the `mywebnovel` module.
 * Keeps `Routes.kt` and `MainActivity.kt` down to a single `Route.WebNovel` hook.
 */
@Composable
fun WebNovelHost(
    onBack: () -> Unit,
    onOpenTranslationSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val webNovel = remember(context) { WebNovel.get(context) }
    val displaySnapshot = rememberDisplayTranslateSnapshot(webNovel)
    val ui = viewModel<WebNovelUiViewModel>(factory = WebNovelUiViewModel.Factory)

    var activeSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailBookPath by rememberSaveable { mutableStateOf<String?>(null) }
    val homeState = ui.homeState
    val browseStates = ui.browseStates
    val jobScope = ui.jobs

    val navState: WebNovelNavState = when {
        detailSourceId != null && detailBookPath != null -> WebNovelNavState.BookDetail(
            sourceId = detailSourceId!!,
            bookPath = detailBookPath!!,
            summary = ui.cachedSummary?.takeIf {
                it.sourceId == detailSourceId && it.bookPath == detailBookPath
            },
        )
        activeSourceId != null -> WebNovelNavState.BrowseSource(activeSourceId!!)
        else -> WebNovelNavState.Home
    }

    val navigateBack: () -> Unit = {
        when (navState) {
            is WebNovelNavState.BookDetail -> {
                detailSourceId = null
                detailBookPath = null
                ui.cachedSummary = null
            }
            is WebNovelNavState.BrowseSource -> {
                activeSourceId = null
            }
            WebNovelNavState.Home -> onBack()
        }
    }

    BackHandler(enabled = navState != WebNovelNavState.Home) {
        navigateBack()
    }

    CompositionLocalProvider(LocalDisplayTranslateSnapshot provides displaySnapshot) {
        when (navState) {
            is WebNovelNavState.BookDetail -> {
                WebNovelDetailScreen(
                    sourceId = navState.sourceId,
                    bookPath = navState.bookPath,
                    initialSummary = navState.summary,
                    webNovel = webNovel,
                    onBack = navigateBack,
                    onOpenTranslationSettings = onOpenTranslationSettings,
                )
            }
            is WebNovelNavState.BrowseSource -> {
                val source = WebNovelSourceRegistry.findById(navState.sourceId)
                if (source == null) {
                    activeSourceId = null
                } else {
                    val browseState = browseStates[source.id] ?: BrowseSourceState().also {
                        browseStates[source.id] = it
                    }
                    WebNovelBrowseSourceScreen(
                        source = source,
                        webNovel = webNovel,
                        state = browseState,
                        stateScope = jobScope,
                        onBack = navigateBack,
                        onOpenTranslationSettings = onOpenTranslationSettings,
                        onOpenBook = { summary ->
                            ui.cachedSummary = summary
                            detailSourceId = summary.sourceId
                            detailBookPath = summary.bookPath
                        },
                    )
                }
            }
            WebNovelNavState.Home -> {
                WebNovelHomeScreen(
                    webNovel = webNovel,
                    state = homeState,
                    stateScope = jobScope,
                    onBack = onBack,
                    onOpenTranslationSettings = onOpenTranslationSettings,
                    onOpenSource = { src -> activeSourceId = src.id },
                    onOpenBook = { src, bookPath, summary ->
                        ui.cachedSummary = summary
                        detailSourceId = src.id
                        detailBookPath = bookPath
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WebNovelHomeScreen(
    webNovel: WebNovel,
    state: WebNovelHomeState,
    stateScope: CoroutineScope,
    onBack: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onOpenSource: (WebNovelSource) -> Unit,
    onOpenBook: (WebNovelSource, String, WebNovelSummary?) -> Unit,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val appContext = webNovel.appContext
    val keyboard = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }

    val hideAdult by webNovel.prefs.hideAdultSources.collectAsState()
    val translateQuery by webNovel.prefs.translateSearchQuery.collectAsState()
    val translateDisplay by webNovel.prefs.translateDisplay.collectAsState()
    val sourceConfigs by webNovel.prefs.sourceConfigs.collectAsState()
    val historyBooks by webNovel.observeHistoryBooks().collectAsState(initial = emptyList())
    val favoriteBooks by webNovel.observeFavoriteBooks().collectAsState(initial = emptyList())
    val downloadMap by webNovel.downloader.progress.collectAsState()

    val supportedTypes = remember { WebNovelSourceRegistry.sources.map { it.contentType }.toSet() }
    val supportedLangs = remember { WebNovelSourceRegistry.sources.map { it.language }.toSet() }
    val supportedTags = remember { WebNovelSourceRegistry.sources.flatMap { it.tags }.toSet() }
    val hasAdultSources = remember(supportedTags) { SourceTag.ADULT_18 in supportedTags }

    // Filter state preserved across rotation.
    var filterTypes by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var filterLangs by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var filterTags by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val filter = remember(filterTypes, filterLangs, filterTags, hideAdult) {
        SourceFilter(
            contentTypes = filterTypes.mapNotNull { runCatching { ContentType.valueOf(it) }.getOrNull() }.toSet(),
            languages = filterLangs.mapNotNull { runCatching { SourceLanguage.valueOf(it) }.getOrNull() }.toSet(),
            tags = filterTags
                .mapNotNull { runCatching { SourceTag.valueOf(it) }.getOrNull() }
                .filterNot { hideAdult && it == SourceTag.ADULT_18 }
                .toSet(),
        )
    }

    var editingSourceId by rememberSaveable { mutableStateOf<String?>(null) }
    val editingSource = editingSourceId?.let { WebNovelSourceRegistry.findById(it) }
    var showPasteLink by rememberSaveable { mutableStateOf(false) }
    var showResetConfirm by rememberSaveable { mutableStateOf(false) }
    var showQuickSettings by rememberSaveable { mutableStateOf(false) }
    var homeMenuOpen by rememberSaveable { mutableStateOf(false) }

    fun runFederatedSearch(rawQuery: String) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return
        keyboard?.hide()
        state.searchJob?.cancel()

        val candidates = WebNovelSourceRegistry.sources.filter { src ->
            val enabled = sourceConfigs[src.id]?.enabled ?: true
            enabled && filter.matches(src, hideAdult)
        }
        state.activeSearchQuery = trimmed
        state.searchResults = emptyList()
        state.translatedTerms = emptyMap()
        state.translateNoticeRes = null

        if (candidates.isEmpty()) {
            state.searchInFlight = false
            state.searchCompletedCount = 0
            state.searchTargetTotal = 0
            return
        }

        state.searchInFlight = true
        state.searchCompletedCount = 0
        state.searchTargetTotal = candidates.size

        val launched = stateScope.launch(start = CoroutineStart.LAZY) {
            val myJob = currentCoroutineContext()[Job]
            try {
                // Step 1: Translate query once per target language if enabled and needed.
                val queriesByLang = HashMap<SourceLanguage, String>()
                if (webNovel.prefs.translateSearchQuery.value) {
                    val distinctLangs = candidates.map { it.language }.distinct()
                    for (lang in distinctLangs) {
                        if (!needsQueryTranslation(trimmed, lang)) continue
                        val res = try {
                            WebNovelQueryTranslator.translate(appContext, webNovel, trimmed, lang)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            QueryTranslateResult.Failed(null)
                        }
                        when (res) {
                            is QueryTranslateResult.Success -> queriesByLang[lang] = res.translated
                            QueryTranslateResult.NeedsLanguagePack ->
                                state.translateNoticeRes = R.string.webnovel_translate_needs_pack
                            QueryTranslateResult.Unavailable ->
                                state.translateNoticeRes = R.string.webnovel_translate_unavailable
                            is QueryTranslateResult.Failed ->
                                state.translateNoticeRes = R.string.webnovel_translate_failed
                        }
                    }
                    state.translatedTerms = queriesByLang
                }

                // Step 2: Query every matching enabled source in parallel with per-source timeout.
                val accumulated = mutableStateMapOf<String, FederatedSourceResult>()
                val jobs = candidates.map { src ->
                    async {
                        val effectiveQuery = queriesByLang[src.language] ?: trimmed
                        val baseUrl = webNovel.effectiveBaseUrl(src)
                        val result = try {
                            val items = withTimeout(15_000L) {
                                src.search(webNovel.http, baseUrl, effectiveQuery)
                            }
                            FederatedSourceResult(source = src, items = items)
                        } catch (_: TimeoutCancellationException) {
                            FederatedSourceResult(
                                source = src,
                                error = appContext.getString(R.string.webnovel_load_failed),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            FederatedSourceResult(
                                source = src,
                                error = appContext.getString(R.string.webnovel_load_failed),
                            )
                        }
                        accumulated[src.id] = result
                        if (state.searchJob === myJob) {
                            state.searchCompletedCount = accumulated.size
                            state.searchResults = candidates.mapNotNull { accumulated[it.id] }
                        }
                    }
                }
                jobs.awaitAll()
            } finally {
                if (state.searchJob === myJob) {
                    state.searchInFlight = false
                }
            }
        }
        state.searchJob = launched
        launched.start()
    }

    fun clearSearch() {
        state.searchJob?.cancel()
        state.searchJob = null
        state.searchInput = ""
        state.activeSearchQuery = null
        state.searchResults = emptyList()
        state.translatedTerms = emptyMap()
        state.translateNoticeRes = null
        state.searchInFlight = false
    }

    editingSource?.let { src ->
        EditSourceUrlDialog(
            source = src,
            webNovel = webNovel,
            onDismiss = { editingSourceId = null },
            onSaved = {
                scope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.webnovel_source_saved))
                }
            },
        )
    }

    if (showPasteLink) {
        PasteLinkDialog(
            webNovel = webNovel,
            onDismiss = { showPasteLink = false },
            onMatched = { src, bookPath -> onOpenBook(src, bookPath, null) },
        )
    }

    if (showResetConfirm) {
        ConfirmResetSourcesDialog(
            onDismiss = { showResetConfirm = false },
            onConfirm = {
                showResetConfirm = false
                webNovel.prefs.resetAllSources()
                filterTypes = emptyList()
                filterLangs = emptyList()
                filterTags = emptyList()
                scope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.webnovel_sources_reset_done))
                }
            },
        )
    }

    if (showQuickSettings) {
        WebNovelQuickSettingsDialog(
            webNovel = webNovel,
            onDismiss = { showQuickSettings = false },
            onAllCacheCleared = {
                scope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.webnovel_cache_cleared))
                }
            },
            onOpenTranslationSettings = onOpenTranslationSettings,
        )
    }

    val visibleSources = remember(hideAdult, filter) {
        WebNovelSourceRegistry.sources.filter { filter.matches(it, hideAdult) }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.webnovel_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { homeMenuOpen = true }) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.more_options),
                            )
                        }
                        DropdownMenu(
                            expanded = homeMenuOpen,
                            onDismissRequest = { homeMenuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webnovel_paste_link_title)) },
                                leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                                onClick = {
                                    homeMenuOpen = false
                                    showPasteLink = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webnovel_reset_sources_title)) },
                                leadingIcon = { Icon(Icons.Outlined.RestartAlt, contentDescription = null) },
                                onClick = {
                                    homeMenuOpen = false
                                    showResetConfirm = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webnovel_quick_settings_title)) },
                                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                                onClick = {
                                    homeMenuOpen = false
                                    showQuickSettings = true
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // Search input + translate checkbox + tag filter bar.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = state.searchInput,
                    onValueChange = { state.searchInput = it },
                    placeholder = { Text(stringResource(R.string.webnovel_search_all_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runFederatedSearch(state.searchInput) }),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.searchInput.isNotEmpty() || state.activeSearchQuery != null) {
                                IconButton(onClick = { clearSearch() }) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.webnovel_clear),
                                    )
                                }
                            }
                            IconButton(
                                enabled = state.searchInput.isNotBlank(),
                                onClick = { runFederatedSearch(state.searchInput) },
                            ) {
                                Icon(
                                    Icons.Outlined.Search,
                                    contentDescription = stringResource(R.string.webnovel_search_action),
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = translateQuery,
                        onCheckedChange = webNovel.prefs::setTranslateSearchQuery,
                    )
                    Icon(
                        Icons.Outlined.Translate,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.webnovel_translate_query_checkbox),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (state.translatedTerms.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for ((lang, term) in state.translatedTerms) {
                            FilterChip(
                                selected = true,
                                onClick = { state.searchInput = term },
                                label = {
                                    Text(
                                        text = "${stringResource(languageLabelRes(lang))}: \"$term\"",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                            )
                        }
                    }
                }

                state.translateNoticeRes?.let { msgRes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(msgRes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onOpenTranslationSettings) {
                            Text(stringResource(R.string.webnovel_open_translation_settings))
                        }
                    }
                }

                if (translateDisplay) {
                    DisplayTranslateBar(
                        webNovel = webNovel,
                        sourceLang = SourceLanguage.ZH,
                        checked = translateDisplay,
                        onCheckedChange = webNovel.prefs::setTranslateDisplay,
                        onOpenTranslationSettings = onOpenTranslationSettings,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { webNovel.prefs.setTranslateDisplay(true) },
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Translate,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            label = { Text(stringResource(R.string.webnovel_display_translate_chip)) },
                        )
                    }
                }

                val showSourceFilters = state.activeSearchQuery != null || state.selectedTab == 0
                if (showSourceFilters) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasAdultSources) {
                            FilterChip(
                                selected = hideAdult,
                                onClick = { webNovel.prefs.setHideAdultSources(!hideAdult) },
                                label = { Text(stringResource(R.string.webnovel_hide_adult)) },
                            )
                        }
                        if (supportedTypes.size > 1) {
                            ContentType.entries.filter { it in supportedTypes }.forEach { type ->
                                val selected = type in filter.contentTypes
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        val next = filter.toggleContentType(type)
                                        filterTypes = next.contentTypes.map { it.name }
                                    },
                                    label = { Text(stringResource(contentTypeLabelRes(type))) },
                                )
                            }
                        }
                        if (supportedLangs.count { it != SourceLanguage.OTHER } > 1) {
                            SourceLanguage.entries
                                .filter { it != SourceLanguage.OTHER && it in supportedLangs }
                                .forEach { lang ->
                                    val selected = lang in filter.languages
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            val next = filter.toggleLanguage(lang)
                                            filterLangs = next.languages.map { it.name }
                                        },
                                        label = { Text(stringResource(languageLabelRes(lang))) },
                                    )
                                }
                        }
                        SourceTag.entries
                            .filter { it in supportedTags && !(hideAdult && it == SourceTag.ADULT_18) }
                            .forEach { tag ->
                                val selected = tag in filter.tags
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        val next = filter.toggleTag(tag)
                                        filterTags = next.tags.map { it.name }
                                    },
                                    label = { Text(stringResource(tagLabelRes(tag))) },
                                )
                            }
                        if (!filter.isEmpty) {
                            TextButton(
                                onClick = {
                                    filterTypes = emptyList()
                                    filterLangs = emptyList()
                                    filterTags = emptyList()
                                },
                            ) {
                                Text(stringResource(R.string.webnovel_clear_filters))
                            }
                        }
                    }
                }
            }

            val activeQuery = state.activeSearchQuery
            if (activeQuery != null) {
                FederatedSearchContent(
                    webNovel = webNovel,
                    query = activeQuery,
                    inFlight = state.searchInFlight,
                    completedCount = state.searchCompletedCount,
                    totalCount = state.searchTargetTotal,
                    results = state.searchResults,
                    translateDisplay = translateDisplay,
                    translateQuery = translateQuery,
                    collapsedIds = state.collapsedGroupIds,
                    onToggleCollapse = { id ->
                        state.collapsedGroupIds = if (id in state.collapsedGroupIds) {
                            state.collapsedGroupIds - id
                        } else {
                            state.collapsedGroupIds + id
                        }
                    },
                    onEnableTranslateQuery = {
                        webNovel.prefs.setTranslateSearchQuery(true)
                        state.activeSearchQuery?.let(::runFederatedSearch)
                    },
                    onRetry = { state.activeSearchQuery?.let(::runFederatedSearch) },
                    onOpenBook = { src, summary -> onOpenBook(src, summary.bookPath, summary) },
                )
            } else {
                PrimaryTabRow(selectedTabIndex = state.selectedTab) {
                    Tab(
                        selected = state.selectedTab == 0,
                        onClick = { state.selectedTab = 0 },
                        text = { Text(stringResource(R.string.webnovel_tab_sources)) },
                    )
                    Tab(
                        selected = state.selectedTab == 1,
                        onClick = { state.selectedTab = 1 },
                        text = {
                            Text(
                                stringResource(R.string.webnovel_tab_history, historyBooks.size),
                            )
                        },
                    )
                    Tab(
                        selected = state.selectedTab == 2,
                        onClick = { state.selectedTab = 2 },
                        text = {
                            Text(
                                stringResource(R.string.webnovel_tab_saved, favoriteBooks.size),
                            )
                        },
                    )
                }

                if (state.selectedTab == 0) {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(visibleSources, key = { it.id }) { source ->
                            val isEnabled = sourceConfigs[source.id]?.enabled ?: true
                            val isCustom = webNovel.prefs.isCustomBaseUrl(source)
                            SourceRow(
                                source = source,
                                isCustom = isCustom,
                                enabled = isEnabled,
                                onToggleEnabled = { webNovel.prefs.setSourceEnabled(source.id, it) },
                                onEdit = { editingSourceId = source.id },
                                onOpen = { onOpenSource(source) },
                                onDisabledClick = {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            resources.getString(R.string.webnovel_source_disabled_hint),
                                        )
                                    }
                                },
                            )
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                } else {
                    val listedBooks = if (state.selectedTab == 1) historyBooks else favoriteBooks
                    if (listedBooks.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(
                                    if (state.selectedTab == 1) {
                                        R.string.webnovel_no_saved_books
                                    } else {
                                        R.string.webnovel_no_favorite_books
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(listedBooks, key = { it.bookKey }) { book ->
                                val source = WebNovelSourceRegistry.findById(book.sourceId)
                                val prog = downloadMap[book.bookKey]
                                SavedBookRow(
                                    book = book,
                                    source = source,
                                    coverUrl = webNovel.resolveCoverUrl(book.sourceId, book.coverPath),
                                    progress = prog,
                                    webNovel = webNovel,
                                    translateDisplay = translateDisplay,
                                    onToggleFavorite = {
                                        webNovel.scope.launch {
                                            webNovel.setBookFavorite(book.bookKey, !book.favorite)
                                        }
                                    },
                                    onClick = {
                                        if (source != null) {
                                            onOpenBook(
                                                source,
                                                book.bookPath,
                                                WebNovelSummary(
                                                    sourceId = book.sourceId,
                                                    bookPath = book.bookPath,
                                                    title = book.title,
                                                    author = book.author,
                                                    coverPath = book.coverPath,
                                                    status = book.status,
                                                    description = book.description,
                                                ),
                                            )
                                        }
                                    },
                                )
                                HorizontalDivider(thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FederatedSearchContent(
    webNovel: WebNovel,
    query: String,
    inFlight: Boolean,
    completedCount: Int,
    totalCount: Int,
    results: List<FederatedSourceResult>,
    translateDisplay: Boolean,
    translateQuery: Boolean,
    collapsedIds: Set<String>,
    onToggleCollapse: (String) -> Unit,
    onEnableTranslateQuery: () -> Unit,
    onRetry: () -> Unit,
    onOpenBook: (WebNovelSource, WebNovelSummary) -> Unit,
) {
    val nonEmptyGroups = remember(results) { results.filter { it.items.isNotEmpty() } }
    val errorSources = remember(results) { results.filter { it.error != null } }

    Column(modifier = Modifier.fillMaxSize()) {
        if (inFlight) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
                text = stringResource(R.string.webnovel_searching_progress, completedCount, totalCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        } else if (errorSources.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        R.string.webnovel_search_errors_summary,
                        errorSources.joinToString(", ") { it.source.name },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.myupdate_retry))
                }
            }
        }

        if (!inFlight && nonEmptyGroups.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (totalCount == 0) {
                            stringResource(R.string.webnovel_no_matching_sources)
                        } else {
                            stringResource(R.string.webnovel_search_no_results, query)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!translateQuery && totalCount > 0) {
                        Text(
                            text = stringResource(R.string.webnovel_search_empty_translate_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = onEnableTranslateQuery) {
                            Text(stringResource(R.string.webnovel_translate_query_enable))
                        }
                    }
                }
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                for (group in nonEmptyGroups) {
                    val collapsed = group.source.id in collapsedIds
                    item(key = "hdr_${group.source.id}") {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleCollapse(group.source.id) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${group.source.name} (${group.items.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = if (collapsed) {
                                        Icons.Outlined.ExpandMore
                                    } else {
                                        Icons.Outlined.ExpandLess
                                    },
                                    contentDescription = stringResource(R.string.webnovel_toggle_group),
                                )
                            }
                        }
                    }
                    if (!collapsed) {
                        items(
                            items = group.items,
                            key = { "${group.source.id}|${it.bookPath}" },
                        ) { item ->
                            NovelSummaryRow(
                                summary = item,
                                sourceLang = group.source.language,
                                coverUrl = webNovel.resolveCoverUrl(group.source.id, item.coverPath),
                                webNovel = webNovel,
                                translateDisplay = translateDisplay,
                                onClick = { onOpenBook(group.source, item) },
                            )
                            HorizontalDivider(thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WebNovelBrowseSourceScreen(
    source: WebNovelSource,
    webNovel: WebNovel,
    state: BrowseSourceState,
    stateScope: CoroutineScope,
    onBack: () -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onOpenBook: (WebNovelSummary) -> Unit,
) {
    val resources = LocalResources.current
    val appContext = webNovel.appContext
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }
    val translateDisplay by webNovel.prefs.translateDisplay.collectAsState()
    val translateQuery by webNovel.prefs.translateSearchQuery.collectAsState()
    var editing by rememberSaveable { mutableStateOf(false) }
    var showQuickSettings by rememberSaveable { mutableStateOf(false) }

    fun loadBrowse(idx: Int, force: Boolean = false) {
        val section = source.browseSections.getOrNull(idx) ?: return
        if (!force && !state.searchMode && state.loadedSectionIndex == idx && state.items.isNotEmpty() && state.error == null) {
            return
        }
        state.loadJob?.cancel()
        state.loading = true
        state.error = null
        val launched = stateScope.launch(start = CoroutineStart.LAZY) {
            val myJob = currentCoroutineContext()[Job]
            try {
                state.items = source.browse(webNovel.http, webNovel.effectiveBaseUrl(source), section.id)
                state.loadedSectionIndex = idx
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (state.loadJob === myJob) {
                    state.error = appContext.getString(R.string.webnovel_load_failed)
                }
            } finally {
                if (state.loadJob === myJob) {
                    state.loading = false
                }
            }
        }
        state.loadJob = launched
        launched.start()
    }

    fun runSearch() {
        val clean = state.query.trim()
        if (clean.isEmpty()) return
        keyboard?.hide()
        state.loadJob?.cancel()
        state.searchMode = true
        state.loadedSectionIndex = -1
        state.items = emptyList()
        state.loading = true
        state.error = null
        state.translatedTerm = null
        state.translateNoticeRes = null
        val launched = stateScope.launch(start = CoroutineStart.LAZY) {
            val myJob = currentCoroutineContext()[Job]
            try {
                val effectiveQuery = if (webNovel.prefs.translateSearchQuery.value && needsQueryTranslation(clean, source.language)) {
                    when (val res = WebNovelQueryTranslator.translate(appContext, webNovel, clean, source.language)) {
                        is QueryTranslateResult.Success -> {
                            state.translatedTerm = res.translated
                            res.translated
                        }
                        QueryTranslateResult.NeedsLanguagePack -> {
                            state.translateNoticeRes = R.string.webnovel_translate_needs_pack
                            clean
                        }
                        QueryTranslateResult.Unavailable -> {
                            state.translateNoticeRes = R.string.webnovel_translate_unavailable
                            clean
                        }
                        is QueryTranslateResult.Failed -> {
                            state.translateNoticeRes = R.string.webnovel_translate_failed
                            clean
                        }
                    }
                } else {
                    clean
                }
                state.items = source.search(webNovel.http, webNovel.effectiveBaseUrl(source), effectiveQuery)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (state.loadJob === myJob) {
                    state.error = appContext.getString(R.string.webnovel_load_failed)
                }
            } finally {
                if (state.loadJob === myJob) {
                    state.loading = false
                }
            }
        }
        state.loadJob = launched
        launched.start()
    }

    LaunchedEffect(source.id, state.sectionIndex, state.searchMode) {
        if (!state.searchMode) loadBrowse(state.sectionIndex)
    }

    if (editing) {
        EditSourceUrlDialog(
            source = source,
            webNovel = webNovel,
            onDismiss = { editing = false },
            onSaved = {
                if (state.searchMode) runSearch() else loadBrowse(state.sectionIndex, force = true)
            },
        )
    }

    if (showQuickSettings) {
        WebNovelQuickSettingsDialog(
            webNovel = webNovel,
            onDismiss = { showQuickSettings = false },
            onAllCacheCleared = {
                scope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.webnovel_cache_cleared))
                }
            },
            onOpenTranslationSettings = onOpenTranslationSettings,
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { editing = true }) {
                        Icon(
                            Icons.Outlined.Edit,
                            contentDescription = stringResource(R.string.webnovel_edit_source_action),
                        )
                    }
                    IconButton(onClick = { showQuickSettings = true }) {
                        Icon(
                            Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.webnovel_quick_settings_title),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { state.query = it },
                placeholder = { Text(stringResource(R.string.webnovel_search_source_hint, source.name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.query.isNotEmpty() || state.searchMode) {
                            IconButton(
                                onClick = {
                                    state.query = ""
                                    state.translatedTerm = null
                                    state.translateNoticeRes = null
                                    if (state.searchMode) {
                                        state.searchMode = false
                                    }
                                },
                            ) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.webnovel_clear),
                                )
                            }
                        }
                        IconButton(enabled = state.query.isNotBlank(), onClick = { runSearch() }) {
                            Icon(
                                Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.webnovel_search_action),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )

            state.translatedTerm?.let { term ->
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    FilterChip(
                        selected = true,
                        onClick = { state.query = term },
                        label = {
                            Text(
                                text = "${stringResource(languageLabelRes(source.language))}: \"$term\"",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }

            state.translateNoticeRes?.let { msgRes ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(msgRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenTranslationSettings) {
                        Text(stringResource(R.string.webnovel_open_translation_settings))
                    }
                }
            }

            DisplayTranslateBar(
                webNovel = webNovel,
                sourceLang = source.language,
                checked = translateDisplay,
                onCheckedChange = webNovel.prefs::setTranslateDisplay,
                onOpenTranslationSettings = onOpenTranslationSettings,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            if (!state.searchMode && source.browseSections.size > 1) {
                PrimaryTabRow(selectedTabIndex = state.sectionIndex.coerceIn(0, source.browseSections.lastIndex)) {
                    source.browseSections.forEachIndexed { idx, section ->
                        Tab(
                            selected = state.sectionIndex == idx,
                            onClick = { state.sectionIndex = idx },
                            text = { Text(stringResource(browseKindLabelRes(section.kind))) },
                        )
                    }
                }
            }

            if (state.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            state.error?.let { err ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { if (state.searchMode) runSearch() else loadBrowse(state.sectionIndex, force = true) }) {
                        Text(stringResource(R.string.myupdate_retry))
                    }
                }
            }

            if (!state.loading && state.error == null && state.items.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.webnovel_search_no_results, state.query.ifBlank { source.name }),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!translateQuery && state.query.isNotBlank() &&
                            needsQueryTranslation(state.query, source.language)
                        ) {
                            Text(
                                text = stringResource(R.string.webnovel_search_empty_translate_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    webNovel.prefs.setTranslateSearchQuery(true)
                                    runSearch()
                                },
                            ) {
                                Text(stringResource(R.string.webnovel_translate_query_enable))
                            }
                        }
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.items, key = { it.bookPath }) { item ->
                        NovelSummaryRow(
                            summary = item,
                            sourceLang = source.language,
                            coverUrl = webNovel.resolveCoverUrl(source.id, item.coverPath),
                            webNovel = webNovel,
                            translateDisplay = translateDisplay,
                            onClick = { onOpenBook(item) },
                        )
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceRow(
    source: WebNovelSource,
    isCustom: Boolean,
    enabled: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onOpen: () -> Unit,
    onDisabledClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (enabled) onOpen() else onDisabledClick() }
            .alpha(if (enabled) 1f else 0.75f)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(text = source.name, style = MaterialTheme.typography.titleSmall)
            Text(
                text = if (isCustom) {
                    stringResource(R.string.webnovel_source_desc_custom)
                } else {
                    stringResource(R.string.webnovel_source_desc_builtin)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!enabled) {
                Text(
                    text = stringResource(R.string.webnovel_source_disabled_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SmallTagBadge(stringResource(contentTypeLabelRes(source.contentType)))
                SmallTagBadge(stringResource(languageLabelRes(source.language)))
                source.tags.forEach { tag ->
                    SmallTagBadge(stringResource(tagLabelRes(tag)))
                }
            }
        }
        IconButton(onClick = onEdit) {
            Icon(
                Icons.Outlined.Edit,
                contentDescription = stringResource(R.string.webnovel_edit_source_action),
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggleEnabled,
        )
    }
}

@Composable
private fun SavedBookRow(
    book: WebBookEntity,
    source: WebNovelSource?,
    coverUrl: String?,
    progress: BookDownloadProgress?,
    webNovel: WebNovel,
    translateDisplay: Boolean,
    onToggleFavorite: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val sourceLang = source?.language ?: SourceLanguage.ZH
    val translatedTitle = rememberTranslatedText(
        webNovel = webNovel,
        text = book.title,
        sourceLang = sourceLang,
        enabled = translateDisplay,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 48.dp, height = 68.dp)
                .clip(RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (coverUrl != null) {
                AsyncImage(
                    model = coverUrl,
                    contentDescription = book.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    Icons.AutoMirrored.Outlined.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = translatedTitle ?: book.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (translatedTitle != null && translatedTitle != book.title) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (book.author.isNotBlank()) {
                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                source?.let { SmallTagBadge(it.name) }
                if (book.shelved) {
                    SmallTagBadge(stringResource(R.string.webnovel_on_shelf_badge))
                }
                if (progress?.status == DownloadStatus.PAUSED) {
                    SmallTagBadge(stringResource(R.string.webnovel_download_paused_badge))
                } else if (progress?.status == DownloadStatus.FAILED) {
                    SmallTagBadge(stringResource(R.string.webnovel_download_failed_badge))
                }
                if (book.totalChapters > 0) {
                    Text(
                        text = stringResource(
                            R.string.webnovel_cached_progress,
                            book.downloadedChapters,
                            book.totalChapters,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (progress != null && progress.status == DownloadStatus.RUNNING) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            }
        }
        if (onToggleFavorite != null) {
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (book.favorite) {
                        Icons.Filled.Bookmark
                    } else {
                        Icons.Outlined.BookmarkBorder
                    },
                    contentDescription = stringResource(
                        if (book.favorite) {
                            R.string.webnovel_remove_from_saved
                        } else {
                            R.string.webnovel_save_book
                        },
                    ),
                    tint = if (book.favorite) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun NovelSummaryRow(
    summary: WebNovelSummary,
    sourceLang: SourceLanguage,
    coverUrl: String?,
    webNovel: WebNovel,
    translateDisplay: Boolean,
    onClick: () -> Unit,
) {
    val translatedTitle = rememberTranslatedText(
        webNovel = webNovel,
        text = summary.title,
        sourceLang = sourceLang,
        enabled = translateDisplay,
    )
    val sub = summary.latestChapter ?: summary.description
    val translatedSub = rememberTranslatedText(
        webNovel = webNovel,
        text = sub.orEmpty(),
        sourceLang = sourceLang,
        enabled = translateDisplay && !sub.isNullOrBlank(),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (coverUrl != null) {
            AsyncImage(
                model = coverUrl,
                contentDescription = summary.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 48.dp, height = 68.dp)
                    .clip(RoundedCornerShape(6.dp)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(width = 48.dp, height = 68.dp)
                    .clip(RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.MenuBook,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = translatedTitle ?: summary.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (translatedTitle != null && translatedTitle != summary.title) {
                Text(
                    text = summary.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = listOfNotNull(
                summary.author.takeIf { it.isNotBlank() },
                summary.status?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!sub.isNullOrBlank()) {
                Text(
                    text = translatedSub ?: sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun DisplayTranslateBar(
    webNovel: WebNovel,
    sourceLang: SourceLanguage,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onOpenTranslationSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val targetPref by webNovel.prefs.displayTargetLang.collectAsState()
    val zhProvider by webNovel.prefs.zhDisplayProvider.collectAsState()
    val otherProvider by webNovel.prefs.otherDisplayProvider.collectAsState()
    val appSettings by context.container.appSettings.settings.collectAsState(initial = null)
    val moxhiPrefs = remember(context) { MoxhiPreferences(context.applicationContext) }
    val moxhiModel by moxhiPrefs.modelChoice.collectAsState()
    val qtPrefs = remember(context) { QtPreferences(context.applicationContext) }
    val qtRevision by qtPrefs.settingsRevision.collectAsState()
    val cacheEpoch by webNovel.displayTranslator.cacheEpoch.collectAsState()
    var status by remember(sourceLang) { mutableStateOf<DisplayServiceStatus?>(null) }

    LaunchedEffect(
        checked,
        sourceLang,
        targetPref,
        zhProvider,
        otherProvider,
        appSettings?.translationTarget,
        moxhiModel,
        qtRevision,
        cacheEpoch,
    ) {
        status = if (checked) {
            webNovel.displayTranslator.inspectStatus(context, sourceLang)
        } else {
            null
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = checked,
            onClick = { onCheckedChange(!checked) },
            leadingIcon = {
                Icon(
                    Icons.Outlined.Translate,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            label = { Text(stringResource(R.string.webnovel_display_translate_chip)) },
        )
        when (val st = status) {
            is DisplayServiceStatus.Ready -> {
                val langName = com.chmouel.liseur.translate.TranslationLanguages.name(
                    st.targetTag,
                    LocalLocale.current.platformLocale,
                )
                val svcName = if (st.serviceLabelRes != 0) stringResource(st.serviceLabelRes) else ""
                val caption = if (svcName.isNotEmpty()) "$langName · $svcName" else langName
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            is DisplayServiceStatus.NeedsDownload -> {
                Text(
                    text = stringResource(
                        R.string.webnovel_display_needs_download,
                        stringResource(st.serviceLabelRes),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenTranslationSettings) {
                    Text(stringResource(R.string.webnovel_open_translation_settings))
                }
            }
            DisplayServiceStatus.Unavailable -> {
                Text(
                    text = stringResource(R.string.webnovel_display_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onOpenTranslationSettings) {
                    Text(stringResource(R.string.webnovel_open_translation_settings))
                }
            }
            null -> Unit
        }
    }
}

private fun contentTypeLabelRes(type: ContentType): Int = when (type) {
    ContentType.TEXT -> R.string.webnovel_type_text
    ContentType.COMIC -> R.string.webnovel_type_comic
}

private fun languageLabelRes(lang: SourceLanguage): Int = when (lang) {
    SourceLanguage.ZH -> R.string.webnovel_lang_zh
    SourceLanguage.EN -> R.string.webnovel_lang_en
    SourceLanguage.VI -> R.string.webnovel_lang_vi
    SourceLanguage.JA -> R.string.webnovel_lang_ja
    SourceLanguage.OTHER -> R.string.webnovel_lang_other
}

private fun tagLabelRes(tag: SourceTag): Int = when (tag) {
    SourceTag.ADULT_18 -> R.string.webnovel_tag_18_plus
    SourceTag.RAW -> R.string.webnovel_tag_raw
    SourceTag.TRANSLATED -> R.string.webnovel_tag_translated
    SourceTag.TXT_DOWNLOAD -> R.string.webnovel_tag_txt
}

private fun browseKindLabelRes(kind: BrowseKind): Int = when (kind) {
    BrowseKind.LATEST -> R.string.webnovel_browse_latest
    BrowseKind.RANKING -> R.string.webnovel_browse_ranking
    BrowseKind.COMPLETED -> R.string.webnovel_browse_completed
}
