package com.chmouel.liseur.myqt

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.Normalizer
import java.util.zip.GZIPInputStream

internal data class QtMatch(
    val charLength: Int,
    val value: String,
)

internal interface QtLookupTable {
    fun findLongestMatch(text: String, startPos: Int): QtMatch?
}

/**
 * Immutable, lock-free indexed lookup table backed by a `QTDB` v1 [ByteBuffer].
 * All reads use absolute index getters so concurrent threads never contend or
 * mutate shared buffer positions.
 */
internal class QtIndexedTable(
    private val buf: ByteBuffer,
    sectionOffset: Int,
) : QtLookupTable {
    val entryCount: Int = buf.getInt(sectionOffset)
    val maxKeyChars: Int = buf.getInt(sectionOffset + 4)
    private val bucketCount: Int = buf.getInt(sectionOffset + 8)
    private val bucketsStart: Int = sectionOffset + 12
    private val offsetsStart: Int = bucketsStart + bucketCount * BUCKET_BYTES
    private val blobStart: Int = offsetsStart + (entryCount + 1) * 4

    override fun findLongestMatch(text: String, startPos: Int): QtMatch? {
        if (entryCount == 0 || maxKeyChars == 0 || startPos >= text.length) return null
        val bucketRange = findBucket(text[startPos].code) ?: return null
        val lo = bucketRange.first
        val hi = bucketRange.second

        val maxChars = minOf(maxKeyChars, text.length - startPos)
        val queryBytes = ByteArray(maxChars * 4)
        val charEndBytes = IntArray(maxChars + 1)
        encodePrefixUtf8(text, startPos, maxChars, queryBytes, charEndBytes)

        var hiBound = hi
        var charLen = maxChars
        while (charLen > 0) {
            val qLen = charEndBytes[charLen]
            val idx = upperBound(lo, hiBound, queryBytes, qLen) - 1
            if (idx < lo) break

            val entryStart = buf.getInt(offsetsStart + idx * 4)
            val entryEnd = buf.getInt(offsetsStart + (idx + 1) * 4)
            val keyLen = buf.get(blobStart + entryStart).toInt() and 0xFF
            val keyOff = blobStart + entryStart + 1
            val lcp = commonPrefixBytes(keyOff, keyLen, queryBytes, qLen)

            if (lcp == keyLen) {
                val matchedChars = if (lcp == qLen) charLen else findCharCountForBytes(charEndBytes, charLen, lcp)
                if (matchedChars <= 0) break
                val valOff = keyOff + keyLen
                val valLen = (entryEnd - entryStart) - 1 - keyLen
                return QtMatch(matchedChars, decodeUtf8(valOff, valLen))
            }

            hiBound = idx
            var nextCharLen = charLen - 1
            while (nextCharLen > 0 && charEndBytes[nextCharLen] > lcp) {
                nextCharLen--
            }
            charLen = nextCharLen
        }
        return null
    }

    private fun findBucket(firstChar: Int): Pair<Int, Int>? {
        var lo = 0
        var hi = bucketCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val pos = bucketsStart + mid * BUCKET_BYTES
            val code = buf.getInt(pos)
            when {
                code < firstChar -> lo = mid + 1
                code > firstChar -> hi = mid - 1
                else -> return buf.getInt(pos + 4) to buf.getInt(pos + 8)
            }
        }
        return null
    }

    private fun upperBound(lo: Int, hi: Int, query: ByteArray, qLen: Int): Int {
        var left = lo
        var right = hi
        while (left < right) {
            val mid = (left + right) ushr 1
            if (compareEntryKey(mid, query, qLen) <= 0) {
                left = mid + 1
            } else {
                right = mid
            }
        }
        return left
    }

    private fun compareEntryKey(idx: Int, query: ByteArray, qLen: Int): Int {
        val entryStart = buf.getInt(offsetsStart + idx * 4)
        val keyLen = buf.get(blobStart + entryStart).toInt() and 0xFF
        val keyOff = blobStart + entryStart + 1
        val limit = minOf(keyLen, qLen)
        for (i in 0 until limit) {
            val a = buf.get(keyOff + i).toInt() and 0xFF
            val b = query[i].toInt() and 0xFF
            if (a != b) return a - b
        }
        return keyLen - qLen
    }

    private fun commonPrefixBytes(keyOff: Int, keyLen: Int, query: ByteArray, qLen: Int): Int {
        val limit = minOf(keyLen, qLen)
        var i = 0
        while (i < limit && buf.get(keyOff + i) == query[i]) {
            i++
        }
        return i
    }

    private fun decodeUtf8(offset: Int, length: Int): String {
        if (length <= 0) return ""
        val bytes = ByteArray(length)
        for (i in 0 until length) {
            bytes[i] = buf.get(offset + i)
        }
        return String(bytes, Charsets.UTF_8)
    }

    private companion object {
        const val BUCKET_BYTES = 12

        fun findCharCountForBytes(charEndBytes: IntArray, maxCharLen: Int, targetBytes: Int): Int {
            for (c in maxCharLen downTo 1) {
                if (charEndBytes[c] == targetBytes) return c
            }
            return 0
        }

        fun encodePrefixUtf8(
            text: String,
            startPos: Int,
            maxChars: Int,
            outBytes: ByteArray,
            charEndBytes: IntArray,
        ) {
            var bytePos = 0
            var c = 0
            while (c < maxChars) {
                val ch = text[startPos + c]
                val code = ch.code
                when {
                    code < 0x80 -> {
                        outBytes[bytePos++] = code.toByte()
                        c += 1
                        charEndBytes[c] = bytePos
                    }
                    code < 0x800 -> {
                        outBytes[bytePos++] = (0xC0 or (code shr 6)).toByte()
                        outBytes[bytePos++] = (0x80 or (code and 0x3F)).toByte()
                        c += 1
                        charEndBytes[c] = bytePos
                    }
                    Character.isHighSurrogate(ch) &&
                        c + 1 < maxChars &&
                        Character.isLowSurrogate(text[startPos + c + 1]) -> {
                        val cp = Character.toCodePoint(ch, text[startPos + c + 1])
                        outBytes[bytePos++] = (0xF0 or (cp shr 18)).toByte()
                        outBytes[bytePos++] = (0x80 or ((cp shr 12) and 0x3F)).toByte()
                        outBytes[bytePos++] = (0x80 or ((cp shr 6) and 0x3F)).toByte()
                        outBytes[bytePos++] = (0x80 or (cp and 0x3F)).toByte()
                        charEndBytes[c + 1] = bytePos
                        c += 2
                        charEndBytes[c] = bytePos
                    }
                    else -> {
                        outBytes[bytePos++] = (0xE0 or (code shr 12)).toByte()
                        outBytes[bytePos++] = (0x80 or ((code shr 6) and 0x3F)).toByte()
                        outBytes[bytePos++] = (0x80 or (code and 0x3F)).toByte()
                        c += 1
                        charEndBytes[c] = bytePos
                    }
                }
            }
        }
    }
}

