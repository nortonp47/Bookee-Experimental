package com.claybird.driveshelf

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

data class WishItem(val title: String, val author: String, val cover: String?) {
    /** The title without subtitle or series, used to build a search and to match results. */
    val shortTitle: String get() = title.substringBefore(':').substringBefore('(').trim().ifBlank { title }
}

/**
 * Your Goodreads "to-read" shelf, read from the signed-in Goodreads site in a hidden browser (Goodreads has no API).
 * Sign in once under Settings > Accounts; Bookee re-reads the shelf now and then so it follows what you add on Goodreads.
 */
object Wishlist {
    var items by mutableStateOf<List<WishItem>>(emptyList())
    var syncing by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    private var loaded = false
    private const val STALE_MS = 6 * 60 * 60 * 1000L

    /** The address of the page you picked as "my list" (a Goodreads shelf, or any page that lists books). */
    fun listUrl(prefs: SharedPreferences): String? = prefs.getString("goodreads_list_url", null)?.takeIf { it.isNotBlank() }
    fun setList(prefs: SharedPreferences, url: String) { prefs.edit().putString("goodreads_list_url", url).apply() }

    fun forget(prefs: SharedPreferences) {
        prefs.edit().remove("goodreads_list_url").remove("wishlist").remove("wishlist_synced").apply()
        items = emptyList(); message = null
        runCatching { android.webkit.CookieManager.getInstance().removeAllCookies(null) }
    }

    fun load(prefs: SharedPreferences) {
        if (loaded) return
        loaded = true
        items = runCatching {
            val arr = JSONArray(prefs.getString("wishlist", "[]"))
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WishItem(o.optString("t"), o.optString("a"), o.optString("c").takeIf { it.isNotBlank() })
            }
        }.getOrDefault(emptyList())
    }

    private fun save(prefs: SharedPreferences, list: List<WishItem>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.title).put("a", it.author).put("c", it.cover ?: "")) }
        prefs.edit().putString("wishlist", arr.toString()).putLong("wishlist_synced", System.currentTimeMillis()).apply()
    }

    suspend fun syncIfStale(context: Context, prefs: SharedPreferences) {
        load(prefs)
        if (listUrl(prefs) == null) return
        if (System.currentTimeMillis() - prefs.getLong("wishlist_synced", 0L) < STALE_MS) return
        sync(context, prefs)
    }

    suspend fun sync(context: Context, prefs: SharedPreferences) {
        var url = listUrl(prefs) ?: return
        if (syncing) return
        syncing = true
        message = null
        try {
            val all = mutableListOf<WishItem>()
            val visited = mutableSetOf<String>()
            var page = 1
            while (page <= 30 && visited.add(url)) {
                val reply = ZLibraryWebFetch.runOnPage(context, hostOf(url), url, HIDDEN_SCRIPT, emptyMap(), desktop = true) {
                    it.trimStart().startsWith("{")
                }
                val body = reply.body.trim()
                if (!body.startsWith("{")) { message = "Couldn't read your list page: " + body.take(100); return }
                val json = JSONObject(body)
                if (json.optString("url").contains("sign_in") || json.optString("url").contains("/ap/signin")) {
                    message = "Goodreads signed you out. Sign in again under Settings > Accounts."
                    return
                }
                all += parseRows(json)
                val next = json.optString("next")
                if (next.isBlank()) break
                url = next
                page++
            }
            if (all.isEmpty() && items.isNotEmpty()) {
                message = "The list page returned no books this time, so your last list was kept."
                return
            }
            items = all.distinctBy { it.title.lowercase() + "|" + it.author.lowercase() }
            save(prefs, items)
            if (items.isEmpty()) message = "No books found on the page you picked."
        } catch (e: Exception) {
            message = "Couldn't read your list page: " + (e.message ?: e.javaClass.simpleName)
        } finally {
            syncing = false
        }
    }

    private fun hostOf(url: String): String = runCatching { java.net.URI(url).let { it.scheme + "://" + it.host } }.getOrDefault("https://www.goodreads.com")

    fun parseRows(json: JSONObject): List<WishItem> {
        val rows = json.optJSONArray("rows") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { i ->
            val o = rows.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("t").replace(Regex("\\s*\\([^)]*#\\d+[^)]*\\)\\s*$"), "").trim()
            if (title.isBlank()) null else WishItem(title, flipAuthor(o.optString("a")), o.optString("c").takeIf { it.startsWith("http") })
        }
    }

    /** Applies the books found on the page you are looking at right now (used by the "Use this page" button). */
    fun adoptNow(prefs: SharedPreferences, json: JSONObject, pageUrl: String): Int {
        val found = parseRows(json).distinctBy { it.title.lowercase() + "|" + it.author.lowercase() }
        if (found.isEmpty()) return 0
        setList(prefs, pageUrl)
        items = found
        save(prefs, found)
        return found.size
    }

    /** "Dinniman, Matt" -> "Matt Dinniman". */
    private fun flipAuthor(raw: String): String {
        val a = raw.trim().trimEnd('*').trim()
        val parts = a.split(",", limit = 2).map { it.trim() }
        return if (parts.size == 2 && parts[0].isNotEmpty() && parts[1].isNotEmpty()) parts[1] + " " + parts[0] else a
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** True if a search result looks like a book on the want-to-read list. */
    fun matches(resultTitle: String): Boolean {
        if (items.isEmpty()) return false
        val r = norm(resultTitle)
        return items.any { val k = norm(it.shortTitle); k.length >= 5 && r.contains(k) }
    }

    /**
     * Reads whatever book list is on the current page: every link to a Goodreads book page, with the author link
     * found in the same row/card and the next-page link. Written as an expression so it can run both in the
     * visible sign-in page and in the hidden one.
     */
    const val EXTRACT_EXPR = """(function(){
        var best={},order=[];
        document.querySelectorAll('a[href*="/book/show/"]').forEach(function(a){
          var m=(a.getAttribute('href')||'').match(/\/book\/show\/(\d+)/); if(!m)return;
          var t=((a.getAttribute('title')||'')+'').trim(); var x=(a.textContent||'').replace(/\s+/g,' ').trim();
          if(x.length>t.length)t=x; if(t.length<2||t.length>250)return;
          if(!best[m[1]]){best[m[1]]={t:t,el:a};order.push(m[1]);} else if(t.length>best[m[1]].t.length){best[m[1]].t=t;}
        });
        var rows=[];
        order.forEach(function(id){
          var c=best[id].el,author='',img='';
          for(var i=0;i<8;i++){c=c.parentElement; if(!c)break;
            var ids={}; c.querySelectorAll('a[href*="/book/show/"]').forEach(function(y){var mm=(y.getAttribute('href')||'').match(/\/book\/show\/(\d+)/); if(mm)ids[mm[1]]=1;});
            if(Object.keys(ids).length>1)break;
            var au=c.querySelector('a[href*="/author/show/"]');
            if(au){author=au.textContent.trim(); var im=c.querySelector('img'); img=im?(im.getAttribute('src')||''):''; break;}
          }
          rows.push({t:best[id].t,a:author,c:img});
        });
        var n=document.querySelector('a.next_page, a[rel=next]');
        return JSON.stringify({rows:rows,next:n?n.href:'',url:location.href});
      })()"""

    private val HIDDEN_SCRIPT = "(function(){try{ZB.done(200," + EXTRACT_EXPR + ");}catch(e){ZB.done(0,String(e));}})();"
}
