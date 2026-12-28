package com.chmouel.liseur.myenmt

import com.chmouel.liseur.mymoxhimt.OnnxSeq2SeqTokenizer
import java.text.Normalizer
import org.json.JSONObject

/**
 * SentencePiece Unigram tokenizer backed by a compact char trie and Viterbi DP,
 * matching the OPUS-MT `tokenizer.json` exports (`Xenova/opus-mt-zh-en` and
 * `onnx-community/opus-mt-vi-en`).
 *
 * Important quirk of those exports: `model.unk_id` is `2` even though `vocab[2]`
 * is punctuation (`,` / `.`) and the real `<unk>` token sits at id `1` in
 * `added_tokens` and `vocab[1]`. Special token ids are therefore resolved by
 * token text from `added_tokens` / `vocab`, never from `model.unk_id`.
 */
class UnigramTokenizer private constructor(
    private val idToPiece: Array<String>,
    private val root: TrieNode,
    val eosId: Int,
    val unkId: Int,
    val padId: Int,
    private val unkScore: Double,
) : OnnxSeq2SeqTokenizer {

    private class TrieNode {
        var tokenId: Int = -1
        var score: Double = 0.0
        var children: HashMap<Char, TrieNode>? = null
    }

    override fun encode(text: String, addEos: Boolean): List<Int> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val ids = mutableListOf<Int>()
        for (word in normalized.split(WHITESPACE)) {
            if (word.isEmpty()) continue
            viterbi(METASPACE + word, ids)
        }
        if (addEos) ids.add(eosId)
        return ids
    }

    override fun decode(ids: List<Int>): String {
        val out = StringBuilder()
        for (id in ids) {
            if (id == eosId) break
            if (id == padId) continue
            if (id == unkId) {
                out.append('\uFFFD')
                continue
            }
            if (id !in idToPiece.indices) continue
            val piece = idToPiece[id]
            if (piece == "<pad>" || piece == "<s>" || piece == "</s>") continue
            out.append(piece.replace(METASPACE, " "))
        }
        return out.toString().removePrefix(" ")
    }

    private fun viterbi(word: String, out: MutableList<Int>) {
        val n = word.length
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val prev = IntArray(n + 1) { -1 }
        val tok = IntArray(n + 1) { -1 }
        best[0] = 0.0

        var i = 0
        while (i < n) {
            val baseScore = best[i]
            val cpStep = Character.charCount(word.codePointAt(i))
            if (baseScore == Double.NEGATIVE_INFINITY) {
                i += cpStep
                continue
            }
            val singleEnd = i + cpStep
            var matchedSingle = false
            var node = root
            var j = i
            while (j < n) {
                val next = node.children?.get(word[j]) ?: break
                node = next
                val end = j + 1
                if (node.tokenId >= 0) {
                    val candidate = baseScore + node.score
                    if (candidate > best[end]) {
                        best[end] = candidate
                        prev[end] = i
                        tok[end] = node.tokenId
                    }
                    if (end == singleEnd) matchedSingle = true
                }
                j++
            }
            if (!matchedSingle && singleEnd <= n) {
                val candidate = baseScore + unkScore
                if (candidate > best[singleEnd]) {
                    best[singleEnd] = candidate
                    prev[singleEnd] = i
                    tok[singleEnd] = unkId
                }
            }
            i += cpStep
        }

        val reversed = mutableListOf<Int>()
        var cur = n
        while (cur > 0) {
            val p = prev[cur]
            if (p < 0) break
            val id = tok[cur]
            // SentencePiece collapses consecutive <unk> pieces into one.
            if (!(id == unkId && reversed.isNotEmpty() && reversed.last() == unkId)) {
                reversed.add(id)
            }
            cur = p
        }
        for (k in reversed.lastIndex downTo 0) {
            out.add(reversed[k])
        }
    }

    companion object {
        private const val METASPACE = "▁"
        private val WHITESPACE = Regex("\\s+")

        /** Parses a Unigram `tokenizer.json`; throws when the file does not match that schema. */
        fun fromTokenizerJson(json: String): UnigramTokenizer {
            val doc = JSONObject(json)
            val model = doc.getJSONObject("model")
            val vocabArray = model.getJSONArray("vocab")
            val count = vocabArray.length()
            val idToPiece = Array(count) { "" }
            val scores = DoubleArray(count)
            val pieceToId = HashMap<String, Int>(count * 2)
            var minNegativeScore = 0.0
            var foundNegative = false

            for (idx in 0 until count) {
                val entry = vocabArray.getJSONArray(idx)
                val piece = entry.getString(0)
                val score = entry.getDouble(1)
                idToPiece[idx] = piece
                scores[idx] = score
                pieceToId.putIfAbsent(piece, idx)
                if (score < 0.0 && (!foundNegative || score < minNegativeScore)) {
                    minNegativeScore = score
                    foundNegative = true
                }
            }

            val added = HashMap<String, Int>()
            val addedArray = doc.optJSONArray("added_tokens")
            if (addedArray != null) {
                for (i in 0 until addedArray.length()) {
                    val item = addedArray.optJSONObject(i) ?: continue
                    val content = item.optString("content")
                    if (content.isNotEmpty() && item.has("id")) {
                        added[content] = item.getInt("id")
                    }
                }
            }

            val eosId = added["</s>"] ?: pieceToId["</s>"] ?: 0
            val unkId = added["<unk>"] ?: pieceToId["<unk>"] ?: 1
            val padId = added["<pad>"] ?: pieceToId["<pad>"] ?: (count - 1)
            val unkScore = if (foundNegative) minNegativeScore - 10.0 else -100.0

            val root = TrieNode()
            for (idx in 0 until count) {
                if (idx == eosId || idx == unkId || idx == padId) continue
                val piece = idToPiece[idx]
                if (piece.isEmpty()) continue
                var node = root
                for (c in piece) {
                    val map = node.children ?: HashMap<Char, TrieNode>(2).also { node.children = it }
                    node = map.getOrPut(c) { TrieNode() }
                }
                if (node.tokenId < 0) {
                    node.tokenId = idx
                    node.score = scores[idx]
                }
            }

            return UnigramTokenizer(
                idToPiece = idToPiece,
                root = root,
                eosId = eosId,
                unkId = unkId,
                padId = padId,
                unkScore = unkScore,
            )
        }
    }
}
