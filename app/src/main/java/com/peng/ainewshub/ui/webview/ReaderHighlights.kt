package com.peng.ainewshub.ui.webview

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.peng.ainewshub.data.db.ArticleExcerptEntity
import org.json.JSONArray
import org.json.JSONObject

internal const val EXCERPT_HIGHLIGHT_JS_NAME = "AndroidExcerptHighlight"

/**
 * 正文摘录高亮点击桥接 —— JS 端点击 `<mark class="ainewshub-hl">` 后回传摘录 ID。
 */
internal class ExcerptHighlightBridge(
    private val onHighlightClick: (Long) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onHighlightClick(rawId: String?) {
        val id = rawId?.trim()?.toLongOrNull() ?: return
        mainHandler.post { onHighlightClick(id) }
    }
}

/**
 * 将当前文章的摘录列表序列化为 JS 消费的精简 JSON 数组（供单测与注入共用）。
 */
internal fun encodeHighlightsPayload(excerpts: List<ArticleExcerptEntity>): String {
    val arr = JSONArray()
    for (item in excerpts) {
        val obj = JSONObject()
        obj.put("id", item.id)
        obj.put("quote", item.quote)
        obj.put("prefix", item.prefix)
        obj.put("suffix", item.suffix)
        arr.put(obj)
    }
    return arr.toString()
}

/**
 * 向当前 WebView 注入（或刷新）文章摘录高亮。
 *
 * - 幂等：每次调用先移除旧的 `<mark class="ainewshub-hl">` 并合并相邻文本节点，再按最新列表重新标注；
 * - 锚点匹配：对文本节点构建空白折叠后的字符索引，利用 `prefix + quote + suffix` 精准定位，
 *   优先扫描原文节点（跳过 `.ainewshub-tr`），未命中时再扫描译文节点；
 * - 跨段支持：若选区跨越多个文本节点，按节点分段包裹相同 `data-excerpt-id`；
 * - 容错：原网页动态 DOM 匹配不到时静默跳过，不报错、不破坏原站排版。
 */
