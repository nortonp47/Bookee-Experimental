package com.claybird.driveshelf

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64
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
        document.select("#content div.post").mapNotNull { originalPost ->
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
            val slug = detailUrl.substringAfter("/audio-books/").trim('/').substringBefore('?')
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
                sizeBytes = parseSizeBytes(size),
            )
        }
    }

    suspend fun magnetFor(result: DiscoveryResult): String = withContext(Dispatchers.IO) {
        require(result.source == DiscoverySource.AUDIOBOOK_BAY) { "This result is not from AudiobookBay." }
        val slug = result.id.removePrefix("abb:")
        require(slug.isNotBlank() && slug != result.id) { "AudiobookBay result is missing its listing ID." }
        val html = getHtml("${baseUrl.trimEnd('/')}/audio-books/$slug/")
        val document = Jsoup.parse(html, baseUrl)
        val title = document.selectFirst(".postTitle h1")?.text()?.trim().orEmpty().ifBlank { result.title }
        var hash = ""
        val trackers = mutableListOf<String>()
        document.select(".postContent table tr").forEach { row ->
            val label = row.select("td").firstOrNull()?.text()?.trim().orEmpty()
            val value = row.select("td").lastOrNull()?.text()?.trim().orEmpty()
            when (label) {
                "Info Hash:" -> hash = value
                "Tracker:" -> trackers += value.split(Regex("\\s+")).filter { it.startsWith("udp://") || it.startsWith("http://") || it.startsWith("https://") }
            }
        }
        if (hash.isBlank()) throw IOException("AudiobookBay listing did not expose a torrent info hash.")
        val magnet = StringBuilder("magnet:?xt=urn:btih:$hash&dn=${URLEncoder.encode(title, "UTF-8")}")
        trackers.forEach { tracker -> magnet.append("&tr=").append(URLEncoder.encode(tracker, "UTF-8")) }
        magnet.toString()
    }

    private fun getHtml(startUrl: String): String {
        // Redirects are followed by hand so http:// targets are upgraded to https:// (Android blocks
        // cleartext) and so a redirect we cannot follow is reported with its target.
        val manual = client.newBuilder().followRedirects(false).followSslRedirects(false).build()
        var current = startUrl.toHttpUrlOrNull() ?: throw IOException("Invalid AudiobookBay URL.")
        repeat(6) {
            val requestBuilder = Request.Builder().url(current).header("User-Agent", USER_AGENT).header("Accept", "text/html")
            CookieManager.getInstance().getCookie(current.toString())?.takeIf { it.isNotBlank() }
                ?.let { requestBuilder.header("Cookie", it) }
            manual.newCall(requestBuilder.build()).execute().use { response ->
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

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    }
}

const val DEFAULT_ABB_HOST = "https://audiobookbay.lu"

/**
 * Accepts a bare host ("audiobookbay.lu") or a URL. Always returns an https:// base without a
 * trailing slash: Android blocks cleartext http, and a scheme-less host would be loaded as http.
 */
fun normalizeAbbHost(raw: String?): String {
    val value = raw.orEmpty().trim().trimEnd('/')
    if (value.isEmpty()) return DEFAULT_ABB_HOST
    val host = value.substringAfter("://")
    return "https://" + host.trimEnd('/')
}
