package com.chmouel.liseur.reader

import com.chmouel.liseur.bilingualcolors.bilingualColorHex
import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.PageSwap
import org.json.JSONArray
import org.json.JSONObject

/**
 * The page side of a translated page: the script that puts a sentence's
 * translation where the sentence was, and puts everything back.
 *
 * Each text node it changes keeps its original text and the list of
 * changes made to it, as offsets in that original. A node is always
 * drawn again from its original with the changes applied from the end,
 * so offsets never drift and the elements around the text, such as links
 * and emphasis, stay where they are. A sentence that runs over several
 * nodes gets its translation in the first that is the sentence's own
 * text rather than an emphasised part of it, and empties the rest. A
 * note's number keeps its text and its link. Any other link that shares
 * the sentence with text outside it leaves the sentence untranslated: one
 * translation cannot be cut to fit the link's words, and emptying the
 * link would lose it. A sentence wholly inside one link, such as an
 * entry in a table of contents, is translated in the link.
 *
 * Sentences are found the way [SpokenPassage] finds the one being read:
 * in their element, by the text before them and their own, over the
 * page's text built as Readium builds it: whitespace collapsed, text
 * nodes of only whitespace and invisible characters left out.
 *
 * The document keeps a count of the changes it was sent, so a reloaded
 * one, which counts from zero, is sent them all again, and the run they
 * came from, so a view Readium hands back from an earlier run starts
 * clean. Every call names the document it was meant for and does
 * nothing in another: Readium reuses web views between chapters.
 */
internal object PageSwaps {
    /**
     * Sends [swaps] from the [from]th of [run] to the document at [url];
     * the page answers how many it holds, fewer when it needs earlier ones
     * again, or null when it is another document.
     */
    fun sync(url: String, run: Int, from: Int, swaps: List<PageSwap>): String {
        val list = JSONArray()
        swaps.forEach {
            // Fork hook (MY_CHANGES.md): bilingual and italic flags ride with the swap.
            list.put(it.sentence.json().put("translation", it.translation).put("bilingual", it.bilingual).put("italic", it.italic))
        }
        return call("sync(${JSONObject.quote(url)}, $run, $from, $list)")
    }

    /**
     * The index in [sentences] of the last one on screen, or, when none
     * is, of the last one the reader has gone past with a later one still
     * to come; [PAST] when the reader has gone past them all, [BEFORE] when
     * the reader is before them all, [UNSEEN] when none is found, null when
     * the document is not at [url].
     */
    fun reached(url: String, sentences: List<PageSentence>): String {
        val list = JSONArray()
        sentences.forEach { list.put(it.json()) }
        return call("reached(${JSONObject.quote(url)}, $list)")
    }

    /** Whether [sentence] is in the document at [url] and the reader has gone past it. */
    fun behind(url: String, sentence: PageSentence): String = call("behind(${JSONObject.quote(url)}, ${sentence.json()})")

    /**
     * Marks the shown words of [sentence], the book's sentence the voice is
     * reading, in the document at [url], over whatever translation stands
     * in its place; none clears the mark. Answers whether it is marked,
     * or, on a WebView without the CSS Custom Highlight API, the words as
     * [shownWords] gives them for Readium to mark instead.
     */
    fun mark(url: String, sentence: PageSentence?): String =
        call("mark(${JSONObject.quote(url)}, ${sentence?.json() ?: "null"})")

    /**
     * Whether the shown words of [sentence] are on screen in the document
     * at [url]; one not found there is when its element is, as for the
     * book's own words.
     */
    fun showing(url: String, sentence: PageSentence): String =
        call("showing(${JSONObject.quote(url)}, ${sentence.json()})")

    /**
     * The words shown now in place of [sentence] in the document at [url],
     * as `{before, text}`, with the shown text just before them, for
     * Readium to find; null when it is not found or another document.
     */
    fun shownWords(url: String, sentence: PageSentence): String =
        call("shownWords(${JSONObject.quote(url)}, ${sentence.json()})")

    // Fork hook (MY_CHANGES.md, bilingual-colors): original/translation text colors for bilingual swaps.
    fun setColors(url: String, original: Int?, translation: Int?): String =
        call("setColors(${JSONObject.quote(url)}, ${colorLiteral(original)}, ${colorLiteral(translation)})")

