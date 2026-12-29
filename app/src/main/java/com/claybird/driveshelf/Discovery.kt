package com.claybird.driveshelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * A provider-neutral search result. Search providers return metadata only; importing or
 * downloading a result is a separate, explicit user action handled elsewhere.
 */
data class DiscoveryResult(
    val id: String,
    val source: DiscoverySource,
    val title: String,
    val author: String? = null,
    val description: String? = null,
    val coverUrl: String? = null,
    val detailUrl: String? = null,
    val format: String? = null,
    val language: String? = null,
    val publishedAt: String? = null,
    val narrator: String? = null,
    val duration: String? = null,
    val sizeBytes: Long? = null,
    /** Number of seeders reported by a torrent listing, when available. */
    val seeders: Int? = null,
    /** Direct download target (magnet URI or .torrent URL) for providers that offer one. */
    val downloadUrl: String? = null,
)

/** Parses human-readable catalog sizes such as 12.4 MB into bytes. */
fun parseDiscoverySizeBytes(raw: String?): Long? {
    val match = Regex("(?i)([0-9]+(?:\\.[0-9]+)?)\\s*(B|KB|MB|GB|TB)").find(raw.orEmpty()) ?: return null
    val amount = match.groupValues[1].toDoubleOrNull() ?: return null
    val power = when (match.groupValues[2].uppercase()) { "KB" -> 1; "MB" -> 2; "GB" -> 3; "TB" -> 4; else -> 0 }
    return (amount * Math.pow(1024.0, power.toDouble())).toLong()
}
enum class DiscoverySource { Z_LIBRARY, AUDIOBOOK_BAY, TORZNAB, OPEN_LIBRARY, LIBRIVOX, INTERNET_ARCHIVE, GUTENBERG }

enum class DiscoveryMediaType { ALL, EBOOK, AUDIOBOOK }
enum class DiscoveryField { KEYWORD, TITLE, AUTHOR }

data class DiscoveryQuery(
    val text: String,
    val page: Int = 1,
    val pageSize: Int = 20,
    val mediaType: DiscoveryMediaType = DiscoveryMediaType.ALL,
    val field: DiscoveryField = DiscoveryField.KEYWORD,
) {
    init {
        require(text.isNotBlank()) { "Search text must not be blank." }
        require(page >= 1) { "Page must be at least 1." }
        require(pageSize in 1..100) { "Page size must be between 1 and 100." }
    }
}

interface DiscoveryProvider {
    val source: DiscoverySource
    suspend fun search(query: DiscoveryQuery): List<DiscoveryResult>
}

/**
 * Torznab-compatible indexer client for a user's own Jackett/Prowlarr instance.
 *
 * Configure the full Torznab endpoint (including the indexer path) and API key in app
 * settings. This client only searches and parses metadata; it does not fetch torrent files.
 */
