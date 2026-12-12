package com.chmouel.liseur.myhyllm

/**
 * What one downloaded file was when it was fetched, kept beside it: the
 * same shape the fork's MoxhiMT store uses (etag and size answer "has the
 * repo moved", sha256 proves the bytes).
 */
internal data class HyDownloadedVersion(
    val etag: String?,
    val size: Long,
    val sha256: String,
) {
    /** One `key=value` per line; values never contain a line break. */
    fun encode(): String = buildString {
        append("etag=").append(etag.orEmpty()).append('\n')
        append("size=").append(size).append('\n')
        append("sha256=").append(sha256).append('\n')
    }

    companion object {
        fun parse(text: String): HyDownloadedVersion? {
            val fields = mutableMapOf<String, String>()
            text.lineSequence().forEach { line ->
                val separator = line.indexOf('=')
                if (separator > 0) fields[line.substring(0, separator)] = line.substring(separator + 1)
            }
            val size = fields["size"]?.toLongOrNull() ?: return null
            val sha256 = fields["sha256"]?.takeIf { it.isNotBlank() } ?: return null
            return HyDownloadedVersion(
                etag = fields["etag"]?.takeIf { it.isNotBlank() },
                size = size,
                sha256 = sha256,
            )
        }
    }
}

internal object HyFiles {
    /**
     * Pinned in-process engine: the llama-bro AAR (Maven Central) embeds
     * llama.cpp; the only download left is the model itself.
     */

    /** Tencent's official GGUF of Hy-MT3-1.8B, the quant LightRead ships too. */
    const val MODEL_URL =
        "https://huggingface.co/tencent/Hy-MT3-1.8B-GGUF/resolve/main/Hy-MT3-1.8B-Q4_K_M.gguf"
    const val MODEL_FILE_NAME = "Hy-MT3-1.8B-Q4_K_M.gguf"
    const val MODEL_SIZE = 1_348_432_160L
    const val MODEL_SHA256 = "bae6e591103654ff43ef0de7d1492f6e6df1f955505f6bb2cc52e86fc399a942"
}
