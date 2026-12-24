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

class WebNovelSourcesTest {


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
    fun `xszj parses latest, ranking, paginated toc, and multi-page chapters`() = runTest {
        val latestHtml = """
            <section class="card" aria-labelledby="sec-update">
              <div class="section-head"><h2 id="sec-update" class="section-title">最近更新</h2></div>
              <ul>
                <li class="flex items-center gap-2.5">
                  <span class="badge hidden sm:inline-flex">历史军事</span>
                  <a href="/b/484050" title="三国：季汉大相师">三国：季汉大相师</a>
                  <span class="max-w-24 shrink-0 truncate text-xs text-muted">千金散去不复回</span>
                  <time datetime="2026-12-24">12-24</time>
                </li>
              </ul>
            </section>
        """.trimIndent()
        val latest = XszjSource.parseLatest(latestHtml, "https://xszj.org")
        assertEquals(1, latest.size)
        assertEquals("/b/484050", latest[0].bookPath)
        assertEquals("三国：季汉大相师", latest[0].title)
        assertEquals("千金散去不复回", latest[0].author)

        val rankingHtml = """
            <section class="card">
              <ol class="grid grid-cols-1 gap-x-8 gap-y-5 md:grid-cols-2">
                <li class="flex min-w-0 items-start gap-3">
                  <span>1</span>
                  <a href="/b/480384" title="从变身少女开始斩妖除魔" class="group flex min-w-0 flex-1 gap-3.5">
                    <img src="https://cdn.tongjiba.top/image/202604/c.jpg" alt="从变身少女开始斩妖除魔" width="90" height="120"/>
                    <div class="flex min-w-0 flex-1 flex-col">
                      <h2 class="truncate font-semibold">从变身少女开始斩妖除魔</h2>
                      <p class="mt-1 line-clamp-2 text-sm">评分刚出</p>
                      <p class="mt-auto flex min-w-0 items-center gap-2 pt-2 text-xs text-muted">
                        <span class="min-w-0 truncate">12w+ 人读过</span>
                        <span class="badge">连载</span>
                        <time class="ml-auto shrink-0" datetime="2026-12-24">
                          <span class="sm:hidden">26-12-24</span>
                          <span class="hidden sm:inline">2026-12-24 更新</span>
                        </time>
                      </p>
                    </div>
                  </a>
                </li>
              </ol>
            </section>
        """.trimIndent()
        val ranking = XszjSource.parseRanking(rankingHtml, "https://xszj.org")
        assertEquals(1, ranking.size)
        assertEquals("/b/480384", ranking[0].bookPath)
        assertEquals("从变身少女开始斩妖除魔", ranking[0].title)
        assertEquals("评分刚出", ranking[0].description)
        assertEquals("连载", ranking[0].status)
        assertEquals("https://cdn.tongjiba.top/image/202604/c.jpg", ranking[0].coverPath)
        assertEquals("", ranking[0].author)

        val bookHtml = """
            <html><body>
              <article class="card">
                <img src="https://cdn.tongjiba.top/image/202604/c.jpg" alt="大爱仙尊" width="160" height="213"/>
                <h1>大爱仙尊</h1>
                <p>作者：<a href="/z/author">蛊真人</a></p>
                <p class="mt-2 flex flex-wrap gap-1.5 text-xs">
                  <a href="/c/9" class="badge">武侠仙侠</a>
                  <span class="badge">连载</span>
                  <span class="badge">35w+ 人读过</span>
                </p>
                <p class="mt-2 truncate">最新：<a href="/b/347269/c/4000032">第2章</a></p>
              </article>
              <section class="card" aria-labelledby="sec-intro">
                <h2 id="sec-intro">作品简介</h2>
                <p class="whitespace-pre-line">第一行简介。第二行简介。</p>
              </section>
            </body></html>
        """.trimIndent()
        val tocPage1 = """
            <section class="card" aria-labelledby="toc-title">
              <nav aria-label="目录分页">
                <span>上一页</span>
                <a href="/b/347269/cs/2" rel="next">下一页</a>
              </nav>
              <ol class="mt-2 grid">
                <li><a href="/b/347269/c/4000024">第1章</a></li>
                <li><a href="/b/347269/c/4000032">第2章</a></li>
              </ol>
            </section>
        """.trimIndent()
        val tocPage2 = """
            <section class="card" aria-labelledby="toc-title">
              <nav aria-label="目录分页">
                <a href="/b/347269/cs/1">上一页</a>
              </nav>
              <ol class="mt-2 grid">
                <li><a href="/b/347269/c/4000032">第2章</a></li>
                <li><a href="/b/347269/c/4000034">第3章</a></li>
              </ol>
            </section>
        """.trimIndent()
        val server = MockWebServer()
        server.enqueue(MockResponse(body = bookHtml))
        server.enqueue(MockResponse(body = tocPage1))
        server.enqueue(MockResponse(body = tocPage2))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val detail = XszjSource.detail(WebNovelHttp(), baseUrl, "/b/347269")
            assertEquals("大爱仙尊", detail.title)
            assertEquals("蛊真人", detail.author)
            assertEquals("连载", detail.status)
            assertEquals("https://cdn.tongjiba.top/image/202604/c.jpg", detail.coverPath)
            assertTrue(detail.description.contains("第一行简介"))
            assertEquals(
                listOf("/b/347269/c/4000024", "/b/347269/c/4000032", "/b/347269/c/4000034"),
                detail.chapters.map { it.chapterPath },
            )
            assertEquals(listOf(0, 1, 2), detail.chapters.map { it.index })
            assertEquals(3, server.requestCount)
            assertEquals("/b/347269", server.takeRequest().url.encodedPath)
            assertEquals("/b/347269/cs/1", server.takeRequest().url.encodedPath)
            assertEquals("/b/347269/cs/2", server.takeRequest().url.encodedPath)
        } finally {
            server.close()
        }

