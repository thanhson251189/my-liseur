package com.chmouel.liseur.mytextfix

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class TransferError { EMPTY, TOO_MANY, UNSUPPORTED_VERSION, NOT_RULES }

class TransferException(val error: TransferError) : Exception(error.name)

/**
 * Reads and writes word rules as JSON, so a set of fixes can move between
 * devices or be edited by hand.
 *
 * ```
 * {"format":"liseur-textfix","version":1,"rules":[
 *   {"find":"…","replace":"…","regex":false,"enabled":true,"bookUrl":"…"}]}
 * ```
 *
 * A bare array of rules is accepted too. Imported rules merge into the kept
 * ones by scope plus find text (case-insensitively for plain rules, exactly
 * for regex ones); an existing rule keeps its id and takes the imported
 * replacement, switch and book title.
 */
object TextFixTransfer {
    const val FORMAT = "liseur-textfix"
    const val VERSION = 1
    const val MAX_RULES = 2_000
    private const val MAX_FIND = 4_000
    private const val MAX_REPLACE = 20_000
    private const val MAX_LABEL = 2_000

    data class MergeResult(
        val added: Int,
        val updated: Int,
        val skipped: Int,
        val toWrite: List<TextFixRule>,
    )

    fun encode(rules: List<TextFixRule>): String {
        val array = JSONArray()
        for (rule in rules.take(MAX_RULES)) {
            val entry = JSONObject()
                .put("find", rule.find)
                .put("replace", rule.replace)
                .put("regex", rule.regex)
                .put("enabled", rule.enabled)
            rule.bookUrl?.let { entry.put("bookUrl", it) }
            rule.bookTitle?.let { entry.put("bookTitle", it) }
            array.put(entry)
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("rules", array)
            .toString(2)
    }

    fun decode(text: String): List<TextFixRule> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) throw TransferException(TransferError.EMPTY)
        val array = try {
            if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                val format = root.optText("format").orEmpty()
                if (format.isNotEmpty() && format != FORMAT) throw TransferException(TransferError.NOT_RULES)
                if (root.optInt("version", VERSION) > VERSION) {
                    throw TransferException(TransferError.UNSUPPORTED_VERSION)
                }
                root.optJSONArray("rules") ?: throw TransferException(TransferError.NOT_RULES)
            }
        } catch (e: TransferException) {
            throw e
        } catch (_: JSONException) {
            throw TransferException(TransferError.NOT_RULES)
        }
        if (array.length() == 0) throw TransferException(TransferError.EMPTY)
        if (array.length() > MAX_RULES) throw TransferException(TransferError.TOO_MANY)
        val rules = ArrayList<TextFixRule>()
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            val find = entry.optText("find").orEmpty()
            val replace = entry.optText("replace").orEmpty()
            if (find.isBlank() || find.length > MAX_FIND || replace.length > MAX_REPLACE) continue
            val bookUrl = entry.optText("bookUrl")
                ?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL }
            val bookTitle = entry.optText("bookTitle")
                ?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL }
            rules += TextFixRule(
                find = find,
                replace = replace,
                regex = entry.optBoolean("regex", false),
                bookUrl = bookUrl,
                bookTitle = bookTitle,
                enabled = entry.optBoolean("enabled", true),
                updatedAt = 0,
            )
        }
        if (rules.isEmpty()) throw TransferException(TransferError.NOT_RULES)
        return rules
    }

    fun merge(existing: List<TextFixRule>, incoming: List<TextFixRule>, now: Long): MergeResult {
        val byKey = LinkedHashMap<String, TextFixRule>()
        for (rule in existing) byKey[keyOf(rule)] = rule
        val writes = LinkedHashMap<String, TextFixRule>()
        var added = 0
        var updated = 0
        var skipped = 0
        for (rule in incoming) {
            val find = if (rule.regex) rule.find.trim() else normalizeRuleInput(rule.find)
            if (find.isEmpty()) {
                skipped++
                continue
            }
            val clean = rule.copy(
                find = find,
                replace = normalizeReplaceInput(rule.replace),
                updatedAt = now,
            )
            val key = keyOf(clean)
            val old = byKey[key]
            if (old == null) {
                val created = clean.copy(id = 0)
                byKey[key] = created
                writes[key] = created
                added++
            } else {
                val changed = old.copy(
                    replace = clean.replace,
                    enabled = clean.enabled,
                    bookTitle = clean.bookTitle ?: old.bookTitle,
                    updatedAt = now,
                )
                byKey[key] = changed
                writes[key] = changed
                updated++
            }
        }
        return MergeResult(added, updated, skipped, writes.values.toList())
    }

    // org.json's optString turns a JSON null into the text "null"; a null bookUrl must stay global.
    private fun JSONObject.optText(name: String): String? =
        if (!has(name) || isNull(name)) null else optString(name, "")

    private fun keyOf(rule: TextFixRule): String {
        val find = if (rule.regex) rule.find.trim() else normalizeRuleInput(rule.find).lowercase()
        val kind = if (rule.regex) "r" else "l"
        return "$kind\u0000${rule.bookUrl.orEmpty()}\u0000$find"
    }
}
