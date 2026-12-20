package com.chmouel.liseur.mywebnovel

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class WebNovelSourcesParserTest {

    @Test
    fun `WebNovelQueryTranslator translateViaGoogleWeb sends sl=auto and target language`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse(
                body = """[[["凡人修仙传","phàm nhân tu tiên",null,null,1]],null,"vi"]""",
            ),
        )
        server.start()
        try {
            val translated = WebNovelQueryTranslator.translateViaGoogleWeb(
                http = WebNovelHttp(),
                query = "phàm nhân tu tiên",
                target = SourceLanguage.ZH,
                baseUrl = server.url("/translate_a/single").toString(),
            )
            assertEquals("凡人修仙传", translated)
            val req = server.takeRequest()
            assertEquals("gtx", req.url.queryParameter("client"))
            assertEquals("auto", req.url.queryParameter("sl"))
            assertEquals("zh-CN", req.url.queryParameter("tl"))
            assertEquals("t", req.url.queryParameter("dt"))
            assertEquals("phàm nhân tu tiên", req.url.queryParameter("q"))
        } finally {
            server.close()
        }
    }
}
