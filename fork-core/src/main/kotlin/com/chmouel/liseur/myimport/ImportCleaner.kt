package com.chmouel.liseur.myimport

import java.security.MessageDigest
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException

/**
 * What the import cleaner removes. All options are on by default; [enabled]
 * false leaves the imported text exactly as read.
 */
data class ImportCleanOptions(
    val enabled: Boolean = true,
    val duplicates: Boolean = true,
    val titleEcho: Boolean = true,
    val adsByPattern: Boolean = true,
    val adsRepeated: Boolean = true,
)

data class ImportCleanStats(
    val removedChapters: Int = 0,
    val removedTitleLines: Int = 0,
    val removedAdLines: Int = 0,
) {
    val isEmpty: Boolean
        get() = removedChapters == 0 && removedTitleLines == 0 && removedAdLines == 0
}

data class ImportCleanResult(
    val chapters: List<SplitChapter>,
    val stats: ImportCleanStats,
)

/**
 * Cleans junk from a text import before the EPUB is built: duplicate
 * chapters (same title and same text, the first one stays), repeated
 * chapter titles at the start of a chapter, and web-novel advertisements
 * by known phrases or by lines repeated across most chapters.
 *
 * Pure string work so it is JVM-testable; the controller runs it off the
 * UI thread on the split chapters.
 */
object ImportCleaner {
    /** A line must be at least this long to be treated as repeated junk or an advertisement. */
    const val MIN_AD_LINE_CHARS = 12

    /** The fewest chapters a line must appear in before it counts as repeated junk. */
    const val MIN_REPEAT_CHAPTERS = 3

    private const val MIN_REPEAT_RATIO = 0.5
    private const val MAX_TITLE_ECHO_LINES = 4
    private const val MAX_GARBLED_AD_CHARS = 12
    private const val MAX_AD_LINE_CHARS = 200

    fun clean(
        chapters: List<SplitChapter>,
        options: ImportCleanOptions,
        cancelled: () -> Boolean = { false },
    ): ImportCleanResult {
        if (!options.enabled || chapters.isEmpty()) {
            return ImportCleanResult(chapters, ImportCleanStats())
        }
        var titleLinesRemoved = 0
        var adLinesRemoved = 0
        var current = chapters
        if (options.titleEcho || options.adsByPattern) {
            val next = ArrayList<SplitChapter>(chapters.size)
            for (chapter in chapters) {
                if (cancelled()) throw CancellationException()
                val cleaned = cleanChapterLines(chapter, options, cancelled)
                titleLinesRemoved += cleaned.titleLines
                adLinesRemoved += cleaned.adLines
                next += cleaned.chapter
            }
            current = next
        }
        if (options.adsRepeated && current.size >= MIN_REPEAT_CHAPTERS) {
            val repeated = repeatedLines(current, cancelled)
            if (repeated.isNotEmpty()) {
                val next = ArrayList<SplitChapter>(current.size)
                for (chapter in current) {
                    if (cancelled()) throw CancellationException()
                    val cleaned = dropLines(chapter, repeated, cancelled)
                    adLinesRemoved += cleaned.adLines
                    next += cleaned.chapter
                }
                current = next
            }
        }
        var removedChapters = 0
        val nonEmpty = ArrayList<SplitChapter>(current.size)
        for (chapter in current) {
            if (cancelled()) throw CancellationException()
            if (chapter.text.isBlank()) {
                removedChapters++
            } else {
                nonEmpty += chapter
            }
        }
        current = nonEmpty
        if (options.duplicates) {
            val kept = ArrayList<SplitChapter>(current.size)
            val seen = HashMap<String, MutableSet<String>>()
            for (chapter in current) {
                if (cancelled()) throw CancellationException()
                val titleKey = normalize(chapter.title).lowercase()
                if (titleKey.isEmpty()) {
                    kept += chapter
                    continue
                }
                val digest = digestOf(normalize(chapter.text))
                val digests = seen.getOrPut(titleKey) { HashSet() }
                if (!digests.add(digest)) {
                    removedChapters++
                } else {
                    kept += chapter
                }
            }
            current = kept
        }
        // A book that ends up with nothing left keeps its original text.
        if (current.isEmpty()) {
            return ImportCleanResult(chapters, ImportCleanStats())
        }
        return ImportCleanResult(
            chapters = current,
            stats = ImportCleanStats(
                removedChapters = removedChapters,
                removedTitleLines = titleLinesRemoved,
                removedAdLines = adLinesRemoved,
            ),
        )
    }

    private data class CleanedChapter(val chapter: SplitChapter, val titleLines: Int, val adLines: Int)

    private fun cleanChapterLines(
        chapter: SplitChapter,
        options: ImportCleanOptions,
        cancelled: () -> Boolean,
    ): CleanedChapter {
        var reference = normalize(chapter.title).takeIf { it.isNotEmpty() }
        var nonEmptyLines = 0
        var titleLinesRemoved = 0
        var adLinesRemoved = 0
        var changed = false
        val out = ArrayList<String>()
        for (line in chapter.text.split('\n')) {
            if (cancelled()) throw CancellationException()
            val normalized = normalize(line)
            if (normalized.isEmpty()) {
                out += line
                continue
            }
            nonEmptyLines++
            if (options.titleEcho) {
                if (nonEmptyLines == 1) {
                    if (reference == null) {
                        if (normalized.any { it.isLetterOrDigit() }) reference = normalized
                    } else if (reference.equals(normalized, ignoreCase = true)) {
                        titleLinesRemoved++
                        changed = true
                        continue
                    }
                } else if (nonEmptyLines <= MAX_TITLE_ECHO_LINES &&
                    reference != null &&
                    reference.equals(normalized, ignoreCase = true)
                ) {
                    titleLinesRemoved++
                    changed = true
                    continue
                }
            }
            if (options.adsByPattern && isAdLine(normalized)) {
                adLinesRemoved++
                changed = true
                continue
            }
            out += line
        }
        val text = if (changed) out.joinToString("\n") else chapter.text
        return CleanedChapter(chapter.copy(text = text), titleLinesRemoved, adLinesRemoved)
    }

