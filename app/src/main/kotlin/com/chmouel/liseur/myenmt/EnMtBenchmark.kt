package com.chmouel.liseur.myenmt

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
 * Timed run of each downloaded OPUS-MT pair over fixed sentences, measuring
 * median ms/sentence alone, with the previous sentence, and disk usage on this phone.
 */
internal object EnMtBenchmark {
    val ZH_SENTENCES = listOf(
        "他抬起头，看见月光下的剑冢。",
        "林昭推门而入，屋里空无一人。",
        "山风呼啸，吹得衣袍猎猎作响。",
        "苏婉儿笑了笑，转身离开了房间。",
        "“你确定要进去？那里头可没有回头路。”",
        "叶尘闻言，眉头微微皱起。",
        "沉吟片刻，缓缓开口说道：“此事需要从长计议。”",
        "他拿出iPhone拍了一张照片，然后把手机递给了她。",
    )

    val VI_SENTENCES = listOf(
        "Hắn ngẩng đầu lên, nhìn thấy Kiếm Trủng dưới ánh trăng.",
        "Anh ấy mở cửa bước vào phòng, nhưng bên trong không có ai cả.",
        "Gió núi gào thét, thổi tà áo bay phần phật.",
        "Cô gái mỉm cười và nói: “Cảm ơn anh rất nhiều.”",
        "“Anh chắc chắn muốn vào đó sao? Bên trong không có đường quay lại đâu.”",
        "Minh nghe vậy, lông mày khẽ nhíu lại.",
        "Trầm ngâm giây lát, chậm rãi mở lời: “Chuyện này e rằng không đơn giản như vậy.”",
        "Anh ấy rút chiếc iPhone ra chụp một tấm ảnh rồi đưa điện thoại cho cô.",
    )

    fun sentencesFor(pair: EnMtPair): List<String> = when (pair) {
        EnMtPair.ZH_EN -> ZH_SENTENCES
        EnMtPair.VI_EN -> VI_SENTENCES
    }

    data class Result(
        val pair: EnMtPair,
        val aloneMs: Long,
        val jointMs: Long,
        val diskMb: Int,
        val misplits: Int,
    )
}

internal suspend fun runEnMtBenchmark(
    service: EnMtTranslationService,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): List<EnMtBenchmark.Result> = withContext(Dispatchers.IO) {
    val pairs = service.downloadedPairs()
    val total = pairs.sumOf { pair -> (EnMtBenchmark.sentencesFor(pair).size * 2 - 1).coerceAtLeast(0) }
    var done = 0
    pairs.map { pair ->
        val samples = EnMtBenchmark.sentencesFor(pair)
        service.withModelSession(pair) { translate ->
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
                    if (withContext == answer) misplits++
                    Log.i("myenmt-bench", "pair=${pair.name} at=$at alone=[$answer] joint=[$withContext]")
                    onProgress(++done, total)
                }
            }
            val diskMb = (service.storeFor(pair).downloadedBytes() / (1024L * 1024L)).toInt()
            val result = EnMtBenchmark.Result(pair, alone.median(), joint.median(), diskMb, misplits)
            Log.i("myenmt-bench", "pair=${pair.name} aloneMs=${result.aloneMs} jointMs=${result.jointMs} diskMb=${result.diskMb} misplits=${result.misplits}")
            result
        }
    }
}

internal sealed interface EnMtBenchmarkState {
    data object Idle : EnMtBenchmarkState
    data class Running(val done: Int, val total: Int) : EnMtBenchmarkState
    data class Done(val results: List<EnMtBenchmark.Result>) : EnMtBenchmarkState
    data object Failed : EnMtBenchmarkState
}

@Composable
internal fun EnMtBenchmarkDialog(service: EnMtTranslationService, onDismiss: () -> Unit) {
    val state by service.benchmarkState.collectAsState()
    val isRunning = state is EnMtBenchmarkState.Idle || state is EnMtBenchmarkState.Running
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
                    EnMtBenchmarkState.Failed -> Text(
                        stringResource(R.string.moxhi_benchmark_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    EnMtBenchmarkState.Idle, is EnMtBenchmarkState.Running -> {
                        val running = current as? EnMtBenchmarkState.Running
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
                    is EnMtBenchmarkState.Done -> current.results.forEach { result ->
                        Text(
                            text = stringResource(
                                R.string.moxhi_benchmark_result,
                                stringResource(enMtPairBrandRes(result.pair)),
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

private fun List<Long>.median(): Long = sorted().let {
    if (it.isEmpty()) 0L else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2
}