/**
 * In-memory lookup table for small user override dictionaries (`Names`, `VietPhrase`)
 * and unit tests. Buckets entries by first char and sorts longest-first per bucket.
 */
internal class QtMemoryTable(entries: Map<String, String>) : QtLookupTable {
    private val buckets: Map<Char, List<Pair<String, String>>> = entries
        .asSequence()
        .filter { it.key.isNotEmpty() && it.value.isNotEmpty() }
        .map { it.key to it.value }
        .groupBy { it.first[0] }
        .mapValues { (_, list) -> list.sortedByDescending { it.first.length } }

    val size: Int = entries.size

    override fun findLongestMatch(text: String, startPos: Int): QtMatch? {
        if (startPos >= text.length) return null
        val candidates = buckets[text[startPos]] ?: return null
        for ((key, value) in candidates) {
            if (text.startsWith(key, startPos)) {
                return QtMatch(key.length, value)
            }
        }
        return null
    }

    companion object {
        val EMPTY = QtMemoryTable(emptyMap())
    }
}

/** Parsed `QTDB` v1 container exposing all 8 dictionary sections. */
internal class QtBinaryDict(rawBuffer: ByteBuffer) {
    private val buf: ByteBuffer = rawBuffer.duplicate().order(ByteOrder.BIG_ENDIAN)

    val fingerprint: String
    val vietPhrase: QtIndexedTable
    val modernOverride: QtIndexedTable
    val namesCore: QtIndexedTable
    val namesExt: QtIndexedTable
    val phienAm: Map<Char, String>
    val luatNhan: List<Pair<String, String>>
    val rulesNumber: List<Pair<String, String>>
    val pronouns: Map<String, String>

