package com.chmouel.liseur.reader

import com.chmouel.liseur.bilingualcolors.bilingualColorHex
import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.PageSwap
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.javascript.Context
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable

/**
 * Fork tests (MY_CHANGES.md, bilingual-colors and the read-aloud translation
 * hooks): the styled-span machinery of [PageSwaps] — wrapped pieces, the
 * wrapped node read once, shown offsets, colors and dialogue italics — runs
 * against a small JavaScript DOM. Kept in its own file so upstream's
 * [PageSwapsTest] merges untouched.
 */
class PageSwapsForkTest {

    private val url = "https://book/EPUB/text/ch1.xhtml"
    private val href = "/EPUB/text/ch1.xhtml"
    private val originalColor = 0xFFFF8800.toInt()
    private val translationColor = 0xFF00AAFF.toInt()
    private val originalHex = bilingualColorHex(originalColor)
    private val translationHex = bilingualColorHex(translationColor)

    /** A page holding one paragraph of [text], run in a single Rhino scope as one document is. */
    private inner class Page(text: String, fontFamily: String = "serif") : AutoCloseable {
        private val context: Context = Context.enter()
        private val scope: Scriptable = context.initStandardObjects()

        init {
            context.languageVersion = Context.VERSION_ES6
            eval(DOM)
            eval(
                """
                document.body = new El("body");
                document.documentElement = document.body;
                computed.fontFamily = ${quote(fontFamily)};
                location.href = ${quote(url)};
                block("p.a", ${quote(text)});
                """.trimIndent(),
            )
            eval(pageScript(PageSwaps.sync(url, 0, 0, emptyList())))
        }

        fun sync(run: Int, vararg swaps: PageSwap) {
            eval(pageScript(PageSwaps.sync(url, run, 0, swaps.toList())))
        }

        fun setColors(original: Int?, translation: Int?): String = setColorsFor(url, original, translation)

        fun setColorsFor(pageUrl: String, original: Int?, translation: Int?): String =
            text(eval(pageScript(PageSwaps.setColors(pageUrl, original, translation))))

        fun shownWords(text: String, before: String? = null, selector: String? = "p.a"): JSONObject {
            val sentence = PageSentence(text = text, href = href, selector = selector, before = before)
            return JSONObject(evalJson(pageScript(PageSwaps.shownWords(url, sentence))))
        }

        fun pieces(selector: String = "p.a"): String = text(eval("pieces(${quote(selector)})"))

        fun styleAttrs(selector: String = "p.a"): String = text(eval("styleAttrs(${quote(selector)})"))

        private fun eval(script: String): Any? = try {
            context.evaluateString(scope, script, "PageSwapsForkTest.js", 1, null)
        } catch (e: RhinoException) {
            throw AssertionError(
                "${e.message}: ${e.lineSource() ?: e.lineNumber().let { line -> script.lines().getOrNull(line - 1) }}",
                e,
            )
        }

        private fun evalJson(script: String): String =
            "${text(eval("var __answer = ($script); JSON.stringify(__answer);"))}"

        private fun text(value: Any?): String = Context.toString(value)

        override fun close() {
            Context.exit()
        }
    }

    /**
     * Rhino reads `const` as function-scoped, so a `const` in one loop clashes
     * with the same name destructured in another; `var` reads the same here.
     */
    private fun pageScript(script: String): String = Regex("\\bconst\\b").replace(script, "var")

    private fun quote(value: String): String = JSONObject.quote(value)

    private fun sentence(text: String, before: String? = null) =
        PageSentence(text = text, href = href, selector = "p.a", before = before)

