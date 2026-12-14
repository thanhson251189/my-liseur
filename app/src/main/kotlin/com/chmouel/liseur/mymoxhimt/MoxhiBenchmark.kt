package com.chmouel.liseur.mymoxhimt

import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.chmouel.liseur.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One timed run of every downloaded model set over the same sentences, so the
 * picker can state what each set costs on THIS phone rather than a guess from
 * the maintainer's desk: milliseconds per sentence alone, the same with the
 * sentence before it, and the megabytes the set occupies on disk.
 *
 * The sentences are fixed — and Chinese, the only source this feature
 * translates — which is what makes sets comparable to each other and a rerun
 * after a model change comparable over time. Nothing here touches the saved
 * sentence cache: [MoxhiTranslationService.translateWith] is the raw model call,
 * and every run holds the service's inference lock, so two model sessions never
 * work at once and a measurement never overlaps a reader's own translation.
 */
internal object MoxhiBenchmark {
    /**
     * Ordinary web-novel sentences, short to long, quotes included, then four
     * deliberately hard ones: long, clause-chained, quote-heavy, name-heavy. The
     * short block measures speed; the hard block is where a small model starts
     * repeating itself or drifting, so a decoding change is judged on it.
     *
     * The last three of the short block are one run of the story: a name, a
     * sentence that keeps its subject, then the same sentence with the subject
     * dropped — the case the context window exists for, so the log shows the two
     * answers side by side. Order is load-bearing: keep them adjacent.
     */
    val SENTENCES = listOf(
        "他抬起头，看见月光下的剑冢。",
        "林昭推门而入，屋里空无一人。",
        "山风呼啸，吹得衣袍猎猎作响。",
        "苏婉儿笑了笑，转身离开了房间。",
        "远处传来一阵钟声，悠扬而沉重。",
        "“你确定要进去？那里头可没有回头路。”",
        "叶尘从储物袋中取出一枚丹药，递到她面前。",
        "月光如水，洒在庭院的青石板上，宛如一层薄霜。",
        "老者叹了口气，缓缓转身，消失在漫天风雪之中。",
        "叶尘闻言，眉头微微皱起。",
        "沉吟片刻，他缓缓开口说道：“此事需要从长计议。”",
        "沉吟片刻，缓缓开口说道：“此事需要从长计议。”",
        "他深吸一口气，运转体内残余的灵力，将长剑横在身前，一步一步向着那尊散发着滔天妖气的虎妖走去，每一步都像是踩在众人的心尖上。",
        "“你疯了！”沈青竹脸色煞白，声音都在颤抖，“那可是筑基期的妖兽，我们两个加在一起都不够它塞牙缝的，现在不跑，等死吗？”",
        "叶尘没有回答，只是缓缓抬起手，指尖凝出一缕青色的剑芒，剑芒虽小，却在这一瞬间让整片竹林都安静了下来，连风都不敢再吹。",
        "老者背过身去，声音里听不出喜怒：“你既已入了这门，从前的恩怨便与我无关，往后是好是坏，全凭你自己的造化。”",
        // One sentence with a Latin word in it: the sets pass such words through, and
        // it is the only way a term added from a keyboard can be seen working end to end.
        "他拿出iPhone拍了一张照片，然后把手机递给了她。",
    )

    /** One set's numbers, as the row reports them. */
    data class Result(
        val set: MoxhiModelSet,
        /** Middle sentence time with the sentence alone: what reading a page costs today. */
        val aloneMs: Long,
        /** Middle sentence time with the sentence before it in the same run. */
        val jointMs: Long,
        /** What the set occupies on this phone, in megabytes. */
        val diskMb: Int,
        /** Sentences whose joint answer equalled the alone answer: the split was refused. */
        val misplits: Int,
    )

    /**
     * What the models cost on one reference phone: Samsung SM-G991B (Galaxy S21,
     * Exynos 2100, Android 15), dev build 0.37.0-fork.3, median per sentence — the
     * sentence alone, then the same with the sentence before it. Two full passes
     * thirteen minutes apart agreed within three percent, so the picker's lines quote
     * one rounded number each.
     *
     * They were measured on the list before the last sample was added; that one is a
     * short sentence, so the medians stand. Rerun the speed test — and these numbers —
     * after any model, decoding or repair change, and let the phone cool between runs:
     * a fourth run back to back read a third slower than the first.
     *
     * [every set has an entry][MEASURED] is tested, so a new set cannot be added
     * to the picker without measuring it first.
     */
    val MEASURED = mapOf(
        MoxhiModelSet.MOXHI60 to (1996L to 4750L),
        MoxhiModelSet.MOXHI30 to (4248L to 7182L),
        MoxhiModelSet.HACHIMI30 to (3233L to 5011L),
        MoxhiModelSet.HACHIMI60 to (2909L to 4560L),
    )
}

/**
 * Times [MoxhiBenchmark.SENTENCES] through every downloaded set, one result per
 * set in the picker's order. [onProgress] sees (sentences done, sentences to do)
 * so the row can draw a bar. Throws what the model throws.
 */