class TorznabProvider(
    private val endpoint: String,
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.TORZNAB

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        val base = endpoint.toHttpUrlOrNull()
            ?: throw IllegalArgumentException("The Torznab endpoint is not a valid URL.")
        val url = base.newBuilder()
            .addQueryParameter("t", "search")
            .addQueryParameter("q", query.text)
            .addQueryParameter("apikey", apiKey)
            .addQueryParameter("offset", ((query.page - 1) * query.pageSize).toString())
            .addQueryParameter("limit", query.pageSize.toString())
            .apply {
                // Newznab categories: 3030 = audiobooks, 7000 = books.
                when (query.mediaType) {
                    DiscoveryMediaType.AUDIOBOOK -> addQueryParameter("cat", "3030")
                    DiscoveryMediaType.EBOOK -> addQueryParameter("cat", "7000")
                    DiscoveryMediaType.ALL -> Unit
                }
            }
            .build()

        val request = Request.Builder().url(url).header("Accept", "application/rss+xml, application/xml").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Indexer returned HTTP ${response.code}.")
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) return@withContext emptyList()
            parseFeed(body)
        }
    }

    private fun parseFeed(xml: String): List<DiscoveryResult> {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        return doc.select("channel > item").mapNotNull { item ->
            val title = item.selectFirst("title")?.text()?.trim().orEmpty()
            if (title.isBlank()) return@mapNotNull null
            val guid = item.selectFirst("guid")?.text()?.trim().orEmpty()
            val link = item.selectFirst("link")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val enclosure = item.selectFirst("enclosure")?.attr("url")?.takeIf { it.isNotBlank() }
            val description = item.selectFirst("description")?.text()?.trim()?.takeIf { it.isNotBlank() }
            val size = item.selectFirst("size")?.text()?.toLongOrNull()
                ?: item.selectFirst("enclosure")?.attr("length")?.toLongOrNull()
            // Torznab attributes are namespaced (<torznab:attr .../>); a plain "attr" selector misses them.
            val attrs = item.getElementsByTag("torznab:attr") + item.getElementsByTag("newznab:attr") + item.getElementsByTag("attr")
            fun attr(name: String) = attrs.firstOrNull { it.attr("name").equals(name, true) }?.attr("value")
            val identity = guid.ifBlank { link ?: title }
            DiscoveryResult(
                id = "torznab:$identity",
                source = source,
                title = title,
                description = description,
                detailUrl = link ?: enclosure,
                downloadUrl = attr("magneturl")?.takeIf { it.isNotBlank() } ?: enclosure ?: link,
                format = normalizeFormat(listOfNotNull(attr("type"), title, description).joinToString(" ")).takeIf { it.isNotBlank() },
                publishedAt = item.selectFirst("pubDate")?.text()?.trim(),
                sizeBytes = size ?: attr("size")?.toLongOrNull(),
            )
        }
    }

    /**
     * Turns a search result into something the torrent engine can start: a magnet URI, or a
     * downloaded .torrent file. Indexers often answer with a redirect straight to a magnet, which
     * an HTTP client cannot follow, so redirects are walked by hand.
     */
    suspend fun resolveTorrent(item: DiscoveryResult, cacheDir: File): TorrentSource = withContext(Dispatchers.IO) {
        val link = item.downloadUrl ?: throw IOException("The indexer did not provide a download link.")
        if (link.startsWith("magnet:", ignoreCase = true)) return@withContext TorrentSource.Magnet(link)
        var current = link.toHttpUrlOrNull() ?: throw IOException("The indexer returned an unusable download link.")
        val manual = client.newBuilder().followRedirects(false).build()
        repeat(5) {
            manual.newCall(Request.Builder().url(current).build()).execute().use { response ->
                if (response.isRedirect) {
                    val location = response.header("Location") ?: throw IOException("The indexer redirected without a target.")
                    if (location.startsWith("magnet:", ignoreCase = true)) return@withContext TorrentSource.Magnet(location)
                    current = response.request.url.resolve(location) ?: throw IOException("The indexer redirected to an unusable link.")
                    return@repeat
                }
                if (!response.isSuccessful) throw IOException("Indexer returned HTTP ${response.code} for the torrent file.")
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty() || bytes[0] != 'd'.code.toByte()) throw IOException("The indexer did not return a .torrent file.")
                cacheDir.mkdirs()
                val file = File(cacheDir, "torznab-${System.currentTimeMillis()}.torrent")
                file.writeBytes(bytes)
                return@withContext TorrentSource.TorrentFile(file)
            }
        }
        throw IOException("Too many redirects from the indexer.")
    }
}

/** What a provider hands the torrent engine after resolving a result. */
sealed interface TorrentSource {
    data class Magnet(val uri: String) : TorrentSource
    data class TorrentFile(val file: File) : TorrentSource
}

/** Open Library public catalogue search. Results are metadata links, not hosted downloads. */
class OpenLibraryProvider(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.OPEN_LIBRARY

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        val url = "https://openlibrary.org/search.json".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("q", query.text)
            .addQueryParameter("page", query.page.toString())
            .addQueryParameter("limit", query.pageSize.toString())
            .addQueryParameter("fields", "key,title,author_name,first_publish_year,cover_i,edition_key,language")
            .build()
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Open Library returned HTTP ${response.code}.")
            val root = JSONObject(response.body?.string().orEmpty())
            val docs = root.optJSONArray("docs") ?: return@withContext emptyList()
            (0 until docs.length()).mapNotNull { i ->
                val item = docs.optJSONObject(i) ?: return@mapNotNull null
                val title = item.optString("title").trim()
                if (title.isBlank()) return@mapNotNull null
                val key = item.optString("key")
                val authors = item.optJSONArray("author_name")
                val author = if (authors != null && authors.length() > 0) authors.optString(0) else null
                val coverId = item.optInt("cover_i", 0).takeIf { it > 0 }
                DiscoveryResult(
                    id = "openlibrary:$key",
                    source = source,
                    title = title,
                    author = author,
                    coverUrl = coverId?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" },
                    detailUrl = key.takeIf { it.startsWith("/") }?.let { "https://openlibrary.org$it" },
                    publishedAt = item.optInt("first_publish_year").takeIf { it > 0 }?.toString(),
                    language = item.optJSONArray("language")?.optString(0),
                )
            }
        }
    }
}

/** LibriVox public-domain audiobook catalogue search. */
class LibriVoxProvider(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.LIBRIVOX

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        val url = "https://librivox.org/api/feed/audiobooks".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("title", query.text)
            .addQueryParameter("format", "json")
            .addQueryParameter("limit", query.pageSize.toString())
            .addQueryParameter("offset", ((query.page - 1) * query.pageSize).toString())
            .build()
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("LibriVox returned HTTP ${response.code}.")
            val root = JSONObject(response.body?.string().orEmpty())
            val items = root.optJSONArray("books") ?: return@withContext emptyList()
            (0 until items.length()).mapNotNull { i ->
                val item = items.optJSONObject(i) ?: return@mapNotNull null
                val title = item.optString("title").trim()
                if (title.isBlank()) return@mapNotNull null
                val id = item.optString("id")
                DiscoveryResult(
                    id = "librivox:$id",
                    source = source,
                    title = title,
                    author = item.optString("authors").takeIf { it.isNotBlank() },
                    description = item.optString("description").takeIf { it.isNotBlank() },
                    coverUrl = item.optString("url_librivox").takeIf { it.isNotBlank() },
                    detailUrl = item.optString("url_text_source").takeIf { it.startsWith("http") }
                        ?: item.optString("url_librivox").takeIf { it.startsWith("http") },
                    format = null,
                    language = item.optString("language").takeIf { it.isNotBlank() },
                    duration = item.optString("totaltime").takeIf { it.isNotBlank() },
                )
            }
        }
    }
}


