package com.chmouel.liseur.myimport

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
import kotlinx.coroutines.CancellationException

/**
 * Writes an EPUB 3 from already-split chapters. Self-contained on purpose:
 * the web novel module has its own builder tied to its database rows, and
 * an import must not depend on it.
 *
 * Chapter hrefs are fixed by index, and the identifier by the caller's
 * digest, so importing the same file again lands on the same book instead
 * of shelving a second copy.
 */
object ImportEpubBuilder {

    fun build(
        outputFile: File,
        identifier: String,
        title: String,
        author: String,
        language: String,
        chapters: List<SplitChapter>,
        modified: String = now(),
        cancelled: () -> Boolean = { false },
    ) {
        require(chapters.isNotEmpty()) { "An EPUB needs at least one chapter" }
        val parent = outputFile.parentFile ?: throw IllegalArgumentException("Missing parent dir for $outputFile")
        if (!parent.exists()) parent.mkdirs()
        val temp = File.createTempFile("${outputFile.name}.", ".tmp", parent)
        val lang = language.ifBlank { "und" }
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(temp))).use { zip ->
                writeStored(zip, "mimetype", "application/epub+zip".toByteArray(Charsets.US_ASCII))
                writeDeflated(zip, "META-INF/container.xml", CONTAINER_XML.toByteArray(Charsets.UTF_8))
                writeDeflated(zip, "OEBPS/content.opf", contentOpf(identifier, title, author, lang, chapters, modified).toByteArray(Charsets.UTF_8))
                writeDeflated(zip, "OEBPS/nav.xhtml", navXhtml(title, lang, chapters).toByteArray(Charsets.UTF_8))
                writeDeflated(zip, "OEBPS/toc.ncx", tocNcx(identifier, title, chapters).toByteArray(Charsets.UTF_8))
                chapters.forEachIndexed { index, chapter ->
                    if (cancelled()) throw CancellationException()
                    writeDeflated(zip, "OEBPS/${chapterHref(index)}", chapterXhtml(chapter).toByteArray(Charsets.UTF_8))
                }
            }
            if (cancelled()) throw CancellationException()
            replaceAtomically(temp, outputFile)
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    fun chapterHref(index: Int): String = "ch_%05d.xhtml".format(Locale.US, index + 1)

    private fun now(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())

    private fun chapterXhtml(chapter: SplitChapter): String {
        val paragraphs = ImportChapterSplitter.paragraphsOf(chapter.text)
        val body = if (paragraphs.isEmpty()) {
            "<p></p>"
        } else {
            paragraphs.joinToString("\n") { "<p>${escapeXml(it)}</p>" }
        }
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            append("<!DOCTYPE html>\n")
            append("<html xmlns=\"http://www.w3.org/1999/xhtml\">\n")
            append("<head>\n  <meta charset=\"utf-8\"/>\n  <title>${escapeXml(chapter.title)}</title>\n")
            append("  <style>body{line-height:1.65;} h1{font-size:1.25em;margin:0 0 1em 0;} p{margin:0 0 0.85em 0;text-indent:0;}</style>\n")
            append("</head>\n<body>\n")
            if (chapter.title.isNotBlank()) append("  <h1>${escapeXml(chapter.title)}</h1>\n")
            append("  ").append(body).append('\n')
            append("</body>\n</html>\n")
        }
    }

    private fun contentOpf(
        identifier: String,
        title: String,
        author: String,
        language: String,
        chapters: List<SplitChapter>,
        modified: String,
    ): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<package xmlns=\"http://www.idpf.org/2007/opf\" unique-identifier=\"bookid\" version=\"3.0\">\n")
        append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
        append("    <dc:identifier id=\"bookid\">${escapeXml(identifier)}</dc:identifier>\n")
        append("    <dc:title>${escapeXml(title)}</dc:title>\n")
        if (author.isNotBlank()) append("    <dc:creator>${escapeXml(author)}</dc:creator>\n")
        append("    <dc:language>${escapeXml(language)}</dc:language>\n")
        append("    <meta property=\"dcterms:modified\">${escapeXml(modified)}</meta>\n")
        append("  </metadata>\n")
        append("  <manifest>\n")
        append("    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n")
        append("    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
        chapters.indices.forEach { index ->
            append("    <item id=\"ch_${index + 1}\" href=\"${chapterHref(index)}\" media-type=\"application/xhtml+xml\"/>\n")
        }
        append("  </manifest>\n")
        append("  <spine toc=\"ncx\">\n")
        chapters.indices.forEach { index ->
            append("    <itemref idref=\"ch_${index + 1}\"/>\n")
        }
        append("  </spine>\n")
        append("</package>\n")
    }

    private fun navXhtml(title: String, language: String, chapters: List<SplitChapter>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<!DOCTYPE html>\n")
        append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"${escapeXml(language)}\" lang=\"${escapeXml(language)}\">\n")
        append("<head><meta charset=\"utf-8\"/><title>${escapeXml(title)}</title></head>\n<body>\n")
        append("  <nav epub:type=\"toc\" id=\"toc\">\n    <h1>${escapeXml(title)}</h1>\n    <ol>\n")
        chapters.forEachIndexed { index, chapter ->
            val label = chapter.title.ifBlank { "${index + 1}" }
            append("      <li><a href=\"${chapterHref(index)}\">${escapeXml(label)}</a></li>\n")
        }
        append("    </ol>\n  </nav>\n</body>\n</html>\n")
    }

    private fun tocNcx(identifier: String, title: String, chapters: List<SplitChapter>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n")
        append("  <head>\n")
        append("    <meta name=\"dtb:uid\" content=\"${escapeXml(identifier)}\"/>\n")
        append("    <meta name=\"dtb:depth\" content=\"1\"/>\n")
        append("    <meta name=\"dtb:totalPageCount\" content=\"0\"/>\n")
        append("    <meta name=\"dtb:maxPageNumber\" content=\"0\"/>\n")
        append("  </head>\n")
        append("  <docTitle><text>${escapeXml(title)}</text></docTitle>\n")
        append("  <navMap>\n")
        chapters.forEachIndexed { index, chapter ->
            val label = chapter.title.ifBlank { "${index + 1}" }
            append("    <navPoint id=\"navPoint-${index + 1}\" playOrder=\"${index + 1}\">\n")
            append("      <navLabel><text>${escapeXml(label)}</text></navLabel>\n")
            append("      <content src=\"${chapterHref(index)}\"/>\n")
            append("    </navPoint>\n")
        }
        append("  </navMap>\n</ncx>\n")
    }

    private fun writeStored(zip: ZipOutputStream, name: String, data: ByteArray) {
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

    private fun writeDeflated(zip: ZipOutputStream, name: String, data: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(data)
        zip.closeEntry()
    }

    private fun replaceAtomically(temp: File, output: File) {
        try {
            Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            return
        } catch (_: Exception) {
            // Fall through.
        }
        try {
            Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (_: Exception) {
            // Fall through.
        }
        if (!temp.renameTo(output)) {
            temp.copyTo(output, overwrite = true)
            temp.delete()
        }
    }

    private const val CONTAINER_XML = """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
"""
}

/**
 * Escapes text for XML and drops what XML cannot carry (control characters,
 * lone surrogates), walking by code point so emoji and CJK beyond the BMP
 * survive.
 */
fun escapeXml(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        i += Character.charCount(cp)
        when {
            cp == '&'.code -> out.append("&amp;")
            cp == '<'.code -> out.append("&lt;")
            cp == '>'.code -> out.append("&gt;")
            cp == '"'.code -> out.append("&quot;")
            cp == '\''.code -> out.append("&apos;")
            cp == 0x9 || cp == 0xA || cp == 0xD ||
                cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF ->
                out.appendCodePoint(cp)
            else -> Unit
        }
    }
    return out.toString()
}
