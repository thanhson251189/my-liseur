package com.chmouel.liseur.mywebnovel

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class HttpHtmlResponse(
    val finalUrl: String,
    val html: String,
)

internal class WebNovelHttpException(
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
class WebNovelHttp internal constructor(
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

    suspend fun getBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body
                val len = body.contentLength()
                if (len > MAX_COVER_BYTES) return@withContext null
                val bytes = body.bytes()
                if (bytes.size > MAX_COVER_BYTES) null else bytes
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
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
            client.newCall(req).execute().use { resp ->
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
            Result.failure(e)
        }
    }

    private suspend fun executeHtml(request: Request, charset: Charset): HttpHtmlResponse =
        withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { resp ->
                    val code = resp.code
                    if (!resp.isSuccessful) {
                        throw WebNovelHttpException(
                            statusCode = code,
                            retryAfterSeconds = parseRetryAfter(resp.header("Retry-After")),
                            message = "HTTP $code",
                        )
                    }
                    val bytes = resp.body.bytes()
                    val resolvedCharset = detectCharset(resp.body.contentType()?.charset(), bytes, charset)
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
                throw WebNovelHttpException(message = e.message ?: "Network error", cause = e)
            }
        }

    private fun detectCharset(headerCharset: Charset?, bytes: ByteArray, fallback: Charset): Charset {
        if (headerCharset != null) return headerCharset
        // Inspect the first 1 KiB for <meta charset=...> when headers omit charset.
        val head = bytes.copyOfRange(0, minOf(bytes.size, 1024)).toString(Charsets.ISO_8859_1).lowercase()
        return when {
            "charset=gbk" in head || "charset=gb2312" in head || "charset=\"gbk" in head ->
                Charset.forName("GBK")
            "charset=utf-8" in head || "charset=\"utf-8" in head ->
                Charsets.UTF_8
            else -> fallback
        }
    }

    internal companion object {
        private const val MAX_COVER_BYTES = 5 * 1024 * 1024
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
            val host = url.host.lowercase()
            val list = store.getOrPut(host) { mutableListOf() }
            synchronized(list) {
                for (cookie in cookies) {
                    list.removeAll { it.name == cookie.name && it.path == cookie.path }
                    if (cookie.expiresAt > System.currentTimeMillis()) {
                        list.add(cookie)
                    }
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val host = url.host.lowercase()
            val list = store[host] ?: return emptyList()
            val now = System.currentTimeMillis()
            synchronized(list) {
                list.removeAll { it.expiresAt <= now }
                return list.filter { it.matches(url) }
            }
        }
    }
}