class InternetArchiveProvider(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.INTERNET_ARCHIVE

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        val url = "https://archive.org/advancedsearch.php".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("q", "(title:(" + query.text + ") OR creator:(" + query.text + ")) AND mediatype:(audio OR data)")
            .addQueryParameter("fl[]", "identifier")
            .addQueryParameter("fl[]", "title")
            .addQueryParameter("fl[]", "creator")
            .addQueryParameter("fl[]", "description")
            .addQueryParameter("fl[]", "year")
            .addQueryParameter("rows", query.pageSize.toString())
            .addQueryParameter("page", query.page.toString())
            .addQueryParameter("output", "json")
            .build()
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Internet Archive returned HTTP " + response.code + ".")
            val root = JSONObject(response.body?.string().orEmpty())
            val docs = root.optJSONObject("response")?.optJSONArray("docs") ?: return@withContext emptyList()
            (0 until docs.length()).mapNotNull { index ->
                val item = docs.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("identifier").trim()
                val title = item.optString("title").trim()
                if (id.isBlank() || title.isBlank()) return@mapNotNull null
                DiscoveryResult(
                    id = "archive:" + id,
                    source = source,
                    title = title,
                    author = item.optString("creator").takeIf { it.isNotBlank() },
                    description = item.optString("description").takeIf { it.isNotBlank() },
                    detailUrl = "https://archive.org/details/" + id,
                    publishedAt = item.optString("year").takeIf { it.isNotBlank() },
                )
            }
        }
    }
}


/** Project Gutenberg's public-domain ebook catalog, via the community Gutendex API. */
class GutendexProvider(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.GUTENBERG

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        val url = "https://gutendex.com/books/".toHttpUrlOrNull()!!.newBuilder()
            .addQueryParameter("search", query.text)
            .addQueryParameter("page", query.page.toString())
            .build()
        val request = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Project Gutenberg catalog returned HTTP " + response.code + ".")
            val root = JSONObject(response.body?.string().orEmpty())
            val items = root.optJSONArray("results") ?: return@withContext emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optInt("id", 0)
                val title = item.optString("title").trim()
                if (id <= 0 || title.isBlank()) return@mapNotNull null
                val authors = item.optJSONArray("authors")
                val author = authors?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() }
                val languages = item.optJSONArray("languages")
                DiscoveryResult(
                    id = "gutenberg:" + id,
                    source = source,
                    title = title,
                    author = author,
                    description = item.optJSONArray("subjects")?.let { subjects ->
                        (0 until minOf(subjects.length(), 3)).joinToString(", ") { subjects.optString(it) }
                    },
                    detailUrl = "https://www.gutenberg.org/ebooks/" + id,
                    format = gutendexFormats(item.optJSONObject("formats")),
                    language = languages?.optString(0),
                )
            }
        }
    }
}


private fun gutendexFormats(formats: JSONObject?): String? {
    if (formats == null) return null
    val found = mutableListOf<String>()
    val keys = formats.keys()
    while (keys.hasNext()) {
        val mime = keys.next().lowercase()
        val extension = when {
            "epub" in mime -> "EPUB"
            "pdf" in mime -> "PDF"
            "kindle" in mime || "mobipocket" in mime -> "MOBI"
            "plain" in mime -> "TXT"
            "html" in mime -> "HTML"
            else -> null
        }
        if (extension != null && extension !in found) found += extension
    }
    return found.sortedBy(::formatPreference).takeIf { it.isNotEmpty() }?.joinToString(", ")
}

private fun formatPreference(format: String): Int = when (format.uppercase()) {
    "M4B" -> 0
    "EPUB" -> 0
    "MP3" -> 1
    "PDF" -> 1
    else -> 2
}

fun normalizeFormat(raw: String): String {
    val value = raw.trim()
    val extensions = Regex("(?i)\\b(m4b|mp3|m4a|aac|flac|ogg|opus|epub|pdf|azw3|mobi|azw|txt|html|rtf|djvu)\\b")
        .findAll(value).map { it.value.uppercase() }.distinct().sortedBy(::formatPreference).toList()
    return extensions.joinToString(", ")
}

fun extractFileFormat(text: String): String? {
    val matches = Regex("(?i)(?<![A-Za-z0-9])(m4b|mp3|m4a|aac|flac|ogg|opus|epub|pdf|azw3|mobi|azw|txt|html|rtf|djvu)(?![A-Za-z0-9])")
        .findAll(text).map { it.value.uppercase() }.distinct().toList()
    return matches.sortedBy(::formatPreference).takeIf { it.isNotEmpty() }?.joinToString(", ")
}
