package com.chmouel.liseur.mywebnovel

import java.nio.charset.Charset
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebNovelSourcesParserTest {

    @Test
    fun `sudugu520 parses list, detail, and merges multi-page chapters`() = runTest {
        val listHtml = """
            <div class="container">
              <div class="item">
                <a href="/14/"><img src="https://www.sudugu520.com/files/cover/c1.jpg" /></a>
                <div class="itemtxt">
                  <h3><b class="rank1">01</b><a href="/14/">没钱修什么仙？</a></h3>
                  <p><span>连载中</span><span>都市小说</span></p>
                  <p><a href="/zuozhe/?tag=熊狼狗">作者：熊狼狗</a></p>
                  <ul><li><i>昨天</i><a href="/14/2015705.html">第1057章 昆墟</a></li></ul>
                </div>
              </div>
            </div>
        """.trimIndent()
        val list = Sudugu520Source.parseList(listHtml, "https://www.sudugu520.com")
        assertEquals(1, list.size)
        assertEquals("/14/", list[0].bookPath)
        assertEquals("没钱修什么仙？", list[0].title)
        assertEquals("熊狼狗", list[0].author)
        assertEquals("连载中", list[0].status)
        assertEquals("/files/cover/c1.jpg", list[0].coverPath)

        val detailHtml = """
            <div class="container">
              <div class="item"><a href="/14/#dir"><img src="/files/cover/c1.jpg"/></a>
                <div class="itemtxt">
                  <h1><i>455万字</i><a href="/14/#dir">没钱修什么仙？</a></h1>
                  <p><span>连载中</span></p>
                  <p><a href="/zuozhe/">作者：熊狼狗</a></p>
                </div>
              </div>
              <div class="des"><p>第一段简介</p><p>第二段简介</p></div>
              <div id="list"><ul>
                <li><a href="/14/86.html">第1章 面试</a></li>
                <li><a href="/14/87.html">第2章 学校</a></li>
              </ul></div>
            </div>
        """.trimIndent()
        val detail = Sudugu520Source.parseDetail(detailHtml, "https://www.sudugu520.com", "/14/")
        assertEquals("没钱修什么仙？", detail.title)
        assertEquals(2, detail.chapters.size)
        assertEquals("/14/86.html", detail.chapters[0].chapterPath)
        assertTrue(detail.description.contains("第一段简介"))

        // Verify multi-page chapter merging via MockWebServer.
        val server = MockWebServer()
        server.enqueue(
            MockResponse(
                body = """
                <div class="con"><p>「到了吗？」</p><p>,??9</p><p>第一页正文。</p></div>
                <div class="prenext"><span>上一章</span><a href="/14/#dir">目录</a><span><a href="/14/86-2.html">下一页</a></span></div>
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse(
                body = """
                <div class="con"><p>第二页正文。</p></div>
                <div class="prenext"><span><a href="/14/86.html">上一页</a></span><a href="/14/#dir">目录</a><span><a href="/14/87.html">下一章</a></span></div>
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val content = Sudugu520Source.chapterContent(WebNovelHttp(), baseUrl, "/14/86.html")
            assertEquals("「到了吗？」\n\n第一页正文。\n\n第二页正文。", content)
            assertEquals(2, server.requestCount)
        } finally {
            server.close()
        }

        // Direct URL matching on both default and custom domain (including paginated TOC URLs).
        assertEquals("/14/", Sudugu520Source.matchBookPath("https://www.sudugu520.com/14/86.html", "https://mirror.sudugu.org"))
        assertEquals("/14/", Sudugu520Source.matchBookPath("https://www.sudugu520.com/14/p-2.html#dir", "https://www.sudugu520.com"))
        assertEquals("/14/", Sudugu520Source.matchBookPath("https://mirror.sudugu.org/14/", "https://mirror.sudugu.org"))
        assertNull(Sudugu520Source.matchBookPath("https://other.com/14/", "https://www.sudugu520.com"))
    }

    @Test
    fun `sudugu520 follows paginated table of contents across pages`() = runTest {
        val page1Html = """
            <div class="container">
              <div class="item">
                <a href="/14/#dir"><img src="/files/cover/c1.jpg"/></a>
                <div class="itemtxt">
                  <h1><a href="/14/#dir">没钱修什么仙？</a></h1>
                  <p><span>连载中</span></p>
                  <p><a href="/zuozhe/">作者：熊狼狗</a></p>
                </div>
              </div>
              <div class="des"><p>简介</p></div>
              <div id="list"><ul>
                <li><a href="/14/86.html">第1章</a></li>
                <li><a href="/14/87.html">第2章</a></li>
              </ul></div>
              <div id="pages" class="pages bb">
                <span class="gl">上一页</span>
                <a class="gr" href="p-2.html#dir">下一页</a>
              </div>
            </div>
        """.trimIndent()
        val page2Html = """
            <div id="list"><ul>
              <li><a href="/14/87.html">第2章</a></li>
              <li><a href="/14/88.html">第3章</a></li>
              <li><a href="/14/89.html">第4章</a></li>
            </ul></div>
            <div id="pages" class="pages bb">
              <a class="gl" href="/14/#dir">上一页</a>
              <a class="gr" href="p-3.html#dir">下一页</a>
            </div>
        """.trimIndent()
        val page3Html = """
            <div id="list"><ul>
              <li><a href="/14/90.html">第5章</a></li>
            </ul></div>
            <div id="pages" class="pages bb">
              <a class="gl" href="p-2.html#dir">上一页</a>
              <span class="gr">下一页</span>
            </div>
        """.trimIndent()

        val server = MockWebServer()
        server.enqueue(MockResponse(body = page1Html))
        server.enqueue(MockResponse(body = page2Html))
        server.enqueue(MockResponse(body = page3Html))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val detail = Sudugu520Source.detail(WebNovelHttp(), baseUrl, "/14/")
            assertEquals("没钱修什么仙？", detail.title)
            assertEquals("熊狼狗", detail.author)
            assertEquals(5, detail.chapters.size)
            assertEquals(listOf("/14/86.html", "/14/87.html", "/14/88.html", "/14/89.html", "/14/90.html"), detail.chapters.map { it.chapterPath })
            assertEquals(listOf(0, 1, 2, 3, 4), detail.chapters.map { it.index })
            assertEquals(3, server.requestCount)
            assertEquals("/14/", server.takeRequest().url.encodedPath)
            assertEquals("/14/p-2.html", server.takeRequest().url.encodedPath)
            assertEquals("/14/p-3.html", server.takeRequest().url.encodedPath)
        } finally {
            server.close()
        }
    }

    @Test
    fun `piaotia parses grid list, bookinfo with nbsp author, toc, and chapter body`() {
        val gridHtml = """
            <table class="grid">
              <tr><th>书名</th><th>最新章节</th><th>作者</th><th>字数</th><th>更新</th><th>状态</th></tr>
              <tr>
                <td class="odd"><a href="/bookinfo/1/1705.html">傲世九重天</a></td>
                <td class="even"><a href="/html/1/1705/7991076.html">大结局</a></td>
                <td class="odd">风凌天下</td>
                <td class="even">22849K</td>
                <td class="odd">20-05-04</td>
                <td class="even">完成</td>
              </tr>
            </table>
        """.trimIndent()
        val list = PiaotiaSource.parseGridList(gridHtml, "https://www.piaotia.com")
        assertEquals(1, list.size)
        assertEquals("/bookinfo/1/1705.html", list[0].bookPath)
        assertEquals("傲世九重天", list[0].title)
        assertEquals("风凌天下", list[0].author)
        assertEquals("完成", list[0].status)

        val bookInfoHtml = """
            <html><body>
              <table>
                <tr><td><h1>傲世九重天</h1></td></tr>
                <tr>
                  <td>类&nbsp;&nbsp;&nbsp; 别：玄幻魔法</td>
                  <td>作&nbsp;&nbsp;&nbsp; 者：风凌天下</td>
                </tr>
                <tr><td>文章状态：已完成</td></tr>
                <tr><td>
                  <a href="https://www.piaotia.com/html/1/1705/">点击阅读</a>
                  <img src="https://www.piaotia.com/files/article/image/1/1705/1705s.jpg"/>
                  <span class="hottext">内容简介：</span><br/>&nbsp;&nbsp;&nbsp;&nbsp;一眼风雷震！<br/><br/>
                </td></tr>
              </table>
            </body></html>
        """.trimIndent()
        val info = PiaotiaSource.parseBookInfo(bookInfoHtml, "https://www.piaotia.com", "/bookinfo/1/1705.html")
        assertEquals("傲世九重天", info.title)
        assertEquals("风凌天下", info.author)
        assertEquals("已完成", info.status)
        assertEquals("/html/1/1705/", info.tocPath)
        assertEquals("一眼风雷震！", info.description)

        val tocHtml = """
            <ul>
              <li><a href="762992.html">第一章 若是有来生</a></li>
              <li><a href="762994.html">第二章 再从头</a></li>
              <li><a href="/modules/article/addbookcase.php">加入书架</a></li>
            </ul>
        """.trimIndent()
        val chapters = PiaotiaSource.parseToc(tocHtml, "/html/1/1705/")
        assertEquals(2, chapters.size)
        assertEquals("/html/1/1705/762992.html", chapters[0].chapterPath)

        val chapterHtml = """
            <html><body>
              <div id="guild"><a href="/">飘天文学</a></div>
              <H1>傲世九重天 第一章</H1>
              <div class="toplink"><a href="index.html">上一章</a></div>
              <table><tr><td><script>ad()</script></td></tr></table>
              <br/>&nbsp;&nbsp;&nbsp;&nbsp;第一章 若是有来生(《》)<br/><br/>
              &nbsp;&nbsp;&nbsp;&nbsp;九重天，云海间！<br/><br/>
              &nbsp;&nbsp;&nbsp;&nbsp;楚阳站起身来。
              <div class="bottomlink"><a href="762994.html">下一章</a></div>
              <div>重要声明：本站所有小说...</div>
            </body></html>
        """.trimIndent()
        val body = PiaotiaSource.parseChapterContent(chapterHtml)
        assertTrue(body.contains("九重天，云海间！"))
        assertTrue(body.contains("楚阳站起身来。"))
        assertFalse(body.contains("飘天文学"))
        assertFalse(body.contains("(《》)"))
        assertFalse(body.contains("重要声明"))

        assertEquals(
            "/bookinfo/1/1705.html",
            PiaotiaSource.matchBookPath("https://www.piaotia.com/html/1/1705/762992.html", "https://www.piaotia.com"),
        )
        assertTrue(WebNovelHttp.encodeGbk("修仙").startsWith("%"))
    }

    @Test
    fun `txt520 parses ranking, detail, and chapter content`() {
        val rankingHtml = """
            <div class="box">
              <ul class="list">
                <li>
                  <a href="/xiuzhen/52661.html" class="title">
                    <b><label>[修真]</label>修仙從賺取靈石開始(1-318)</b>
                    <div class="bookWriter"><span>作者:絃動清風</span><span>2026-12-14</span></div>
                    <p class="desc">简介内容。</p>
                  </a>
                </li>
              </ul>
            </div>
        """.trimIndent()
        val results = Txt520Source.parseRankingOrSearch(rankingHtml, "https://txt520.com")
        assertEquals(1, results.size)
        assertEquals("/xiuzhen/52661.html", results[0].bookPath)
        assertEquals("修仙從賺取靈石開始(1-318)", results[0].title)
        assertEquals("絃動清風", results[0].author)

        val detailHtml = """
            <div class="box-artic">
              <div class="nav_name"><label>名称：</label><h1>都重生了誰還復讀？去當兵吧</h1></div>
              <div class="nav_autor"><label>作者：</label>酸辣榔頭</div>
              <div class="main_content">
                <div class="desc">【日常+成長】<br/>简介第二行</div>
                <div class="list">
                  <li><a href="/view/5-52668-1.html"> 第1节</a></li>
                  <li><a href="/view/5-52668-2.html"> 第2节</a></li>
                </div>
              </div>
            </div>
        """.trimIndent()
        val detail = Txt520Source.parseDetail(detailHtml, "https://txt520.com", "/chuanyue/52668.html")
        assertEquals("都重生了誰還復讀？去當兵吧", detail.title)
        assertEquals("酸辣榔頭", detail.author)
        assertEquals(2, detail.chapters.size)
        assertEquals("/view/5-52668-1.html", detail.chapters[0].chapterPath)

        val chapterHtml = """
            <div class="box-artic">
              <div class="content">
                <p>　　第一段正文。</p>
                <p>txt520.com 广告</p>
                <p>　　第二段正文。</p>
              </div>
            </div>
        """.trimIndent()
        val text = Txt520Source.parseChapterContent(chapterHtml)
        assertEquals("第一段正文。\n\n第二段正文。", text)

        assertEquals(
            "/chuanyue/52668.html",
            Txt520Source.matchBookPath("https://txt520.com/chuanyue/52668.html?from=share#top", "https://txt520.com"),
        )
        assertNull(Txt520Source.matchBookPath("https://txt520.com/view/5-52668-1.html", "https://txt520.com"))
    }

    @Test
    fun `txt520 preserves br line breaks inside paragraphs and sources strip query strings in matchBookPath`() {
        val brHtml = """
            <div class="box-artic">
              <div class="content">
                <p>第一行正文。<br/>第二行正文。<br>第三行正文。</p>
              </div>
            </div>
        """.trimIndent()
        val parsed = Txt520Source.parseChapterContent(brHtml)
        assertEquals("第一行正文。\n\n第二行正文。\n\n第三行正文。", parsed)

        assertEquals(
            "/14/",
            Sudugu520Source.matchBookPath("https://www.sudugu520.com/14/86.html?page=2#top", "https://www.sudugu520.com"),
        )
        assertEquals(
            "/bookinfo/1/1705.html",
            PiaotiaSource.matchBookPath("https://www.piaotia.com/bookinfo/1/1705.html?ref=1#dir", "https://www.piaotia.com"),
        )
    }

    @Test
    fun `WebNovelHttp detects GB18030 charset meta beyond 1 KiB`() = runTest {
        val padding = " ".repeat(1400)
        val htmlText = "<html><head>$padding<meta charset=\"gbk\"/></head><body><p>测试中文编码</p></body></html>"
        val gbkBytes = htmlText.toByteArray(Charset.forName("GB18030"))
        val buffer = Buffer().write(gbkBytes)

        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().body(buffer).build())
        server.start()
        try {
            val resp = WebNovelHttp().getHtml(server.url("/test.html").toString())
            assertTrue(resp.html.contains("测试中文编码"))
        } finally {
            server.close()
        }
    }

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