        val chapterPage1 = """
            <article class="reader">
              <div id="booktxt" class="chapter-content">
                <div><script>try {t();} catch (err) {}</script></div>
                <p>第一页正文。</p>
                <p><canvas class="sec-last" data-c="++Y"></canvas></p>
              </div>
              <nav aria-label="章节翻页">
                <span>没有了</span>
                <a href="/b/347269/cs/1" rel="index">目录</a>
                <a href="/b/347269/c/4000024?page=2" rel="next">下一页</a>
              </nav>
            </article>
        """.trimIndent()
        val chapterPage2 = """
            <article class="reader">
              <div id="booktxt" class="chapter-content"><p>第二页正文。</p></div>
              <nav aria-label="章节翻页">
                <a href="/b/347269/c/4000024" rel="prev">上一页</a>
                <a href="/b/347269/cs/1" rel="index">目录</a>
                <a href="/b/347269/c/4000024?page=3" rel="next">下一页</a>
              </nav>
            </article>
        """.trimIndent()
        val chapterPage3 = """
            <article class="reader">
              <div id="booktxt" class="chapter-content"><p>第三页正文。</p></div>
              <nav aria-label="章节翻页">
                <a href="/b/347269/c/4000024?page=2" rel="prev">上一页</a>
                <a href="/b/347269/cs/1" rel="index">目录</a>
                <a href="/b/347269/c/4000032" rel="next">下一章</a>
              </nav>
            </article>
        """.trimIndent()
        val chapterServer = MockWebServer()
        chapterServer.enqueue(MockResponse(body = chapterPage1))
        chapterServer.enqueue(MockResponse(body = chapterPage2))
        chapterServer.enqueue(MockResponse(body = chapterPage3))
        chapterServer.start()
        try {
            val baseUrl = chapterServer.url("/").toString().trimEnd('/')
            val content = XszjSource.chapterContent(WebNovelHttp(), baseUrl, "/b/347269/c/4000024")
            assertEquals("第一页正文。\n\n第二页正文。\n\n第三页正文。", content)
            assertEquals(3, chapterServer.requestCount)
            val first = chapterServer.takeRequest()
            assertEquals("/b/347269/c/4000024", first.url.encodedPath)
            assertNull(first.url.queryParameter("page"))
            assertEquals("2", chapterServer.takeRequest().url.queryParameter("page"))
            assertEquals("3", chapterServer.takeRequest().url.queryParameter("page"))
        } finally {
            chapterServer.close()
        }

        val captchaHtml = """<html><head><title>搜索验证-小说之家</title></head><body>
            <h1>请输入验证码</h1><input type="text" name="code"/><img id="captcha-img"/>
        </body></html>""".trimIndent()
        assertEquals(emptyList<WebNovelSummary>(), XszjSource.parseSearchResults(captchaHtml, "https://xszj.org"))
        val resultsHtml = """
            <section class="card">
              <ul>
                <li>
                  <a href="/b/361933" title="情靡" class="group flex gap-3.5">
                    <img src="/static/default/img/nocover.jpg" alt="情靡" width="90" height="120"/>
                    <div>
                      <h3>情靡</h3>
                      <p class="mt-1 line-clamp-2">简介内容</p>
                      <p class="mt-auto"><span class="mr-auto truncate">二喜</span><span class="badge">连载</span></p>
                    </div>
                  </a>
                </li>
              </ul>
            </section>
        """.trimIndent()
        val results = XszjSource.parseSearchResults(resultsHtml, "https://xszj.org")
        assertEquals(1, results.size)
        assertEquals("/b/361933", results[0].bookPath)
        assertEquals("情靡", results[0].title)
        assertEquals("二喜", results[0].author)
        assertNull(results[0].coverPath)