internal fun injectExcerptHighlights(webView: WebView, excerpts: List<ArticleExcerptEntity>) {
    val payloadJson = JSONObject.quote(encodeHighlightsPayload(excerpts))
    val js = """
        (function(){
          try {
            var styleId = 'ainewshub-hl-style';
            if (!document.getElementById(styleId)) {
              var st = document.createElement('style');
              st.id = styleId;
              st.textContent =
                'mark.ainewshub-hl{background:rgba(217,119,6,0.18);color:inherit;border-radius:3px;padding:0.04em 0;border-bottom:1.5px solid rgba(185,59,29,0.42);cursor:pointer;transition:background-color .25s ease;}' +
                'mark.ainewshub-hl.ainewshub-hl-flash{background:rgba(185,59,29,0.34);}' +
                '@media (prefers-color-scheme: dark){mark.ainewshub-hl{background:rgba(224,122,86,0.24);border-bottom-color:rgba(224,122,86,0.58);}mark.ainewshub-hl.ainewshub-hl-flash{background:rgba(224,122,86,0.44);}}';
              (document.head || document.documentElement).appendChild(st);
            }

            if (!window.__ainewshubHlBound) {
              window.__ainewshubHlBound = true;
              document.addEventListener('click', function(ev) {
                var t = ev.target;
                if (!t || !t.closest) return;
                var mark = t.closest('mark.ainewshub-hl');
                if (!mark) return;
                var sel = window.getSelection();
                if (sel && !sel.isCollapsed && String(sel).trim().length > 0) return;
                var id = mark.getAttribute('data-excerpt-id');
                if (id && window.$EXCERPT_HIGHLIGHT_JS_NAME && window.$EXCERPT_HIGHLIGHT_JS_NAME.onHighlightClick) {
                  ev.preventDefault();
                  ev.stopPropagation();
                  window.$EXCERPT_HIGHLIGHT_JS_NAME.onHighlightClick(id);
                }
              }, true);
            }

            var root = document.getElementById('ainewshub-reader') || document.body;
            if (!root) return;

            var oldMarks = root.querySelectorAll('mark.ainewshub-hl');
            for (var i = 0; i < oldMarks.length; i++) {
              var m = oldMarks[i];
              var p = m.parentNode;
              if (!p) continue;
              while (m.firstChild) p.insertBefore(m.firstChild, m);
              p.removeChild(m);
              p.normalize();
            }

            var list = JSON.parse($payloadJson);
            if (!list || !list.length) return;

            function norm(s) {
              return String(s || '').replace(/\s+/g, ' ').trim();
            }

            function collectIndex(container, includeTranslated) {
              var nodes = [];
              var skipTags = {SCRIPT:1, STYLE:1, NOSCRIPT:1, TEXTAREA:1, INPUT:1, SELECT:1};
              var walker = document.createTreeWalker(container, NodeFilter.SHOW_TEXT, {
                acceptNode: function(node) {
                  if (!node.nodeValue) return NodeFilter.FILTER_REJECT;
                  var el = node.parentElement;
                  if (!el) return NodeFilter.FILTER_REJECT;
                  if (skipTags[el.tagName]) return NodeFilter.FILTER_REJECT;
                  if (el.closest && el.closest('mark.ainewshub-hl')) return NodeFilter.FILTER_REJECT;
                  var inTr = !!(el.closest && el.closest('.ainewshub-tr'));
                  if (includeTranslated ? !inTr : inTr) return NodeFilter.FILTER_REJECT;
                  return NodeFilter.FILTER_ACCEPT;
                }
              });
              var n;
              while ((n = walker.nextNode())) nodes.push(n);

              var chars = [];
              var map = [];
              var prevSpace = true;
              for (var ni = 0; ni < nodes.length; ni++) {
                var txt = nodes[ni].nodeValue;
                for (var ci = 0; ci < txt.length; ci++) {
                  var ch = txt.charAt(ci);
                  var isWs = /\s/.test(ch);
                  if (isWs) {
                    if (!prevSpace) {
                      chars.push(' ');
                      map.push({node: nodes[ni], offset: ci, endOffset: ci + 1});
                      prevSpace = true;
                    }
                  } else {
                    chars.push(ch);
                    map.push({node: nodes[ni], offset: ci, endOffset: ci + 1});
                    prevSpace = false;
                  }
                }
              }
              return {text: chars.join(''), map: map};
            }

            function findBestMatch(fullText, q, pre, suf) {
              var hits = [];
              var pos = 0;
              while (pos <= fullText.length) {
                var idx = fullText.indexOf(q, pos);
                if (idx < 0) break;
                hits.push(idx);
                pos = idx + Math.max(1, q.length);
                if (hits.length >= 24) break;
              }
              if (!hits.length) return -1;
              if (hits.length === 1) return hits[0];
              var bestIdx = hits[0];
              var bestScore = -1;
              for (var i = 0; i < hits.length; i++) {
                var h = hits[i];
                var score = 0;
                if (pre) {
                  var before = fullText.slice(Math.max(0, h - pre.length - 4), h);
                  var pLen = Math.min(pre.length, before.length);
                  for (var k = 1; k <= pLen; k++) {
                    if (before.charAt(before.length - k) === pre.charAt(pre.length - k)) score++;
                    else break;
                  }
                }
                if (suf) {
                  var after = fullText.slice(h + q.length, h + q.length + suf.length + 4);
                  var sLen = Math.min(suf.length, after.length);
                  for (var j = 0; j < sLen; j++) {
                    if (after.charAt(j) === suf.charAt(j)) score++;
                    else break;
                  }
                }
                if (score > bestScore) {
                  bestScore = score;
                  bestIdx = h;
                }
              }
              return bestIdx;
            }

            function wrapRange(index, start, end, id) {
              var segs = [];
              for (var i = start; i < end; i++) {
                var entry = index.map[i];
                if (!entry) continue;
                var last = segs.length ? segs[segs.length - 1] : null;
                if (last && last.node === entry.node) {
                  last.end = entry.endOffset;
                } else {
                  segs.push({node: entry.node, start: entry.offset, end: entry.endOffset});
                }
              }
              for (var s = segs.length - 1; s >= 0; s--) {
                var seg = segs[s];
                var node = seg.node;
                if (!node.parentNode) continue;
                var val = node.nodeValue || '';
                if (seg.start < 0 || seg.end > val.length || seg.start >= seg.end) continue;
                var target = node;
                if (seg.end < val.length) target.splitText(seg.end);
                if (seg.start > 0) target = target.splitText(seg.start);
                var mark = document.createElement('mark');
                mark.className = 'ainewshub-hl';
                mark.setAttribute('data-excerpt-id', String(id));
                target.parentNode.insertBefore(mark, target);
                mark.appendChild(target);
              }
            }

            for (var li = 0; li < list.length; li++) {
              var item = list[li];
              var q = norm(item.quote);
              if (q.length > 1 && q.charAt(q.length - 1) === '…') {
                q = q.slice(0, q.length - 1).trim();
              }
              if (!q) continue;
              var pre = norm(item.prefix);
              var suf = norm(item.suffix);

              var origIdx = collectIndex(root, false);
              var hit = findBestMatch(origIdx.text, q, pre, suf);
              if (hit >= 0) {
                wrapRange(origIdx, hit, hit + q.length, item.id);
                continue;
              }
              var trIdx = collectIndex(root, true);
              var trHit = findBestMatch(trIdx.text, q, pre, suf);
              if (trHit >= 0) {
                wrapRange(trIdx, trHit, trHit + q.length, item.id);
              }
            }
          } catch (e) {}
        })();
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}

/**
 * 滚动定位到指定摘录的正文高亮位置并短暂闪烁提示。
 * 通过 [onResult] 回传是否成功命中可见高亮节点。
 */
internal fun scrollToExcerptHighlight(
    webView: WebView,
    excerptId: Long,
    onResult: (Boolean) -> Unit = {}
) {
    val js = """
        (function(){
          try {
            var marks = document.querySelectorAll('mark.ainewshub-hl[data-excerpt-id="$excerptId"]');
            if (!marks || !marks.length) return '0';
            var rect = marks[0].getBoundingClientRect();
            if (rect.width === 0 && rect.height === 0) return '0';
            marks[0].scrollIntoView({behavior:'smooth', block:'center'});
            for (var i = 0; i < marks.length; i++) marks[i].classList.add('ainewshub-hl-flash');
            setTimeout(function(){
              for (var j = 0; j < marks.length; j++) marks[j].classList.remove('ainewshub-hl-flash');
            }, 900);
            return '1';
          } catch (e) { return '0'; }
        })();
    """.trimIndent()
    webView.evaluateJavascript(js) { raw ->
        onResult(raw?.trim()?.removeSurrounding("\"") == "1")
    }
}
