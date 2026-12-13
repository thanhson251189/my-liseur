package com.chmouel.liseur.mymoxhimt

import java.io.IOException
import org.json.JSONArray

/**
 * One of the downloadable MoxhiMT-family model sets. All are zh→vi Marian
 * models trained by Vietnamese authors and share one 24k joint tokenizer
 * family. Each set lives in its own folder, so several can sit on the
 * phone at once and switching between downloaded sets is instant.
 */
internal enum class MoxhiModelSet(
    /** Folder name under `noBackupFilesDir/mymoxhimt`. */
    val folder: String,
    /** The Hugging Face repo serving this set. */
    val repo: String,
    /**
     * The commit this fork checked the model of: its graphs ran against
     * the author's own sample sentence (see [MoxhiModelStore]). Files are
     * fetched at this commit, so nothing the repo does later can put
     * untested bytes on a phone; a new commit reaches readers through a
     * code change that re-ran the sample.
     */
    val revision: String,
    /** Beams the decoder keeps per step; 1 means plain greedy argmax. */
    val beamWidth: Int,
    /** Decode-generation tag: bumped when a set's decoding, or the repair of its
     * answer, changes what a sentence comes out as. */
    val gen: Int,
) {
    /** int8 ONNX export of DanVP's MoxhiMT-60 (~87 MB): newest, strongest. */
    MOXHI60("model-60", "yennguyen45/moxhimt-60-web", "907cfd51a52aaaac6323fa8bd749aeb00020c2f3", 4, 2),

    /** FP32 export of DanVP's MoxhiMT-30 (~234 MB): the fork's first model. */
    MOXHI30("model-30", "DanVP/MoxhiMT-30-onnx", "d075b5cf2fbde5a458577bcb7eb16878456374ba", 4, 2),

    /** int8 export of ngocdang83's HachimiMT-30 (~57 MB): smallest, fastest. */
    HACHIMI30("model-hachimi30", "DanVP/HachimiMT-30-zh-vi-onnx", "119842e40220585a54f943ca494ddfc89edf0df5", 4, 2),

    /**
     * fp16 export of ngocdang83's HachimiMT-60-QT (~150 MB): the community
     * favourite at paragraph level. Split export with a trimmed OUTPUT
     * vocabulary and fp16 tensors (see `MoxhiOnnxTranslator`); the q8
     * sibling is avoided — its decoder returns eos on the first step
     * (verified on PC against the author's own test sentence). Trimmed
     * columns are OUTPUT-space only: the re-fed prefix must map through
     * keepIds back to real ids, which was this set's original bug
     * (fluent-but-wrong Vietnamese, exactly the exporter README's warning).
     */
    HACHIMI60("model-hachimi60", "DungxND/HachimiMT-60-QT-ONNX", "aeffd97762af7268082d88b58995929b7375d08d", 4, 3),
}

/**
 * One downloadable file of a model set: its path in [repo], the [revision]
 * it is taken at, and the bytes verified there — [sha256] of the whole
 * file and its [size]. A download whose digest differs is refused rather
 * than installed, and a phone's copy that no longer matches is treated as
 * missing, so it is fetched again.
 *
 * The digests are read from the repo (Hugging Face reports them for
 * LFS-stored files) or computed from the file itself for the plain git
 * ones, when the set was pinned.
 */
internal data class MoxhiModelFile(
    /** `owner/name` on Hugging Face; not always [MoxhiModelSet.repo], see the borrowed tokenizer. */
    val repo: String,
    /** Commit the file is fetched at, never a branch. */
    val revision: String,
    /** Path inside the repo, such as `onnx/encoder_model.onnx`. */
    val path: String,
    /** SHA-256 of the file's bytes, lowercase hex. */
    val sha256: String,
    /** The same file's length in bytes. */
    val size: Long,
) {
    /** Flat local name; the four names are distinct without their folders. */
    val fileName: String get() = path.substringAfterLast('/')

    /** Direct download link for the pinned commit; Hugging Face redirects it to its CDN. */
    val url: String get() = "https://huggingface.co/$repo/resolve/$revision/$path"

    /**
     * Whether the bytes on this phone are this file: [stored] the record
     * written when they were fetched, [diskBytes] what is there now. The
     * digest is what was verified on download, so a matching record plus a
     * matching length is enough to run; a `.meta` written by an older app,
     * which pinned nothing, no longer counts and the file comes back.
     */
    fun isWhole(stored: MoxhiDownloadedVersion?, diskBytes: Long): Boolean =
        stored != null && stored.sha256 == sha256 && diskBytes == size
}

