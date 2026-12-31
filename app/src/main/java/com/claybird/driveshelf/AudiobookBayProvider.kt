package com.claybird.driveshelf

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * AudiobookBay HTML catalog adapter based on licavalentin/audiobookbay's documented
 * search/detail data model. Host is configurable because the site's hostname changes.
 * It does not attempt to defeat CAPTCHA, bot checks, or other access controls.
 */
class AudiobookBayProvider(
    hostname: String = "https://audiobookbay.lu",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.AUDIOBOOK_BAY
    private val baseUrl = normalizeAbbHost(hostname)

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        require(query.mediaType != DiscoveryMediaType.EBOOK) { "AudiobookBay only provides audiobook listings." }
        val url = baseUrl.toHttpUrlOrNull()!!.newBuilder()
            .addPathSegments("page/${query.page}/")
            .addQueryParameter("s", query.text.lowercase())
            .addQueryParameter("tt", when (query.field) {
                DiscoveryField.TITLE -> "1"
                DiscoveryField.AUTHOR -> "1"
                DiscoveryField.KEYWORD -> "1,2,3"
            })
            .build()
        val html = getHtml(url.toString())
        val document = Jsoup.parse(html, baseUrl)
        if (document.select("#content h3").text().trim() == "Not Found") return@withContext emptyList()
        val parsed = document.select("#content div.post").mapNotNull { originalPost ->
            // The upstream package handles occasional base64-encoded cached post bodies.
            val post = if (originalPost.classNames().contains("re-ab")) {
                runCatching {
                    val decoded = String(Base64.getDecoder().decode(originalPost.text().trim()), Charsets.UTF_8)
                    Jsoup.parse(decoded).body()
                }.getOrDefault(originalPost)
            } else originalPost
            val titleLink = post.selectFirst("div.postTitle h2 a") ?: return@mapNotNull null
            val title = titleLink.text().trim()
            val detailUrl = titleLink.absUrl("href").ifBlank { titleLink.attr("href") }
            val slug = detailUrl.toHttpUrlOrNull()?.encodedPath?.trim('/').orEmpty()
            if (title.isBlank() || slug.isBlank()) return@mapNotNull null
            val info = post.select(".postInfo").text()
            val cover = post.selectFirst(".postContent img")?.absUrl("src")
            val format = post.select(".postContent span[style*=color]").firstOrNull()?.text()?.trim()
            val size = post.select(".postContent span[style*=color]").lastOrNull()?.text()?.trim()
            DiscoveryResult(
                id = "abb:$slug",
                source = source,
                title = title,
                description = info.takeIf { it.isNotBlank() },
                coverUrl = cover?.takeIf { it.startsWith("http") },
                detailUrl = detailUrl.takeIf { it.startsWith("http") },
                format = format?.takeIf { it.isNotBlank() }?.let { normalizeFormat(it) } ?: extractFileFormat(title),
                language = info.substringAfter("Language:", "").substringBefore("Keywords:").trim().takeIf { it.isNotBlank() },
                publishedAt = parsePublicationYear(post.text()),
                sizeBytes = parseSizeBytes(size),
                seeders = parseSeederCount(post.text()),
            )
        }
        // ABB rarely states a book's publication year, so look missing ones up in Open Library.
        val gate = Semaphore(3)
        coroutineScope {
            parsed.map { result ->
                async {
                    if (result.publishedAt != null) result
                    else gate.withPermit { result.copy(publishedAt = lookupYear(result.title)) }
                }
            }.awaitAll()
        }
    }

    /** Text of the listing page fetched by the last [magnetFor] call (file and book lists often live here). */
    @Volatile var lastDescription: String? = null

    suspend fun magnetFor(result: DiscoveryResult): String = withContext(Dispatchers.IO) {
        require(result.source == DiscoverySource.AUDIOBOOK_BAY) { "This result is not from AudiobookBay." }
        val path = result.id.removePrefix("abb:").trim('/')
        require(path.isNotBlank() && path != result.id) { "AudiobookBay result is missing its listing ID." }
        // Prefer the listing's own URL; the path form is only a fallback (old saved ids were bare slugs).
        val pageUrl = result.detailUrl?.takeIf { it.startsWith("http") }
            ?: if ("/" in path) "${baseUrl.trimEnd('/')}/$path/" else "${baseUrl.trimEnd('/')}/abss/$path/"
        val html = getHtml(pageUrl)
        try {
            extractMagnet(result, html)
        } catch (e: NoHashException) {
            // Listings hide the info hash from signed-out visitors: sign in again with the saved login and retry once.
            if (AbbSession.hasLogin() && AbbSession.relogin(baseUrl)) extractMagnet(result, getHtml(pageUrl)) else throw e
        }
    }

    private class NoHashException(message: String) : IOException(message)

    private fun extractMagnet(result: DiscoveryResult, html: String): String {
        val document = Jsoup.parse(html, baseUrl)
        lastDescription = document.selectFirst(".postContent, .desc")?.let { el ->
            el.select("br").before("\\n"); el.select("p").before("\\n")
            el.wholeText().replace("\\n", "\n").lines().joinToString("\n") { it.trim() }.take(6000)
        }

        // 1. The page's own magnet link, if it exposes one.
        document.select("a[href^=magnet:]").firstOrNull()?.attr("href")?.takeIf { it.contains("xt=urn:btih:", true) }
            ?.let { return it }

        // 2. Otherwise build it from the info hash and tracker rows.
        val title = document.selectFirst(".postTitle h1")?.text()?.trim().orEmpty().ifBlank { result.title }
        var hash = ""
        val trackers = mutableListOf<String>()
        document.select("tr").forEach { row ->
            val cells = row.select("td")
            val label = cells.firstOrNull()?.text()?.trim().orEmpty()
            val value = cells.lastOrNull()?.text()?.trim().orEmpty()
            when {
                label.contains("info hash", ignoreCase = true) -> hash = value
                label.contains("tracker", ignoreCase = true) ->
                    trackers += value.split(Regex("\\s+")).filter { it.startsWith("udp://") || it.startsWith("http://") || it.startsWith("https://") }
            }
        }
        if (hash.isBlank()) {
            hash = Regex("(?i)info\\s*hash[^a-f0-9]{0,200}([a-f0-9]{40})").find(document.text())?.groupValues?.get(1).orEmpty()
        }
        hash = hash.trim().lowercase()
        if (!Regex("[a-f0-9]{40}").matches(hash)) throw NoHashException("AudiobookBay listing did not expose a torrent info hash. You may be signed out: use Settings, Accounts, AudiobookBay, Sign in.")
        val magnet = StringBuilder("magnet:?xt=urn:btih:$hash&dn=${URLEncoder.encode(title, "UTF-8")}")
        val allTrackers = trackers.ifEmpty { DEFAULT_TRACKERS }
        allTrackers.forEach { tracker -> magnet.append("&tr=").append(URLEncoder.encode(tracker, "UTF-8")) }
        return magnet.toString()
    }

    private fun getHtml(startUrl: String): String {
        // Redirects are followed by hand so http:// targets are upgraded to https:// (Android blocks
        // cleartext) and so a redirect we cannot follow is reported with its target.
        val manual = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        var current = startUrl.toHttpUrlOrNull() ?: throw IOException("Invalid AudiobookBay URL.")
        repeat(6) {
            AbbSession.restore(current.toString())
            val requestBuilder = Request.Builder().url(current).header("User-Agent", USER_AGENT).header("Accept", "text/html")
            CookieManager.getInstance().getCookie(current.toString())?.takeIf { it.isNotBlank() }
                ?.let { requestBuilder.header("Cookie", it) }
            manual.newCall(requestBuilder.build()).execute().use { response ->
                AbbSession.absorb(current.toString(), response.headers("Set-Cookie"))
                if (response.code in 300..399) {
                    val location = response.header("Location")
                        ?: throw IOException("AudiobookBay returned HTTP ${response.code} with no redirect target.")
                    val target = current.resolve(location)
                        ?: throw IOException("AudiobookBay redirected to an unusable address: ${location.take(120)}")
                    current = if (target.scheme == "http") target.newBuilder().scheme("https").build() else target
                    return@use
                }
                if (!response.isSuccessful) {
                    if (response.code == 403 || response.code == 429 || response.code == 503) {
                        throw IOException("AudiobookBay blocked this request (HTTP ${response.code}). Open the site in your browser or check the configured host.")
                    }
                    throw IOException("AudiobookBay returned HTTP ${response.code} for ${current.host}${current.encodedPath}.")
                }
                return response.body?.string()?.takeIf { it.isNotBlank() }
                    ?: throw IOException("AudiobookBay returned an empty page.")
            }
        }
        throw IOException("AudiobookBay redirected too many times (last: ${current.host}${current.encodedPath}).")
    }

    private fun parseSizeBytes(value: String?): Long? {
        val match = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*(B|KB|MB|GB|TB)", RegexOption.IGNORE_CASE)
            .find(value.orEmpty()) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        val power = when (match.groupValues[2].uppercase()) {
            "KB" -> 1
            "MB" -> 2
            "GB" -> 3
            "TB" -> 4
            else -> 0
        }
        return (amount * Math.pow(1024.0, power.toDouble())).toLong()
    }

    /** ABB listing titles read "Book Title: Subtitle (Unabridged) - Author Name". */
    private fun lookupYear(listingTitle: String): String? {
        val cleaned = listingTitle.replace(Regex("\\([^)]*\\)|\\[[^\\]]*]"), " ")
        val parts = cleaned.split(Regex("\\s+[-–—]\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val title = mainTitle(if (parts.size > 1) parts.dropLast(1).joinToString(" - ") else parts[0])
        val author = if (parts.size > 1) parts.last().split(Regex("[,&]|\\band\\b")).first().trim() else ""
        if (title.isBlank()) return null
        val key = "$title|$author".lowercase()
        yearCache[key]?.let { return it }
        return runCatching {
            val url = "https://openlibrary.org/search.json".toHttpUrlOrNull()!!.newBuilder()
                .addQueryParameter("title", title)
                .apply { if (author.isNotBlank()) addQueryParameter("author", author) }
                .addQueryParameter("fields", "title,first_publish_year")
                .addQueryParameter("limit", "5")
                .build()
            val request = Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", "Bookee (https://github.com/nortonp47/Bookee-Experimental)").build()
            val quick = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
            quick.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val docs = JSONObject(response.body?.string().orEmpty()).optJSONArray("docs") ?: return@use null
                val wanted = normalizeBookMatch(title)
                (0 until docs.length()).mapNotNull { docs.optJSONObject(it) }
                    .firstOrNull { normalizeBookMatch(mainTitle(it.optString("title"))) == wanted && it.optInt("first_publish_year") > 0 }
                    ?.optInt("first_publish_year")?.toString()
            }
        }.getOrNull()?.also { yearCache[key] = it }
    }

    private fun mainTitle(value: String): String = value.substringBefore(':').trim()

    private fun normalizeBookMatch(value: String): String =
        value.lowercase().replace(Regex("['’]"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            .removePrefix("the ")

    /** Only accept explicitly labelled publication/release years; avoid confusing post dates or seed counts with book years. */
    private fun parsePublicationYear(value: String): String? {
        val labelled = Regex("(?i)\\b(?:original(?:ly)?\\s+)?(?:book\\s+)?(?:publication|published|pub(?:lication)?\\s+year|release\\s+year|released)\\s*[:：-]?\\s*((?:18|19|20)\\d{2})\\b")
            .find(value)?.groupValues?.get(1)
        return labelled ?: Regex("(?i)\\byear\\s+of\\s+publication\\s*[:：-]?\\s*((?:18|19|20)\\d{2})\\b")
            .find(value)?.groupValues?.get(1)
    }
    private fun parseSeederCount(value: String): Int? {
        val match = Regex("(?i)\\b(?:seeders?|seeds?)\\s*[:：]?\\s*(\\d+)\\b").find(value) ?: return null
        return match.groupValues[1].toIntOrNull()
    }
    companion object {
        private val yearCache = ConcurrentHashMap<String, String>()
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    }
}

const val DEFAULT_ABB_HOST = "https://audiobookbay.lu"

/**
 * Accepts a bare host ("audiobookbay.lu") or a URL. Always returns an https:// base without a
 * trailing slash: Android blocks cleartext http, and a scheme-less host would be loaded as http.
 */
private val DEFAULT_TRACKERS = listOf(
    "udp://tracker.opentrackr.org:1337/announce",
    "udp://open.stealth.si:80/announce",
    "udp://tracker.torrent.eu.org:451/announce",
    "udp://exodus.desync.com:6969/announce",
)

fun normalizeAbbHost(raw: String?): String {
    val value = raw.orEmpty().trim().trimEnd('/')
    if (value.isEmpty()) return DEFAULT_ABB_HOST
    val host = value.substringAfter("://")
    return "https://" + host.trimEnd('/')
}
