package com.chmouel.liseur.mymoxhimt

/**
 * The files of one downloadable model set, by their path in the author's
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
    const val REPO = "DanVP/MoxhiMT-30-onnx"

    // Deliberately the repo's main branch, not a pinned commit: when the
    // author publishes a new model there, the next check here sees it and
    // the store replaces the download. The cost is trusting that repo.
    const val BASE_URL = "https://huggingface.co/$REPO/resolve/main/"

    /** The author's original FP32 set: what the app downloads on first use. */
    val FP32: List<MoxhiModelFile> = listOf(
        MoxhiModelFile("config.json", BASE_URL + "config.json"),
        MoxhiModelFile("tokenizer.json", BASE_URL + "tokenizer.json"),
        MoxhiModelFile("onnx/encoder_model.onnx", BASE_URL + "onnx/encoder_model.onnx"),
        MoxhiModelFile(
            "onnx/decoder_model_merged.onnx",
            BASE_URL + "onnx/decoder_model_merged.onnx",
        ),
    )
}