    init {
        val magic = ByteArray(4) { i -> buf.get(i) }
        require(magic.contentEquals(MAGIC)) { "Invalid QTDB header magic" }
        val version = buf.getInt(4)
        require(version == VERSION) { "Unsupported QTDB version: $version" }
        val fpBytes = ByteArray(12) { i -> buf.get(8 + i) }
        fingerprint = String(fpBytes, Charsets.US_ASCII)

        val sectionCount = buf.getInt(20)
        val sections = HashMap<Int, Int>(sectionCount)
        for (i in 0 until sectionCount) {
            val dirPos = 24 + i * 12
            val id = buf.getInt(dirPos)
            val offset = buf.getInt(dirPos + 4)
            sections[id] = offset
        }

        vietPhrase = QtIndexedTable(buf, sections.getValue(SECTION_VIETPHRASE))
        modernOverride = QtIndexedTable(buf, sections.getValue(SECTION_MODERN_OVERRIDE))
        namesCore = QtIndexedTable(buf, sections.getValue(SECTION_NAMES_CORE))
        namesExt = QtIndexedTable(buf, sections.getValue(SECTION_NAMES_EXT))
        phienAm = readPhienAm(sections.getValue(SECTION_PHIEN_AM))
        luatNhan = readKvList(sections.getValue(SECTION_LUAT_NHAN))
        rulesNumber = readKvList(sections.getValue(SECTION_RULES_NUMBER))
        pronouns = readKvList(sections.getValue(SECTION_PRONOUNS)).toMap()
    }

    private fun readPhienAm(offset: Int): Map<Char, String> {
        val count = buf.getInt(offset)
        var pos = offset + 4
        val out = HashMap<Char, String>(count * 4 / 3 + 1)
        for (i in 0 until count) {
            val code = buf.getShort(pos).toInt() and 0xFFFF
            val valLen = buf.getShort(pos + 2).toInt() and 0xFFFF
            pos += 4
            val bytes = ByteArray(valLen) { b -> buf.get(pos + b) }
            pos += valLen
            out[code.toChar()] = String(bytes, Charsets.UTF_8)
        }
        return out
    }

    private fun readKvList(offset: Int): List<Pair<String, String>> {
        val count = buf.getInt(offset)
        var pos = offset + 4
        val out = ArrayList<Pair<String, String>>(count)
        for (i in 0 until count) {
            val keyLen = buf.getShort(pos).toInt() and 0xFFFF
            val valLen = buf.getShort(pos + 2).toInt() and 0xFFFF
            pos += 4
            val kBytes = ByteArray(keyLen) { b -> buf.get(pos + b) }
            pos += keyLen
            val vBytes = ByteArray(valLen) { b -> buf.get(pos + b) }
            pos += valLen
            out.add(String(kBytes, Charsets.UTF_8) to String(vBytes, Charsets.UTF_8))
        }
        return out
    }

    companion object {
        private val MAGIC = byteArrayOf('Q'.code.toByte(), 'T'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte())
        private const val VERSION = 1
        private const val HEADER_BYTES = 24

        private const val SECTION_VIETPHRASE = 1
        private const val SECTION_MODERN_OVERRIDE = 2
        private const val SECTION_NAMES_CORE = 3
        private const val SECTION_NAMES_EXT = 4
        private const val SECTION_PHIEN_AM = 5
        private const val SECTION_LUAT_NHAN = 6
        private const val SECTION_RULES_NUMBER = 7
        private const val SECTION_PRONOUNS = 8

        fun hasValidHeader(file: File, expectedFingerprint: String? = null): Boolean {
            if (!file.isFile) return false
            val length = file.length()
            if (length <= HEADER_BYTES) return false
            return runCatching {
                val header = ByteArray(HEADER_BYTES)
                file.inputStream().use { input ->
                    var offset = 0
                    while (offset < HEADER_BYTES) {
                        val read = input.read(header, offset, HEADER_BYTES - offset)
                        if (read < 0) return@runCatching false
                        offset += read
                    }
                }
                val buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
                val magic = ByteArray(4) { i -> buf.get(i) }
                if (!magic.contentEquals(MAGIC)) return@runCatching false
                if (buf.getInt(4) != VERSION) return@runCatching false
                if (!expectedFingerprint.isNullOrBlank()) {
                    val fpBytes = ByteArray(12) { i -> buf.get(8 + i) }
                    if (String(fpBytes, Charsets.US_ASCII) != expectedFingerprint) return@runCatching false
                }
                val sectionCount = buf.getInt(20)
                sectionCount > 0 && HEADER_BYTES.toLong() + sectionCount.toLong() * 12L <= length
            }.getOrDefault(false)
        }

        fun fromGzipStream(input: InputStream): QtBinaryDict {
            val out = ByteArrayOutputStream()
            GZIPInputStream(input).use { gz -> gz.copyTo(out, bufferSize = 32 * 1024) }
            return QtBinaryDict(ByteBuffer.wrap(out.toByteArray()))
        }
    }
}