    private fun dropLines(chapter: SplitChapter, junk: Set<String>, cancelled: () -> Boolean): CleanedChapter {
        var removed = 0
        var changed = false
        val out = ArrayList<String>()
        for (line in chapter.text.split('\n')) {
            if (cancelled()) throw CancellationException()
            if (normalize(line) in junk) {
                removed++
                changed = true
            } else {
                out += line
            }
        }
        val text = if (changed) out.joinToString("\n") else chapter.text
        return CleanedChapter(chapter.copy(text = text), 0, removed)
    }

    /**
     * Normalized lines repeated in at least half the chapters (and in at least
     * [MIN_REPEAT_CHAPTERS] of them) with the minimum length; a line only
     * appearing in a couple of chapters is story text, not furniture.
     */
    private fun repeatedLines(chapters: List<SplitChapter>, cancelled: () -> Boolean): Set<String> {
        val chapterCounts = HashMap<String, Int>()
        for (chapter in chapters) {
            if (cancelled()) throw CancellationException()
            val seen = HashSet<String>()
            for (line in chapter.text.split('\n')) {
                if (cancelled()) throw CancellationException()
                val normalized = normalize(line)
                if (normalized.length >= MIN_AD_LINE_CHARS && seen.add(normalized)) {
                    chapterCounts.merge(normalized, 1, Int::plus)
                }
            }
        }
        val floor = maxOf(MIN_REPEAT_CHAPTERS, ceil(chapters.size * MIN_REPEAT_RATIO).toInt())
        return chapterCounts.filterValues { it >= floor }.keys
    }

    private fun isAdLine(normalized: String): Boolean {
        if (normalized.length > MAX_AD_LINE_CHARS) return false
        if (URL.containsMatchIn(normalized)) return true
        if (DOMAIN.matches(normalized)) return true
        if (normalized.contains("??")) {
            if (normalized.length <= MAX_GARBLED_AD_CHARS) return true
            if (normalized.contains('.')) return true
            if (normalized.count { it == '?' } >= 3) return true
        }
        if (AD_PATTERN.containsMatchIn(normalized)) return true
        return false
    }

    /** Whitespace-collapsed, trimmed text, so padding or wrap changes do not hide the same line. */
    fun normalize(text: String): String {
        val out = StringBuilder(text.length)
        var space = false
        for (char in text) {
            if (char.isWhitespace()) {
                space = out.isNotEmpty()
            } else {
                if (space) out.append(' ')
                space = false
                out.append(char)
            }
        }
        return out.toString()
    }

    private fun digestOf(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private val URL = Regex("https?://|www\\.", RegexOption.IGNORE_CASE)

    private val DOMAIN = Regex(
        "^[\\w.-]+\\.(?:com|net|org|cc|xyz|vip|top|me|io|info|cn|vn)(?:/\\S*)?$",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Known advertisement phrases across the languages novels are usually
     * imported in. Keep them specific enough not to hit ordinary prose:
     * generic words like "最快" or "首发" only match with site context.
     */
    private val AD_PATTERN = Regex(
        listOf(
            // Chinese web-novel sites, including lines garbled down to "??".
            "请记住本站",
            "记住本站",
            "一秒记住",
            "天才一秒记住",
            "笔趣阁",
            "笔趣",
            "本章节来源于",
            "本章节来自",
            "观看访问",
            "想看更多精彩章节",
            "更多精彩章节",
            "看本书[，,]",
            "提醒您查看最新内容",
            "提醒你可以啦",
            "提醒您查看",
            "本章未完",
            "点击下一页",
            "下一页继续阅读",
            "手机用户请浏览",
            "手机版请浏览",
            "最快更新",
            "更新最快",
            "提供最快",
            "最新章节(?:列表|请|更新|阅读|http|www|访问)",
            "无弹窗(?:阅读|小说|章节)",
            "(?:免费|全文)阅读(?:请|访问|http|www|\\.[a-z])",
            "(?:请收藏|收藏本站|首发本站)",
            "txt下载",
            "全文下载",
            // Vietnamese story sites.
            "đọc truyện (?:tại|trên|online)",
            "bạn đang đọc (?:truyện )?(?:tại|trên|ở)",
            "truyện (?:được )?(?:đăng|post) (?:tại|trên)",
            "(?:nguồn|website)\\s*[:：]",
            "chương này (?:được )?(?:đăng|post)",
            "vui lòng không (?:sao chép|đăng lại)",
            // English story sites.
            "read (?:more|latest|the latest) (?:chapters )?(?:at|on)",
            "(?:visit|check out) .{0,40} (?:for|to read) (?:more|latest)",
            "\\badvertisement\\b",
            "\\bsponsored\\b",
            // Japanese and Korean story sites.
            "無料で読む",
            "最新話を(?:読む|チェック)",
            "公式サイトで",
            "무료로 (?:보기|읽기)",
            "최신화 (?:보기|읽기)",
        ).joinToString("|") { "(?:$it)" },
        RegexOption.IGNORE_CASE,
    )
}
