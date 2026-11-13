package com.claybird.driveshelf

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream

/** A WebView that keeps text selection (and its drag handles) but hides the system menu, since the reader has its own bar. */
@SuppressLint("ViewConstructor")
class BkWebView(context: Context) : WebView(context) {
    /** Reports the measured height in dp whenever the view is resized. */
    var onSize: ((Float, Float) -> Unit)? = null
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (h > 0 && w > 0) onSize?.invoke(w / resources.displayMetrics.density, h / resources.displayMetrics.density)
    }
    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? = super.startActionMode(quiet(callback))
    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? = super.startActionMode(quiet(callback), type)

    private fun quiet(cb: ActionMode.Callback?): ActionMode.Callback? {
        if (cb == null) return null
        return object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean { cb.onCreateActionMode(mode, menu); menu.clear(); return true }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean { cb.onPrepareActionMode(mode, menu); menu.clear(); return true }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean = false
            override fun onDestroyActionMode(mode: ActionMode) = cb.onDestroyActionMode(mode)
            override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
                if (cb is ActionMode.Callback2) cb.onGetContentRect(mode, view, outRect) else super.onGetContentRect(mode, view, outRect)
            }
        }
    }
}

class SearchHit(val section: Int, val nth: Int, val snippet: String, val chapter: String)

val HL_COLORS = listOf(0xFFFFEB3B, 0xFF81C784, 0xFF64B5F6, 0xFFF06292, 0xFFFFB74D)

/** Everything about one open reflowable book: the publication, the WebView, position, highlights, search and read-aloud. */
class ReaderSession(private val ctx: Context, val book: Ebook, private val scope: CoroutineScope) {
    private val main = Handler(Looper.getMainLooper())

    var status by mutableStateOf("loading")      // loading, ready, error
    var error by mutableStateOf<String?>(null)
    var downloadFrac by mutableStateOf<Float?>(null)
    var pub: Publication? = null
    var title by mutableStateOf(book.fileTitle)

    var section by mutableIntStateOf(0)
    var frac by mutableFloatStateOf(0f)
    var overall by mutableFloatStateOf(0f)
    var pageLabel by mutableStateOf("")
    var chapterTitle by mutableStateOf("")
    var leftMs by mutableStateOf<Long?>(null)

    var prefs by mutableStateOf(EbookStore.prefs())
    var systemDark = false
    @Volatile private var viewHeightDp = 0f
    @Volatile private var viewWidthDp = 0f
    var chrome by mutableStateOf(false)
    var sheet by mutableStateOf<String?>(null)    // contents, search, settings
    var toast by mutableStateOf<String?>(null)

    var selStart by mutableIntStateOf(-1)
    var selEnd by mutableIntStateOf(-1)
    var selText by mutableStateOf("")
    var editHl by mutableStateOf<EbookHl?>(null)

    val marks = mutableStateListOf<EbookMark>()
    val hls = mutableStateListOf<EbookHl>()

    var query by mutableStateOf("")
    val hits = mutableStateListOf<SearchHit>()
    var searching by mutableStateOf(false)

    var speaking by mutableStateOf(false)

    private var webView: WebView? = null
    private val webReady = CompletableDeferred<WebView>()
    private var texts: Array<String> = emptyArray()
    private var lens = IntArray(0)
    private var cum = LongArray(0)
    private var totalLen = 0L
    private var pendingSpec: JSONObject? = null
    private var pendingFind: Pair<String, Int>? = null
    private var ttsContinue = false
    private var curOff = 0
    private var curTotal = 0
    private var lastOff = -1
    private var lastSec = -1
    private var lastT = 0L
    private var idIndex: Map<String, Int>? = null
    private var syncJob: Job? = null
    private var closed = false

    val comic get() = pub?.comic == true
    val colors get() = ReaderTheme.colors(prefs, systemDark)
    val sectionCount get() = pub?.sections?.size ?: 0

    // ------------------------------------------------------------------ opening