internal data class QtDictMeta(
    val fingerprint: String = "",
    val vietPhraseCount: Int = 0,
    val modernOverrideCount: Int = 0,
    val namesCoreCount: Int = 0,
    val namesExtCount: Int = 0,
    val phienAmCount: Int = 0,
    val luatNhanCount: Int = 0,
    val rulesNumberCount: Int = 0,
    val pronounsCount: Int = 0,
)

internal fun parseQtDictMeta(text: String): QtDictMeta {
    val kv = HashMap<String, String>()
    for (line in text.lineSequence()) {
        val idx = line.indexOf('=')
        if (idx > 0) {
            kv[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
        }
    }
    return QtDictMeta(
        fingerprint = kv["fingerprint"].orEmpty(),
        vietPhraseCount = kv["vietphrase"]?.toIntOrNull() ?: 0,
        modernOverrideCount = kv["modern_override"]?.toIntOrNull() ?: 0,
        namesCoreCount = kv["names_core"]?.toIntOrNull() ?: 0,
        namesExtCount = kv["names_ext"]?.toIntOrNull() ?: 0,
        phienAmCount = kv["phien_am"]?.toIntOrNull() ?: 0,
        luatNhanCount = kv["luat_nhan"]?.toIntOrNull() ?: 0,
        rulesNumberCount = kv["rules_number"]?.toIntOrNull() ?: 0,
        pronounsCount = kv["pronouns"]?.toIntOrNull() ?: 0,
    )
}

internal enum class QtOverrideKind(
    val fileName: String,
    val firstMeaningOnly: Boolean,
) {
    NAMES("names.txt", true),
    VIETPHRASE("vietphrase.txt", true),
    LUAT_NHAN("luatnhan.txt", false),
}

internal data class QtUserOverrides(
    val names: QtMemoryTable = QtMemoryTable.EMPTY,
    val vietPhrase: QtMemoryTable = QtMemoryTable.EMPTY,
    val luatNhanRules: List<Pair<String, String>> = emptyList(),
)

internal fun parseUserOverrideEntries(
    text: String,
    firstMeaningOnly: Boolean,
): List<Pair<String, String>> {
    val dedup = LinkedHashMap<String, String>()
    for (rawLine in text.lineSequence()) {
        val line = rawLine.removePrefix("\uFEFF").trim()
        if (line.isEmpty()) continue
        val eq = line.indexOf('=')
        if (eq <= 0) continue
        val key = normalizeNfc(line.substring(0, eq).trim())
        val rawVal = line.substring(eq + 1).trim()
        if (key.isEmpty() || rawVal.isEmpty()) continue
        val normalizedVal = if (firstMeaningOnly) {
            normalizeNfc(
                rawVal
                    .replace('|', '/')
                    .substringBefore('/')
                    .trim(),
            )
        } else {
            normalizeNfc(rawVal)
        }
        if (normalizedVal.isNotEmpty()) {
            dedup[key] = normalizedVal
        }
    }
    return dedup.entries.map { it.key to it.value }
}

private fun normalizeNfc(text: String): String =
    if (Normalizer.isNormalized(text, Normalizer.Form.NFC)) {
        text
    } else {
        Normalizer.normalize(text, Normalizer.Form.NFC)
    }

internal const val MAX_QT_OVERRIDE_BYTES = 16 * 1024 * 1024

internal class QtOverrideTooLargeException(message: String) : IllegalArgumentException(message)

internal class QtOverrideEmptyException(message: String) : IllegalArgumentException(message)

internal fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_QT_OVERRIDE_BYTES): String {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > maxBytes) throw QtOverrideTooLargeException("Override dictionary exceeds size limit")
        out.write(buffer, 0, read)
    }
    return out.toByteArray().toString(Charsets.UTF_8)
}