internal suspend fun runMoxhiBenchmark(
    service: MoxhiTranslationService,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): List<MoxhiBenchmark.Result> = withContext(Dispatchers.IO) {
    val sets = service.downloadedSets()
    val samples = MoxhiBenchmark.SENTENCES
    val total = sets.size * (samples.size * 2 - 1).coerceAtLeast(0)
    var done = 0
    sets.map { set ->
        service.withModelSession(set) { translate ->
            // Opening a graph costs seconds; warm the set on its first sentence so what
            // is measured is sentence work, not the model being read off storage.
            translate(samples.first(), null)
            val alone = mutableListOf<Long>()
            val joint = mutableListOf<Long>()
            var misplits = 0
            samples.forEachIndexed { at, sentence ->
                val beganAlone = System.nanoTime()
                val answer = translate(sentence, null)
                alone += (System.nanoTime() - beganAlone) / 1_000_000
                onProgress(++done, total)

                val prev = samples.getOrNull(at - 1)
                if (prev != null) {
                    val beganJoint = System.nanoTime()
                    val withContext = translate(sentence, prev)
                    joint += (System.nanoTime() - beganJoint) / 1_000_000
                    // An alone run is deterministic, so an identical joint answer when a
                    // previous sentence was passed means the model refused the window.
                    if (withContext == answer) misplits++
                    Log.i("moxhi-bench", "set=${set.name} at=$at alone=[$answer] joint=[$withContext]")
                    onProgress(++done, total)
                } else {
                    Log.i("moxhi-bench", "set=${set.name} at=$at alone=[$answer]")
                }
            }
            // Memory is deliberately not measured here: the native heap's high-water mark
            // is process-wide and the first set loads before anything is compared, so a
            // per-model figure from it reads 0 for every set but the first. What a set
            // costs in memory is its own file size, which is exact.
            val result = MoxhiBenchmark.Result(set, alone.median(), joint.median(), (service.storeFor(set).downloadedBytes() / (1024L * 1024L)).toInt(), misplits)
            Log.i("moxhi-bench", "set=${set.name} aloneMs=${result.aloneMs} jointMs=${result.jointMs} diskMb=${result.diskMb} misplits=${result.misplits}")
            result
        }
    }
}

/** Progress and outcome of the benchmark run, held on [MoxhiTranslationService] across rotations. */
internal sealed interface MoxhiBenchmarkState {
    data object Idle : MoxhiBenchmarkState
    data class Running(val done: Int, val total: Int) : MoxhiBenchmarkState
    data class Done(val results: List<MoxhiBenchmark.Result>) : MoxhiBenchmarkState
    data object Failed : MoxhiBenchmarkState
}

/** The settings row's dialog: a progress line while it runs, then one line per set. */
@Composable
internal fun MoxhiBenchmarkDialog(service: MoxhiTranslationService, onDismiss: () -> Unit) {
    val state by service.benchmarkState.collectAsState()
    val isRunning = state is MoxhiBenchmarkState.Idle || state is MoxhiBenchmarkState.Running
    val view = LocalView.current
    DisposableEffect(view, isRunning) {
        val prev = view.keepScreenOn
        if (isRunning) view.keepScreenOn = true
        onDispose { view.keepScreenOn = prev }
    }
    LaunchedEffect(Unit) {
        service.startBenchmark()
    }
    val closeDialog = {
        service.stopBenchmark()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = { if (!isRunning) closeDialog() },
        properties = DialogProperties(dismissOnClickOutside = !isRunning),
        title = { Text(stringResource(R.string.moxhi_benchmark_title)) },
        text = {
            Column(Modifier.padding(top = 8.dp).verticalScroll(rememberScrollState())) {
                when (val current = state) {
                    MoxhiBenchmarkState.Failed -> Text(
                        stringResource(R.string.moxhi_benchmark_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    MoxhiBenchmarkState.Idle, is MoxhiBenchmarkState.Running -> {
                        val running = current as? MoxhiBenchmarkState.Running
                        val done = running?.done ?: 0
                        val total = running?.total ?: 0
                        if (total > 0) {
                            LinearProgressIndicator(
                                progress = { (done.toFloat() / total).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                stringResource(R.string.moxhi_benchmark_running, done, total),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                stringResource(R.string.translation_loading),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                    is MoxhiBenchmarkState.Done -> current.results.forEach { result ->
                        Text(
                            text = stringResource(
                                R.string.moxhi_benchmark_result,
                                stringResource(moxhiBrandRes(result.set)),
                                result.aloneMs,
                                result.jointMs,
                                result.diskMb,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = closeDialog) {
                Text(stringResource(if (isRunning) R.string.cancel else R.string.close))
            }
        },
    )
}

/** The middle of the timings: one honest number for a dozen of them. */
private fun List<Long>.median(): Long = sorted().let {
    if (it.isEmpty()) 0L else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2
}
