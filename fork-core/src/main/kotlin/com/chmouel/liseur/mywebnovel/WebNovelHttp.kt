package com.chmouel.liseur.mywebnovel

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody

data class HttpHtmlResponse(
    val finalUrl: String,
    val html: String,
)

class WebNovelHttpException(
    val statusCode: Int? = null,
    val retryAfterSeconds: Long? = null,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause) {
    val isRateLimitedOrBlocked: Boolean
        get() = statusCode in setOf(403, 429, 503) ||
            cause is SocketTimeoutException ||
            statusCode == null
}

/**
 * Lightweight OkHttp wrapper for scraping HTML pages and cover images.
 * Keeps per-host session cookies in memory so EmpireCMS/Jieqi search redirects work.
 */
class WebNovelHttp constructor(
    private val client: OkHttpClient = defaultClient(),
) {
    suspend fun getHtml(
        url: String,
        charset: Charset = Charsets.UTF_8,
        referer: String? = null,
    ): HttpHtmlResponse = executeHtml(
        Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,vi;q=0.7")
            .apply { if (referer != null) header("Referer", referer) }
            .get()
            .build(),
        charset = charset,
    )

    suspend fun postForm(
        url: String,
        encodedBody: String,
        charset: Charset = Charsets.UTF_8,
        referer: String? = null,
    ): HttpHtmlResponse {
        val body = encodedBody.toRequestBody("application/x-www-form-urlencoded".toMediaType())
        return executeHtml(
            Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,vi;q=0.7")
                .apply { if (referer != null) header("Referer", referer) }
                .post(body)
                .build(),
            charset = charset,
        )
    }

    suspend fun getBytes(url: String, maxBytes: Int = MAX_COVER_BYTES): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            executeWithCancel(req) { resp ->
                if (!resp.isSuccessful) return@executeWithCancel null
                readBoundedBytes(resp.body, maxBytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    /** Fetches a UTF-8 JSON/plain-text response bounded to [maxBytes], throwing [WebNovelHttpException] on error. */
    suspend fun getText(url: String, maxBytes: Int = MAX_JSON_BYTES): String = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json, text/plain, */*")
                .get()
                .build()
            executeWithCancel(req) { resp ->
                if (!resp.isSuccessful) {
                    throw WebNovelHttpException(
                        statusCode = resp.code,
                        retryAfterSeconds = parseRetryAfter(resp.header("Retry-After")),
                        message = "HTTP ${resp.code}",
                    )
                }
                val bytes = readBoundedBytes(resp.body, maxBytes)
                bytes.toString(Charsets.UTF_8)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: WebNovelHttpException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw WebNovelHttpException(message = e.message ?: "Network error", cause = e)
        }
    }

    /** Downloads a binary/plain-text file (e.g. a TXT edition) bounded to [maxBytes], throwing on HTTP errors. */
    suspend fun getFileBytes(
        url: String,
        maxBytes: Int = MAX_DOWNLOAD_BYTES,
        referer: String? = null,
    ): ByteArray = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/plain, application/octet-stream, */*")
                .apply { if (referer != null) header("Referer", referer) }
                .get()
                .build()
            executeWithCancel(req) { resp ->
                if (!resp.isSuccessful) {
                    throw WebNovelHttpException(
                        statusCode = resp.code,
                        retryAfterSeconds = parseRetryAfter(resp.header("Retry-After")),
                        message = "HTTP ${resp.code}",
                    )
                }
                // Some EmpireCMS/WAF error pages answer 200 with an HTML/XML body: refuse them before reading.
                val contentType = resp.body.contentType()
                if (contentType != null && isRejectedFileContentType(contentType.type, contentType.subtype)) {
                    throw WebNovelHttpException(
                        statusCode = resp.code,
                        message = "Unexpected content type: $contentType",
                    )
                }
                readBoundedBytes(resp.body, maxBytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: WebNovelHttpException) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw WebNovelHttpException(message = e.message ?: "Network error", cause = e)
        }
    }

    /** Probes [baseUrl] with a short request to verify reachability from the Edit Source dialog. */
    suspend fun ping(baseUrl: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(baseUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            executeWithCancel(req) { resp ->
                if (resp.isSuccessful) {
                    Result.success(resp.code)
                } else {
                    Result.failure(
                        WebNovelHttpException(
                            statusCode = resp.code,
                            retryAfterSeconds = parseRetryAfter(resp.header("Retry-After")),
                            message = "HTTP ${resp.code}",
                        ),
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Result.failure(e)
        }
    }

    private suspend fun executeHtml(request: Request, charset: Charset): HttpHtmlResponse =
        withContext(Dispatchers.IO) {
            try {
                executeWithCancel(request) { resp ->
                    val code = resp.code
                    if (!resp.isSuccessful) {
                        throw WebNovelHttpException(
                            statusCode = code,
                            retryAfterSeconds = parseRetryAfter(resp.header("Retry-After")),
                            message = "HTTP $code",
                        )
                    }
                    val body = resp.body
                    val bytes = readBoundedBytes(body, MAX_HTML_BYTES)
                    val resolvedCharset = detectCharset(body.contentType()?.charset(), bytes, charset)
                    HttpHtmlResponse(
                        finalUrl = resp.request.url.toString(),
                        html = bytes.toString(resolvedCharset),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebNovelHttpException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw WebNovelHttpException(message = e.message ?: "Network error", cause = e)
            }
        }

    /**
     * Runs [block] on a blocking OkHttp response and cancels the call when the
     * coroutine is cancelled, so leaving a screen never keeps a socket alive
     * until the read timeout.
     */
    private suspend fun <T> executeWithCancel(
        request: Request,
        block: (okhttp3.Response) -> T,
    ): T = withContext(Dispatchers.IO) {
        val call = client.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use(block)
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun readBoundedBytes(body: ResponseBody, maxBytes: Int): ByteArray {
        val len = body.contentLength()
        if (len > maxBytes) {
            throw WebNovelHttpException(message = "Response too large")
        }
        val out = ByteArrayOutputStream(len.toInt().coerceIn(4096, 65_536))
        val buffer = ByteArray(8192)
        var total = 0
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) {
                    throw WebNovelHttpException(message = "Response too large")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toByteArray()
    }

    private fun detectCharset(headerCharset: Charset?, bytes: ByteArray, fallback: Charset): Charset {
        if (headerCharset != null) return promoteGb(headerCharset)
        // Inspect the first 4 KiB for <meta charset=...> or http-equiv Content-Type when headers omit charset.
        val head = bytes.copyOfRange(0, minOf(bytes.size, CHARSET_SCAN_BYTES))
            .toString(Charsets.ISO_8859_1)
            .lowercase()
        val declared = CHARSET_META_REGEX.find(head)?.groupValues?.getOrNull(1)
        return when (declared) {
            "gb18030", "gbk", "gb2312" -> Charset.forName("GB18030")
            "utf-8", "utf8" -> Charsets.UTF_8
            else -> promoteGb(fallback)
        }
    }

    // GB18030 is a strict superset of GBK and GB2312: reading as GB18030 never breaks those
    // pages and also decodes the four-byte forms sites declare under a GBK header.
    private fun promoteGb(charset: Charset): Charset =
        if (charset.name().equals("GBK", ignoreCase = true) || charset.name().equals("GB2312", ignoreCase = true)) {
            Charset.forName("GB18030")
        } else {
            charset
        }

    companion object {
        private const val MAX_COVER_BYTES = 5 * 1024 * 1024
        private const val MAX_HTML_BYTES = 8 * 1024 * 1024
        private const val MAX_JSON_BYTES = 256 * 1024
        const val MAX_DOWNLOAD_BYTES = 64 * 1024 * 1024

        private val REJECTED_FILE_SUBTYPES = setOf(
            "html", "xml", "xhtml+xml", "zip", "x-rar-compressed", "vnd.rar",
            "x-7z-compressed", "gzip", "x-gzip",
        )

        internal fun isRejectedFileContentType(type: String, subtype: String): Boolean {
            val t = type.lowercase()
            val s = subtype.lowercase()
            return (t == "text" || t == "application") && s in REJECTED_FILE_SUBTYPES
        }
        private const val CHARSET_SCAN_BYTES = 4096
        private val CHARSET_META_REGEX = Regex("""charset\s*=\s*["']?([a-z0-9_-]+)""")
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(InMemoryCookieJar())
            .build()

        fun encodeUtf8(value: String): String = URLEncoder.encode(value, "UTF-8")

        fun encodeGbk(value: String): String = URLEncoder.encode(value, "GBK")

        fun parseRetryAfter(raw: String?): Long? = raw?.trim()?.toLongOrNull()?.coerceAtLeast(1L)
    }

    private class InMemoryCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val now = System.currentTimeMillis()
            for (cookie in cookies) {
                val domain = cookie.domain.lowercase().ifBlank { url.host.lowercase() }
                val list = store.getOrPut(domain) { mutableListOf() }
                synchronized(list) {
                    list.removeAll { it.name == cookie.name && it.path == cookie.path }
                    if (cookie.expiresAt > now) {
                        list.add(cookie)
                    }
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val host = url.host.lowercase()
            val candidates = ArrayList<String>(4)
            var current = host
            while (current.isNotEmpty()) {
                candidates += current
                val dot = current.indexOf('.')
                if (dot < 0 || dot >= current.lastIndex) break
                current = current.substring(dot + 1)
            }
            val now = System.currentTimeMillis()
            val out = mutableListOf<Cookie>()
            for (domain in candidates) {
                val list = store[domain] ?: continue
                synchronized(list) {
                    list.removeAll { it.expiresAt <= now }
                    for (cookie in list) {
                        if (cookie.matches(url)) out += cookie
                    }
                }
            }
            return out
        }
    }
}