        val searchServer = MockWebServer()
        searchServer.enqueue(MockResponse(body = captchaHtml))
        searchServer.start()
        try {
            val baseUrl = searchServer.url("/").toString().trimEnd('/')
            assertTrue(XszjSource.search(WebNovelHttp(), baseUrl, "大爱仙尊").isEmpty())
            val req = searchServer.takeRequest()
            assertEquals("/s", req.url.encodedPath)
            assertEquals("大爱仙尊", req.url.queryParameter("keyword"))
        } finally {
            searchServer.close()
        }

        assertEquals("/b/510576", XszjSource.matchBookPath("https://xszj.org/b/510576", "https://xszj.org"))
        assertEquals("/b/510576", XszjSource.matchBookPath("https://xszj.org/b/510576/c/5964009?page=2#top", "https://xszj.org"))
        assertEquals("/b/510576", XszjSource.matchBookPath("https://xszj.org/b/510576/cs/2", "https://xszj.org"))
        assertEquals("/b/510576", XszjSource.matchBookPath("https://mirror.example.org/b/510576/", "https://mirror.example.org"))
        assertNull(XszjSource.matchBookPath("https://other.com/b/510576", "https://xszj.org"))
    }

    @Test
    fun `browse pages expose the next page link for paginated sources`() {
        val suduguPage = """
            <div class="container">
              <div class="item">
                <a href="/14/"><img src="/files/cover/c1.jpg" /></a>
                <div class="itemtxt">
                  <h3><a href="/14/">没钱修什么仙？</a></h3>
                  <p><span>连载中</span></p>
                  <p><a href="/zuozhe/">作者：熊狼狗</a></p>
                </div>
              </div>
            </div>
            <div class="page"><ul>
              <li><span>1/253</span></li>
              <li><a href="/zuixin/2.html">下一页</a></li>
            </ul></div>
        """.trimIndent()
        val sudugu = Sudugu520Source.parseBrowsePage(
            suduguPage,
            "https://www.sudugu520.com",
            "https://www.sudugu520.com/zuixin/",
        )
        assertEquals(1, sudugu.items.size)
        assertEquals("/zuixin/2.html", sudugu.nextPagePath)
        val suduguLast = Sudugu520Source.parseBrowsePage(
            """<div class="page"><ul><li><span>253/253</span><span>下一页</span></li></ul></div>""",
            "https://www.sudugu520.com",
            "https://www.sudugu520.com/zuixin/253.html",
        )
        assertNull(suduguLast.nextPagePath)
        val suduguScript = Sudugu520Source.parseBrowsePage(
            """<div class="page"><a href="javascript:void(0)">下一页</a></div>""",
            "https://www.sudugu520.com",
            "https://www.sudugu520.com/zuixin/1.html",
        )
        assertNull(suduguScript.nextPagePath)

        val piaotiaPage = """
            <table class="grid">
              <tr>
                <td><a href="/bookinfo/1/1705.html">傲世九重天</a></td>
                <td><a href="/html/1/1705/7991076.html">大结局</a></td>
                <td>风凌天下</td>
                <td>22849K</td>
                <td>20-05-04</td>
                <td>完成</td>
              </tr>
            </table>
            <div id="pagelink"><em id="pagestats">1/502</em>
              <a class="next" href="/booktopallvisit/0/2.html">&gt;</a>
            </div>
        """.trimIndent()
        val piaotia = PiaotiaSource.parseBrowsePage(
            piaotiaPage,
            "https://www.piaotia.com",
            "https://www.piaotia.com/booktopallvisit/0/1.html",
        )
        assertEquals(1, piaotia.items.size)
        assertEquals("/booktopallvisit/0/2.html", piaotia.nextPagePath)
        val piaotiaCompleted = PiaotiaSource.parseBrowsePage(
            """<div id="pagelink"><a class="next" href="/modules/article/index.php?fullflag=1&amp;page=2">&gt;</a></div>""",
            "https://www.piaotia.com",
            "https://www.piaotia.com/quanben/index.html",
        )
        assertEquals(
            "/modules/article/index.php?fullflag=1&page=2",
            piaotiaCompleted.nextPagePath,
        )

        val txt520Page = """
            <div class="box">
              <ul class="list">
                <li>
                  <a href="/xiuzhen/52661.html" class="title">
                    <b>修仙從賺取靈石開始</b>
                    <div class="bookWriter"><span>作者:絃動清風</span></div>
                  </a>
                </li>
              </ul>
            </div>
            <ul class="page"><b>1</b><a href="/ranking/index_2.html">下一页</a></ul>
        """.trimIndent()
        val txt520 = Txt520Source.parseBrowsePage(
            txt520Page,
            "https://txt520.com",
            "https://txt520.com/ranking/",
        )
        assertEquals(1, txt520.items.size)
        assertEquals("/ranking/index_2.html", txt520.nextPagePath)
    }

    @Test
    fun `txt download links are parsed for sudugu520 and txt520`() {
        val suduguHtml = """
            <ul>
              <li><a href="/txt/?id=869&amp;p=1">太尊！(1-500章).txt</a></li>
              <li><a href="/txt/?id=869&amp;p=2">太尊！(501-597章).txt</a></li>
              <li><a href="/txt/?id=999&amp;p=1">Truyện khác.txt</a></li>
            </ul>
        """.trimIndent()
        val sudugu = Sudugu520Source.parseTxtDownload(
            suduguHtml,
            "https://www.sudugu520.com",
            "https://www.sudugu520.com/869/txt.html",
            bookId = "869",
        )
        assertEquals(
            listOf("/txt/?id=869&p=1", "/txt/?id=869&p=2"),
            sudugu?.parts?.map { it.url },
        )
        assertEquals("/869/txt.html", sudugu?.parts?.firstOrNull()?.referer)
        assertNull(
            Sudugu520Source.parseTxtDownload(
                suduguHtml,
                "https://www.sudugu520.com",
                "https://www.sudugu520.com/869/txt.html",
                bookId = "1234",
            ),
        )

        val txt520Html = """
            <a href="../doaction.php?enews=DownSoft&amp;classid=11&amp;id=44402&amp;pathid=0&amp;pass=abc&amp;p=::::::"
               title="诸天万界.txt" download="诸天万界.txt" id="downurl">TXT下載</a>
        """.trimIndent()
        val txt520 = Txt520Source.parseTxtDownload(
            txt520Html,
            "https://txt520.com",
            "https://txt520.com/e/DownSys/page/11-44402.html",
        )
        assertEquals(
            "/e/DownSys/doaction.php?enews=DownSoft&classid=11&id=44402&pathid=0&pass=abc&p=::::::",
            txt520?.parts?.firstOrNull()?.url,
        )
        assertEquals("/e/DownSys/page/11-44402.html", txt520?.parts?.firstOrNull()?.referer)
        assertEquals("诸天万界.txt", txt520?.fileName)
        assertNull(
            Sudugu520Source.parseTxtDownload(
                """<div>没有链接</div>""",
                "https://www.sudugu520.com",
                "https://www.sudugu520.com/869/txt.html",
            ),
        )
    }

    @Test
    fun `WebNovelHttp getFileBytes sends the referer and rejects HTTP errors`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse(body = "第一段"))
        server.enqueue(MockResponse(code = 404, body = "<html>404</html>"))
        server.enqueue(
            MockResponse(
                code = 200,
                headers = okhttp3.Headers.headersOf("Content-Type", "text/html; charset=utf-8"),
                body = """<meta charset="utf-8"><script>alert(1)</script>""",
            ),
        )
        server.start()
        try {
            val http = WebNovelHttp()
            val url = server.url("/e/DownSys/doaction.php").toString()
            val bytes = http.getFileBytes(url, maxBytes = 1024, referer = "https://txt520.com/down")
            assertEquals("第一段", bytes.toString(Charsets.UTF_8))
            val req = server.takeRequest()
            assertEquals("https://txt520.com/down", req.headers["Referer"])
            var failed: WebNovelHttpException? = null
            try {
                http.getFileBytes(url, maxBytes = 1024)
            } catch (e: WebNovelHttpException) {
                failed = e
            }
            assertEquals(404, failed?.statusCode)
            var htmlBody: WebNovelHttpException? = null
            try {
                http.getFileBytes(url, maxBytes = 1024)
            } catch (e: WebNovelHttpException) {
                htmlBody = e
            }
            assertTrue(htmlBody?.message?.contains("Unexpected content type") == true)
            assertTrue(WebNovelHttp.isRejectedFileContentType("text", "html"))
            assertTrue(WebNovelHttp.isRejectedFileContentType("application", "zip"))
            assertFalse(WebNovelHttp.isRejectedFileContentType("text", "plain"))
            assertFalse(WebNovelHttp.isRejectedFileContentType("application", "octet-stream"))
        } finally {
            server.close()
        }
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
}
