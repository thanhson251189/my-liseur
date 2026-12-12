package com.chmouel.liseur.mymoxhimt

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Runs the downloaded encoder/decoder pair, one sentence at a time.
 *
 * Decoding is the author's prescribed beam search (4 beams), recomputing
 * the decoder from the start on every token (`use_cache_branch` off):
 * the model's cached branch is unusable as exported, and this model is
 * small enough that the recompute is cheap next to the encoder. The
 * empty past tensors only satisfy the graph's required inputs; the off
 * branch ignores their values.
 *
 * [translate] blocks and is serialized: a phone translating a page
 * sentence by sentence should never run two FP32 sessions at once.
 * Call it from a background thread.
 */
internal class MoxhiOnnxTranslator private constructor(
    private val env: OrtEnvironment,
    private val options: OrtSession.SessionOptions,
    private val encoder: OrtSession,
    private val decoder: OrtSession,
    private val tokenizer: MoxhiTokenizer,
    private val config: MoxhiConfig,
    private val maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS,
) : Closeable {
    private val lock = Any()

    fun translate(text: String): String = synchronized(lock) {
        val sourceIds = boundToPositions(tokenizer.encode(text), config.maxPositionEmbeddings, config.eosId)
        val attentionIds = LongArray(sourceIds.size) { 1L }
        val sourceTensor = OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(sourceIds.map { it.toLong() }.toLongArray()),
            longArrayOf(1, sourceIds.size.toLong()),
        )
        val attentionTensor = OnnxTensor.createTensor(
            env,
            LongBuffer.wrap(attentionIds),
            longArrayOf(1, attentionIds.size.toLong()),
        )
        val pastTensors = mutableListOf<OnnxTensor>()
        val cacheFlag = OnnxTensor.createTensor(
            env,
            ByteBuffer.allocate(1),
            longArrayOf(1),
            OnnxJavaType.BOOL,
        )
        pastTensors.add(cacheFlag)
        try {
            for (name in pastInputNames(config.decoderLayers)) {
                val isEncoderPast = ".encoder." in name
                val length = if (isEncoderPast) sourceIds.size else 0
                val shape = longArrayOf(1, config.decoderHeads.toLong(), length.toLong(), config.headDim.toLong())
                pastTensors.add(
                    OnnxTensor.createTensor(
                        env,
                        FloatBuffer.allocate(config.decoderHeads * length * config.headDim),
                        shape,
                    ),
                )
            }
            val encoderResult = encoder.run(
                mapOf("input_ids" to sourceTensor, "attention_mask" to attentionTensor),
            )
            try {
                val hiddenStates = encoderResult.get(0) as OnnxTensor
                fun logitsFor(prefix: List<Int>): FloatArray {
                    val stepTensor = OnnxTensor.createTensor(
                        env,
                        LongBuffer.wrap(prefix.map { it.toLong() }.toLongArray()),
                        longArrayOf(1, prefix.size.toLong()),
                    )
                    try {
                        val inputs = mutableMapOf<String, OnnxTensor>(
                            "input_ids" to stepTensor,
                            "encoder_hidden_states" to hiddenStates,
                            "encoder_attention_mask" to attentionTensor,
                            "use_cache_branch" to cacheFlag,
                        )
                        pastInputNames(config.decoderLayers).forEachIndexed { index, name ->
                            inputs[name] = pastTensors[index + 1]
                        }
                        return decoder.run(inputs).use { result ->
                            val logits = result.get(0) as OnnxTensor
                            val buffer = logits.floatBuffer
                            val start = (prefix.size - 1) * config.vocabSize
                            FloatArray(config.vocabSize) { buffer.get(start + it) }
                        }
                    } finally {
                        stepTensor.close()
                    }
                }
                var live = listOf(MoxhiBeam(emptyList(), 0f))
                val finished = mutableListOf<MoxhiBeam>()
                var steps = 0
                while (live.isNotEmpty() && steps < maxNewTokens && finished.size < BEAM_WIDTH) {
                    steps++
                    val logitsPerBeam = live.map { beam ->
                        logitsFor(listOf(config.decoderStartId) + beam.tokens)
                    }
                    val (nextLive, justFinished) =
                        MoxhiBeamSearch.expand(live, logitsPerBeam, BEAM_WIDTH, config.eosId)
                    finished.addAll(justFinished)
                    live = nextLive
                }
                val best = MoxhiBeamSearch.best(finished + live)
                tokenizer.decode(best?.tokens.orEmpty())
            } finally {
                encoderResult.close()
            }
        } finally {
            sourceTensor.close()
            attentionTensor.close()
            pastTensors.forEach { it.close() }
        }
    }

    override fun close() {
        encoder.close()
        decoder.close()
        // Session options must outlive the sessions made with them.
        options.close()
    }

    companion object {
        const val DEFAULT_MAX_NEW_TOKENS = 128
        const val BEAM_WIDTH = 4

        fun open(
            encoderFile: File,
            decoderFile: File,
            tokenizer: MoxhiTokenizer,
            config: MoxhiConfig,
            maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS,
        ): MoxhiOnnxTranslator {
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions()
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            return MoxhiOnnxTranslator(
                env = env,
                options = options,
                encoder = env.createSession(encoderFile.absolutePath, options),
                decoder = env.createSession(decoderFile.absolutePath, options),
                tokenizer = tokenizer,
                config = config,
                maxNewTokens = maxNewTokens,
            )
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
    }
}