    @Test
    fun `bilingual swap gives the original line and the translation line their own colors`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\nXin chào.",
                bilingual = true,
            ),
        )

        assertEquals(
            "span color=$originalHex[甲。 Beta.] | #text[\\n] | " +
                "span color=$translationHex[Xin chào.]",
            page.pieces(),
        )
        assertTrue(page.styleAttrs().contains("color: $originalHex !important;"))
        assertTrue(page.styleAttrs().contains("color: $translationHex !important;"))
    }

    @Test
    fun `colors asked for another document leave this page and its colors untouched`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\nXin chào.",
                bilingual = true,
            ),
        )

        val answer = page.setColorsFor("https://book/EPUB/text/ch2.xhtml", null, null)

        assertEquals("null", answer)
        assertEquals(
            "span color=$originalHex[甲。 Beta.] | #text[\\n] | " +
                "span color=$translationHex[Xin chào.]",
            page.pieces(),
        )
    }

    @Test
    fun `dialogue italics cover a quoted tail only and leave the original line upright`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\n\"A.\" B.",
                bilingual = true,
                italic = true,
            ),
        )

        assertEquals(
            "span color=$originalHex[甲。 Beta.] | #text[\\n] | " +
                "span color=$translationHex italic[\"A.\"] | span color=$translationHex[ B.]",
            page.pieces(),
        )
    }

    @Test
    fun `a sentence after a bilingual wrap is found once, with the shown text before it`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\nXin.",
                bilingual = true,
            ),
        )

        val shown = page.shownWords("Beta.", before = "Alpha. ")

        assertEquals("Beta.", shown.getString("text"))
        assertEquals("甲。 ", shown.getString("before"))
    }

    @Test
    fun `clearing the colors puts the text node back and keeps the shown text findable`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\nXin.",
                bilingual = true,
            ),
        )

        page.setColors(null, null)

        assertEquals("#text[甲。 Beta.\\nXin.]", page.pieces())
        assertEquals("Xin.", page.shownWords("Alpha.").getString("text"))
    }

    @Test
    fun `bilingual sentence crossing an inline tag does not duplicate its tail in the original line`() {
        val context = Context.enter()
        try {
            context.languageVersion = Context.VERSION_ES6
            val scope = context.initStandardObjects()
            context.evaluateString(scope, DOM, "PageSwapsForkTest.js", 1, null)
            context.evaluateString(
                scope,
                """
                document.body = new El("body");
                document.documentElement = document.body;
                computed.fontFamily = "serif";
                location.href = ${quote(url)};
                var p = new El("p");
                p.appendChild(new Txt("He said "));
                var em = new El("em");
                em.appendChild(new Txt("hello"));
                p.appendChild(em);
                p.appendChild(new Txt(" to her. She smiled."));
                document.body.appendChild(p);
                registry["p.a"] = p;
                """.trimIndent(),
                "PageSwapsForkTest.js",
                1,
                null,
            )
            context.evaluateString(scope, pageScript(PageSwaps.sync(url, 0, 0, emptyList())), "PageSwapsForkTest.js", 1, null)
            val swaps = listOf(
                PageSwap(
                    id = 0,
                    sentence = sentence("He said hello to her."),
                    translation = "He said hello to her.\nAnh ấy nói xin chào.",
                    bilingual = true,
                ),
                PageSwap(
                    id = 1,
                    sentence = sentence("She smiled.", before = "He said hello to her. "),
                    translation = "She smiled.\nCô ấy mỉm cười.",
                    bilingual = true,
                ),
            )
            context.evaluateString(scope, pageScript(PageSwaps.sync(url, 1, 0, swaps)), "PageSwapsForkTest.js", 1, null)
            val allText = Context.toString(
                context.evaluateString(
                    scope,
                    """textsOf(registry["p.a"], []).map(function (t) { return t.data; }).join("")""",
                    "PageSwapsForkTest.js",
                    1,
                    null,
                ),
            )
            val occurrences = " to her.".toRegex().findAll(allText).count()
            assertEquals("Expected ' to her.' once, got text: $allText", 1, occurrences)
            assertTrue("Expected second sentence translation, got text: $allText", allText.contains("Cô ấy mỉm cười."))
        } finally {
            Context.exit()
        }
    }

    @Test
    fun `multi-sentence bilingual paragraph groups originals above and translations below`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\n\u2003\u2003Xin chào.",
                bilingual = true,
            ),
            PageSwap(
                id = 1,
                sentence = sentence("Beta.", before = "Alpha. "),
                translation = "乙。\nTạm biệt.",
                bilingual = true,
            ),
        )

        assertEquals(
            "span color=$originalHex[甲。 乙。] | #text[\\n] | " +
                "span color=$translationHex[\u2003\u2003Xin chào. Tạm biệt.]",
            page.pieces(),
        )
        assertEquals("Xin chào.", page.shownWords("Alpha.").getString("text"))
        assertEquals("Tạm biệt.", page.shownWords("Beta.", before = "Alpha. ").getString("text"))
    }

    @Test
    fun `dialogue italics apply across multiple bilingual sentences while keeping originals upright`() = Page("Alpha. Beta.").use { page ->
        page.setColors(originalColor, translationColor)
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\n\"One.\" ",
                bilingual = true,
                italic = true,
            ),
            PageSwap(
                id = 1,
                sentence = sentence("Beta.", before = "Alpha. "),
                translation = "乙。\n\"Two.\"",
                bilingual = true,
                italic = true,
            ),
        )

        assertEquals(
            "span color=$originalHex[甲。 乙。] | #text[\\n] | " +
                "span color=$translationHex italic[\"One.\"] | span color=$translationHex[ ] | span color=$translationHex italic[\"Two.\"]",
            page.pieces(),
        )
    }

    @Test
    fun `a reading font with a weak italic synthesises the slant from its own face`() = Page("Alpha. Beta.", fontFamily = "Literata, serif").use { page ->
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\n\"A.\" B.",
                bilingual = true,
                italic = true,
            ),
        )

        assertTrue(page.styleAttrs(), page.styleAttrs().contains("font-family: LiseurLiterataSlant"))
        assertTrue(page.styleAttrs(), page.styleAttrs().contains("font-style: italic"))
        assertTrue(page.styleAttrs(), !page.styleAttrs().contains("Inter"))
    }

    @Test
    fun `Atkinson dialogue keeps its own face too`() = Page("Alpha. Beta.", fontFamily = "Atkinson Hyperlegible, serif").use { page ->
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\n\"A.\" B.",
                bilingual = true,
                italic = true,
            ),
        )

        assertTrue(page.styleAttrs(), page.styleAttrs().contains("font-family: LiseurAtkinsonSlant"))
        assertTrue(page.styleAttrs(), page.styleAttrs().contains("font-style: italic"))
    }

    @Test
    fun `a font with its own italic is not replaced`() = Page("Alpha. Beta.", fontFamily = "Vollkorn, serif").use { page ->
        page.sync(
            1,
            PageSwap(
                id = 0,
                sentence = sentence("Alpha."),
                translation = "甲。\n\"A.\" B.",
                bilingual = true,
                italic = true,
            ),
        )

        assertTrue(page.styleAttrs(), page.styleAttrs().contains("font-style: italic"))
        assertTrue(page.styleAttrs(), !page.styleAttrs().contains("font-family"))
    }

    private companion object {
        /** The fake DOM the page script runs over: text nodes, elements, a tree walker and ranges. */
        val DOM = """
            var registry = {};
            var computed = { textAlign: "left", fontFamily: "serif", writingMode: "" };
            function El(tag) {
              this.nodeType = 1;
              this.tagName = tag.toUpperCase();
              this.children = [];
              this.firstChild = null;
              this.parentNode = null;
              this.parentElement = null;
              this.style = {};
              this.attrs = {};
            }
            El.prototype.setAttribute = function (k, v) { this.attrs[k] = v; };
            El.prototype.getAttribute = function (k) {
              return Object.prototype.hasOwnProperty.call(this.attrs, k) ? this.attrs[k] : null;
            };
            El.prototype.removeAttribute = function (k) { delete this.attrs[k]; };
            El.prototype.appendChild = function (n) { return this.insertBefore(n, null); };
            El.prototype.insertBefore = function (n, ref) {
              if (n.parentNode) n.parentNode.removeChild(n);
              var at = ref ? this.children.indexOf(ref) : -1;
              if (at < 0) at = this.children.length;
              this.children.splice(at, 0, n);
              n.parentNode = this;
              n.parentElement = this;
              this.firstChild = this.children.length ? this.children[0] : null;
              return n;
            };
            El.prototype.removeChild = function (n) {
              var at = this.children.indexOf(n);
              if (at >= 0) this.children.splice(at, 1);
              n.parentNode = null;
              n.parentElement = null;
              this.firstChild = this.children.length ? this.children[0] : null;
              return n;
            };
            El.prototype.contains = function (n) {
              var c = n;
              while (c) { if (c === this) return true; c = c.parentNode; }
              return false;
            };
            El.prototype.closest = function (tag) {
              var c = this;
              while (c) {
                if (c.nodeType === 1 && c.tagName === tag.toUpperCase()) return c;
                c = c.parentNode;
              }
              return null;
            };
            El.prototype.querySelector = function () { return null; };
            function Txt(data) {
              this.nodeType = 3;
              this.data = data;
              this.parentNode = null;
              this.parentElement = null;
              this.firstChild = null;
            }
            function textsOf(node, out) {
              if (node.nodeType === 3) { out.push(node); return out; }
              for (var i = 0; i < node.children.length; i++) textsOf(node.children[i], out);
              return out;
            }
            function flatPage() {
              var list = textsOf(document.body, []);
              var at = [];
              var s = "";
              for (var i = 0; i < list.length; i++) { at.push(s.length); s += list[i].data; }
              return { list: list, at: at, text: s };
            }
            function absPos(node, offset) {
              var f = flatPage();
              if (node.nodeType === 3) {
                var i = f.list.indexOf(node);
                return i < 0 ? -1 : f.at[i] + offset;
              }
              var inner = textsOf(node, []);
              if (inner.length === 0) return -1;
              var j = f.list.indexOf(inner[0]);
              return j < 0 ? -1 : f.at[j];
            }
            function PageRange() {
              this.s = null; this.so = 0; this.e = null; this.eo = 0;
              this.startContainer = null; this.startOffset = 0;
              this.endContainer = null; this.endOffset = 0;
            }
            PageRange.prototype.setStart = function (n, o) {
              this.s = n; this.so = o; this.startContainer = n; this.startOffset = o;
            };
            PageRange.prototype.setEnd = function (n, o) {
              this.e = n; this.eo = o; this.endContainer = n; this.endOffset = o;
            };
            PageRange.prototype.toString = function () {
              var f = flatPage();
              var a = absPos(this.s, this.so);
              var b = absPos(this.e, this.eo);
              if (a < 0 || b < 0) return "";
              if (b < a) b = a;
              return f.text.slice(a, b);
            };
            var document = {
              readyState: "complete",
              body: null,
              head: new El("head"),
              documentElement: new El("html"),
              createTextNode: function (d) { return new Txt(d); },
              createElement: function (t) { return new El(t); },
              getElementById: function () { return null; },
              querySelector: function (sel) { return registry[sel] || null; },
              createRange: function () { return new PageRange(); },
              createTreeWalker: function (root) {
                var list = textsOf(root, []);
                var i = 0;
                return { nextNode: function () { return i < list.length ? list[i++] : null; } };
              }
            };
            var NodeFilter = { SHOW_TEXT: 4 };
            var location = { href: "" };
            var window = { innerWidth: 800, innerHeight: 600, scrollY: 0 };
            function getComputedStyle() { return computed; }
            function block(sel, data) {
              var p = new El("p");
              p.appendChild(new Txt(data));
              document.body.appendChild(p);
              registry[sel] = p;
              return p;
            }
            function show(text) { return text.replace(/\n/g, "\\n"); }
            function pieces(sel) {
              var host = registry[sel];
              var out = [];
              for (var i = 0; i < host.children.length; i++) {
                var c = host.children[i];
                if (c.nodeType === 3) { out.push("#text[" + show(c.data) + "]"); continue; }
                var col = c.getAttribute("data-color");
                var marks = (col ? " color=" + col : "") + (c.getAttribute("data-italic") ? " italic" : "");
                out.push(c.tagName.toLowerCase() + marks + "[" + show(textsOf(c, []).map(function (t) { return t.data; }).join("")) + "]");
              }
              return out.join(" | ");
            }
            function styleAttrs(sel) {
              var host = registry[sel];
              var out = [];
              for (var i = 0; i < host.children.length; i++) {
                var c = host.children[i];
                if (c.nodeType === 1) out.push(c.getAttribute("style") || "");
              }
              return out.join(" | ");
            }
        """.trimIndent()
    }
}
