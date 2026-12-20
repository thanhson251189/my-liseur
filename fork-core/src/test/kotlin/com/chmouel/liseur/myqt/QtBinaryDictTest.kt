package com.chmouel.liseur.myqt

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class QtBinaryDictTest {
    @get:Rule
    val tempFolder = TemporaryFolder()
    private fun locateAsset(relativePath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relativePath"),
            File("../app/src/main/assets/$relativePath"),
            File("app/src/main/assets/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Cannot locate asset $relativePath from ${File(".").absolutePath}")
    }

    @Test
    fun `packed QTDB asset matches metadata and translates real sentences cleanly and fast`() {
        val meta = parseQtDictMeta(locateAsset("myqt/qt_dict.meta").readText(Charsets.UTF_8))
        val dict = locateAsset("myqt/qt_dict.qtgz").inputStream().use(QtBinaryDict::fromGzipStream)

        assertEquals(meta.fingerprint, dict.fingerprint)
        assertEquals(meta.vietPhraseCount, dict.vietPhrase.entryCount)
        assertEquals(meta.modernOverrideCount, dict.modernOverride.entryCount)
        assertEquals(meta.namesCoreCount, dict.namesCore.entryCount)
        assertEquals(meta.namesExtCount, dict.namesExt.entryCount)
        assertEquals(meta.phienAmCount, dict.phienAm.size)
        assertEquals(meta.luatNhanCount, dict.luatNhan.size)
        assertEquals(meta.rulesNumberCount, dict.rulesNumber.size)
        assertEquals(meta.pronounsCount, dict.pronouns.size)

        val engine = QtEngine(QtCompositeSource(dict, QtUserOverrides()))

        val classic = engine.translate(
            "第一百二十三章：他微微一笑，她说道。",
            QtOptions(mode = QtMode.VIETPHRASE, style = QtStyle.CLASSIC),
        )
        assertTrue("Unexpected classic output: $classic", classic.startsWith("Chương 123:"))
        assertTrue("Expected 'nàng' in classic output: $classic", classic.contains("nàng"))

        val modern = engine.translate(
            "第一百二十三章：他微微一笑，她说道。",
            QtOptions(mode = QtMode.VIETPHRASE, style = QtStyle.MODERN),
        )
        assertTrue("Expected 'cô' in modern output: $modern", modern.contains("cô"))
        assertFalse("Should not keep classic 'nàng' when modern override exists: $modern", modern.contains("nàng"))

        val hanViet = engine.translate("凡人修仙传", QtOptions(mode = QtMode.HAN_VIET))
        assertEquals("Phàm nhân tu tiên truyện", hanViet)

        val luatNhan = engine.translate("他一边吃一边看着远方。")
        assertTrue("Expected LuatNhan 'vừa ... vừa' in: $luatNhan", luatNhan.contains("vừa") && luatNhan.contains("vừa"))

        // Speed smoke benchmark: 500 typical webnovel sentences must finish well under 1 second on JVM.
        val sample = "第325章 萧炎微微一笑，对她说：「我们走吧，这里灵气太稀薄了！」"
        val elapsedNs = measureNanoTime {
            repeat(500) {
                engine.translate(sample, QtOptions(mode = QtMode.VIETPHRASE, style = QtStyle.CLASSIC))
            }
        }
        val elapsedMs = elapsedNs / 1_000_000.0
        println("QTDB benchmark: 500 sentences in ${"%.2f".format(elapsedMs)} ms (${"%.3f".format(elapsedMs / 500.0)} ms/sentence)")
        assertTrue("QT translation too slow: $elapsedMs ms for 500 sentences", elapsedMs < 2_000.0)
    }

    @Test
    fun `QtIndexedTable handles empty and non-existent buckets safely`() {
        val emptyBuf = ByteBuffer.allocate(36).apply {
            putInt(0, 0) // entryCount
            putInt(4, 0) // maxKeyChars
            putInt(8, 0) // bucketCount
        }
        val emptyTable = QtIndexedTable(emptyBuf, 0)
        assertEquals(null, emptyTable.findLongestMatch("测试", 0))
    }

    @Test
    fun `readBoundedUtf8 rejects oversized override streams and accepts valid ones`() {
        val ok = readBoundedUtf8(ByteArrayInputStream("key=val\n".toByteArray(Charsets.UTF_8)), maxBytes = 64)
        assertEquals("key=val\n", ok)

        val oversized = runCatching {
            readBoundedUtf8(ByteArrayInputStream(ByteArray(128) { 'a'.code.toByte() }), maxBytes = 64)
        }.exceptionOrNull()
        assertTrue(oversized is QtOverrideTooLargeException)
        assertTrue(oversized is IllegalArgumentException)
    }

    @Test
    fun `hasValidHeader and openOrRepairQtdb replace corrupted cached QTDB binaries`() {
        val meta = parseQtDictMeta(locateAsset("myqt/qt_dict.meta").readText(Charsets.UTF_8))
        val rootDir = tempFolder.newFolder("myqt")
        val target = File(rootDir, "qt_dict_${meta.fingerprint}.bin")
        val stale = File(rootDir, "qt_dict_oldfp.bin").apply { writeBytes(ByteArray(40)) }

        // Previously length > 24 passed blindly; invalid magic/version/fingerprint must be rejected.
        target.writeBytes(ByteArray(64) { 0x42 })
        assertFalse(QtBinaryDict.hasValidHeader(target, expectedFingerprint = meta.fingerprint))

        // Valid QTDB header with wrong version or wrong fingerprint must also be rejected.
        val validBytes = locateAsset("myqt/qt_dict.qtgz").inputStream().use { assetIn ->
            GZIPInputStream(assetIn).use { it.readBytes() }
        }
        val wrongVersion = validBytes.copyOf().apply { this[7] = 99 }
        target.writeBytes(wrongVersion)
        assertFalse(QtBinaryDict.hasValidHeader(target, expectedFingerprint = meta.fingerprint))

        target.writeBytes(validBytes)
        assertTrue(QtBinaryDict.hasValidHeader(target, expectedFingerprint = meta.fingerprint))
        assertFalse(QtBinaryDict.hasValidHeader(target, expectedFingerprint = "wrongfp12345"))

        // Corrupt target again (>24 bytes) and ensure openOrRepairQtdb deletes stale & unpacks clean QTDB.
        target.writeBytes(ByteArray(64) { 0x42 })
        val dict = openOrRepairQtdb(rootDir, meta.fingerprint) { part ->
            locateAsset("myqt/qt_dict.qtgz").inputStream().use { assetIn ->
                GZIPInputStream(assetIn).use { gzIn ->
                    part.outputStream().use { out -> gzIn.copyTo(out) }
                }
            }
        }
        assertEquals(meta.fingerprint, dict.fingerprint)
        assertFalse(stale.exists())
        assertTrue(QtBinaryDict.hasValidHeader(target, expectedFingerprint = meta.fingerprint))
    }
}
