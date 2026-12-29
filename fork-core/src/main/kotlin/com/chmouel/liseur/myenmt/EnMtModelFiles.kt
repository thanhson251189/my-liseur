package com.chmouel.liseur.myenmt

import com.chmouel.liseur.mymoxhimt.MoxhiModelFile

/**
 * One downloadable OPUS-MT model pair translating into English.
 * Both models run on the existing ONNX Runtime dependency and are licensed
 * CC-BY-4.0 (Helsinki-NLP), keeping both `play` and `foss` flavors FOSS-clean.
 */
enum class EnMtPair(
    val folder: String,
    val sourceLang: String,
    val repo: String,
    val revision: String,
    val beamWidth: Int,
    val lengthPenalty: Float,
    val gen: Int,
) {
    /** `Xenova/opus-mt-zh-en` (~177 MB): int8 encoder + fp16 decoder. */
    ZH_EN(
        folder = "zh-en",
        sourceLang = "zh",
        repo = "Xenova/opus-mt-zh-en",
        revision = "39d480d52a9ea3065a1f117adfe4dbc55de10e6f",
        beamWidth = 4,
        lengthPenalty = 1.0f,
        gen = 3,
    ),

    /** `onnx-community/opus-mt-vi-en` (~159 MB): int8 encoder + fp16 decoder. */
    VI_EN(
        folder = "vi-en",
        sourceLang = "vi",
        repo = "onnx-community/opus-mt-vi-en",
        revision = "8906a4814585fa66e2f9b7f98b277865a51aa626",
        beamWidth = 4,
        lengthPenalty = 1.0f,
        gen = 3,
    ),
}

object EnMtModelFiles {
    const val TARGET = "en"

    fun filesFor(pair: EnMtPair): List<MoxhiModelFile> = when (pair) {
        EnMtPair.ZH_EN -> listOf(
            pinned(pair, "config.json", "293d318fce41dbf04114eac45037bb88a32d7c4ee21011a75e24a8b98ca45ad1", 1389L),
            pinned(pair, "tokenizer.json", "b306d0301cf280bfd647d7067b5ade2a97b987e6d678df110703c002433643ff", 6381339L),
            pinned(pair, "onnx/encoder_model_quantized.onnx", "84d5e171b626bc8b6b220d022ac58696e9528c25deeacca62b5cbf4364547a99", 52899742L),
            pinned(pair, "onnx/decoder_model_fp16.onnx", "6c049261c523d4e89002656b99bf0a5988eda3d3d6b74730d022e843c0c03f41", 117926564L),
        )
        EnMtPair.VI_EN -> listOf(
            pinned(pair, "config.json", "ca762531fe0dd0b632340c520d0dd88e84a67fab9d875f05197a0cd2eb297663", 1406L),
            pinned(pair, "tokenizer.json", "c41cc5afd26c053770b60e1031577bb7a8e2f3c2eeacde2a34f5c15abfd4eafd", 5169708L),
            pinned(pair, "onnx/encoder_model_quantized.onnx", "bf70ae291987d7696254aeb3e8679045fe5c673f36a21084c0856795828c8832", 47108934L),
            pinned(pair, "onnx/decoder_model_fp16.onnx", "8536c82e68b0929073564c1caf5fa491a6913c1bda25d35bd28a80c9ad7d5e50", 106375147L),
        )
    }

    private fun pinned(pair: EnMtPair, path: String, sha256: String, size: Long) =
        MoxhiModelFile(pair.repo, pair.revision, path, sha256, size)

    fun encoderOf(pair: EnMtPair): MoxhiModelFile =
        filesFor(pair).first { "encoder" in it.fileName }

    fun decoderOf(pair: EnMtPair): MoxhiModelFile =
        filesFor(pair).first { "decoder" in it.fileName }

    fun configOf(pair: EnMtPair): MoxhiModelFile =
        filesFor(pair).first { it.fileName == "config.json" }

    fun tokenizerOf(pair: EnMtPair): MoxhiModelFile =
        filesFor(pair).first { it.fileName == "tokenizer.json" }

    fun approxSizeMb(pair: EnMtPair): Int =
        ((filesFor(pair).sumOf { it.size } + 500_000L) / 1_000_000L).toInt().coerceAtLeast(1)

    /** Picks the most appropriate downloaded pair for [text] when no source language was supplied. */
    fun inferPairForText(text: String, available: Set<EnMtPair>): EnMtPair? {
        if (available.isEmpty()) return null
        val hasHan = text.codePoints().anyMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }
        return when {
            hasHan && EnMtPair.ZH_EN in available -> EnMtPair.ZH_EN
            EnMtPair.VI_EN in available -> EnMtPair.VI_EN
            else -> available.firstOrNull()
        }
    }
}
