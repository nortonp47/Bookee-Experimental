package com.claybird.driveshelf

import org.json.JSONObject
import org.jsoup.nodes.DataNode

/** What the page needs to know about the current chapter and the user's settings. */
class ReaderEnv(
    val prefs: ReaderPrefs,
    val dark: Boolean,
    val comic: Boolean,
    val nextTitle: String?,
    val prevTitle: String?,
    val viewHeightDp: Float = 0f,
    val viewWidthDp: Float = 0f,
)

object ReaderTheme {
    class Colors(val bg: String, val fg: String, val link: String, val dark: Boolean)

    fun colors(prefs: ReaderPrefs, systemDark: Boolean): Colors {
        val t = if (prefs.theme == "auto") (if (systemDark) "dark" else "paper") else prefs.theme
        return when (t) {
            "sepia" -> Colors("#f4ecd8", "#4a3a2a", "#8a4b08", false)
            "book" -> Colors("#ece4d2", "#2b2118", "#6b3a1f", false)
            "gray" -> Colors("#cfd2d6", "#1d1f22", "#0b57d0", false)
            "dark" -> Colors("#1b1c1f", "#d4d4d8", "#8ab4f8", true)
            "black" -> Colors("#000000", "#b9b9bd", "#7aa7f0", true)
            else -> Colors("#ffffff", "#1a1a1a", "#0b57d0", false)
        }
    }