    fun open() {
        scope.launch {
            try {
                withTimeoutOrNull(4_000) { EbookSync.run() }
                reloadUserData()
                val p = withContext(Dispatchers.IO) {
                    val f = EbookFiles.get(ctx, book) { done, total -> if (total > 0) downloadFrac = done.toFloat() / total }
                    BookReaders.open(f, book.format, book.fileTitle)
                }
                pub = p
                title = p.title
                EbookStore.setMeta(book.id, EbookMeta(p.title, p.author))
                withContext(Dispatchers.IO) { saveCoverIfMissing(p) }
                computeLengths(p)
                val pos = EbookStore.positions()[book.id]
                val sec = (pos?.section ?: 0).coerceIn(0, p.sections.size - 1)
                status = "ready"
                val wv = webReady.await()
                webView = wv
                wv.settings.setSupportZoom(p.comic)
                if (p.comic) wv.settings.textZoom = 100
                loadSection(sec, JSONObject().put("frac", (pos?.frac ?: 0f).toDouble()))
                startSyncLoop()
            } catch (e: Exception) {
                status = "error"
                error = e.message ?: "Could not open this book."
            }
        }
    }

    private suspend fun computeLengths(p: Publication) = withContext(Dispatchers.IO) {
        if (p.comic) {
            texts = Array(p.sections.size) { "" }
            lens = IntArray(p.sections.size) { 1 }
        } else {
            val t = Array(p.sections.size) { i -> runCatching { PubUtil.bodyText(p.html(i)) }.getOrDefault("") }
            texts = t
            lens = IntArray(t.size) { t[it].length }
            EbookStore.setLengths(book.id, lens)
        }
        cum = LongArray(lens.size)
        var acc = 0L
        for (i in lens.indices) { cum[i] = acc; acc += lens[i] }
        totalLen = acc
    }

    private fun saveCoverIfMissing(p: Publication) {
        val f = EbookCovers.file(ctx, book.id)
        if (f.exists()) return
        val b = p.coverBytes() ?: return
        EbookCovers.save(ctx, book.id, b)
    }

    fun attachWebView(wv: WebView) {
        webView = wv
        if (!webReady.isCompleted) webReady.complete(wv)
    }

    private fun reloadUserData() {
        marks.clear(); marks.addAll(EbookStore.allMarks().filter { it.bookId == book.id && !it.deleted }.sortedWith(compareBy({ it.section }, { it.frac })))
        hls.clear(); hls.addAll(EbookStore.allHl().filter { it.bookId == book.id && !it.deleted }.sortedWith(compareBy({ it.section }, { it.start })))
    }

    private fun startSyncLoop() {
        syncJob = scope.launch {
            while (!closed) {
                delay(60_000)
                EbookSync.run()
                reloadUserData()
            }
        }
    }

    // ------------------------------------------------------------------ web view