    private fun colorLiteral(argb: Int?): String =
        argb?.let { JSONObject.quote(bilingualColorHex(it)) } ?: "null"

    /** Whether the current selection intersects text changed by an applied translation. */
    fun selectionIntersectsAppliedSwap(url: String, sentence: PageSentence): String =
        call("selectionIntersectsAppliedSwap(${JSONObject.quote(url)}, ${sentence.json()})")

    /**
     * Whether the point at [fx] of the width and [fy] of the height of
     * the web view holding the document at [url] is on the shown words
     * of [sentence]; false when it is not, or they are not in that
     * document, null in another document. The words are found again
     * rather than read out of a painted mark, so it answers the same
     * whether or not the page can paint one.
     */
    fun markedAt(url: String, sentence: PageSentence, fx: Float, fy: Float): String =
        call("markedAt(${JSONObject.quote(url)}, ${sentence.json()}, $fx, $fy)")

    const val PAST = -2
    const val BEFORE = -1
    const val UNSEEN = -3

    private fun PageSentence.json() = JSONObject()
        .put("selector", selector ?: JSONObject.NULL)
        .put("before", before.orEmpty().takeLast(BEFORE_CHARS))
        .put("text", text)

    /** Puts every changed node back as it was. Harmless on a page that was never changed. */
    const val RESTORE = "(() => window.__liseurPage ? window.__liseurPage.restore() : 0)()"

    private fun call(what: String) = "(() => { $INSTALL return window.__liseurPage.$what; })()"

    private const val BEFORE_CHARS = 40

    // How far around the marked words a finger still counts as on them,
    // in CSS pixels.
    private const val TAP_SLOP_PX = 8