    fun css(env: ReaderEnv): String {
        val p = env.prefs
        val c = colors(p, env.dark)
        val sb = StringBuilder()
        sb.append("*{-webkit-tap-highlight-color:transparent}")
        sb.append("::selection{background:rgba(80,140,255,.35)}")
        sb.append("html,body{background:${c.bg}!important;visibility:hidden}")
        val book = p.theme == "book" && !env.comic
        if (book) {
            // Printed-page look: paper grain, warm ink, a faint gutter shadow in a two-page spread.
            sb.append("html{background:${c.bg} url(https://bookee.local/__bk/paper.jpg) !important;background-size:960px 720px!important;background-attachment:fixed!important}")
            sb.append("body{background:transparent!important}")
            sb.append("body,body *{text-shadow:0 0 .7px rgba(43,33,24,.45)}")
            if (!p.scrollMode && p.twoPage) sb.append("html.bk-two{background-image:linear-gradient(to right,rgba(0,0,0,0) calc(50% - 22px),rgba(60,40,20,.16) 50%,rgba(0,0,0,0) calc(50% + 22px)),url(https://bookee.local/__bk/paper.jpg)!important;background-size:100% 100%,960px 720px!important}")
        }
        if (env.comic) {
            sb.append("html,body{touch-action:pinch-zoom}")
            sb.append("html,body{margin:0!important;padding:0!important;background:#000!important}")
            return sb.toString()
        }
        val mar = p.marginDp
        val top = 22
        val bottom = 38
        if (c.dark || p.overrideStyles) {
            sb.append("body,body *{color:${c.fg}!important}")
            sb.append("body *{background-color:transparent!important}")
            sb.append("a,a *{color:${c.link}!important}")
        } else {
            sb.append("body{color:${c.fg}}a{color:${c.link}}")
        }
        val family = when (p.font) {
            "serif" -> "Georgia,'Noto Serif',serif"
            "sans" -> "Roboto,'Noto Sans',sans-serif"
            "mono" -> "'Roboto Mono','Droid Sans Mono',monospace"
            else -> null
        }
        if (family != null) sb.append("body,body *:not(code):not(pre):not(kbd):not(samp){font-family:$family!important}")
        sb.append("p,li,blockquote,dd,div,td,th{line-height:${p.lineHeight}!important}")
        if (p.overrideStyles) {
            sb.append("p{margin-top:0!important;margin-bottom:${p.paraSpacing}em!important}")
            sb.append("body *{font-size:inherit!important}h1{font-size:1.6em!important}h2{font-size:1.4em!important}h3{font-size:1.2em!important}")
        }
        when (p.align) {
            "justify" -> sb.append("p,li,div,blockquote{text-align:justify!important}")
            "left" -> sb.append("p,li,div,blockquote{text-align:left!important}")
        }
        sb.append(if (p.hyphenate) "p,li,div{-webkit-hyphens:auto;hyphens:auto}" else "p,li,div{-webkit-hyphens:manual;hyphens:manual}")
        sb.append("img,svg,video{max-width:100%!important;object-fit:contain}")
        sb.append("pre{white-space:pre-wrap!important;word-wrap:break-word}table{max-width:100%}")
        sb.append("h1,h2,h3,h4{break-after:avoid;-webkit-column-break-after:avoid}img{break-inside:avoid;-webkit-column-break-inside:avoid}")
        sb.append("p{orphans:2;widows:2}")
        sb.append(if (p.scrollMode) "html,body{touch-action:pan-y}" else "html,body{touch-action:none}")
        if (p.scrollMode) {
            sb.append("html{overflow-x:hidden!important}")
            sb.append("body{margin:0!important;padding:${top + 8}px ${mar}px ${bottom + 40}px ${mar}px!important;max-width:none!important;box-sizing:border-box!important}")
            sb.append("img,svg,video{max-height:90vh!important}")
        } else {
            sb.append("html{overflow:hidden!important;margin:0!important;padding:0!important;width:100%!important;height:100%!important}")
            sb.append("body{margin:0!important;padding:${top}px ${mar}px ${bottom}px ${mar}px!important;box-sizing:border-box!important;")
            sb.append("height:var(--bkh,100vh)!important;width:var(--bkw,100vw)!important;max-width:none!important;")
            sb.append("-webkit-column-width:calc(var(--bkw,100vw) - ${2 * mar}px)!important;column-width:calc(var(--bkw,100vw) - ${2 * mar}px)!important;")
            sb.append("-webkit-column-gap:${2 * mar}px!important;column-gap:${2 * mar}px!important;column-fill:auto!important;overflow:visible!important}")
            sb.append("img,svg,video{max-height:calc(var(--bkh,100vh) - ${top + bottom}px)!important}")
            if (p.twoPage) {
                // Two columns per screen in landscape; a screen is still exactly 100vw wide, so paging maths is unchanged.
                sb.append("html.bk-two body{-webkit-column-width:calc(var(--bkw,100vw) / 2 - ${2 * mar}px)!important;column-width:calc(var(--bkw,100vw) / 2 - ${2 * mar}px)!important}")
                sb.append("html.bk-two img,html.bk-two svg,html.bk-two video{max-width:calc(var(--bkw,100vw) / 2 - ${2 * mar}px)!important}")
            }
        }
        // highlights
        sb.append("mark.bk-hl{color:inherit!important;border-radius:2px}")
        sb.append("mark.bk-hl.c0{background:rgba(255,235,59,.55)!important}mark.bk-hl.c1{background:rgba(129,199,132,.55)!important}")
        sb.append("mark.bk-hl.c2{background:rgba(100,181,246,.55)!important}mark.bk-hl.c3{background:rgba(240,98,146,.5)!important}")
        sb.append("mark.bk-hl.c4{background:rgba(255,183,77,.55)!important}mark.bk-hl.note{border-bottom:2px dotted currentColor}")
        sb.append("mark.bk-flash{background:rgba(255,193,7,.65)!important;color:inherit!important}")
        sb.append(".bk-ui{display:block;text-align:center;margin:1.5em 0;padding:.9em;border-radius:10px;border:1px solid rgba(128,128,128,.5);font:15px sans-serif}")
        return sb.toString()
    }
}

