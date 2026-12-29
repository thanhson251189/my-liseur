package com.chmouel.liseur.mymoxhimt

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.os.Debug
import android.util.Log
import com.chmouel.liseur.BuildConfig
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.ShortBuffer
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * Runs the downloaded encoder/decoder pair, one sentence at a time, with the
 * sentences before it in front when the caller passes them and they fit (see
 * [translate] and [MoxhiContext]).
 *
 * Two export families are supported, told apart by what the decoder
 * graph asks for:
 *
 * - Merged (transformers.js style, MoxhiMT-30/60 and HachimiMT-30): one
 *   decoder graph with a `use_cache_branch` flag and `past_key_values`
 *   inputs. The fork keeps the branch off and recomputes the decoder
 *   from the start on every token: the cache branch of the MoxhiMT-30
 *   export was measured to answer wrong on PC, and these models are
 *   small enough that the recompute is cheap next to the encoder. The
 *   empty past tensors only satisfy the graph's required inputs.
 * - Split (DungxND style, HachimiMT-60-QT): a `decoder_model.onnx` that
 *   takes a plain prefix with no cache inputs, plus its own trimmed
 *   output vocabulary ([keepIds] maps its logits back to real token
 *   ids, per the repo's `trim_meta.json`).
 *
 * [translate] blocks and is serialized: a phone translating a page
 * sentence by sentence should never run two model sessions at once.
 * Call it from a background thread.
 */
internal class MoxhiOnnxTranslator private constructor(
    private val env: OrtEnvironment,
    private val options: OrtSession.SessionOptions,
    private val encoder: OrtSession,
    private val decoder: OrtSession,
    private val tokenizer: OnnxSeq2SeqTokenizer,
    private val config: MoxhiConfig,
    private val maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS,
    /** Beams kept per step; 1 is plain greedy (what HachimiMT-60-QT needs). */
    private val beamWidth: Int = BEAM_WIDTH,
    /** Which set this session runs, for the per-sentence log only. */
    private val setLabel: String = "",
    /**
     * Decoder logit column `i` stands for model vocabulary id
     * `keepIds[i]`; null means the graph emits the full vocabulary and
     * columns already are ids.
     */
    private val keepIds: IntArray? = null,
    /** Output column indices forced to -Infinity (e.g. OPUS-MT `<pad>`). */
    private val bannedIds: IntArray = intArrayOf(),
    /** Exponent applied to `(length + 1)` when scoring finished beams. */
    private val lengthPenalty: Float = MoxhiBeam.DEFAULT_LENGTH_PENALTY,
) : Closeable {
    private val lock = Any()

    private val cacheBranch = decoder.inputNames.contains("use_cache_branch")
    private val wantsEncoderMask = decoder.inputNames.contains("encoder_attention_mask")
    private val wantsDecoderMask = decoder.inputNames.contains("decoder_attention_mask")

    /** Split exports (HachimiMT-60-QT) name the prefix input explicitly. */
    private val stepInputName =
        if (decoder.inputNames.contains("decoder_input_ids")) "decoder_input_ids" else "input_ids"

    /** Beam scores index the decoder's output columns, trimmed or full. */
    private val logitsWidth = keepIds?.size ?: config.vocabSize
    private val outputEosId: Int = keepIds?.let { ids ->
        val at = ids.indexOf(config.eosId)
        require(at >= 0) { "trim_meta keep_ids do not contain the eos token" }
        at
    } ?: config.eosId

    /**
     * [text] in Vietnamese. When [context] carries the sentences before it and
     * they fit the model's own window, they go in front of the passage and the
     * answer is split again to keep only the passage's sentence — how a Chinese
     * subject dropped mid-paragraph gets read right. A reply that will not
     * split that way is the model refusing the joint input, and the sentence is
     * then translated alone.
     */
    fun translate(
        text: String,
        context: String? = null,
        isCancelled: () -> Boolean = { false },
    ): String = synchronized(lock) {
        if (isCancelled()) throw CancellationException("Moxhi translation cancelled")
        val started = System.nanoTime()
        val passage = boundToPositions(tokenizer.encode(text), config.maxPositionEmbeddings, config.eosId)
        jointSource(context, passage)?.let { joint ->
            val answer = MoxhiContext.tail(tokenizer.decode(run(joint.ids, isCancelled)), joint.parts)
            if (answer != null) {
                logSentence(started, passage.size, joint.parts - 1, joint = true)
                return answer
            }
        }
        val alone = tokenizer.decode(run(passage, isCancelled))
        logSentence(started, passage.size, ctx = 0, joint = context?.isNotBlank() == true)
        alone
    }

    private fun logSentence(startedNs: Long, src: Int, ctx: Int, joint: Boolean) {
        val elapsed = (System.nanoTime() - startedNs) / 1_000_000
        if (BuildConfig.DEBUG) {
            Log.i("moxhi-run", "set=$setLabel ms=$elapsed src=$src ctx=$ctx joint=$joint rssKb=${Debug.getPss()}")
        } else {
            Log.i("moxhi-run", "set=$setLabel ms=$elapsed src=$src ctx=$ctx joint=$joint")
        }
    }

    /**
     * The source ids with as many of [context]'s LATEST sentences in front of
     * [passage] as the model's positions allow, and the sentence count its
     * answer must split into. Null when no whole sentence fits: a tail of a
     * sentence would teach the model nothing about the one asked for.
     */
    private fun jointSource(context: String?, passage: List<Int>): Joint? {
        if (context.isNullOrBlank()) return null
        var budget = config.maxPositionEmbeddings - passage.size - MoxhiContext.RESERVE
        val kept = ArrayDeque<List<Int>>()
        for (sentence in MoxhiContext.sentences(context).asReversed()) {
            val encoded = tokenizer.encode(sentence, addEos = false)
            if (encoded.size > budget) break
            kept.addFirst(encoded)
            budget -= encoded.size
        }
        if (kept.isEmpty()) return null
        // The passage already ends with eos, and its own tokens must survive:
        // a source cut at the cap loses the answer's subject instead of its echo.
        val ids = ArrayList<Int>(kept.sumOf { it.size } + passage.size)
        for (chunk in kept) ids.addAll(chunk)
        ids.addAll(passage)
        return Joint(ids, kept.size + 1)
    }

    private class Joint(val ids: List<Int>, val parts: Int)

    /** [sourceIds] through the encoder and the beam; the generated ids. Call holding [lock]. */
    private fun run(sourceIds: List<Int>, isCancelled: () -> Boolean): List<Int> {
        if (isCancelled()) throw CancellationException("Moxhi translation cancelled")
        var sourceTensor: OnnxTensor? = null
        var attentionTensor: OnnxTensor? = null
        val pastTensors = mutableListOf<OnnxTensor>()
        return try {
            val attentionIds = LongArray(sourceIds.size) { 1L }
            val src = longTensor(sourceIds.map { it.toLong() }).also { sourceTensor = it }
            val attn = longTensor(attentionIds.toList()).also { attentionTensor = it }
            val cacheFlag: OnnxTensor?
            if (cacheBranch) {
                cacheFlag = OnnxTensor.createTensor(env, ByteBuffer.allocate(1), longArrayOf(1), OnnxJavaType.BOOL)
                pastTensors.add(cacheFlag)
                for (name in pastInputNames(config.decoderLayers)) {
                    val isEncoderPast = ".encoder." in name
                    val length = if (isEncoderPast) sourceIds.size else 0
                    val shape = longArrayOf(1, config.decoderHeads.toLong(), length.toLong(), config.headDim.toLong())
                    // Trimmed fp16 exports declare their cache dtype; a float32
                    // buffer would be refused at run time.
                    val type = (decoder.inputInfo.getValue(name).info as TensorInfo).type
                    val cells = config.decoderHeads * length * config.headDim
                    pastTensors.add(
                        if (type == OnnxJavaType.FLOAT16 || type == OnnxJavaType.BFLOAT16) {
                            OnnxTensor.createTensor(env, ShortBuffer.allocate(cells), shape, type)
                        } else {
                            OnnxTensor.createTensor(env, FloatBuffer.allocate(cells), shape)
                        },
                    )
                }
            } else {
                cacheFlag = null
            }
            val encoderResult = encoder.run(
                mapOf("input_ids" to src, "attention_mask" to attn),
            )
            try {
                val hiddenStates = encoderResult.get(0) as OnnxTensor
                fun logitsFor(prefix: List<Int>): FloatArray {
                    var stepTensor: OnnxTensor? = null
                    var decoderMask: OnnxTensor? = null
                    return try {
                        val step = longTensor(prefix.map { it.toLong() }).also { stepTensor = it }
                        val inputs = mutableMapOf<String, OnnxTensor>(
                            stepInputName to step,
                            "encoder_hidden_states" to hiddenStates,
                        )
                        if (wantsEncoderMask) inputs["encoder_attention_mask"] = attn
                        if (wantsDecoderMask) {
                            val mask = longTensor(prefix.map { 1L }).also { decoderMask = it }
                            inputs["decoder_attention_mask"] = mask
                        }
                        if (cacheFlag != null) inputs["use_cache_branch"] = cacheFlag
                        pastInputNames(config.decoderLayers).forEachIndexed { index, name ->
                            if (index + 1 < pastTensors.size) inputs[name] = pastTensors[index + 1]
                        }
                        decoder.run(inputs).use { result ->
                            val logits = result.get(0) as OnnxTensor
                            val width = logitsWidth
                            // Full-prefix graphs answer one row per input
                            // token; take the row for the last one.
                            val row = when (logits.info.type) {
                                OnnxJavaType.FLOAT16 -> {
                                    val buffer = logits.shortBuffer
                                    val rows = (buffer.limit() / width).coerceAtLeast(1)
                                    val start = (rows - 1) * width
                                    FloatArray(width) { halfToFloat(buffer.get(start + it).toInt() and 0xFFFF) }
                                }
                                OnnxJavaType.BFLOAT16 -> {
                                    val buffer = logits.shortBuffer
                                    val rows = (buffer.limit() / width).coerceAtLeast(1)
                                    val start = (rows - 1) * width
                                    FloatArray(width) { bfloatToFloat(buffer.get(start + it).toInt() and 0xFFFF) }
                                }
                                else -> {
                                    val buffer = logits.floatBuffer
                                    val rows = (buffer.limit() / width).coerceAtLeast(1)
                                    val start = (rows - 1) * width
                                    FloatArray(width) { buffer.get(start + it) }
                                }
                            }
                            for (id in bannedIds) {
                                if (id in row.indices) row[id] = Float.NEGATIVE_INFINITY
                            }
                            row
                        }
                    } finally {
                        decoderMask?.close()
                        stepTensor?.close()
                    }
                }
                var live = listOf(MoxhiBeam(emptyList(), 0f))
                val finished = mutableListOf<MoxhiBeam>()
                var steps = 0
                // beamWidth == 1 is plain greedy: the app's count-based stop
                // ("4 finished hypotheses") never triggers, and every wider
                // search let this model's repeat tails win the length-
                // normalised pick (reproduced on PC). Greedy stops at the
                // first finished hypothesis.
                while (live.isNotEmpty() && steps < maxNewTokens && finished.size < beamWidth) {
                    if (isCancelled()) throw CancellationException("Moxhi translation cancelled")
                    steps++
                    val logitsPerBeam = live.map { beam ->
                        // keepIds trims only the OUTPUT side; the decoder's
                        // own input embeddings are the full vocabulary, so
                        // the next-step prefix feeds real token ids, never
                        // trimmed column indices.
                        logitsFor(listOf(config.decoderStartId) + beam.tokens.map { keepIds?.get(it) ?: it })
                    }
                    val (nextLive, justFinished) =
                        MoxhiBeamSearch.expand(live, logitsPerBeam, beamWidth, outputEosId)
                    finished.addAll(justFinished)
                    if (beamWidth == 1 && finished.isNotEmpty()) break
                    live = nextLive
                }
                val best = MoxhiBeamSearch.best(finished.ifEmpty { live }, lengthPenalty)
                best?.tokens?.map { keepIds?.get(it) ?: it }.orEmpty()
            } finally {
                encoderResult.close()
            }
        } finally {
            sourceTensor?.close()
            attentionTensor?.close()
            pastTensors.forEach { it.close() }
        }
    }

    private fun longTensor(values: List<Long>): OnnxTensor =
        OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(values.toLongArray()),
            longArrayOf(1, values.size.toLong()),
        )

    override fun close() {
        synchronized(lock) {
            // Under the same lock as translate: a close never pulls the sessions
            // out from under a sentence in flight, which ONNX answers in native code.
            runCatching { encoder.close() }
            runCatching { decoder.close() }
            // Session options must outlive the sessions made with them.
            runCatching { options.close() }
        }
    }

    companion object {
        const val DEFAULT_MAX_NEW_TOKENS = 128
        const val BEAM_WIDTH = 4

        /** The `keep_ids` table of a trimmed export's `trim_meta.json`. */
        internal fun keepIdsFrom(json: String): IntArray {
            val ids = JSONObject(json).getJSONArray("keep_ids")
            return IntArray(ids.length()) { ids.getInt(it) }
        }

        fun open(
            encoderFile: File,
            decoderFile: File,
            tokenizer: OnnxSeq2SeqTokenizer,
            config: MoxhiConfig,
            maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS,
            keepIds: IntArray? = null,
            beamWidth: Int = BEAM_WIDTH,
            setLabel: String = "",
            bannedIds: IntArray = intArrayOf(),
            lengthPenalty: Float = MoxhiBeam.DEFAULT_LENGTH_PENALTY,
        ): MoxhiOnnxTranslator {
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions()
            var encoder: OrtSession? = null
            var decoder: OrtSession? = null
            return try {
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                encoder = env.createSession(encoderFile.absolutePath, options)
                decoder = env.createSession(decoderFile.absolutePath, options)
                MoxhiOnnxTranslator(
                    env = env,
                    options = options,
                    encoder = encoder,
                    decoder = decoder,
                    tokenizer = tokenizer,
                    config = config,
                    maxNewTokens = maxNewTokens,
                    keepIds = keepIds,
                    beamWidth = beamWidth,
                    setLabel = setLabel,
                    bannedIds = bannedIds,
                    lengthPenalty = lengthPenalty,
                )
            } catch (t: Throwable) {
                runCatching { decoder?.close() }
                runCatching { encoder?.close() }
                runCatching { options.close() }
                throw t
            }
        }

        /** The decoder's required past inputs, in graph order, for [layers] decoder layers. */
        internal fun pastInputNames(layers: Int): List<String> =
            (0 until layers).flatMap { layer ->
                listOf(
                    "past_key_values.$layer.decoder.key",
                    "past_key_values.$layer.decoder.value",
                    "past_key_values.$layer.encoder.key",
                    "past_key_values.$layer.encoder.value",
                )
            }

        /** Keeps a source inside the model's learned positions, ending with eos. */
        internal fun boundToPositions(ids: List<Int>, maxPositions: Int, eosId: Int): List<Int> =
            if (ids.size <= maxPositions) ids else ids.take(maxPositions - 1) + eosId

        /** IEEE 754 half precision to float; subnormals and inf/NaN included. */
        internal fun halfToFloat(h: Int): Float {
            val sign = (h ushr 15) and 1
            val exponent = (h ushr 10) and 0x1F
            val mantissa = h and 0x3FF
            val value = when (exponent) {
                0 -> mantissa * 5.9604645e-8f
                31 -> if (mantissa == 0) Float.POSITIVE_INFINITY else Float.NaN
                else -> java.lang.Float.intBitsToFloat(((exponent - 15 + 127) shl 23) or (mantissa shl 13))
            }
            return if (sign == 1) -value else value
        }

        internal fun bfloatToFloat(b: Int): Float =
            java.lang.Float.intBitsToFloat((b and 0xFFFF) shl 16)
    }
}
