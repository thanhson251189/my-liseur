package com.chmouel.liseur.mywebnovel

import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.chmouel.liseur.R
import com.chmouel.liseur.reader.ReaderActivity
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TAG = "WebNovelDetail"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun WebNovelDetailScreen(
    sourceId: String,
    bookPath: String,
    initialSummary: WebNovelSummary?,
    webNovel: WebNovel,
    onBack: () -> Unit,
    onOpenTranslationSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // Shelf/cache changes must survive a rotation that cancels rememberCoroutineScope:
    // they run on webNovel.scope, and only the snackbar/back part hops back while composed.
    val mounted = remember { AtomicBoolean(true) }
    DisposableEffect(Unit) {
        onDispose { mounted.set(false) }
    }
    fun launchPersistent(work: suspend () -> Unit, after: suspend () -> Unit = {}) {
        webNovel.scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Background book action failed", e)
                return@launch
            }
            if (mounted.get()) scope.launch { after() }
        }
    }
    val source = remember(sourceId) { WebNovelSourceRegistry.findById(sourceId) }
    val sourceLang = source?.language ?: SourceLanguage.ZH
    val bookKey = remember(sourceId, bookPath) { bookKeyOf(sourceId, bookPath) }

    val savedBook by webNovel.dao.observeBook(bookKey).collectAsState(initial = null)
    val chapterStatuses by webNovel.dao.observeChapterStatuses(bookKey).collectAsState(initial = emptyList())
    val downloadMap by webNovel.downloader.progress.collectAsState()
    val downloadProgress = downloadMap[bookKey]
    val txtExports by webNovel.txtExports.collectAsState()
    val txtExport = txtExports[bookKey]
    val translateDisplay by webNovel.prefs.translateDisplay.collectAsState()

    var loading by remember(bookKey) { mutableStateOf(false) }
    var loadError by rememberSaveable(bookKey) { mutableStateOf<String?>(null) }
    var openingReader by remember { mutableStateOf(false) }
    var descExpanded by rememberSaveable(bookKey) { mutableStateOf(false) }
    var chapterFilter by rememberSaveable(bookKey) { mutableStateOf("") }
    var reversedOrder by rememberSaveable(bookKey) { mutableStateOf(false) }

    var showDownloadDialog by rememberSaveable(bookKey) { mutableStateOf(false) }
    var showClearCacheDialog by rememberSaveable(bookKey) { mutableStateOf(false) }
    var showDeleteDialog by rememberSaveable(bookKey) { mutableStateOf(false) }
    var showQuickSettings by rememberSaveable(bookKey) { mutableStateOf(false) }
    var menuOpen by rememberSaveable(bookKey) { mutableStateOf(false) }

    fun refreshDetail(silent: Boolean = false) {
        if (source == null || loading) return
        loading = true
        loadError = null
        scope.launch {
            try {
                webNovel.loadDetailAndSave(source, bookPath)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!silent) {
                    loadError = resources.getString(R.string.webnovel_load_failed)
                }
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(bookKey) {
        if (source != null) {
            try {
                webNovel.ensureBookSaved(source.id, bookPath, initialSummary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Saving the web novel book failed", e)
            }
            val hasCached = webNovel.dao.getChapters(bookKey).isNotEmpty()
            refreshDetail(silent = hasCached)
        }
    }

    var seenDownloadStatus by remember(bookKey) { mutableStateOf(downloadProgress?.status) }
    LaunchedEffect(downloadProgress?.status) {
        val progress = downloadProgress
        val current = progress?.status
        if (seenDownloadStatus == DownloadStatus.RUNNING && current == DownloadStatus.COMPLETED) {
            snackbarHostState.showSnackbar(
                resources.getString(R.string.webnovel_download_completed, progress.completedCount),
            )
        }
        seenDownloadStatus = current
    }

    fun openChapterInReader(chapterIndex: Int?, chapterTitle: String?) {
        if (openingReader) return
        openingReader = true
        scope.launch {
            try {
                val epubFile = webNovel.prepareBookForReading(bookKey)
                if (epubFile == null) {
                    snackbarHostState.showSnackbar(resources.getString(R.string.webnovel_open_reader_failed))
                    return@launch
                }
                val fileUrl = Uri.fromFile(epubFile).toString()
                val locator = if (chapterIndex != null && chapterTitle != null) {
                    WebNovelEpubBuilder.chapterLocatorJson(chapterIndex, chapterTitle)
                } else {
                    null
                }
                context.startActivity(
                    ReaderActivity.intent(
                        context = context,
                        url = fileUrl,
                        id = fileUrl,
                        at = locator,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbarHostState.showSnackbar(
                    resources.getString(R.string.webnovel_open_reader_failed),
                )
            } finally {
                openingReader = false
            }
        }
    }

    val untitledBook = stringResource(R.string.webnovel_untitled_book)
    val displayTitle = savedBook?.title?.takeIf { it.isNotBlank() }
        ?: initialSummary?.title?.trim()?.takeIf { it.isNotEmpty() }
        ?: untitledBook
    val displayAuthor = savedBook?.author?.ifBlank { null } ?: initialSummary?.author.orEmpty()
    val displayStatus = savedBook?.status ?: initialSummary?.status
    val displayDesc = savedBook?.description?.ifBlank { null } ?: initialSummary?.description.orEmpty()
    val translatedTitle = rememberTranslatedText(
        webNovel = webNovel,
        text = displayTitle,
        sourceLang = sourceLang,
        enabled = translateDisplay,
    )
    val translatedDesc = rememberTranslatedText(
        webNovel = webNovel,
        text = displayDesc,
        sourceLang = sourceLang,
        enabled = translateDisplay,
        multiline = true,
    )
    val coverUrl = webNovel.resolveCoverUrl(sourceId, savedBook?.coverPath ?: initialSummary?.coverPath)
    val totalCount = chapterStatuses.size
    val downloadedCount = chapterStatuses.count { it.isDownloaded }
    val firstUndownloaded = chapterStatuses.firstOrNull { !it.isDownloaded }?.chapterIndex ?: 0
    val supportsTxt = source != null && SourceTag.TXT_DOWNLOAD in source.tags

    txtExport?.takeIf { it.status == TxtExportStatus.DONE }?.let { export ->
        val saved = export.savedLocation ?: export.savedFileName ?: displayTitle
        AlertDialog(
            onDismissRequest = { webNovel.clearTxtExport(bookKey) },
            title = { Text(stringResource(R.string.webnovel_txt_download_done_title)) },
            text = { Text(stringResource(R.string.webnovel_txt_download_done_body, saved)) },
            dismissButton = {
                TextButton(onClick = { webNovel.clearTxtExport(bookKey) }) {
                    Text(stringResource(R.string.close))
                }
            },
            confirmButton = {
                Button(
                    enabled = export.bookUrl != null,
                    onClick = {
                        val url = export.bookUrl ?: return@Button
                        val id = export.bookId ?: url
                        webNovel.clearTxtExport(bookKey)
                        val opened = runCatching {
                            context.startActivity(ReaderActivity.intent(context = context, url = url, id = id))
                        }.isSuccess
                        if (!opened) {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    resources.getString(R.string.webnovel_open_reader_failed),
                                )
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.webnovel_txt_open_reader))
                }
            },
        )
    }

    if (showDownloadDialog) {
        DownloadRangeDialog(
            totalChapters = totalCount,
            downloadedCount = downloadedCount,
            firstUndownloadedIndex = firstUndownloaded,
            webNovel = webNovel,
            onDismiss = { showDownloadDialog = false },
            onStartRange = { range ->
                webNovel.downloader.start(bookKey, range)
            },
        )
    }

    if (showClearCacheDialog) {
        ConfirmClearCacheDialog(
            title = stringResource(R.string.webnovel_clear_book_cache_title),
            body = stringResource(R.string.webnovel_clear_book_cache_body, displayTitle),
            onDismiss = { showClearCacheDialog = false },
            onConfirm = {
                showClearCacheDialog = false
                launchPersistent({ webNovel.clearBookCache(bookKey) }) {
                    snackbarHostState.showSnackbar(resources.getString(R.string.webnovel_cache_cleared))
                }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(stringResource(R.string.webnovel_delete_saved_title)) },
            text = { Text(stringResource(R.string.webnovel_delete_saved_body, displayTitle)) },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteDialog = false
                        launchPersistent({ webNovel.deleteSavedBook(bookKey) }) { onBack() }
                    },
                ) {
                    Text(stringResource(R.string.webnovel_delete_confirm))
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

    val displaySnapshot = LocalDisplayTranslateSnapshot.current ?: rememberDisplayTranslateSnapshot(webNovel)
    val translationRevision by webNovel.displayTranslator.translationRevision.collectAsState()
    val filteredChapters = remember(
        chapterStatuses,
        chapterFilter,
        reversedOrder,
        translateDisplay,
        displaySnapshot,
        translationRevision,
    ) {
        val base = if (chapterFilter.isBlank()) {
            chapterStatuses
        } else {
            val q = chapterFilter.trim().lowercase()
            chapterStatuses.filter { ch ->
                if (ch.title.lowercase().contains(q)) return@filter true
                if (!translateDisplay) return@filter false
                val sessionKey = displaySnapshot.sessionKey(ch.title, sourceLang, multiline = false)
                val translated = webNovel.displayTranslator.peekSession(sessionKey)
                translated?.lowercase()?.contains(q) == true
            }
        }
        if (reversedOrder) base.asReversed() else base
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = translatedTitle ?: displayTitle,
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
                    val isFavorite = savedBook?.favorite == true
                    IconButton(
                        enabled = savedBook != null,
                        onClick = {
                            webNovel.scope.launch {
                                webNovel.setBookFavorite(bookKey, !isFavorite)
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (isFavorite) {
                                Icons.Filled.Bookmark
                            } else {
                                Icons.Outlined.BookmarkBorder
                            },
                            contentDescription = stringResource(
                                if (isFavorite) {
                                    R.string.webnovel_remove_from_saved
                                } else {
                                    R.string.webnovel_save_book
                                },
                            ),
                            tint = if (isFavorite) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(onClick = { webNovel.prefs.setTranslateDisplay(!translateDisplay) }) {
                        Icon(
                            Icons.Outlined.Translate,
                            contentDescription = stringResource(R.string.webnovel_display_translate_chip),
                            tint = if (translateDisplay) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    IconButton(enabled = !loading && source != null, onClick = { refreshDetail() }) {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.webnovel_refresh_toc),
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.more_options),
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webnovel_add_to_shelf)) },
                                leadingIcon = { Icon(Icons.Outlined.LibraryAdd, contentDescription = null) },
                                // Wait for the table of contents: shelving the draft saved before
                                // it loads would leave the library with the placeholder title/cover.
                                enabled = savedBook != null && totalCount > 0,
                                onClick = {
                                    menuOpen = false
                                    webNovel.scope.launch {
                                        val ok = try {
                                            webNovel.shelveBook(bookKey)
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            false
                                        }
                                        if (mounted.get()) {
                                            scope.launch {
                                                val msg = if (ok) {
                                                    resources.getString(R.string.webnovel_added_to_shelf)
                                                } else {
                                                    resources.getString(R.string.webnovel_add_to_shelf_failed)
                                                }
                                                snackbarHostState.showSnackbar(msg)
                                            }
                                        }
                                    }
                                },
                            )
                            if (source != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.webnovel_open_in_browser)) },
                                    leadingIcon = { Icon(Icons.Outlined.OpenInBrowser, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        val fullUrl = resolveUrl(webNovel.effectiveBaseUrl(source), bookPath)
                                        val opened = runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)))
                                        }.isSuccess
                                        if (!opened) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    resources.getString(R.string.webnovel_no_browser),
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webnovel_clear_book_cache)) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                enabled = downloadedCount > 0,
                                onClick = {
                                    menuOpen = false
                                    showClearCacheDialog = true
                                },
                            )
                            if (savedBook != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.webnovel_delete_saved)) },
                                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null) },
                                    onClick = {
                                        menuOpen = false
                                        showDeleteDialog = true
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.webnovel_quick_settings_title)) },
                                leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                                onClick = {
                                    menuOpen = false
                                    showQuickSettings = true
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            item(key = "header") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            modifier = Modifier
                                .size(width = 86.dp, height = 120.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (coverUrl != null) {
                                AsyncImage(
                                    model = coverUrl,
                                    contentDescription = displayTitle,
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
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = translatedTitle ?: displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            if (translatedTitle != null && translatedTitle != displayTitle) {
                                Text(
                                    text = displayTitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (displayAuthor.isNotBlank()) {
                                Text(
                                    text = displayAuthor,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                source?.let { SmallTagBadge(it.name) }
                                displayStatus?.let { SmallTagBadge(it) }
                                if (savedBook?.shelved == true) {
                                    SmallTagBadge(stringResource(R.string.webnovel_on_shelf_badge))
                                }
                                if (savedBook?.favorite == true) {
                                    SmallTagBadge(stringResource(R.string.webnovel_saved_badge))
                                }
                            }
                            if (totalCount > 0) {
                                Text(
                                    text = stringResource(
                                        R.string.webnovel_cached_progress,
                                        downloadedCount,
                                        totalCount,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    if (displayDesc.isNotBlank()) {
                        val descText = translatedDesc ?: displayDesc
                        var descOverflows by remember(descText) { mutableStateOf(false) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = descOverflows || descExpanded) {
                                    descExpanded = !descExpanded
                                },
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = descText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (descExpanded) Int.MAX_VALUE else 6,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { result ->
                                    if (!descExpanded) {
                                        descOverflows = result.hasVisualOverflow
                                    }
                                },
                            )
                            if (descOverflows || descExpanded) {
                                Text(
                                    text = stringResource(
                                        if (descExpanded) {
                                            R.string.webnovel_desc_show_less
                                        } else {
                                            R.string.webnovel_desc_show_more
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    DisplayTranslateBar(
                        webNovel = webNovel,
                        sourceLang = sourceLang,
                        checked = translateDisplay,
                        onCheckedChange = webNovel.prefs::setTranslateDisplay,
                        onOpenTranslationSettings = onOpenTranslationSettings,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = totalCount > 0 && !openingReader,
                            onClick = { openChapterInReader(null, null) },
                            modifier = Modifier.weight(1f),
                        ) {
                            if (openingReader) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.AutoMirrored.Outlined.MenuBook, contentDescription = null)
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(
                                    if (totalCount > 0 && downloadedCount >= totalCount) {
                                        R.string.webnovel_read_offline
                                    } else {
                                        R.string.webnovel_read_online
                                    },
                                ),
                            )
                        }
                        OutlinedButton(
                            enabled = totalCount > 0,
                            onClick = { showDownloadDialog = true },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.webnovel_download_offline))
                        }
                    }

                    if (supportsTxt) {
                        OutlinedButton(
                            enabled = savedBook != null && txtExport?.status != TxtExportStatus.RUNNING,
                            onClick = { webNovel.startTxtExport(bookKey) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.webnovel_download_txt))
                        }
                    }

                    txtExport?.takeIf { it.status == TxtExportStatus.RUNNING }?.let { export ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (export.partsTotal > 0) {
                                            stringResource(
                                                R.string.webnovel_txt_downloading,
                                                export.partsDone,
                                                export.partsTotal,
                                            )
                                        } else {
                                            stringResource(R.string.webnovel_txt_downloading_wait)
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { webNovel.cancelTxtExport(bookKey) }) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = stringResource(R.string.cancel),
                                        )
                                    }
                                }
                                if (export.partsTotal > 0) {
                                    LinearProgressIndicator(
                                        progress = {
                                            export.partsDone.toFloat() / export.partsTotal.coerceAtLeast(1)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    txtExport?.takeIf { it.status == TxtExportStatus.FAILED }?.let { export ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(
                                        export.errorRes ?: R.string.webnovel_txt_download_failed,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { webNovel.startTxtExport(bookKey) }) {
                                    Text(stringResource(R.string.myupdate_retry))
                                }
                                IconButton(onClick = { webNovel.clearTxtExport(bookKey) }) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.close),
                                    )
                                }
                            }
                        }
                    }

                    if (totalCount == 0) {
                        Text(
                            text = stringResource(
                                if (loading) {
                                    R.string.webnovel_detail_loading_toc
                                } else {
                                    R.string.webnovel_detail_toc_needed
                                },
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    downloadProgress?.let { prog ->
                        if (prog.status == DownloadStatus.RUNNING ||
                            prog.status == DownloadStatus.PAUSED ||
                            prog.status == DownloadStatus.FAILED
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                tonalElevation = 2.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = when (prog.status) {
                                                DownloadStatus.RUNNING -> stringResource(
                                                    R.string.webnovel_downloading_progress,
                                                    prog.completedCount,
                                                    prog.totalTarget,
                                                )
                                                DownloadStatus.PAUSED -> stringResource(
                                                    R.string.webnovel_download_paused,
                                                    prog.completedCount,
                                                    prog.totalTarget,
                                                )
                                                else -> stringResource(
                                                    R.string.webnovel_download_failed,
                                                    prog.completedCount,
                                                    prog.totalTarget,
                                                )
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (prog.status == DownloadStatus.RUNNING) {
                                            IconButton(onClick = { webNovel.downloader.pause(bookKey) }) {
                                                Icon(
                                                    Icons.Outlined.Pause,
                                                    contentDescription = stringResource(R.string.webnovel_pause),
                                                )
                                            }
                                        } else {
                                            IconButton(onClick = { webNovel.downloader.resume(bookKey) }) {
                                                Icon(
                                                    Icons.Outlined.PlayArrow,
                                                    contentDescription = stringResource(R.string.webnovel_resume),
                                                )
                                            }
                                            IconButton(onClick = { webNovel.downloader.clearStatus(bookKey) }) {
                                                Icon(
                                                    Icons.Outlined.Close,
                                                    contentDescription = stringResource(R.string.close),
                                                )
                                            }
                                        }
                                    }
                                    LinearProgressIndicator(
                                        progress = { prog.fraction },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    prog.errorMessage?.let {
                                        Text(
                                            text = stringResource(R.string.webnovel_download_error_hint),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (loading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    loadError?.let { err ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { refreshDetail() }) {
                                Text(stringResource(R.string.myupdate_retry))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = chapterFilter,
                            onValueChange = { chapterFilter = it },
                            placeholder = { Text(stringResource(R.string.webnovel_filter_chapters_hint)) },
                            singleLine = true,
                            trailingIcon = if (chapterFilter.isNotEmpty()) {
                                {
                                    IconButton(onClick = { chapterFilter = "" }) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = stringResource(R.string.webnovel_clear),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { reversedOrder = !reversedOrder }) {
                            Icon(
                                Icons.Outlined.SwapVert,
                                contentDescription = stringResource(R.string.webnovel_reverse_toc),
                            )
                        }
                    }
                }
                HorizontalDivider()
            }

            items(
                items = filteredChapters,
                key = { it.chapterIndex },
            ) { chapter ->
                val translatedChapterTitle = rememberTranslatedText(
                    webNovel = webNovel,
                    text = chapter.title,
                    sourceLang = sourceLang,
                    enabled = translateDisplay,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !openingReader) {
                            openChapterInReader(chapter.chapterIndex, chapter.title)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = translatedChapterTitle ?: chapter.title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = if (chapter.isDownloaded) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (translatedChapterTitle != null && translatedChapterTitle != chapter.title) {
                            Text(
                                text = chapter.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (chapter.isDownloaded) {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = stringResource(R.string.webnovel_cached_badge),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp)
            }
        }
    }
}

@Composable
internal fun SmallTagBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
