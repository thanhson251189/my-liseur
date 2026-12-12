package com.chmouel.liseur.mymoxhimt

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
    /** Beams the decoder keeps per step; 1 means plain greedy argmax. */
    val beamWidth: Int,
    /** Decode-generation tag: bumped when a set's decoding changes. */
    val gen: Int,
) {
    /** int8 ONNX export of DanVP's MoxhiMT-60 (~87 MB): newest, strongest. */
    MOXHI60("model-60", "yennguyen45/moxhimt-60-web", 4, 1),

    /** FP32 export of DanVP's MoxhiMT-30 (~234 MB): the fork's first model. */
    MOXHI30("model-30", "DanVP/MoxhiMT-30-onnx", 4, 1),

    /** int8 export of ngocdang83's HachimiMT-30 (~57 MB): smallest, fastest. */
    HACHIMI30("model-hachimi30", "DanVP/HachimiMT-30-zh-vi-onnx", 4, 1),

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
    HACHIMI60("model-hachimi60", "DungxND/HachimiMT-60-QT-ONNX", 4, 2),
}

/**
 * The files of one downloadable model set, by their path in its
 * Hugging Face repo. The set lives in this fork's own folder only; the
 * upstream code never names it.
 */
internal data class MoxhiModelFile(
    /** Path inside the repo, such as `onnx/encoder_model.onnx`. */
    val path: String,
    /** Direct download link, followed as the repo changes. */
    val url: String,
) {
    /** Flat local name; the four names are distinct without their folders. */
    val fileName: String get() = path.substringAfterLast('/')
}

/** What the repo answered for one file when it was checked. */
internal data class MoxhiRemoteVersion(
    val etag: String?,
    /** Content length in bytes, or -1 when the repo did not say. */
    val size: Long,
)

/** What one downloaded file was when it was fetched, kept beside it. */
internal data class MoxhiDownloadedVersion(
    val etag: String?,
    val size: Long,
    val sha256: String,
) {
    /**
     * Whether [remote] is still this download. An etag names the bytes, so
     * it wins when both sides have one; otherwise the size must agree.
     */
    fun matches(remote: MoxhiRemoteVersion): Boolean {
        val mine = etag?.takeIf { it.isNotBlank() }
        val theirs = remote.etag?.takeIf { it.isNotBlank() }
        if (mine != null && theirs != null) return mine == theirs
        return remote.size >= 0 && size == remote.size
    }

    /** One `key=value` per line; values never contain a line break. */
    fun encode(): String = buildString {
        append("etag=").append(etag.orEmpty()).append('\n')
        append("size=").append(size).append('\n')
        append("sha256=").append(sha256).append('\n')
    }

    companion object {
        fun parse(text: String): MoxhiDownloadedVersion? {
            val fields = mutableMapOf<String, String>()
            text.lineSequence().forEach { line ->
                val separator = line.indexOf('=')
                if (separator > 0) fields[line.substring(0, separator)] = line.substring(separator + 1)
            }
            val size = fields["size"]?.toLongOrNull() ?: return null
            val sha256 = fields["sha256"]?.takeIf { it.isNotBlank() } ?: return null
            return MoxhiDownloadedVersion(
                etag = fields["etag"]?.takeIf { it.isNotBlank() },
                size = size,
                sha256 = sha256,
            )
        }
    }
}

internal object MoxhiModelFiles {

    // Deliberately the repo's main branch, not a pinned commit: when a
    // repo publishes a new model, the next check sees it and the store
    // replaces the download. The cost is trusting that repo.
    private fun baseUrl(set: MoxhiModelSet) = "https://huggingface.co/${set.repo}/resolve/main/"

    /**
     * The files of one downloadable model set. The sets name their ONNX
     * graphs differently, so callers reach them by role, never by
     * literal name. HachimiMT-60-QT ships no tokenizer of its own: its
     * SentencePiece tables are byte-identical to MoxhiMT-60's, so its
     * ready fast-tokenizer file is fetched from that repo.
     */
    fun filesFor(set: MoxhiModelSet): List<MoxhiModelFile> = when (set) {
        MoxhiModelSet.MOXHI60 -> listOf(
            "config.json",
            "tokenizer.json",
            "onnx/encoder_model_quantized.onnx",
            "onnx/decoder_model_merged_quantized.onnx",
        ).map { relative(set, it) }
        MoxhiModelSet.MOXHI30 -> listOf(
            "config.json",
            "tokenizer.json",
            "onnx/encoder_model.onnx",
            "onnx/decoder_model_merged.onnx",
        ).map { relative(set, it) }
        MoxhiModelSet.HACHIMI30 -> listOf(
            "config.json",
            "tokenizer.json",
            "onnx/encoder_model_quantized.onnx",
            "onnx/decoder_model_merged_quantized.onnx",
        ).map { relative(set, it) }
        MoxhiModelSet.HACHIMI60 -> listOf(
            "fp16/config.json",
            "fp16/trim_meta.json",
            "fp16/encoder_model.onnx",
            // The q8 export ships a broken decoder (argmax returns eos on
            // the first step); fp16 is the precision the exporter itself
            // tests and defaults to. The graph runs full recompute per
            // step, so decoder_with_past is not needed here.
            "fp16/decoder_model.onnx",
        ).map { relative(set, it) } +
            MoxhiModelFile(
                "tokenizer.json",
                "https://huggingface.co/${MoxhiModelSet.MOXHI60.repo}/resolve/main/tokenizer.json",
            )
    }

    private fun relative(set: MoxhiModelSet, path: String) = MoxhiModelFile(path, baseUrl(set) + path)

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
