package com.chmouel.liseur.mymoxhimt

import org.json.JSONObject

/** The few numbers from the model's `config.json` that running it needs. */
internal data class MoxhiConfig(
    val padId: Int = 0,
    val bosId: Int = 1,
    val eosId: Int = 2,
    val decoderStartId: Int = padId,
    val decoderLayers: Int = 2,
    val decoderHeads: Int = 8,
    val dModel: Int = 448,
    val maxPositionEmbeddings: Int = 512,
    val vocabSize: Int = 24000,
) {
    /** Size of one attention head's key/value vector. */
    val headDim: Int get() = dModel / decoderHeads

    companion object {
        fun fromJson(json: String): MoxhiConfig {
            val config = JSONObject(json)
            fun intOr(name: String, fallback: Int): Int =
                if (config.isNull(name)) fallback else config.optInt(name, fallback)
            val pad = intOr("pad_token_id", 0)
            return MoxhiConfig(
                padId = pad,
                bosId = intOr("bos_token_id", 1),
                eosId = intOr("eos_token_id", 2),
                decoderStartId = intOr("decoder_start_token_id", pad),
                decoderLayers = intOr("decoder_layers", 2),
                decoderHeads = intOr("decoder_attention_heads", 8),
                dModel = intOr("d_model", 448),
                maxPositionEmbeddings = intOr("max_position_embeddings", 512),
                vocabSize = intOr("decoder_vocab_size", intOr("vocab_size", 24000)),
            )
        }
    }
}
