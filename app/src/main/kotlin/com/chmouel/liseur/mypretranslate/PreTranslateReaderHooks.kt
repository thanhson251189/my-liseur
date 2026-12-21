package com.chmouel.liseur.mypretranslate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.chmouel.liseur.mymoxhimt.PageTranslationSettingsSnapshot
import com.chmouel.liseur.reader.ResourceAddress
import com.chmouel.liseur.translate.PageTranslation
import com.chmouel.liseur.translate.PageTranslationState
import kotlinx.coroutines.flow.flowOf
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Fork hook (MY_CHANGES.md): the reader wiring for background
 * pre-translation, kept out of `ReaderScreen` so that composable stays under
 * the JVM's 64 KB method limit. Same effects, same keys as before.
 */
@Composable
internal fun PreTranslateReaderHooks(
    bookUrl: String?,
    publication: Publication,
    navigator: EpubNavigatorFragment?,
    pageTranslation: PageTranslation<Locator>?,
    reflowableText: Boolean,
    settings: PageTranslationSettingsSnapshot?,
) {
    val context = LocalContext.current
    val preTranslateController = remember {
        PreTranslate.get(context.applicationContext)
    }
    val preTranslateMode by preTranslateController.prefs.mode.collectAsStateWithLifecycle()
    val preTranslateAhead by preTranslateController.prefs.aheadChapters.collectAsStateWithLifecycle()
    val preTranslateOnDeviceOnly by preTranslateController.prefs.onDeviceOnly.collectAsStateWithLifecycle()
    val navLocator by remember(navigator) {
        navigator?.currentLocator ?: flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    val currentChapterIndex = remember(publication, navLocator) {
        val raw = navLocator?.href?.toString() ?: return@remember -1
        val currentHref = ResourceAddress.canonicalPath(raw) ?: raw
        publication.readingOrder.indexOfFirst { link ->
            val linkRaw = link.url().toString()
            (ResourceAddress.canonicalPath(linkRaw) ?: linkRaw) == currentHref
        }
    }
    val pageTranslationState by remember(pageTranslation) {
        pageTranslation?.state ?: flowOf(null)
    }.collectAsStateWithLifecycle(initialValue = null)
    val visiblePageBusyNow = pageTranslation != null &&
        (pageTranslationState == null || pageTranslationState == PageTranslationState.Translating)
    LaunchedEffect(visiblePageBusyNow) {
        preTranslateController.setVisiblePageBusy(visiblePageBusyNow)
    }
    // Fork fix: collectAsStateWithLifecycle stops at ON_STOP, so turning the screen
    // off while a page was Translating left visiblePageBusy stuck at true and the
    // whole-book foreground service waiting until the reader came back. Clear the
    // flag on stop and restore it from the live StateFlow when the reader returns.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, pageTranslation) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> preTranslateController.setVisiblePageBusy(false)
                Lifecycle.Event.ON_START -> {
                    val state = pageTranslation?.state?.value
                    preTranslateController.setVisiblePageBusy(
                        pageTranslation != null &&
                            (state == null || state == PageTranslationState.Translating),
                    )
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val preTranslateIdentity = preTranslateIdentityKey(settings)
    LaunchedEffect(
        pageTranslation,
        reflowableText,
        bookUrl,
        currentChapterIndex,
        preTranslateMode,
        preTranslateAhead,
        preTranslateOnDeviceOnly,
        preTranslateIdentity,
    ) {
        val run = pageTranslation
        val bookId = bookUrl
        val identity = preTranslateIdentity ?: return@LaunchedEffect
        if (
            run != null &&
            reflowableText &&
            bookId != null &&
            currentChapterIndex >= 0 &&
            shouldAutoPreTranslate(
                mode = preTranslateMode,
                onDeviceOnly = preTranslateOnDeviceOnly,
                destination = run.translator.destination,
            )
        ) {
            preTranslateController.syncReaderWindow(
                bookUrl = bookId,
                bookTitle = publication.metadata.title,
                publication = publication,
                currentChapterIndex = currentChapterIndex,
                source = run.translator.source,
                target = run.translator.target,
                mode = preTranslateMode,
                aheadChapters = preTranslateAhead,
                identityKey = identity,
            )
        } else {
            preTranslateController.stopAheadForBook(bookId)
        }
    }
    val activity = context.findActivity()
    DisposableEffect(bookUrl) {
        onDispose {
            if (activity?.isChangingConfigurations != true) {
                preTranslateController.setVisiblePageBusy(false)
                preTranslateController.stopAheadForBook(bookUrl)
            }
        }
    }
}
