package com.chmouel.liseur.mymoxhimt

import org.json.JSONArray
import org.json.JSONObject

/**
 * One term the reader wants written the same way everywhere: [source] in the
 * book is what the model was asked about, [found] is what this model family
 * tends to answer for it, and [wanted] is the form the reader prefers.
 *
 * [found] is not a guess the app makes up: it is the model's own answer for the
 * bare term, taken once when the term was added and kept with it. That is what
 * makes the replacement safe to run unattended — it swaps a rendering the model
 * really produces, not a word the app hoped for.
 */
internal data class MoxhiTerm(
    val source: String,
    val found: String,
    val wanted: String,
)

/**
 * Keeping names and terms steady across a book.
 *
 * A 60M model translates each sentence on its own, so a character called
 * "Diệp Trần" on page ten may be "trần Diệp" on page three hundred, and a term
 * like 剑冢 may shift between a Hán Việt reading and a plain translation. Nothing
 * in the model can be told this, so the app fixes it where it can: after the
 * answer is in, and only in a sentence whose ORIGINAL carries the term.
 *
 * That last rule is the whole safety of the feature. A short Vietnamese
 * fragment can be an ordinary word elsewhere in the sentence; if the Chinese
 * source does not name the term, the answer is left completely alone. Terms are
 * also applied longest rendering first, so a two-syllable name cannot be
 * rewritten inside a longer one that was already handled.
 */
internal object MoxhiGlossary {
    /** A rendering this short is too likely to be an ordinary syllable to swap. */
    private const val MIN_FOUND = 2

    /** [answer] with every term of [terms] that [source] mentions written as the reader wants. */
    fun apply(source: String, answer: String, terms: List<MoxhiTerm>): String {
        val active = terms.filter { usable(it) && source.contains(it.source) }
        if (active.isEmpty() || answer.isEmpty()) return answer
        // Two shapes are swapped for each term: what the model wrote when the bare word
        // was put to it, and the word itself — a Latin name or brand usually passes
        // through a sentence untouched, and the learned rendering can differ from what
        // the same word becomes in context (measured: "iPhonee" alone, "iPhone" inside).
        val rules = active.flatMap { term ->
            listOf(term.found, term.source).distinct()
                .filter { it != term.wanted }
                .filter { it == term.source || it.length >= MIN_FOUND }
                .map { it to term.wanted }
        }.sortedByDescending { it.first.length }
        // One left-to-right pass: a word is never looked at again after it was swapped,
        // so a term cannot rewrite the text another term just produced, and the longest
        // shape wins where two of them could both start here.
        val out = StringBuilder(answer.length)
        var at = 0
        while (at < answer.length) {
            val hit = rules.firstOrNull {
                answer.regionMatches(at, it.first, 0, it.first.length, ignoreCase = true) &&
                    matchesBoundary(answer, at, it.first)
            }
            if (hit == null) {
                out.append(answer[at])
                at++
            } else {
                out.append(hit.second)
                at += hit.first.length
            }
        }
        return out.toString()
    }

    private fun isWordChar(c: Char): Boolean =
        c.isLetterOrDigit() && Character.UnicodeScript.of(c.code) != Character.UnicodeScript.HAN

    private fun matchesBoundary(text: String, at: Int, pattern: String): Boolean {
        if (isWordChar(pattern.first()) && at > 0 && isWordChar(text[at - 1])) return false
        val end = at + pattern.length
        if (isWordChar(pattern.last()) && end < text.length && isWordChar(text[end])) return false
        return true
    }

    private fun usable(term: MoxhiTerm): Boolean {
        if (term.source.isBlank() || term.wanted.isBlank()) return false
        val hasFound = term.found.length >= MIN_FOUND && term.found != term.wanted
        val hasSource = term.source != term.wanted
        return hasFound || hasSource
    }

    /** The stored form of the reader's list; one JSON array, empty list is `[]`. */
    fun encode(terms: List<MoxhiTerm>): String {
        val array = JSONArray()
        for (term in terms) {
            array.put(JSONObject().put("source", term.source).put("found", term.found).put("wanted", term.wanted))
        }
        return array.toString()
    }

    /** What [json] holds; anything unreadable is dropped rather than thrown at the settings page. */
    fun decode(json: String): List<MoxhiTerm> {
        val array = try {
            JSONArray(json)
        } catch (_: org.json.JSONException) {
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { index ->
            val entry = array.optJSONObject(index) ?: return@mapNotNull null
            val source = entry.optString("source")
            val wanted = entry.optString("wanted")
            if (source.isBlank() || wanted.isBlank()) return@mapNotNull null
            MoxhiTerm(source = source, found = entry.optString("found"), wanted = wanted)
        }
    }
}