internal fun openOrRepairQtdb(
    rootDir: File,
    rawFingerprint: String,
    unpackAssetTo: (File) -> Unit,
): QtBinaryDict {
    val fp = rawFingerprint.ifBlank { "default" }
    val expectedFp = rawFingerprint.takeIf { it.isNotBlank() }
    val target = File(rootDir, "qt_dict_$fp.bin")

    fun ensureFile(forceUnpack: Boolean): File {
        rootDir.mkdirs()
        if (!forceUnpack && QtBinaryDict.hasValidHeader(target, expectedFingerprint = expectedFp)) {
            return target
        }

        // Remove stale unpacked binaries from earlier dictionary revisions.
        rootDir.listFiles { file ->
            file.isFile && file.name.startsWith("qt_dict_") && file.name.endsWith(".bin") && file.name != target.name
        }?.forEach { it.delete() }

        val part = File(rootDir, "${target.name}.part")
        if (part.exists()) part.delete()
        unpackAssetTo(part)
        if (target.exists()) target.delete()
        check(part.renameTo(target)) { "Failed to finalize unpacked QT dictionary" }
        return target
    }

    fun mapAndParse(binFile: File): QtBinaryDict {
        val mapped = RandomAccessFile(binFile, "r").use { raf ->
            raf.channel.map(FileChannel.MapMode.READ_ONLY, 0L, raf.length())
        }
        return QtBinaryDict(mapped)
    }

    return try {
        mapAndParse(ensureFile(forceUnpack = false))
    } catch (error: RuntimeException) {
        when (error) {
            is IllegalArgumentException,
            is IndexOutOfBoundsException,
            is NoSuchElementException,
            is BufferUnderflowException,
            -> {
                target.delete()
                mapAndParse(ensureFile(forceUnpack = true))
            }
            else -> throw error
        }
    }
}

/**
 * Unpacks the gzipped `QTDB` binary atomically into app files on first use,
 * memory-maps it read-only, and manages optional user override dictionaries.
 */
internal class QtDictStore(context: Context) {
    private val appContext = context.applicationContext
    private val rootDir = File(appContext.filesDir, "myqt")
    private val overridesDir = File(rootDir, "overrides")
    private val openLock = Any()

    @Volatile
    private var cachedDict: QtBinaryDict? = null

    val meta: QtDictMeta by lazy {
        runCatching {
            appContext.assets.open(META_ASSET).bufferedReader(Charsets.UTF_8).use { reader ->
                parseQtDictMeta(reader.readText())
            }
        }.getOrDefault(QtDictMeta())
    }

    fun openBaseDict(): QtBinaryDict {
        cachedDict?.let { return it }
        synchronized(openLock) {
            cachedDict?.let { return it }
            return openOrRepairQtdb(rootDir, meta.fingerprint) { part ->
                appContext.assets.open(DICT_ASSET).use { assetIn ->
                    GZIPInputStream(assetIn).use { gzIn ->
                        part.outputStream().use { fileOut ->
                            gzIn.copyTo(fileOut, bufferSize = 64 * 1024)
                        }
                    }
                }
            }.also { cachedDict = it }
        }
    }

    fun overrideCount(kind: QtOverrideKind): Int {
        val file = File(overridesDir, kind.fileName)
        if (!file.isFile) return 0
        return runCatching {
            file.useLines(Charsets.UTF_8) { lines -> lines.count { it.contains('=') } }
        }.getOrDefault(0)
    }

    fun loadOverrides(): QtUserOverrides {
        val namesList = readOverrideFile(QtOverrideKind.NAMES)
        val vpList = readOverrideFile(QtOverrideKind.VIETPHRASE)
        val lnList = readOverrideFile(QtOverrideKind.LUAT_NHAN)
        return QtUserOverrides(
            names = if (namesList.isEmpty()) QtMemoryTable.EMPTY else QtMemoryTable(namesList.toMap()),
            vietPhrase = if (vpList.isEmpty()) QtMemoryTable.EMPTY else QtMemoryTable(vpList.toMap()),
            luatNhanRules = lnList,
        )
    }

    fun importOverride(kind: QtOverrideKind, input: InputStream): Int {
        val raw = readBoundedUtf8(input, MAX_QT_OVERRIDE_BYTES)
        val entries = parseUserOverrideEntries(raw, firstMeaningOnly = kind.firstMeaningOnly)
        if (entries.isEmpty()) throw QtOverrideEmptyException("No valid key=value entries found")
        overridesDir.mkdirs()
        val target = File(overridesDir, kind.fileName)
        val part = File(overridesDir, "${kind.fileName}.part")
        try {
            part.writeText(
                entries.joinToString(separator = "\n", postfix = "\n") { (k, v) -> "$k=$v" },
                Charsets.UTF_8,
            )
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (error: Throwable) {
            part.delete()
            throw error
        }
        return entries.size
    }

    fun clearOverride(kind: QtOverrideKind) {
        val target = File(overridesDir, kind.fileName)
        if (target.exists()) target.delete()
    }

    private fun readOverrideFile(kind: QtOverrideKind): List<Pair<String, String>> {
        val file = File(overridesDir, kind.fileName)
        if (!file.isFile) return emptyList()
        return runCatching {
            parseUserOverrideEntries(file.readText(Charsets.UTF_8), firstMeaningOnly = kind.firstMeaningOnly)
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val DICT_ASSET = "myqt/qt_dict.qtgz"
        private const val META_ASSET = "myqt/qt_dict.meta"
    }
}