/** What one downloaded file was when it was fetched, kept beside it. */
internal data class MoxhiDownloadedVersion(
    val size: Long,
    val sha256: String,
) {
    /** One `key=value` per line; values never contain a line break. */
    fun encode(): String = buildString {
        append("size=").append(size).append('\n')
        append("sha256=").append(sha256).append('\n')
    }

    companion object {
        /** The record, or null when it names no digest; unknown keys (an old `etag`) are ignored. */
        fun parse(text: String): MoxhiDownloadedVersion? {
            val fields = mutableMapOf<String, String>()
            text.lineSequence().forEach { line ->
                val separator = line.indexOf('=')
                if (separator > 0) fields[line.substring(0, separator)] = line.substring(separator + 1)
            }
            val size = fields["size"]?.toLongOrNull() ?: return null
            val sha256 = fields["sha256"]?.takeIf { it.isNotBlank() } ?: return null
            return MoxhiDownloadedVersion(size = size, sha256 = sha256)
        }
    }
}

/** The downloaded bytes did not match the pinned file, twice over. */
internal class MoxhiChecksumMismatch(private val file: MoxhiModelFile) :
    IOException("Downloaded ${file.fileName} is not the pinned model")

internal object MoxhiModelFiles {

    /**
     * The files of one downloadable model set. The sets name their ONNX
     * graphs differently, so callers reach them by role, never by
     * literal name. HachimiMT-60-QT ships no tokenizer of its own: its
     * SentencePiece tables are byte-identical to MoxhiMT-60's, so its
     * ready fast-tokenizer file is fetched from that repo.
     */
    fun filesFor(set: MoxhiModelSet): List<MoxhiModelFile> = when (set) {
        MoxhiModelSet.MOXHI60 -> listOf(
            pinned(set, "config.json", "19d88683fb058a1a48a88e9435b274a1bb6bd61a2d8938e7ee1139dd93f3f137", 900),
            pinned(set, "tokenizer.json", "8c09cd316b018623c6d5a7215ef9b74429e1e62a75b4dbb643bbe6117e5b1bdb", 1284027),
            pinned(set, "onnx/encoder_model_quantized.onnx", "5df641619bf518890fe90e0ad9e8f85664398d8ecdcfdd9603a1f45899d9a171", 46486972),
            pinned(set, "onnx/decoder_model_merged_quantized.onnx", "e75e66654a8c0844be0de4e27447fffe638aa57564867d159ba7368b76c5a037", 38988324),
        )
        MoxhiModelSet.MOXHI30 -> listOf(
            pinned(set, "config.json", "dcd87fc4943ae7abfa55a2e644e38bd01f14fe389a7c95971af1a06b1e3c6314", 861),
            pinned(set, "tokenizer.json", "2ed3d4bb16a2c24240aacb2a68dc6d07335025ee050763974071aea7b8820785", 1939003),
            pinned(set, "onnx/encoder_model.onnx", "d7813a888c13e855f44795b1655d2296f1fbe2007b042b8c7b9fd9f3680de7f6", 121279980),
            pinned(set, "onnx/decoder_model_merged.onnx", "85bbbc47ebbf3c42f49cb5bb5a75cf416d2ac00dc2076a381ebcd858890fcf37", 112951061),
        )
        MoxhiModelSet.HACHIMI30 -> listOf(
            pinned(set, "config.json", "a7e522676a4f15045e53696a3b03d044bae4662f4c38e201b1368eec113c93c0", 861),
            pinned(set, "tokenizer.json", "3efe865352387e4bf33883ed13de6cff3fa1e20133b98327b706836117b9da5f", 1982019),
            pinned(set, "onnx/encoder_model_quantized.onnx", "bf8a5fdacae1e557eeef0e11988056f45adbfaa6a485a399ac3089f32b59c749", 25837611),
            pinned(set, "onnx/decoder_model_merged_quantized.onnx", "3e996ae0162db840971ac8a8028833d62637f9e930e2bcfbdc6f2bbdb422049d", 28775759),
        )
        // The q8 export ships a broken decoder (argmax returns eos on the
        // first step); fp16 is the precision the exporter itself tests and
        // defaults to, and its graph needs no `decoder_with_past`.
        MoxhiModelSet.HACHIMI60 -> listOf(
            pinned(set, "fp16/config.json", "4e38f18b51578b6a3ec9480601e196f4c143c28e665e77c1dd02bd26d9db8e5f", 885),
            pinned(set, "fp16/trim_meta.json", "7794d56806f8f968a5d99d601b0af7a23b54ce475091ea373a019dfd6a2fc792", 66092),
            pinned(set, "fp16/encoder_model.onnx", "b8b115ddbb80ab53bba2c5407bb1f5e350f68260faef3b8cc198d75242594cc8", 92355861),
            pinned(set, "fp16/decoder_model.onnx", "af40379ed13331be183ae0c7cf02b0b6421b43b9aaa3a022265d11f632178177", 56586248),
        ) + pinned(
            MoxhiModelSet.MOXHI60,
            "tokenizer.json",
            "8c09cd316b018623c6d5a7215ef9b74429e1e62a75b4dbb643bbe6117e5b1bdb",
            1284027,
        )
    }