object ReaderHtml {
    /** Rewrites a chapter so it carries the reader's styles and script. */
    fun prepare(raw: String, env: ReaderEnv): String {
        val doc = PubUtil.parseHtml(raw)
        val root = doc.selectFirst("html")
        if (root != null && !root.hasAttr("lang") && env.prefs.hyphenate) root.attr("lang", "en")
        val head = doc.selectFirst("head") ?: (root ?: doc).prependElement("head")
        // Fixed-layout pages declare their size in a viewport tag ("width=792, height=1152").
        var fixedW = 0; var fixedH = 0
        if (env.comic) {
            val vp = doc.select("meta[name=viewport]").firstOrNull()?.attr("content").orEmpty()
            fixedW = Regex("width\\s*=\\s*(\\d+)").find(vp)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            fixedH = Regex("height\\s*=\\s*(\\d+)").find(vp)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            doc.select("meta[name=viewport]").remove()
        }
        head.appendElement("meta").attr("name", "viewport")
            .attr("content", if (env.comic) "width=device-width, initial-scale=1, user-scalable=yes" else "width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no")
        head.appendElement("style").attr("id", "bk-style").appendChild(DataNode(ReaderTheme.css(env)))
        val cfg = JSONObject()
            .put("scroll", env.prefs.scrollMode && !env.comic)
            .put("comic", env.comic)
            .put("anim", env.prefs.animate)
            .put("next", env.nextTitle ?: JSONObject.NULL)
            .put("prev", env.prevTitle ?: JSONObject.NULL)
            .put("vh", env.viewHeightDp.toDouble())
            .put("vw", env.viewWidthDp.toDouble())
            .put("two", env.prefs.twoPage && !env.prefs.scrollMode && !env.comic)
        head.appendElement("script").appendChild(DataNode("window.__bk=" + cfg.toString() + ";" + ReaderJs.SCRIPT))
        if (fixedW > 0 && fixedH > 0) {
            head.appendElement("script").appendChild(DataNode(ReaderJs.FIT.replace("%W%", fixedW.toString()).replace("%H%", fixedH.toString())))
        }
        return doc.outerHtml()
    }
}

object ReaderJs {
    /** Scales a fixed-size page (e.g. 792x1152) to fit the screen and centres it. */
    val FIT = """
(function(){
  var fw = %W%, fh = %H%;
  function fit(){
    var b = document.body; if (!b) return;
    var c = window.__bk || {};
    var W = c.vw > 100 ? c.vw : window.innerWidth, H = c.vh > 100 ? c.vh : window.innerHeight;
    var s = Math.min(W / fw, H / fh);
    b.style.cssText += ';position:absolute!important;margin:0!important;width:' + fw + 'px!important;height:' + fh + 'px!important;transform-origin:0 0;transform:scale(' + s + ');left:' + ((W - fw * s) / 2) + 'px!important;top:' + ((H - fh * s) / 2) + 'px!important;overflow:hidden';
  }
  window.bkFit = fit;
  document.addEventListener('DOMContentLoaded', fit);
  window.addEventListener('load', fit);
  window.addEventListener('resize', fit);
})();
"""

