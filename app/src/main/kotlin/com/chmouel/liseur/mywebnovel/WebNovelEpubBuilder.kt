package com.chmouel.liseur.mywebnovel

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * Pure EPUB 3 builder for web novels.
 *
 * Hrefs (`OEBPS/ch_00001.xhtml`, ...) and `<dc:identifier>` derive deterministically
 * from `(sourceId, bookPath, chapterIndex)` so updating a book with newly published
 * chapters keeps all existing reading positions, annotations and translations valid.
 */
object WebNovelEpubBuilder {

    internal data class CoverImageSpec(
        val href: String,
        val mediaType: String,
    )

    internal fun detectCoverImage(bytes: ByteArray?): CoverImageSpec? {
        if (bytes == null || bytes.size < 3) return null
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return CoverImageSpec(href = "cover.jpg", mediaType = "image/jpeg")
        }
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()
        ) {
            return CoverImageSpec(href = "cover.png", mediaType = "image/png")
        }
        if (bytes.size >= 6) {
            val head6 = String(bytes, 0, 6, Charsets.US_ASCII)
            if (head6 == "GIF87a" || head6 == "GIF89a") {
                return CoverImageSpec(href = "cover.gif", mediaType = "image/gif")
            }
        }
        if (bytes.size >= 12) {
            val riff = String(bytes, 0, 4, Charsets.US_ASCII)
            val webp = String(bytes, 8, 4, Charsets.US_ASCII)
            if (riff == "RIFF" && webp == "WEBP") {
                return CoverImageSpec(href = "cover.webp", mediaType = "image/webp")
            }
        }
        return null
    }

    fun bookIdentifier(sourceId: String, bookPath: String): String =
        "urn:mywebnovel:$sourceId:$bookPath"

    /** Relative href inside `OEBPS/`, e.g. `ch_00001.xhtml`. */
    fun opfChapterHref(index: Int): String = "ch_%05d.xhtml".format(Locale.US, index + 1)

    /** Full archive path inside the EPUB ZIP, e.g. `OEBPS/ch_00001.xhtml`. */
    fun archiveChapterPath(index: Int): String = "OEBPS/${opfChapterHref(index)}"

    /** Extracts 0-based chapter index from a Readium URL/path like `OEBPS/ch_00001.xhtml`. */
    fun parseChapterIndex(urlOrPath: String): Int? {
        val clean = urlOrPath.substringBefore('#').substringBefore('?')
        val match = CHAPTER_PATH_REGEX.find(clean) ?: return null
        val oneBased = match.groupValues[1].toIntOrNull() ?: return null
        return (oneBased - 1).takeIf { it >= 0 }
    }

    /** Builds a Readium Locator JSON string pointing to the start of chapter [index]. */
    fun chapterLocatorJson(index: Int, title: String): String {
        val locations = JSONObject().put("progression", 0.0)
        return JSONObject()
            .put("href", archiveChapterPath(index))
            .put("type", "application/xhtml+xml")
            .put("title", title)
            .put("locations", locations)
            .toString()
    }

    fun renderChapterXhtml(
        title: String,
        bodyText: String?,
        language: String,
        placeholderText: String,
    ): String {
        val escapedTitle = escapeXml(title)
        val escapedLang = escapeXml(language.ifBlank { "zh" })
        val bodyParagraphs = if (bodyText == null) {
            "<p class=\"wn-placeholder\">${escapeXml(placeholderText)}</p>"
        } else {
            val lines = bodyText.split("\n\n", "\n")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (lines.isEmpty()) {
                "<p class=\"wn-placeholder\">${escapeXml(placeholderText)}</p>"
            } else {
                lines.joinToString("\n") { "<p>${escapeXml(it)}</p>" }
            }
        }
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<!DOCTYPE html>\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"$escapedLang\" lang=\"$escapedLang\">\n")
            append("<head>\n")
            append("  <meta charset=\"utf-8\"/>\n")
            append("  <title>$escapedTitle</title>\n")
            append("  <style>body{line-height:1.65;} h1{font-size:1.25em;margin:0 0 1em 0;} p{margin:0 0 0.85em 0;text-indent:0;}</style>\n")
            append("</head>\n")
            append("<body>\n")
            append("  <h1>$escapedTitle</h1>\n")
            append("  ").append(bodyParagraphs).append('\n')
            append("</body>\n")
            append("</html>\n")
        }
    }

    fun renderErrorXhtml(title: String, language: String, errorHeading: String, errorHint: String): String {
        val escapedTitle = escapeXml(title)
        val escapedLang = escapeXml(language.ifBlank { "zh" })
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<!DOCTYPE html>\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"$escapedLang\" lang=\"$escapedLang\">\n")
            append("<head><meta charset=\"utf-8\"/><title>$escapedTitle</title></head>\n")
            append("<body>\n")
            append("  <h1>$escapedTitle</h1>\n")
            append("  <p><strong>${escapeXml(errorHeading)}</strong></p>\n")
            append("  <p>${escapeXml(errorHint)}</p>\n")
            append("</body>\n")
            append("</html>\n")
        }
    }

    /**
     * Atomically writes the EPUB archive for [book] and [chapters] to [outputFile].
     * Uncached chapters are emitted as lightweight valid placeholders so the skeleton
     * EPUB opens immediately in Readium.
     */
    fun buildEpub(
        outputFile: File,
        book: WebBookEntity,
        chapters: List<WebChapterEntity>,
        language: String,
        placeholderText: String,
        coverBytes: ByteArray? = null,
    ) {
        val parent = outputFile.parentFile ?: throw IllegalArgumentException("Missing parent dir for $outputFile")
        if (!parent.exists()) parent.mkdirs()
        val tempFile = File.createTempFile("${outputFile.name}.", ".tmp", parent)

        val sorted = chapters.sortedBy { it.chapterIndex }
        val coverSpec = detectCoverImage(coverBytes)
        val identifier = bookIdentifier(book.sourceId, book.bookPath)

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile))).use { zip ->
                writeStoredEntry(zip, "mimetype", "application/epub+zip".toByteArray(Charsets.US_ASCII))
                writeDeflatedEntry(zip, "META-INF/container.xml", containerXml().toByteArray(Charsets.UTF_8))

                val opf = contentOpf(
                    identifier = identifier,
                    title = book.title,
                    author = book.author,
                    language = language,
                    description = book.description,
                    chapters = sorted,
                    coverSpec = coverSpec,
                )
                writeDeflatedEntry(zip, "OEBPS/content.opf", opf.toByteArray(Charsets.UTF_8))
                writeDeflatedEntry(
                    zip,
                    "OEBPS/nav.xhtml",
                    navXhtml(book.title, language, sorted).toByteArray(Charsets.UTF_8),
                )
                writeDeflatedEntry(
                    zip,
                    "OEBPS/toc.ncx",
                    tocNcx(identifier, book.title, sorted).toByteArray(Charsets.UTF_8),
                )
                if (coverSpec != null && coverBytes != null) {
                    writeDeflatedEntry(zip, "OEBPS/${coverSpec.href}", coverBytes)
                }

                if (sorted.isEmpty()) {
                    val emptyHtml = renderChapterXhtml(book.title, null, language, placeholderText)
                    writeDeflatedEntry(zip, "OEBPS/intro.xhtml", emptyHtml.toByteArray(Charsets.UTF_8))
                } else {
                    for (ch in sorted) {
                        val html = renderChapterXhtml(ch.title, ch.contentText, language, placeholderText)
                        writeDeflatedEntry(
                            zip,
                            archiveChapterPath(ch.chapterIndex),
                            html.toByteArray(Charsets.UTF_8),
                        )
                    }
                }
            }

            replaceAtomically(tempFile, outputFile)
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        }
    }

    private fun replaceAtomically(tempFile: File, outputFile: File) {
        try {
            Files.move(
                tempFile.toPath(),
                outputFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            return
        } catch (_: Exception) {
            // Fall through to standard replace move.
        }
        try {
            Files.move(tempFile.toPath(), outputFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (_: Exception) {
            // Fall through to File API fallback.
        }
        if (!tempFile.renameTo(outputFile)) {
            tempFile.copyTo(outputFile, overwrite = true)
            tempFile.delete()
        }
    }

    private fun writeStoredEntry(zip: ZipOutputStream, name: String, data: ByteArray) {
        val crc = CRC32().apply { update(data) }.value
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc
        }
        zip.putNextEntry(entry)
        zip.write(data)
        zip.closeEntry()
    }

    private fun writeDeflatedEntry(zip: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name)
        zip.putNextEntry(entry)
        zip.write(data)
        zip.closeEntry()
    }

    private fun containerXml(): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
          <rootfiles>
            <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
          </rootfiles>
        </container>
    """.trimIndent() + "\n"

    private fun contentOpf(
        identifier: String,
        title: String,
        author: String,
        language: String,
        description: String,
        chapters: List<WebChapterEntity>,
        coverSpec: CoverImageSpec?,
    ): String {
        val modified = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<package xmlns=\"http://www.idpf.org/2007/opf\" unique-identifier=\"bookid\" version=\"3.0\">\n")
            append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
            append("    <dc:identifier id=\"bookid\">${escapeXml(identifier)}</dc:identifier>\n")
            append("    <dc:title>${escapeXml(title)}</dc:title>\n")
            if (author.isNotBlank()) {
                append("    <dc:creator>${escapeXml(author)}</dc:creator>\n")
            }
            append("    <dc:language>${escapeXml(language.ifBlank { "zh" })}</dc:language>\n")
            if (description.isNotBlank()) {
                append("    <dc:description>${escapeXml(description)}</dc:description>\n")
            }
            append("    <meta property=\"dcterms:modified\">$modified</meta>\n")
            if (coverSpec != null) {
                append("    <meta name=\"cover\" content=\"cover-image\"/>\n")
            }
            append("  </metadata>\n")
            append("  <manifest>\n")
            append("    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
            append("    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
            if (coverSpec != null) {
                append("    <item id=\"cover-image\" href=\"${coverSpec.href}\" media-type=\"${coverSpec.mediaType}\" properties=\"cover-image\"/>\n")
            }
            if (chapters.isEmpty()) {
                append("    <item id=\"intro\" href=\"intro.xhtml\" media-type=\"application/xhtml+xml\"/>\n")
            } else {
                for (ch in chapters) {
                    val id = "ch_${ch.chapterIndex + 1}"
                    append("    <item id=\"$id\" href=\"${opfChapterHref(ch.chapterIndex)}\" media-type=\"application/xhtml+xml\"/>\n")
                }
            }
            append("  </manifest>\n")
            append("  <spine toc=\"ncx\">\n")
            if (chapters.isEmpty()) {
                append("    <itemref idref=\"intro\"/>\n")
            } else {
                for (ch in chapters) {
                    append("    <itemref idref=\"ch_${ch.chapterIndex + 1}\"/>\n")
                }
            }
            append("  </spine>\n")
            append("</package>\n")
        }
    }

    private fun navXhtml(title: String, language: String, chapters: List<WebChapterEntity>): String = buildString {
        val escapedLang = escapeXml(language.ifBlank { "zh" })
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<!DOCTYPE html>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"$escapedLang\" lang=\"$escapedLang\">\n")
        append("<head><meta charset=\"utf-8\"/><title>${escapeXml(title)}</title></head>\n")
        append("<body>\n")
        append("  <nav epub:type=\"toc\" id=\"toc\">\n")
        append("    <h1>${escapeXml(title)}</h1>\n")
        append("    <ol>\n")
        if (chapters.isEmpty()) {
            append("      <li><a href=\"intro.xhtml\">${escapeXml(title)}</a></li>\n")
        } else {
            for (ch in chapters) {
                append("      <li><a href=\"${opfChapterHref(ch.chapterIndex)}\">${escapeXml(ch.title)}</a></li>\n")
            }
        }
        append("    </ol>\n")
        append("  </nav>\n")
        append("</body>\n")
        append("</html>\n")
    }

    private fun tocNcx(identifier: String, title: String, chapters: List<WebChapterEntity>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n")
        append("  <head>\n")
        append("    <meta name=\"dtb:uid\" content=\"${escapeXml(identifier)}\"/>\n")
        append("    <meta name=\"dtb:depth\" content=\"1\"/>\n")
        append("  </head>\n")
        append("  <docTitle><text>${escapeXml(title)}</text></docTitle>\n")
        append("  <navMap>\n")
        if (chapters.isEmpty()) {
            append("    <navPoint id=\"nav-1\" playOrder=\"1\">\n")
            append("      <navLabel><text>${escapeXml(title)}</text></navLabel>\n")
            append("      <content src=\"intro.xhtml\"/>\n")
            append("    </navPoint>\n")
        } else {
            chapters.forEachIndexed { idx, ch ->
                val order = idx + 1
                append("    <navPoint id=\"nav-$order\" playOrder=\"$order\">\n")
                append("      <navLabel><text>${escapeXml(ch.title)}</text></navLabel>\n")
                append("      <content src=\"${opfChapterHref(ch.chapterIndex)}\"/>\n")
                append("    </navPoint>\n")
            }
        }
        append("  </navMap>\n")
        append("</ncx>\n")
    }

    internal fun escapeXml(text: String): String {
        val out = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val charCount = Character.charCount(cp)
            when (cp) {
                '&'.code -> out.append("&amp;")
                '<'.code -> out.append("&lt;")
                '>'.code -> out.append("&gt;")
                '"'.code -> out.append("&quot;")
                '\''.code -> out.append("&apos;")
                else -> {
                    val validXmlChar = cp == 0x9 || cp == 0xA || cp == 0xD ||
                        (cp in 0x20..0xD7FF) ||
                        (cp in 0xE000..0xFFFD) ||
                        (cp in 0x10000..0x10FFFF)
                    if (validXmlChar) {
                        if (charCount == 1) {
                            out.append(cp.toChar())
                        } else {
                            out.append(text, i, i + charCount)
                        }
                    }
                }
            }
            i += charCount
        }
        return out.toString()
    }

    private val CHAPTER_PATH_REGEX = Regex("""(?:^|/)ch_(\d+)\.xhtml$""", RegexOption.IGNORE_CASE)
}
