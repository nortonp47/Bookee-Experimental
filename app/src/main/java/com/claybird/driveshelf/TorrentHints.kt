package com.claybird.driveshelf

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** What the search listing said about a download, remembered until the torrent finishes and is filed. */
data class Hint(val title: String, val author: String, val narrator: String, val year: String, val cover: String, val description: String, val pageUrl: String)

object TorrentHints {
    private const val KEY = "torrent_hints"
    private const val MAX = 60
    private val sp get() = AppModel.appContext().getSharedPreferences("torrent_hints_store", android.content.Context.MODE_PRIVATE)

    /** The 40-character info hash inside a magnet link, lowercase, or null. */
    fun infoHash(magnet: String): String? =
        Regex("(?i)xt=urn:btih:([a-f0-9]{40})").find(magnet)?.groupValues?.get(1)?.lowercase(Locale.ROOT)

    private fun nameKey(name: String) = "name:" + name.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.take(80)

    @Synchronized
    fun save(hash: String?, r: DiscoveryResult, pageDescription: String? = null) {
        val root = runCatching { JSONObject(sp.getString(KEY, null) ?: "{}") }.getOrDefault(JSONObject())
        val o = JSONObject()
            .put("t", r.title).put("a", r.author.orEmpty()).put("n", r.narrator.orEmpty())
            .put("y", Regex("(?:1[5-9]|20)\\d{2}").find(r.publishedAt.orEmpty())?.value.orEmpty())
            .put("c", r.coverUrl.orEmpty()).put("d", (pageDescription ?: r.description).orEmpty().take(6000)).put("u", r.detailUrl.orEmpty())
            .put("s", System.currentTimeMillis())
        hash?.let { root.put(it, o) }
        root.put(nameKey(r.title), o)
        // Keep the newest entries only.
        if (root.length() > MAX) {
            val keys = root.keys().asSequence().toList().sortedBy { root.getJSONObject(it).optLong("s") }
            keys.take(root.length() - MAX).forEach { root.remove(it) }
        }
        sp.edit().putString(KEY, root.toString()).apply()
    }

    @Synchronized
    fun find(hash: String, torrentName: String): Hint? {
        val root = runCatching { JSONObject(sp.getString(KEY, null) ?: "{}") }.getOrNull() ?: return null
        fun hint(o: JSONObject) = Hint(o.optString("t"), o.optString("a"), o.optString("n"), o.optString("y"), o.optString("c"), o.optString("d"), o.optString("u"))
        root.optJSONObject(hash.lowercase(Locale.ROOT))?.let { return hint(it) }
        root.optJSONObject(nameKey(torrentName))?.let { return hint(it) }
        // A torrent's own name is often a decorated version of the listing title.
        return root.keys().asSequence().map { root.getJSONObject(it) }
            .map { it to Covers.similarity(torrentName, it.optString("t")) }
            .filter { it.second >= 0.8f }.maxByOrNull { it.second }?.first?.let(::hint)
    }
}

/** Pulls the book titles out of a listing's free-text description ("Book 1: …", "2. …", "… (Book 3)"). Heuristic, tuned on sample pages. */
object DescriptionParser {
    private val LINE_NUMBERED = Regex("^(?:book|vol(?:ume)?\\.?|part)?\\s*(\\d{1,2})\\s*[-:.)\\u2013\\u2014]\\s*(.{3,90})$", RegexOption.IGNORE_CASE)
    private val LINE_TRAILING = Regex("^(.{3,90}?)\\s*[(\\[]\\s*(?:book|vol(?:ume)?\\.?|#)\\s*(\\d{1,2})\\s*[)\\]]\\s*$", RegexOption.IGNORE_CASE)
    private val LINE_BOOKWORD = Regex("^(?:book|volume|vol\\.?)\\s*(\\d{1,2})\\s*[-:\\u2013\\u2014]\\s*(.{3,90})$", RegexOption.IGNORE_CASE)

    /** Titles in the order the page lists them, only when at least two numbered entries are found. */
    fun titles(text: String): List<String> {
        val found = mutableListOf<Pair<Int, String>>()
        text.lineSequence().map { it.trim().trim('•', '*', '-', ' ') }.filter { it.length in 4..110 }.forEach { line ->
            LINE_BOOKWORD.find(line)?.let { found += it.groupValues[1].toInt() to it.groupValues[2]; return@forEach }
            LINE_TRAILING.find(line)?.let { found += it.groupValues[2].toInt() to it.groupValues[1]; return@forEach }
            LINE_NUMBERED.find(line)?.let { found += it.groupValues[1].toInt() to it.groupValues[2] }
        }
        val cleaned = found.map { it.first to BookGrouper.cleanTitle(it.second).trim(' ', '.', ',', ';') }.filter { it.second.length >= 3 }
        // Real lists count up from 1 or 0 without repeating; stray numbers in prose do not.
        return if (cleaned.size >= 2 && cleaned.map { it.first }.distinct().size == cleaned.size) cleaned.sortedBy { it.first }.map { it.second } else emptyList()
    }

    fun asJson(list: List<String>) = JSONArray(list).toString()
}