    val SCRIPT = """
(function(){
  var S = window.__bk || {};
  var nodesCache = null, fullCache = null, startsCache = null;
  var shown = false;
  function show(){ if(shown) return; shown = true; document.documentElement.style.visibility='visible'; document.body && (document.body.style.visibility='visible'); }
  setTimeout(show, 2500);

  function dirty(){ nodesCache = null; fullCache = null; startsCache = null; }
  function accept(n){
    var p = n.parentNode;
    while (p && p !== document.body) {
      var t = p.nodeName;
      if (t === 'SCRIPT' || t === 'STYLE' || t === 'NOSCRIPT' || (p.classList && p.classList.contains('bk-ui'))) return false;
      p = p.parentNode;
    }
    return true;
  }
  function nodes(){
    if (nodesCache) return nodesCache;
    var out = [], starts = [], pos = 0;
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
    var n;
    while ((n = w.nextNode())) {
      if (!accept(n)) continue;
      out.push(n); starts.push(pos); pos += n.nodeValue.length;
    }
    nodesCache = out; startsCache = starts; fullCache = null;
    return out;
  }
  function total(){ var n = nodes(); if (!n.length) return 0; return startsCache[n.length-1] + n[n.length-1].nodeValue.length; }
  function full(){ if (fullCache === null) { var a = nodes(), s = []; for (var i=0;i<a.length;i++) s.push(a[i].nodeValue); fullCache = s.join(''); } return fullCache; }
  function startOf(node){ var a = nodes(); for (var i=0;i<a.length;i++) if (a[i] === node) return startsCache[i]; return -1; }
  function findNode(off){
    var a = nodes(); if (!a.length) return -1;
    var lo = 0, hi = a.length - 1;
    while (lo < hi) { var mid = (lo + hi + 1) >> 1; if (startsCache[mid] <= off) lo = mid; else hi = mid - 1; }
    return lo;
  }
  function rectAt(off){
    var a = nodes(); if (!a.length) return null;
    var i = findNode(off), n = a[i], o = Math.max(0, Math.min(n.nodeValue.length, off - startsCache[i]));
    var r = document.createRange();
    var len = n.nodeValue.length;
    if (len === 0) return n.parentNode.getBoundingClientRect();
    if (o >= len) o = len - 1;
    r.setStart(n, o); r.setEnd(n, o + 1);
    var rs = r.getClientRects();
    return rs.length ? rs[0] : r.getBoundingClientRect();
  }
  function W(){ return (S.vw && S.vw > 100) ? S.vw : window.innerWidth; }
  function H(){ return window.innerHeight; }
  function pages(){ if (S.scroll) return 1; return Math.max(1, Math.round(document.documentElement.scrollWidth / W())); }
  function curPage(){ return Math.round(window.scrollX / W()); }
  function goPage(p, smooth){
    p = Math.max(0, Math.min(pages() - 1, p));
    window.scrollTo({left: p * W(), top: 0, behavior: (smooth && S.anim) ? 'smooth' : 'instant'});
  }
  function inView(rect){
    if (!rect) return false;
    if (S.scroll) return rect.bottom > 0;
    return rect.right > 0;
  }
  function firstVisible(){
    var a = nodes(); if (!a.length) return 0;
    var r = document.createRange();
    function lastRect(i){
      var n = a[i]; if (!n.nodeValue.length) return null;
      r.selectNodeContents(n);
      var rs = r.getClientRects();
      return rs.length ? rs[rs.length-1] : null;
    }
    var lo = 0, hi = a.length - 1;
    while (lo < hi) {
      var mid = (lo + hi) >> 1, m = mid, rr = null;
      while (m <= hi && !(rr = lastRect(m))) m++;
      if (m > hi) { hi = mid; continue; }
      if (inView(rr)) hi = mid; else lo = m + 1;
    }
    var n = a[lo], len = n.nodeValue.length, clo = 0, chi = len - 1;
    while (clo < chi) {
      var cm = (clo + chi) >> 1;
      r.setStart(n, cm); r.setEnd(n, cm + 1);
      var cs = r.getClientRects();
      var cr = cs.length ? cs[0] : null;
      if (cr && (S.scroll ? cr.bottom > 0 : cr.right > 0)) chi = cm; else clo = cm + 1;
    }
    return startsCache[lo] + clo;
  }
  function gotoRect(rect, smooth){
    if (!rect) return;
    if (S.scroll) window.scrollTo({left:0, top: Math.max(0, rect.top + window.scrollY - 60), behavior:'instant'});
    else goPage(Math.floor((rect.left + window.scrollX + 1) / W()), smooth);
  }
  function gotoOffset(off, smooth){ gotoRect(rectAt(off), smooth); }
  var lastOff = 0;
  function report(){
    var off = firstVisible(), t = total(); lastOff = off;
    var pg = S.scroll ? 0 : curPage(), pgs = pages();
    var atEnd = S.scroll ? (window.scrollY + H() >= document.documentElement.scrollHeight - 6) : (pg >= pgs - 1);
    BK.pos(off, t, pg, pgs, atEnd);
  }
  var reportTimer = null;
  function reportSoon(){ clearTimeout(reportTimer); reportTimer = setTimeout(report, 250); }

  var api = {};
  api.restore = function(spec){
    try {
      dirty();
      if (spec.end) { if (S.scroll) window.scrollTo(0, document.documentElement.scrollHeight); else goPage(pages() - 1); }
      else if (spec.id) {
        var el = document.getElementById(spec.id) || document.getElementsByName(spec.id)[0];
        if (el) { var rc = el.getBoundingClientRect(); gotoRect(rc); }
      }
      else if (spec.off !== undefined && spec.off >= 0) gotoOffset(spec.off);
      else if (spec.frac !== undefined) gotoOffset(Math.floor(spec.frac * total()));
    } catch (e) {}
    show();
    BK.ready(total(), pages());
    report();
  };
  api.next = function(){
    if (S.scroll) { if (window.scrollY + H() < document.documentElement.scrollHeight - 6) { window.scrollBy({top: H()*0.9, behavior:'instant'}); reportSoon(); return 1; } return 0; }
    var p = curPage(); if (p < pages() - 1) { goPage(p + 1, true); setTimeout(report, S.anim ? 320 : 30); return 1; } return 0;
  };
  api.prev = function(){
    if (S.scroll) { if (window.scrollY > 4) { window.scrollBy({top: -H()*0.9, behavior:'instant'}); reportSoon(); return 1; } return 0; }
    var p = curPage(); if (p > 0) { goPage(p - 1, true); setTimeout(report, S.anim ? 320 : 30); return 1; } return 0;
  };
  api.gotoFrac = function(f){ gotoOffset(Math.floor(f * total())); report(); };
  api.gotoOffset = function(o){ gotoOffset(o); report(); };
  api.gotoId = function(id){
    var el = document.getElementById(id) || document.getElementsByName(id)[0];
    if (el) { gotoRect(el.getBoundingClientRect()); report(); return 1; } return 0;
  };
  api.offset = function(){ return firstVisible(); };

  function clearMarks(sel){
    var ms = document.querySelectorAll(sel);
    for (var i=0;i<ms.length;i++) {
      var m = ms[i], p = m.parentNode;
      while (m.firstChild) p.insertBefore(m.firstChild, m);
      p.removeChild(m); p.normalize();
    }
    dirty();
  }
  function wrap(s, e, cls, id, note){
    var a = nodes(); var made = [];
    for (var i = findNode(s); i < a.length; i++) {
      var ns = startsCache[i], n = a[i], len = n.nodeValue.length;
      if (ns >= e) break;
      var from = Math.max(s, ns) - ns, to = Math.min(e, ns + len) - ns;
      if (to > from) made.push([n, from, to]);
    }
    for (var k = made.length - 1; k >= 0; k--) {
      var t = made[k], r = document.createRange();
      r.setStart(t[0], t[1]); r.setEnd(t[0], t[2]);
      var m = document.createElement('mark'); m.className = cls + (note ? ' note' : '');
      if (id) m.setAttribute('data-id', id);
      try { r.surroundContents(m); } catch (err) {}
    }
    dirty();
  }
  api.setHighlights = function(list){
    var off = firstVisible();
    clearMarks('mark.bk-hl');
    list.sort(function(a,b){ return a.s - b.s; });
    for (var i=0;i<list.length;i++) { var h = list[i]; wrap(h.s, h.e, 'bk-hl c' + h.c, h.id, h.n); }
    gotoOffset(off);
  };
  api.flash = function(s, e){
    clearMarks('mark.bk-flash');
    wrap(s, e, 'bk-flash', null, false);
    gotoOffset(s, true);
    report();
  };
  api.clearFlash = function(){ clearMarks('mark.bk-flash'); };
  api.findNth = function(q, n){
    var f = full().toLowerCase(), needle = q.toLowerCase(), idx = -1, from = 0;
    for (var i = 0; i <= n; i++) { idx = f.indexOf(needle, from); if (idx < 0) return -1; from = idx + Math.max(1, needle.length); }
    api.flash(idx, idx + q.length);
    return idx;
  };
  api.textFrom = function(off, max){ return full().substr(off, max); };
  api.clearSelection = function(){ var s = window.getSelection(); if (s) s.removeAllRanges(); };
  api.noteText = function(id){
    var el = document.getElementById(id); if (!el) return '';
    var t = el.innerText || el.textContent || '';
    return t.trim().substr(0, 1200);
  };
  window.bk = api;

  // ---- selection ----
  function pointOffset(container, off){
    var a = nodes(); if (!a.length) return 0;
    if (container.nodeType === 3) { var s = startOf(container); return s < 0 ? 0 : s + off; }
    var b = document.createRange(); b.setStart(container, off); b.collapse(true);
    var lo = 0, hi = a.length;
    while (lo < hi) { var mid = (lo + hi) >> 1; if (b.comparePoint(a[mid], 0) < 0) lo = mid + 1; else hi = mid; }
    return lo >= a.length ? total() : startsCache[lo];
  }
  var selTimer = null;
  document.addEventListener('selectionchange', function(){
    clearTimeout(selTimer);
    selTimer = setTimeout(function(){
      var s = window.getSelection();
      if (!s || s.rangeCount === 0 || s.isCollapsed || !s.toString().trim()) { BK.sel(-1, -1, ''); return; }
      var r = s.getRangeAt(0);
      BK.sel(pointOffset(r.startContainer, r.startOffset), pointOffset(r.endContainer, r.endOffset), s.toString());
    }, 180);
  });

  // ---- taps and swipes ----
  var tx = null, ty = 0, tt = 0, hadSel = false;
  function zoomed(){ return window.visualViewport && window.visualViewport.scale > 1.05; }
  document.addEventListener('touchstart', function(e){
    if (e.touches.length > 1) { tx = null; return; }
    tx = e.touches[0].clientX; ty = e.touches[0].clientY; tt = Date.now();
    var s = window.getSelection(); hadSel = !!(s && !s.isCollapsed);
  }, {passive: true});
  document.addEventListener('touchend', function(e){
    if (tx === null) return;
    var t = e.changedTouches[0], dx = t.clientX - tx, dy = t.clientY - ty, dt = Date.now() - tt;
    tx = null;
    if (zoomed()) return;
    if (e.target.closest && e.target.closest('.bk-ui')) return;
    if (hadSel) return;
    var s = window.getSelection(); if (s && !s.isCollapsed) return;
    if (!S.scroll && Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy) * 1.5 && dt < 700) { BK.swipe(dx < 0 ? 'L' : 'R'); return; }
    if (Math.abs(dx) < 14 && Math.abs(dy) < 14 && dt < 350) {
      var el = e.target;
      if (el.closest && el.closest('a[href]')) return;
      var m = el.closest && el.closest('mark.bk-hl');
      if (m) { BK.hl(m.getAttribute('data-id')); return; }
      var x = t.clientX / W();
      BK.tap(x < 0.3 ? 'L' : (x > 0.7 ? 'R' : 'C'));
    }
  }, {passive: true});
  if (S.scroll) window.addEventListener('scroll', reportSoon, {passive: true});
  if (S.comic && window.visualViewport) {
    window.visualViewport.addEventListener('resize', function(){
      document.documentElement.style.touchAction = zoomed() ? 'auto' : 'pinch-zoom';
      document.body.style.touchAction = zoomed() ? 'auto' : 'pinch-zoom';
    });
  }

  // chapter links in scroll mode
  document.addEventListener('DOMContentLoaded', function(){
    if (S.scroll) {
      if (S.next) { var d = document.createElement('div'); d.className = 'bk-ui'; d.textContent = 'Next: ' + S.next + ' ›'; d.onclick = function(){ BK.nextSection(); }; document.body.appendChild(d); }
      if (S.prev) { var u = document.createElement('div'); u.className = 'bk-ui'; u.textContent = '‹ Previous: ' + S.prev; u.onclick = function(){ BK.prevSection(); }; document.body.insertBefore(u, document.body.firstChild); }
    }
  });
  // Page height: trust the height Android measured for the WebView, fall back to the viewport.
  function applyH(){
    var h = (S.vh && S.vh > 100) ? S.vh : window.innerHeight;
    document.documentElement.style.setProperty('--bkh', h + 'px');
    document.documentElement.style.setProperty('--bkw', W() + 'px');
    // Two columns only when the view is actually wider than it is tall.
    var want = !!S.two && W() > h;
    if (want !== document.documentElement.classList.contains('bk-two')) document.documentElement.classList.toggle('bk-two', want);
  }
  applyH();
  var rzT = null;
  function relayoutSoon(){
    if (S.comic || S.scroll) return;
    clearTimeout(rzT);
    rzT = setTimeout(function(){ gotoOffset(lastOff, false); report(); }, 200);
  }
  api.setSize = function(w, h){ S.vw = w; S.vh = h; applyH(); if (window.bkFit) window.bkFit(); relayoutSoon(); };
  window.addEventListener('resize', function(){ applyH(); relayoutSoon(); });
  window.addEventListener('load', function(){ BK.loaded(); });
})();
"""
}
