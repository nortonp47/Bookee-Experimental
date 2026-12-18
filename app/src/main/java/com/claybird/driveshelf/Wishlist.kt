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

    fun userId(prefs: SharedPreferences): String? = prefs.getString("goodreads_user", null)?.takeIf { it.isNotBlank() }
    fun setUser(prefs: SharedPreferences, id: String) { prefs.edit().putString("goodreads_user", id).apply() }

    fun forget(prefs: SharedPreferences) {
        prefs.edit().remove("goodreads_user").remove("wishlist").remove("wishlist_synced").apply()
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
        if (userId(prefs) == null) return
        if (System.currentTimeMillis() - prefs.getLong("wishlist_synced", 0L) < STALE_MS) return
        sync(context, prefs)
    }

    suspend fun sync(context: Context, prefs: SharedPreferences) {
        val id = userId(prefs) ?: return
        if (syncing) return
        syncing = true
        message = null
        try {
            val all = mutableListOf<WishItem>()
            var page = 1
            while (page <= 30) {
                val url = "https://www.goodreads.com/review/list/$id?shelf=to-read&view=table&per_page=100&sort=date_added&order=d&page=$page"
                val reply = ZLibraryWebFetch.runOnPage(context, "https://www.goodreads.com", url, SHELF_SCRIPT, emptyMap(), desktop = true) {
                    it.trimStart().startsWith("{")
                }
                val body = reply.body.trim()
                if (!body.startsWith("{")) { message = "Couldn't read your Goodreads shelf: " + body.take(100); return }
                val json = JSONObject(body)
                if (json.optString("url").contains("sign_in") || json.optString("url").contains("/ap/signin")) {
                    message = "Goodreads signed you out. Sign in again under Settings > Accounts."
                    return
                }
                val rows = json.optJSONArray("rows") ?: JSONArray()
                for (i in 0 until rows.length()) {
                    val o = rows.getJSONObject(i)
                    val title = o.optString("t").replace(Regex("\\s*\\([^)]*#\\d+[^)]*\\)\\s*$"), "").trim()
                    if (title.isBlank()) continue
                    all += WishItem(title, flipAuthor(o.optString("a")), o.optString("c").takeIf { it.startsWith("http") })
                }
                if (!json.optBoolean("next", false) || rows.length() == 0) break
                page++
            }
            if (all.isEmpty() && items.isNotEmpty()) {
                message = "Goodreads returned no books this time, so your last list was kept."
                return
            }
            items = all.distinctBy { it.title.lowercase() + "|" + it.author.lowercase() }
            save(prefs, items)
            if (items.isEmpty()) message = "Your Goodreads \"to-read\" shelf looks empty."
        } catch (e: Exception) {
            message = "Couldn't read your Goodreads shelf: " + (e.message ?: e.javaClass.simpleName)
        } finally {
            syncing = false
        }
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

    private val SHELF_SCRIPT = """
        (function(){try{var rows=[];
        document.querySelectorAll('tr.bookalike').forEach(function(tr){
          var ta=tr.querySelector('td.field.title a');
          var title=ta?(ta.getAttribute('title')||ta.textContent).trim():'';
          var au=tr.querySelector('td.field.author a');
          var img=tr.querySelector('td.field.cover img');
          if(title)rows.push({t:title,a:au?au.textContent.trim():'',c:img?(img.getAttribute('src')||''):''});});
        ZB.done(200,JSON.stringify({rows:rows,next:!!document.querySelector('a.next_page'),url:location.href}));
        }catch(e){ZB.done(0,String(e));}})();
    """.trimIndent()
}