    private val INSTALL = """
        if (!window.__liseurPage) {
          const orig = new Map();
          const edits = new Map();
          const styled = new Map(); // Fork hook (MY_CHANGES.md): paragraphs given pre-wrap for bilingual swaps.
          const wrapped = new Map(); // Fork hook (MY_CHANGES.md): original text node -> { parent, nodes } while styled spans are shown.
          const wrapOwner = new WeakMap(); // Fork hook (MY_CHANGES.md): wrapped text piece -> { node, first }.
          const textColors = { original: null, translation: null }; // Fork hook (MY_CHANGES.md, bilingual-colors).
          const collapse = s => s.replace(/\s+/g, " ");
          // Readium drops zero-width spaces and soft hyphens from a sentence's text.
          const invisible = /[\u200b\u00ad]/;
          const visible = s => s.replace(/[\u200b\u00ad]/g, "");
          const original = node => orig.has(node) ? orig.get(node) : node.data;
          const here = url => location.href.split("#")[0] === url.split("#")[0];
          // Where an offset in a node's original text is in the text shown now.
          const shown = (node, at) => {
            let shift = 0;
            const list = (edits.get(node) || []).slice().sort((a, b) => a.from - b.from);
            for (const e of list) {
              if (at >= e.to) shift += e.text.length - (e.to - e.from);
              else if (at > e.from) return e.from + shift + Math.min(at - e.from, e.text.length);
              else break;
            }
            return at + shift;
          };
          // Fork hook (MY_CHANGES.md): when a text node holds any bilingual swap, keep
          // the whole original paragraph above and group all translated sentences below
          // so consecutive sentences never interleave or glue mid-line.
          const bilingualLayout = node => {
            const rawList = edits.get(node) || [];
            if (!rawList.some(e => e.bilingual && e.text.indexOf("\n") >= 0)) return null;
            const sorted = rawList.slice().sort((a, b) => a.from - b.from);
            const base = orig.get(node);
            let origBlock = "";
            let transBlock = "";
            let cursor = 0;
            const origEdits = [];
            const items = [];
            for (const e of sorted) {
              const nl = e.bilingual ? e.text.indexOf("\n") : -1;
              // Empty bilingual edits clear the tail of a sentence that crossed an inline tag;
              // the full original already lives on the first node, so do not copy base text back.
              const eOrig = (e.bilingual && nl >= 0)
                ? e.text.slice(0, nl)
                : (e.bilingual && e.text.length === 0 ? "" : base.slice(e.from, e.to));
              const eTrans = (e.bilingual && nl >= 0) ? e.text.slice(nl + 1) : e.text;
              origBlock += base.slice(cursor, e.from) + eOrig;
              origEdits.push({ from: e.from, to: e.to, len: eOrig.length });
              cursor = e.to;
              let localStart = transBlock.length;
              if (eTrans.length > 0) {
                if (transBlock.length > 0 && !(/\s$/.test(transBlock)) && !(/^\s/.test(eTrans))) {
                  transBlock += " ";
                  localStart = transBlock.length;
                }
                transBlock += eTrans;
              }
              const localEnd = localStart + eTrans.length;
              items.push({ from: e.from, to: e.to, localStart, localEnd, transText: eTrans, italic: !!e.italic });
            }
            origBlock += base.slice(cursor);
            const sep = origBlock.length;
            const transBase = sep + 1;
            const data = origBlock + "\n" + transBlock;
            for (const item of items) {
              item.transFrom = transBase + item.localStart;
              item.transTo = transBase + item.localEnd;
            }
            const origPos = at => {
              let shift = 0;
              for (const oe of origEdits) {
                if (at >= oe.to) shift += oe.len - (oe.to - oe.from);
                else if (at > oe.from) return oe.from + shift + Math.min(at - oe.from, oe.len);
                else break;
              }
              return at + shift;
            };
            return { data, sep, items, origPos };
          };
          const render = node => {
            const layout = bilingualLayout(node);
            if (layout) {
              node.data = layout.data;
              return;
            }
            let text = orig.get(node);
            const list = edits.get(node).slice().sort((a, b) => b.from - a.from);
            for (const e of list) text = text.slice(0, e.from) + e.text + text.slice(e.to);
            node.data = text;
          };
          const locate = (selector, before, text) => {
            let block = null;
            try { block = selector ? document.querySelector(selector) : null; } catch (e) {}
            const root = block || document.body;
            if (!root) return null;
            const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
            let flat = "";
            const nodes = [];
            const offsets = [];
            let space = false;
            let node;
            while ((node = walker.nextNode())) {
              // Fork hook (MY_CHANGES.md): wrapped pieces belong to one original node whose
              // whole text is read once through its first piece.
              const owner = typeof wrapOwner !== "undefined" ? wrapOwner.get(node) : null;
              if (owner) {
                if (!owner.first) continue;
                node = owner.node;
              }
              const data = original(node);
              // Readium skips a text node of only whitespace, such as a space in a span of its own between sentences.
              if (!/\S/.test(data)) continue;
              for (let i = 0; i < data.length; i++) {
                if (invisible.test(data[i])) continue;
                const blank = /\s/.test(data[i]);
                if (blank && space) continue;
                flat += blank ? " " : data[i];
                nodes.push(node);
                offsets.push(i);
                space = blank;
              }
            }
            const quote = collapse(visible(text)).trim();
            const prefix = collapse(visible(before));
            if (quote.length === 0) return null;
            let start = -1;
            if (prefix.length > 0) {
              const found = flat.indexOf(prefix + quote);
              if (found >= 0) start = found + prefix.length;
            }
            if (start < 0) start = flat.indexOf(quote);
            if (start < 0) return null;
            return { nodes, offsets, start, end: start + quote.length - 1 };
          };
          const linkOf = node => node.parentElement ? node.parentElement.closest("a") : null;
          const noteRef = a => {
            const kind = ((a.getAttribute("epub:type") || "") + " " + (a.getAttribute("role") || "")).toLowerCase();
            // A bare note mark: a number, a footnote sign, a roman numeral or one letter, maybe bracketed. A short word is a link.
            const mark = /^[\[(]?(\d+|[*\u2020\u2021\u00a7]+|[ivxlc]+|[a-z])[\])]?$/i.test(a.textContent.trim());
            return kind.includes("noteref") || !!a.closest("sup") || !!a.querySelector("sup") || mark;
          };
          const apply = swap => {
            const at = locate(swap.selector, swap.before, swap.text);
            if (!at) return;
            const first = at.nodes[at.start];
            const last = at.nodes[at.end];
            const planned = [];
            for (let i = at.start; i <= at.end; i++) {
              const node = at.nodes[i];
              if (planned.length > 0 && planned[planned.length - 1].node === node) continue;
              const link = linkOf(node);
              // A note's number stays as it is, and stays a link.
              if (link && noteRef(link)) continue;
              planned.push({
                node,
                link,
                from: node === first ? at.offsets[at.start] : 0,
                to: node === last ? at.offsets[at.end] + 1 : original(node).length,
                text: "",
              });
            }
            if (planned.length === 0) return;
            const links = new Set(planned.map(p => p.link));
            if (links.size > 1 && Array.from(links).some(a => a)) return;
            // The sentence's own text, not an emphasised word that opens it.
            let common = planned[0].node.parentNode;
            while (common && !planned.every(p => common.contains(p.node))) common = common.parentNode;
            (planned.find(p => p.node.parentNode === common) || planned[0]).text = swap.translation.trim();
            // A sentence found over one already changed would garble both.
            for (const p of planned) {
              for (const e of (edits.get(p.node) || [])) if (p.from < e.to && e.from < p.to) return;
            }
            for (const p of planned) {
              if (!orig.has(p.node)) {
                orig.set(p.node, p.node.data);
                edits.set(p.node, []);
              }
              // Fork hook (MY_CHANGES.md): bilingual and italic flags ride with the edit.
              edits.get(p.node).push({ from: p.from, to: p.to, text: p.text, bilingual: !!swap.bilingual, italic: !!swap.italic });
              render(p.node);
            }
            // Fork hook (MY_CHANGES.md): keep a bilingual swap's newline as a line break,
            // and one uniform indent for body paragraphs (skip headings and centered blocks).
            if (swap.bilingual && common) {
              if (!styled.has(common)) styled.set(common, common.getAttribute("style"));
              common.style.whiteSpace = "pre-wrap";
              if (!/^H[1-6]$/i.test(common.tagName) && getComputedStyle(common).textAlign !== "center") {
                common.style.textIndent = "2em";
              }
            }
          };
          // The words shown now in place of a sentence found in the book's text.
          const shownRange = at => {
            const range = document.createRange();
            const first = at.nodes[at.start];
            const last = at.nodes[at.end];
            // Fork hook (MY_CHANGES.md): on a paragraph-grouped bilingual node, point
            // translated sentences at their span in the bottom translation paragraph.
            for (let i = at.start; i <= at.end; i++) {
              const n = at.nodes[i];
              if (i > at.start && n === at.nodes[i - 1]) continue;
              const nLayout = bilingualLayout(n);
              if (!nLayout) continue;
              const sOff = n === first ? at.offsets[at.start] : 0;
              const eOff = n === last ? at.offsets[at.end] + 1 : original(n).length;
              for (const item of nLayout.items) {
                if (item.transTo > item.transFrom && item.from < eOff && item.to > sOff) {
                  const tStart = resolvePos(n, item.transFrom);
                  const tEnd = resolvePos(n, item.transTo);
                  range.setStart(tStart.node, tStart.offset);
                  range.setEnd(tEnd.node, tEnd.offset);
                  return range;
                }
              }
            }
            const firstLayout = bilingualLayout(first);
            const lastLayout = bilingualLayout(last);
            const startOff = firstLayout ? firstLayout.origPos(at.offsets[at.start]) : shown(first, at.offsets[at.start]);
            const endOff = lastLayout ? lastLayout.origPos(at.offsets[at.end] + 1) : shown(last, at.offsets[at.end] + 1);
            const startPos = resolvePos(first, startOff);
            const endPos = resolvePos(last, endOff);
            range.setStart(startPos.node, startPos.offset);
            range.setEnd(endPos.node, endPos.offset);
            return range;
          };
          // The shown words of a sentence found, with the shown text just before them, for Readium to find.
          const quote = at => {
            if (!document.body) return null;
            const range = shownRange(at);
            const text = collapse(range.toString()).trim();
            if (text.length === 0) return null;
            const lead = document.createRange();
            lead.setStart(document.body, 0);
            lead.setEnd(range.startContainer, range.startOffset);
            return { before: collapse(lead.toString()).slice(-$BEFORE_CHARS), text };
          };
          const onScreen = rects => Array.from(rects).some(r =>
            r.width > 0 && r.height > 0 && r.right > 0 && r.bottom > 0 && r.left < window.innerWidth && r.top < window.innerHeight);
          const SPOKEN = "liseur-spoken";
          // Fork hook (MY_CHANGES.md): real dialogue italics and bilingual text
          // colors on the page. ::highlight() forbids font-style (only colour,
          // background, decoration, shadow, stroke), so styled ranges become
          // their own spans. The original text node object stays intact off-DOM
          // in `wrapped`, and is put back before new swaps render so later
          // sentences in the same paragraph still translate cleanly.
          const styledSpans = [];
          // On this WebView `font-style: oblique <angle>` silently falls back to the
          // upright face (measured over CDP), so dialogue spans ask plain `italic`,
          // which follows the reader's chosen font: a real italic face when the font
          // has one, a synthesized slant when it has none. Two bundled faces have an
          // italic that cannot serve Vietnamese dialogue: Literata's tilts only
          // -2 degrees (looks upright) and Atkinson's lacks Vietnamese letters. Instead
          // of switching to another font, dialogue there uses a normal-only alias of
          // the same face (declared in ReaderPreferencesMapper) so the page synthesises
          // the slant from that very font. The !important flags beat the reader's own
          // font rules.
          const ITALIC_PLAIN = "font-style: italic !important;";
          const ITALIC_LITERATA = "font-family: LiseurLiterataSlant, serif !important; font-style: italic !important;";
          const ITALIC_ATKINSON = "font-family: LiseurAtkinsonSlant, serif !important; font-style: italic !important;";
          const WEAK_ITALIC = /^\s*['"]?(Literata|Atkinson Hyperlegible)['"]?\s*(,|$)/;
          const italicStyleFor = (el) => {
            const family = getComputedStyle(el).fontFamily || "";
            const weak = WEAK_ITALIC.exec(family);
            if (!weak) return ITALIC_PLAIN;
            return weak[1] === "Literata" ? ITALIC_LITERATA : ITALIC_ATKINSON;
          };
          const resolvePos = (node, offset) => {
            const info = wrapped.get(node);
            if (!info) return { node, offset: Math.max(0, Math.min(offset, node.data.length)) };
            let remaining = Math.max(0, offset);
            let lastText = null;
            for (const item of info.nodes) {
              const t = item.nodeType === 3 ? item : item.firstChild;
              if (!t || t.nodeType !== 3) continue;
              lastText = t;
              if (remaining <= t.data.length) return { node: t, offset: remaining };
              remaining -= t.data.length;
            }
            return lastText ? { node: lastText, offset: lastText.data.length } : { node, offset: 0 };
          };
          const unwrapStyled = () => {
            for (const [node, info] of wrapped) {
              const parent = info.parent;
              if (!parent) continue;
              const anchor = info.nodes.find(n => n.parentNode === parent) || null;
              if (anchor) parent.insertBefore(node, anchor);
              for (const n of info.nodes) {
                if (n.parentNode === parent) parent.removeChild(n);
              }
            }
            wrapped.clear();
            styledSpans.length = 0;
          };
          const styleSwaps = () => {
            unwrapStyled();
            const CLOSERS = { '"': '"', "\u201c": "\u201d", "\u300c": "\u300d", "\u300e": "\u300f" };
            const scanItalics = (tail, tailBase, ranges) => {
              let i = 0;
              while (i < tail.length) {
                const closer = CLOSERS[tail[i]];
                if (!closer) { i++; continue; }
                const closeAt = tail.indexOf(closer, i + 1);
                if (closeAt < 0) { i++; continue; }
                ranges.push({ from: tailBase + i, to: tailBase + closeAt + 1, italic: true });
                i = closeAt + 1;
              }
            };
            const byNode = new Map();
            for (const [node, list] of edits) {
              const ranges = [];
              const sLayout = bilingualLayout(node);
              if (sLayout) {
                if (textColors.original && sLayout.sep > 0) {
                  ranges.push({ from: 0, to: sLayout.sep, color: textColors.original });
                }
                if (textColors.translation && sLayout.data.length > sLayout.sep + 1) {
                  ranges.push({ from: sLayout.sep + 1, to: sLayout.data.length, color: textColors.translation });
                }
                for (const item of sLayout.items) {
                  if (item.italic && item.transTo > item.transFrom) {
                    scanItalics(item.transText, item.transFrom, ranges);
                  }
                }
              } else {
                for (const e of list) {
                  const base = shown(node, e.from);
                  const end = base + e.text.length;
                  const nl = e.bilingual ? e.text.indexOf("\n") : -1;
                  if (e.bilingual && nl >= 0) {
                    if (textColors.original) ranges.push({ from: base, to: base + nl, color: textColors.original });
                    if (textColors.translation) ranges.push({ from: base + nl + 1, to: end, color: textColors.translation });
                  }
                  if (e.italic) {
                    const tail = nl >= 0 ? e.text.slice(nl + 1) : e.text;
                    const tailBase = base + (nl >= 0 ? nl + 1 : 0);
                    scanItalics(tail, tailBase, ranges);
                  }
                }
              }
              if (ranges.length) byNode.set(node, ranges);
            }
            for (const [node, ranges] of byNode) {
              const parent = node.parentElement;
              if (!parent) continue;
              const data = node.data;
              const italicStyle = italicStyleFor(parent);
              const points = new Set([0, data.length]);
              for (const r of ranges) {
                points.add(Math.max(0, Math.min(data.length, r.from)));
                points.add(Math.max(0, Math.min(data.length, r.to)));
              }
              const sorted = Array.from(points).sort((a, b) => a - b);
              const pieces = [];
              let firstPiece = true;
              const recordOwner = (textNode) => {
                wrapOwner.set(textNode, { node, first: firstPiece });
                firstPiece = false;
              };
              for (let k = 0; k < sorted.length - 1; k++) {
                const from = sorted[k];
                const to = sorted[k + 1];
                if (to <= from) continue;
                let italic = false;
                let color = null;
                for (const r of ranges) {
                  if (from >= r.from && to <= r.to) {
                    if (r.italic) italic = true;
                    if (r.color) color = r.color;
                  }
                }
                let style = "";
                if (italic) style += italicStyle;
                if (color) style += "color: " + color + " !important;";
                const slice = data.slice(from, to);
                if (!style) {
                  const plain = document.createTextNode(slice);
                  recordOwner(plain);
                  pieces.push(plain);
                } else {
                  const span = document.createElement("span");
                  if (italic) {
                    span.setAttribute("data-italic", "1");
                    span.setAttribute("style", italicStyle);
                  }
                  if (color) span.setAttribute("data-color", color);
                  if (color) span.setAttribute("style", (italic ? italicStyle : "") + "color: " + color + " !important;");
                  const inner = document.createTextNode(slice);
                  recordOwner(inner);
                  span.appendChild(inner);
                  styledSpans.push(span);
                  pieces.push(span);
                }
              }
              if (pieces.length === 0) continue;
              for (const p of pieces) parent.insertBefore(p, node);
              parent.removeChild(node);
              wrapped.set(node, { parent, nodes: pieces });
            }
          };
          const refreshStyled = () => {
            for (const span of styledSpans) {
              const host = span.parentElement;
              if (!host) continue;
              let next = span.getAttribute("data-italic") ? italicStyleFor(host) : "";
              const color = span.getAttribute("data-color");
              if (color) next += "color: " + color + " !important;";
              span.setAttribute("style", next);
            }
          };
          const unmark = () => {
            activeSpoken = null;
            try { if (window.CSS && CSS.highlights) CSS.highlights.delete(SPOKEN); } catch (e) {}
          };
          // 1 on screen, 0 gone past (above, or on an earlier page), -1 still to come.
          const where = at => {
            const range = shownRange(at);
            const rects = Array.from(range.getClientRects()).filter(r => r.width > 0 && r.height > 0);
            if (rects.length === 0) return -1;
            const rtl = getComputedStyle(document.documentElement).direction === "rtl";
            // Lines set down the page run right to left in vertical-rl, whatever the direction says.
            const style = getComputedStyle(document.body || document.documentElement);
            const mode = style.writingMode || style.webkitWritingMode || "";
            const pastRight = /^(vertical|sideways)-rl/.test(mode) || (!/^(vertical|sideways)/.test(mode) && rtl);
            if (onScreen(rects)) return 1;
            return rects.every(r => r.bottom <= 0 || (pastRight ? r.left >= window.innerWidth : r.right <= 0)) ? 0 : -1;
          };
          let activeSpoken = null;
          window.__liseurPage = {
            run: null,
            received: 0,
            sync(url, run, from, swaps) {
              if (!here(url)) return null;
              // Not all its text is there yet: nothing is taken, and the next pass sends them again.
              if (document.readyState === "loading") return 0;
              if (this.run !== run) {
                this.restore();
                this.run = run;
              }
              if (from > this.received) return this.received;
              // Fork hook (MY_CHANGES.md): unwrap styled spans before applying new swaps so
              // edits land on the intact text node, then re-wrap once applied.
              // Also anchor the first visible block in vertical scroll mode so backfilling
              // earlier skipped sentences does not jump the viewport down/up.
              const hadNew = this.received - from < swaps.length;
              let anchor = null;
              let anchorTop = 0;
              if (hadNew) {
                try {
                  if (window.scrollY > 0) {
                    const blocks = document.querySelectorAll("p, h1, h2, h3, h4, h5, h6, li, blockquote");
                    let fallback = null;
                    for (const el of blocks) {
                      const r = el.getBoundingClientRect();
                      if (r.height <= 0 || r.bottom <= 0 || r.top >= window.innerHeight) continue;
                      if (r.top >= 0) { anchor = el; anchorTop = r.top; break; }
                      if (!fallback) fallback = { el, top: r.top };
                    }
                    if (!anchor && fallback) { anchor = fallback.el; anchorTop = fallback.top; }
                  }
                } catch (e) {}
                unwrapStyled();
              }
              for (let i = this.received - from; i < swaps.length; i++) {
                try { apply(swaps[i]); } catch (e) {}
              }
              if (hadNew) {
                styleSwaps(); // Fork hook (MY_CHANGES.md): wrap italics and bilingual colors after the swaps stand shown.
              } else {
                refreshStyled(); // Reading font changed: update italic recipe without rebuilding spans.
              }
              if (anchor) {
                try {
                  const dy = anchor.getBoundingClientRect().top - anchorTop;
                  if (Math.abs(dy) >= 1) window.scrollBy(0, dy);
                } catch (e) {}
              }
              if (hadNew && activeSpoken) {
                const spoken = activeSpoken;
                this.mark(spoken.url, spoken.s);
              }
              this.received = Math.max(this.received, from + swaps.length);
              return this.received;
            },
            // Fork hook (MY_CHANGES.md, bilingual-colors): recolor bilingual text in place.
            setColors(url, original, translation) {
              if (!here(url)) return null;
              textColors.original = original;
              textColors.translation = translation;
              styleSwaps();
              if (activeSpoken) this.mark(activeSpoken.url, activeSpoken.s);
              return true;
            },
            reached(url, sentences) {
              if (!here(url)) return null;
              // Whether a later sentence was found still to come, so a passed one is not the walk's end.
              let ahead = false;
              for (let i = sentences.length - 1; i >= 0; i--) {
                const s = sentences[i];
                let at = null;
                try { at = locate(s.selector, s.before, s.text); } catch (e) {}
                if (!at) continue;
                const w = where(at);
                if (w === 1) return i;
                if (w === 0) return ahead ? i : $PAST;
                ahead = true;
              }
              return ahead ? $BEFORE : $UNSEEN;
            },
            behind(url, s) {
              if (!here(url)) return false;
              let at = null;
              try { at = locate(s.selector, s.before, s.text); } catch (e) {}
              return !!at && where(at) === 0;
            },
            mark(url, s) {
              if (!here(url)) return false;
              unmark();
              if (!s) return false;
              let at = null;
              try { at = locate(s.selector, s.before, s.text); } catch (e) {}
              if (!at) return false;
              if (!window.CSS || !CSS.highlights || typeof Highlight === "undefined") return quote(at) || false;
              if (!document.getElementById(SPOKEN)) {
                const style = document.createElement("style");
                style.id = SPOKEN;
                style.textContent = "::highlight(" + SPOKEN + ") { background-color: rgba(255, 213, 79, 0.45); }";
                (document.head || document.documentElement).appendChild(style);
              }
              CSS.highlights.set(SPOKEN, new Highlight(shownRange(at)));
              activeSpoken = { url: url, s: s };
              return true;
            },
            showing(url, s) {
              if (!here(url)) return false;
              let at = null;
              try { at = locate(s.selector, s.before, s.text); } catch (e) {}
              if (at) return where(at) === 1;
              let block = null;
              try { block = s.selector ? document.querySelector(s.selector) : null; } catch (e) {}
              return !!block && onScreen(block.getClientRects());
            },
            shownWords(url, s) {
              if (!here(url)) return null;
              let at = null;
              try { at = locate(s.selector, s.before, s.text); } catch (e) {}
              return at ? quote(at) : null;
            },
            selectionIntersectsAppliedSwap(url, s) {
              if (!here(url)) return null;
              const selection = window.getSelection();
              if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return null;
              let at = null;
              try { at = locate(s.selector, s.before, s.text); } catch (e) {}
              if (!at) return null;
              const bounds = new Map();
              for (let i = at.start; i <= at.end; i++) {
                const node = at.nodes[i];
                const offset = at.offsets[i];
                const extent = bounds.get(node);
                if (extent) {
                  extent[0] = Math.min(extent[0], offset);
                  extent[1] = Math.max(extent[1], offset + 1);
                } else {
                  bounds.set(node, [offset, offset + 1]);
                }
              }
              const range = selection.getRangeAt(0);
              for (const [node, extent] of bounds) {
                const selLayout = typeof bilingualLayout === "function" ? bilingualLayout(node) : null;
                if (selLayout) {
                  for (const item of selLayout.items) {
                    if (item.transTo <= item.transFrom || item.to <= extent[0] || item.from >= extent[1]) continue;
                    const sPos = resolvePos(node, item.transFrom);
                    const ePos = resolvePos(node, item.transTo);
                    if (sPos.node === ePos.node && ePos.offset <= sPos.offset) continue;
                    const changed = document.createRange();
                    changed.setStart(sPos.node, sPos.offset);
                    changed.setEnd(ePos.node, ePos.offset);
                    if (range.compareBoundaryPoints(Range.END_TO_START, changed) > 0 &&
                        range.compareBoundaryPoints(Range.START_TO_END, changed) < 0) return true;
                  }
                  continue;
                }
                for (const edit of edits.get(node) || []) {
                  if (!edit.text || edit.to <= extent[0] || edit.from >= extent[1]) continue;
                  const sPos = typeof resolvePos === "function"
                    ? resolvePos(node, shown(node, edit.from))
                    : { node: node, offset: Math.min(shown(node, edit.from), node.data.length) };
                  const ePos = typeof resolvePos === "function"
                    ? resolvePos(node, shown(node, edit.from) + edit.text.length)
                    : { node: node, offset: Math.min(shown(node, edit.from) + edit.text.length, node.data.length) };
                  if (sPos.node === ePos.node && ePos.offset <= sPos.offset) continue;
                  const changed = document.createRange();
                  changed.setStart(sPos.node, sPos.offset);
                  changed.setEnd(ePos.node, ePos.offset);
                  if (range.compareBoundaryPoints(Range.END_TO_START, changed) > 0 &&
                      range.compareBoundaryPoints(Range.START_TO_END, changed) < 0) return true;
                }
              }
              return false;
            },
            // Whether a tap landed on the words the voice is reading. They
            // are found again, as mark finds them, rather than read out of
            // the highlight: a tap must be answered the same whether the
            // page could paint one or not.
            markedAt(url, s, fx, fy) {
              if (!here(url)) return null;
              let at = null;
              try { at = locate(s.selector, s.before, s.text); } catch (e) {}
              if (!at) return false;
              const rects = Array.from(shownRange(at).getClientRects()).filter(r => r.width > 0 && r.height > 0);
              if (rects.length === 0) return false;
              // The point comes as a fraction of the web view rather than
              // in pixels, because a fixed-layout page is drawn at whatever
              // scale fits it: a fraction of the viewport is the same
              // fraction however the page is scaled.
              const VW = window.innerWidth || document.documentElement.clientWidth;
              const VH = window.innerHeight || document.documentElement.clientHeight;
              const px = fx * VW;
              const py = fy * VH;
              // A finger is not a stylus: a few CSS pixels around the
              // words still count as on them.
              const SLOP = $TAP_SLOP_PX;
              return rects.some(r =>
                px >= r.left - SLOP && px <= r.right + SLOP && py >= r.top - SLOP && py <= r.bottom + SLOP);
            },
            restore() {
              unmark();
              // Fork hook (MY_CHANGES.md): styled spans end with the swaps.
              unwrapStyled();
              for (const [node, data] of orig) node.data = data;
              // Fork hook (MY_CHANGES.md): undo the bilingual paragraphs' style.
              for (const [el, style] of styled) {
                if (style == null) el.removeAttribute("style"); else el.setAttribute("style", style);
              }
              styled.clear();
              orig.clear();
              edits.clear();
              this.run = null;
              this.received = 0;
              return 0;
            },
          };
        }
    """.trimIndent()
}