    private fun urlFor(path: String) = "https://bookee.local/" + Uri.encode(path, "/")

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun createWebView(context: Context): WebView {
        val wv = BkWebView(context)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = false
            builtInZoomControls = false
            setSupportZoom(false)
            textZoom = if (comic) 100 else prefs.fontPct
        }
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false
        wv.overScrollMode = View.OVER_SCROLL_NEVER
        wv.setBackgroundColor(Color.parseColor(colors.bg))
        wv.addJavascriptInterface(Bridge(), "BK")
        wv.onSize = { wDp, hDp ->
            viewWidthDp = wDp
            viewHeightDp = hDp
            wv.evaluateJavascript("window.bk&&bk.setSize($wDp,$hDp)", null)
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = serve(request)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                handleLink(request.url)
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                val spec = pendingSpec ?: return
                pendingSpec = null
                view.evaluateJavascript("bk.setHighlights(${hlJson(section)});bk.restore($spec);", null)
            }
        }
        attachWebView(wv)
        return wv
    }

    private fun serve(req: WebResourceRequest): WebResourceResponse? {
        val uri = req.url
        val empty = { code: Int -> WebResourceResponse("text/plain", "utf-8", code, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0))) }
        if (uri.host != "bookee.local") return empty(404)
        if (uri.encodedPath == "/__bk/paper.jpg") {
            val bytes = runCatching { ctx.assets.open("paper.jpg").use { it.readBytes() } }.getOrNull() ?: return empty(404)
            return WebResourceResponse("image/jpeg", null, 200, "OK", mapOf("Cache-Control" to "max-age=86400"), ByteArrayInputStream(bytes))
        }
        val p = pub ?: return empty(404)
        val path = PubUtil.norm(Uri.decode(uri.encodedPath ?: ""))
        val res = p.resource(path) ?: return empty(404)
        val idx = p.sectionIndex(path)
        val headers = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
        if (idx >= 0) {
            val env = ReaderEnv(prefs, systemDark, p.comic, if (idx + 1 < p.sections.size) p.titleOf(idx + 1) else null, if (idx > 0) p.titleOf(idx - 1) else null, viewHeightDp, viewWidthDp)
            val html = ReaderHtml.prepare(PubUtil.decode(res.bytes), env)
            return WebResourceResponse("text/html", "utf-8", 200, "OK", headers, ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
        }
        return WebResourceResponse(res.mime, null, 200, "OK", headers, ByteArrayInputStream(res.bytes))
    }

    private fun handleLink(uri: Uri) {
        val p = pub ?: return
        if (uri.host == "bookee.local") {
            val path = PubUtil.norm(Uri.decode(uri.encodedPath ?: ""))
            val frag = uri.fragment
            val idx = p.sectionIndex(path)
            if (idx < 0) return
            if (idx == section) {
                if (frag != null) webView?.evaluateJavascript("bk.gotoId(${JSONObject.quote(frag)})") { r -> if (r == "0") jumpToId(frag) }
            } else {
                goSection(idx, if (frag != null) JSONObject().put("id", frag) else JSONObject().put("frac", 0.0))
            }
        } else if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == "mailto") {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    /** An in-book link whose target is in another chapter (old MOBI files do this). */
    private fun jumpToId(id: String) {
        val p = pub ?: return
        scope.launch {
            val map = idIndex ?: withContext(Dispatchers.IO) {
                val m = HashMap<String, Int>()
                val rx = Regex("""\bid\s*=\s*["']([^"']+)["']""")
                for (i in p.sections.indices) rx.findAll(p.html(i)).forEach { m.putIfAbsent(it.groupValues[1], i) }
                m
            }.also { idIndex = it }
            map[id]?.let { goSection(it, JSONObject().put("id", id)) }
        }
    }

    private fun hlJson(sec: Int): String {
        val a = JSONArray()
        hls.filter { it.section == sec }.forEach {
            a.put(JSONObject().put("id", it.id).put("s", it.start).put("e", it.end).put("c", it.color).put("n", it.note.isNotBlank()))
        }
        return a.toString()
    }

    // ------------------------------------------------------------------ navigation

    fun goSection(i: Int, spec: JSONObject) {
        val p = pub ?: return
        val wv = webView ?: return
        if (i !in p.sections.indices) {
            if (i >= p.sections.size) toast = "End of book"
            return
        }
        stopSelection()
        section = i
        chapterTitle = p.titleOf(i)
        pendingSpec = spec
        lastOff = -1
        wv.loadUrl(urlFor(p.sections[i].path))
    }

    private fun loadSection(i: Int, spec: JSONObject) = goSection(i, spec)

    fun next() {
        val wv = webView ?: return
        wv.evaluateJavascript("bk.next()") { r -> if (r == "0") goSection(section + 1, JSONObject().put("frac", 0.0)) }
    }

    fun prev() {
        val wv = webView ?: return
        wv.evaluateJavascript("bk.prev()") { r -> if (r == "0") goSection(section - 1, JSONObject().put("end", true)) }
    }

    fun tap(zone: String) {
        if (selStart >= 0) { clearSelection(); return }
        val swap = prefs.swapTaps xor prefs.rtl
        when (zone) {
            "L" -> if (swap) next() else prev()
            "R" -> if (swap) prev() else next()
            else -> { chrome = !chrome }
        }
        if (zone != "C" && chrome) chrome = false
    }

    fun swipe(dir: String) {
        val flip = prefs.rtl
        if ((dir == "L") != flip) next() else prev()
    }

    fun openToc(t: TocItem) {
        val p = pub ?: return
        val idx = p.sectionIndex(t.path)
        if (idx < 0) return
        sheet = null; chrome = false
        if (idx == section && t.frag != null) {
            webView?.evaluateJavascript("bk.gotoId(${JSONObject.quote(t.frag)})", null)
        } else {
            goSection(idx, if (t.frag != null) JSONObject().put("id", t.frag) else JSONObject().put("frac", 0.0))
        }
    }

    fun seekOverall(v: Float) {
        val p = pub ?: return
        if (comic || totalLen <= 0) {
            goSection((v * (p.sections.size - 1)).toInt(), JSONObject().put("frac", 0.0))
            return
        }
        val target = (v.toDouble() * totalLen).toLong().coerceIn(0, totalLen - 1)
        var i = 0
        while (i + 1 < cum.size && cum[i + 1] <= target) i++
        val f = if (lens[i] > 0) (target - cum[i]).toDouble() / lens[i] else 0.0
        if (i == section) webView?.evaluateJavascript("bk.gotoFrac($f)", null) else goSection(i, JSONObject().put("frac", f))
    }

    fun gotoMark(m: EbookMark) { sheet = null; chrome = false; if (m.section == section) webView?.evaluateJavascript("bk.gotoFrac(${m.frac})", null) else goSection(m.section, JSONObject().put("frac", m.frac.toDouble())) }

    fun gotoHl(h: EbookHl) { sheet = null; chrome = false; goSection(h.section, JSONObject().put("off", h.start)) }

    // ------------------------------------------------------------------ position

    private fun overallNow(): Float {
        val p = pub ?: return 0f
        if (comic) return if (p.sections.size <= 1) 0f else section.toFloat() / (p.sections.size - 1)
        if (totalLen <= 0) return if (p.sections.isEmpty()) 0f else section.toFloat() / p.sections.size
        val secLen = lens.getOrElse(section) { 0 }
        return ((cum.getOrElse(section) { 0L } + frac * secLen) / totalLen).toFloat().coerceIn(0f, 1f)
    }

    private fun onPos(off: Int, total: Int, page: Int, pages: Int, atEnd: Boolean) {
        curOff = off; curTotal = total
        frac = if (comic || total <= 0) 0f else (off.toFloat() / total).coerceIn(0f, 1f)
        overall = overallNow()
        pageLabel = if (prefs.scrollMode && !comic) "" else "${page + 1}/$pages"
        if (comic) pageLabel = "${section + 1}/${sectionCount}"
        val now = System.currentTimeMillis()
        if (!comic && lastSec == section && lastOff in 0 until off) {
            val dt = (now - lastT) / 1000f
            if (dt in 1.5f..120f) {
                val cpm = (off - lastOff) / dt * 60f
                if (cpm in 300f..4500f) EbookStore.charsPerMin = EbookStore.charsPerMin * 0.9f + cpm * 0.1f
            }
        }
        lastSec = section; lastOff = off; lastT = now
        if (totalLen > 0 && !comic) {
            val remaining = totalLen * (1 - overall)
            leftMs = (remaining / EbookStore.charsPerMin * 60_000f).toLong()
        } else leftMs = null
        val finished = atEnd && section == sectionCount - 1
        EbookStore.savePos(EbookPos(book.id, section, frac, overall, finished, now))
        AppModel.refreshEbookState()
    }

    // ------------------------------------------------------------------ bridge from the page

    inner class Bridge {
        @JavascriptInterface fun pos(off: Int, total: Int, page: Int, pages: Int, atEnd: Boolean) { main.post { if (!closed) onPos(off, total, page, pages, atEnd) } }
        @JavascriptInterface fun ready(total: Int, pages: Int) {
            main.post {
                pendingFind?.let { (q, n) -> pendingFind = null; webView?.evaluateJavascript("bk.findNth(${JSONObject.quote(q)},$n)", null) }
                if (ttsContinue) { ttsContinue = false; speakFromHere() }
            }
        }
        @JavascriptInterface fun loaded() {}
        @JavascriptInterface fun sel(s: Int, e: Int, text: String) { main.post { selStart = s; selEnd = e; selText = text } }
        @JavascriptInterface fun hl(id: String) { main.post { editHl = hls.firstOrNull { it.id == id } } }
        @JavascriptInterface fun tap(zone: String) { main.post { this@ReaderSession.tap(zone) } }
        @JavascriptInterface fun swipe(dir: String) { main.post { this@ReaderSession.swipe(dir) } }
        @JavascriptInterface fun nextSection() { main.post { goSection(section + 1, JSONObject().put("frac", 0.0)) } }
        @JavascriptInterface fun prevSection() { main.post { goSection(section - 1, JSONObject().put("end", true)) } }
    }

    // ------------------------------------------------------------------ settings

    fun updatePrefs(p: ReaderPrefs, reload: Boolean = true) {
        val old = prefs
        prefs = p
        EbookStore.savePrefs(p)
        webView?.let { wv ->
            wv.setBackgroundColor(Color.parseColor(colors.bg))
            if (!comic) wv.settings.textZoom = p.fontPct
            if (reload && (old.copy(brightness = 0f, keepOn = false, ttsRate = 0f) != p.copy(brightness = 0f, keepOn = false, ttsRate = 0f))) reloadKeepingPlace()
        }
    }

    private fun reloadKeepingPlace() {
        val wv = webView ?: return
        wv.evaluateJavascript("bk.offset()") { r ->
            val off = r?.toIntOrNull() ?: curOff
            pendingSpec = JSONObject().put("off", off)
            wv.reload()
        }
    }

    // ------------------------------------------------------------------ bookmarks and highlights

    fun bookmarkHere(): Boolean = marks.any { it.section == section && kotlin.math.abs(it.frac - frac) * lens.getOrElse(section) { 1000 } < 1500 }

    fun toggleBookmark() {
        val near = marks.firstOrNull { it.section == section && kotlin.math.abs(it.frac - frac) * lens.getOrElse(section) { 1000 } < 1500 }
        val now = System.currentTimeMillis()
        if (near != null) {
            EbookStore.putMark(near.copy(deleted = true, updatedAt = now))
            toast = "Bookmark removed"
        } else {
            val label = chapterTitle.ifBlank { "Section ${section + 1}" } + " • " + (overall * 100).toInt() + "%"
            EbookStore.putMark(EbookMark(EbookStore.newId(), book.id, section, frac, label, now, now))
            toast = "Bookmarked"
        }
        reloadUserData()
        scope.launch(Dispatchers.IO) { EbookSync.run() }
    }

    fun deleteMark(m: EbookMark) {
        EbookStore.putMark(m.copy(deleted = true, updatedAt = System.currentTimeMillis()))
        reloadUserData()
    }

    fun addHighlight(color: Int, note: String = "") {
        if (selStart < 0 || selEnd <= selStart) return
        val now = System.currentTimeMillis()
        EbookStore.putHl(EbookHl(EbookStore.newId(), book.id, section, selStart, selEnd, selText.take(500), color, note, now, now))
        reloadUserData()
        webView?.evaluateJavascript("bk.clearSelection();bk.setHighlights(${hlJson(section)})", null)
        scope.launch(Dispatchers.IO) { EbookSync.run() }
    }

    fun saveHl(h: EbookHl) {
        EbookStore.putHl(h.copy(updatedAt = System.currentTimeMillis()))
        reloadUserData()
        webView?.evaluateJavascript("bk.setHighlights(${hlJson(section)})", null)
        scope.launch(Dispatchers.IO) { EbookSync.run() }
    }

    fun deleteHl(h: EbookHl) {
        EbookStore.putHl(h.copy(deleted = true, updatedAt = System.currentTimeMillis()))
        reloadUserData()
        webView?.evaluateJavascript("bk.setHighlights(${hlJson(section)})", null)
        scope.launch(Dispatchers.IO) { EbookSync.run() }
    }

    fun clearSelection() { webView?.evaluateJavascript("bk.clearSelection()", null); selStart = -1; selEnd = -1; selText = "" }
    private fun stopSelection() { selStart = -1; selEnd = -1; selText = "" }

    fun copy(text: String) {
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Bookee", text))
        toast = "Copied"
    }

    fun define(text: String) {
        val q = text.trim().take(120)
        val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, if (q.contains(' ')) q else "define $q").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }.onFailure {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode("define $q"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun share(text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "“${text.trim()}” — ${title}")
        runCatching { ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ------------------------------------------------------------------ search

    fun search(q: String) {
        query = q
        hits.clear()
        val needle = q.trim().lowercase()
        if (needle.length < 2) return
        val p = pub ?: return
        searching = true
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                val out = ArrayList<SearchHit>()
                loop@ for (i in texts.indices) {
                    val t = texts[i]
                    val lower = t.lowercase()
                    var from = 0; var n = 0
                    while (true) {
                        val at = lower.indexOf(needle, from)
                        if (at < 0) break
                        val a = (at - 40).coerceAtLeast(0); val b = (at + needle.length + 60).coerceAtMost(t.length)
                        out += SearchHit(i, n, t.substring(a, b).replace(Regex("\\s+"), " ").trim(), p.titleOf(i))
                        n++; from = at + needle.length
                        if (out.size >= 300) break@loop
                    }
                }
                out
            }
            hits.addAll(found)
            searching = false
        }
    }

    fun openHit(h: SearchHit) {
        sheet = null; chrome = false
        if (h.section == section) webView?.evaluateJavascript("bk.findNth(${JSONObject.quote(query.trim())},${h.nth})", null)
        else { pendingFind = query.trim() to h.nth; goSection(h.section, JSONObject().put("frac", 0.0)) }
    }

    // ------------------------------------------------------------------ read aloud

    private var tts: TextToSpeech? = null
    private var chunks: List<Triple<Int, Int, String>> = emptyList()

    fun toggleSpeak() { if (speaking) stopSpeak() else startSpeak() }

    private fun startSpeak() {
        speaking = true
        AppModel.controller?.pause()
        val t = tts
        if (t == null) {
            tts = TextToSpeech(ctx) { st ->
                if (st == TextToSpeech.SUCCESS) {
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String) {
                            val i = id.removePrefix("c").toIntOrNull() ?: return
                            val c = chunks.getOrNull(i) ?: return
                            main.post { webView?.evaluateJavascript("bk.flash(${c.first},${c.second})", null) }
                        }
                        override fun onDone(id: String) {
                            val i = id.removePrefix("c").toIntOrNull() ?: return
                            if (i == chunks.size - 1) main.post { if (speaking) { ttsContinue = true; goSection(section + 1, JSONObject().put("frac", 0.0)) } }
                        }
                        @Deprecated("Deprecated in Java") override fun onError(id: String) {}
                    })
                    main.post { speakFromHere() }
                } else { speaking = false; toast = "Text-to-speech isn't available on this device." }
            }
        } else speakFromHere()
    }

    private fun speakFromHere() {
        val wv = webView ?: return
        val t = tts ?: return
        t.setSpeechRate(prefs.ttsRate)
        wv.evaluateJavascript("bk.offset()") { o ->
            val off = o?.toIntOrNull() ?: 0
            wv.evaluateJavascript("bk.textFrom($off,40000)") { raw ->
                val text = runCatching { JSONArray("[$raw]").optString(0) }.getOrDefault("")
                if (text.isBlank()) {
                    if (section + 1 < sectionCount) { ttsContinue = true; goSection(section + 1, JSONObject().put("frac", 0.0)) } else stopSpeak()
                    return@evaluateJavascript
                }
                val list = ArrayList<Triple<Int, Int, String>>()
                var curStart = -1; var curEnd = 0; val sb = StringBuilder()
                fun flush() { if (sb.isNotBlank()) list += Triple(off + curStart, off + curEnd, sb.toString().trim()); sb.clear(); curStart = -1 }
                for (m in Regex("""[^.!?…\n]+[.!?…]*\s*""").findAll(text)) {
                    if (curStart < 0) curStart = m.range.first
                    sb.append(m.value); curEnd = m.range.last + 1
                    if (sb.length >= 60 || sb.length > 2500) flush()
                }
                flush()
                chunks = list
                t.stop()
                list.forEachIndexed { i, c -> t.speak(c.third.take(3500), TextToSpeech.QUEUE_ADD, null, "c$i") }
            }
        }
    }

    fun stopSpeak() {
        speaking = false
        ttsContinue = false
        tts?.stop()
        webView?.evaluateJavascript("bk.clearFlash()", null)
    }

    fun setTtsRate(r: Float) { updatePrefs(prefs.copy(ttsRate = r), reload = false); tts?.setSpeechRate(r) }

    // ------------------------------------------------------------------ closing

    fun close() {
        if (closed) return
        closed = true
        syncJob?.cancel()
        stopSpeak()
        tts?.shutdown(); tts = null
        pub?.close()
        webView?.let { it.removeJavascriptInterface("BK"); it.stopLoading(); it.destroy() }
        webView = null
        AppModel.refreshEbookState()
        AppModel.syncEbooks()
    }
}

/** Small cached cover thumbnails for ebooks. */
object EbookCovers {
    private val mem = android.util.LruCache<String, Bitmap>(64)
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun file(ctx: Context, id: String): File = File(File(ctx.applicationContext.filesDir, "ecovers").also { it.mkdirs() }, "$id.jpg")

    fun save(ctx: Context, id: String, bytes: ByteArray) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 600) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return
        FileOutputStream(file(ctx, id)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        mem.remove(id)
        version.value = version.value + 1
    }

    fun saveBitmap(ctx: Context, id: String, bmp: Bitmap) {
        FileOutputStream(file(ctx, id)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        mem.remove(id)
        version.value = version.value + 1
    }

    fun bitmap(ctx: Context, id: String): Bitmap? {
        mem.get(id)?.let { return it }
        val f = file(ctx, id)
        if (!f.exists()) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        return BitmapFactory.decodeFile(f.path, opts)?.also { mem.put(id, it) }
    }
}