    private fun pinned(set: MoxhiModelSet, path: String, sha256: String, size: Long) =
        MoxhiModelFile(set.repo, set.revision, path, sha256, size)

    /** The encoder graph of [set]: the file whose hash identifies the model. */
    fun encoderOf(set: MoxhiModelSet): MoxhiModelFile =
        filesFor(set).first { "encoder" in it.fileName }

    fun decoderOf(set: MoxhiModelSet): MoxhiModelFile =
        filesFor(set).first { "decoder" in it.fileName }

    fun configOf(set: MoxhiModelSet): MoxhiModelFile =
        filesFor(set).first { it.fileName == "config.json" }

    fun tokenizerOf(set: MoxhiModelSet): MoxhiModelFile =
        filesFor(set).first { it.fileName == "tokenizer.json" }

    /** The trimmed-vocabulary table, present only for split exports like HachimiMT-60-QT. */
    fun trimMetaOf(set: MoxhiModelSet): MoxhiModelFile? =
        filesFor(set).firstOrNull { it.fileName == "trim_meta.json" }
}

/**
 * Asking a repo whether its `main` has moved past this fork's pin, so a
 * reader hears that a newer model exists without the app ever fetching
 * untested bytes. Only the set's own repo is asked; a borrowed file (the
 * HachimiMT-60-QT tokenizer) belongs to a set asked in its own turn.
 */
internal object MoxhiUpdates {
    /** Where the repo's current file list lives; a few kilobytes of JSON. */
    fun treeUrl(repo: String) = "https://huggingface.co/api/models/$repo/tree/main?recursive=true"

    /**
     * Whether [json] — the repo's file list on `main` — differs from the
     * pinned [files] of that repo. A file reported by LFS gives its
     * SHA-256, which decides; a plain git file is compared by length, and
     * one that left the repo counts as moved.
     */
    fun drifted(json: String, files: List<MoxhiModelFile>): Boolean {
        val array = JSONArray(json)
        val entries = (0 until array.length()).asSequence()
            .map(array::getJSONObject)
            .filter { it.optString("type") == "file" }
            .associateBy { it.optString("path") }
        return files.any { file ->
            val entry = entries[file.path] ?: return@any true
            val current = entry.optJSONObject("lfs")?.optString("oid").orEmpty()
            if (current.isNotBlank()) current != file.sha256 else entry.optLong("size", -1) != file.size
        }
    }
}
