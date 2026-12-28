package com.chmouel.liseur.mymoxhimt

import java.io.ByteArrayOutputStream
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

/**
 * Common tokenizer contract shared by BPE ([MoxhiTokenizer]) and Unigram
 * ([com.chmouel.liseur.myenmt.UnigramTokenizer]) ONNX seq2seq translators.
 */
interface OnnxSeq2SeqTokenizer {
    fun encode(text: String, addEos: Boolean = true): List<Int>
    fun decode(ids: List<Int>): String
}

/**
 * The model's SentencePiece BPE tokenizer, as exported in its
 * `tokenizer.json`: whitespace split, a `▁` prepended to every word,
 * then BPE merges, with byte fallback for characters outside the vocab.
 *
 * The file's precompiled normalizer is approximated with NFKC, which is
 * what it does to the punctuation a Chinese novel uses (fullwidth forms
 * become halfwidth). Encoding appends `</s>`, as the model's
 * post-processor does; decoding stops there and drops `<pad>`/`<s>`.
 */
class MoxhiTokenizer(
    private val vocab: Map<String, Int>,
    merges: List<Pair<String, String>>,
    private val eosId: Int,
    private val unkId: Int,
    private val byteFallback: Boolean = true,
) : OnnxSeq2SeqTokenizer {
    private val ranks: Map<Pair<String, String>, Int> =
        merges.mapIndexed { index, pair -> pair to index }.toMap()
    private val idToToken: Map<Int, String> = vocab.entries.associate { (token, id) -> id to token }
    private val unkToken: String = idToToken[unkId] ?: "<unk>"

    override fun encode(text: String, addEos: Boolean): List<Int> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val ids = mutableListOf<Int>()
        // WhitespaceSplit, then Metaspace prepends ▁ to each word.
        for (word in normalized.split(WHITESPACE).filter { it.isNotEmpty() }) {
            for (piece in bpe(METASPACE + word)) {
                ids.add(vocab[piece] ?: unkId)
            }
        }
        if (addEos) ids.add(eosId)
        return ids
    }

    override fun decode(ids: List<Int>): String {
        val out = StringBuilder()
        val bytes = ByteArrayOutputStream()
        fun flushBytes() {
            if (bytes.size() > 0) {
                out.append(bytes.toByteArray().toString(Charsets.UTF_8))
                bytes.reset()
            }
        }
        for (id in ids) {
            if (id == eosId) break
            val piece = idToToken[id] ?: continue
            val byte = byteValue(piece)
            when {
                byte != null -> bytes.write(byte)
                piece == "<pad>" || piece == "<s>" -> Unit
                piece == unkToken -> {
                    flushBytes()
                    out.append('\uFFFD')
                }
                else -> {
                    flushBytes()
                    out.append(piece.replace(METASPACE, " "))
                }
            }
        }
        flushBytes()
        // The decoder strips the one leading space the first ▁ becomes.
        return out.toString().removePrefix(" ")
    }

    private fun bpe(word: String): List<String> {
        val symbols = mutableListOf<String>()
        var index = 0
        while (index < word.length) {
            val codePoint = word.codePointAt(index)
            index += Character.charCount(codePoint)
            val char = String(Character.toChars(codePoint))
            when {
                char in vocab -> symbols.add(char)
                byteFallback -> {
                    for (byte in char.toByteArray(Charsets.UTF_8)) {
                        symbols.add(byteToken(byte.toInt() and 0xFF))
                    }
                }
                else -> symbols.add(unkToken)
            }
        }
        while (symbols.size > 1) {
            var bestRank = Int.MAX_VALUE
            var bestIndex = -1
            for (at in 0 until symbols.size - 1) {
                val rank = ranks[symbols[at] to symbols[at + 1]] ?: continue
                if (rank < bestRank) {
                    bestRank = rank
                    bestIndex = at
                }
            }
            if (bestIndex < 0) break
            val first = symbols[bestIndex]
            val second = symbols[bestIndex + 1]
            val merged = mutableListOf<String>()
            var at = 0
            while (at < symbols.size) {
                if (at < symbols.size - 1 && symbols[at] == first && symbols[at + 1] == second) {
                    merged.add(first + second)
                    at += 2
                } else {
                    merged.add(symbols[at])
                    at += 1
                }
            }
            symbols.clear()
            symbols.addAll(merged)
        }
        return symbols
    }

    companion object {
        private const val METASPACE = "▁"
        private val WHITESPACE = Regex("\\s+")

        /** Parses the model's `tokenizer.json`; throws when it is not that file. */
        fun fromTokenizerJson(json: String): MoxhiTokenizer {
            val model = JSONObject(json).getJSONObject("model")
            val vocabObject = model.getJSONObject("vocab")
            val vocab = mutableMapOf<String, Int>()
            for (token in vocabObject.keys()) {
                vocab[token] = vocabObject.getInt(token)
            }
            val mergesArray = model.getJSONArray("merges")
            val merges = mutableListOf<Pair<String, String>>()
            for (i in 0 until mergesArray.length()) {
                val entry: Any = mergesArray.get(i)
                if (entry is JSONArray) {
                    merges.add(entry.getString(0) to entry.getString(1))
                } else {
                    val parts = entry.toString().split(' ', limit = 2)
                    require(parts.size == 2) { "Bad merge entry in tokenizer.json" }
                    merges.add(parts[0] to parts[1])
                }
            }
            val eosId = vocab["</s>"] ?: throw IllegalArgumentException("tokenizer.json has no </s>")
            val unkToken = model.optString("unk_token", "<unk>")
            val unkId = vocab[unkToken]
                ?: throw IllegalArgumentException("tokenizer.json has no $unkToken")
            return MoxhiTokenizer(
                vocab = vocab,
                merges = merges,
                eosId = eosId,
                unkId = unkId,
                byteFallback = model.optBoolean("byte_fallback", true),
            )
        }

        private fun byteToken(byte: Int): String = "<0x%02X>".format(byte)

        private fun byteValue(piece: String): Int? {
            if (piece.length != 6 || !piece.startsWith("<0x") || !piece.endsWith(">")) return null
            return piece.substring(3, 5).toIntOrNull(16)
        }
    }
}
