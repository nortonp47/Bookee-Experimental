package com.claybird.driveshelf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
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
)

enum class DiscoverySource { Z_LIBRARY, AUDIOBOOK_BAY, TORZNAB }

data class DiscoveryQuery(
    val text: String,
    val page: Int = 1,
    val pageSize: Int = 20,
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
        val base = HttpUrl.parse(endpoint)
            ?: throw IllegalArgumentException("The Torznab endpoint is not a valid URL.")
        val url = base.newBuilder()
            .addQueryParameter("t", "search")
            .addQueryParameter("q", query.text)
            .addQueryParameter("apikey", apiKey)
            .addQueryParameter("offset", ((query.page - 1) * query.pageSize).toString())
            .addQueryParameter("limit", query.pageSize.toString())
            .build()

        val request = Request.Builder().url(url).header("Accept", "application/rss+xml, application/xml").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Indexer returned HTTP ${response.code()}.")
            val body = response.body()?.string().orEmpty()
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
            val attrs = item.select("attr")
            fun attr(name: String) = attrs.firstOrNull { it.attr("name").equals(name, true) }?.attr("value")
            val identity = guid.ifBlank { link ?: title }
            DiscoveryResult(
                id = "torznab:$identity",
                source = source,
                title = title,
                description = description,
                detailUrl = link ?: enclosure,
                format = attr("type"),
                publishedAt = item.selectFirst("pubDate")?.text()?.trim(),
                sizeBytes = size,
            )
        }
    }
}

/**
 * Z-Library is accessed through a separately hosted adapter because the upstream project
 * is a Python client and requires user-provided account credentials. Do not embed those
 * credentials in the Android APK. The adapter contract will be wired once its deployment
 * URL and authentication strategy are configured.
 */
class ZLibraryProvider(
    private val adapterBaseUrl: String,
    private val adapterToken: String? = null,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .build(),
) : DiscoveryProvider {
    override val source = DiscoverySource.Z_LIBRARY

    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        val base = HttpUrl.parse(adapterBaseUrl)
            ?: throw IllegalArgumentException("The Z-Library adapter URL is not a valid URL.")
        val url = base.newBuilder()
            .addPathSegments("v1/search")
            .addQueryParameter("q", query.text)
            .addQueryParameter("page", query.page.toString())
            .addQueryParameter("limit", query.pageSize.toString())
            .build()
        val requestBuilder = Request.Builder().url(url).get().header("Accept", "application/json")
        adapterToken?.takeIf { it.isNotBlank() }?.let { requestBuilder.header("Authorization", "Bearer $it") }
        client.newCall(requestBuilder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Z-Library adapter returned HTTP ${response.code()}.")
            val payload = JSONObject(response.body()?.string().orEmpty())
            val items = payload.optJSONArray("items") ?: payload.optJSONArray("books")
                ?: return@withContext emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val title = item.optString("title").trim()
                if (title.isBlank()) return@mapNotNull null
                DiscoveryResult(
                    id = "zlibrary:${item.optString("id").ifBlank { title }}",
                    source = source,
                    title = title,
                    author = item.optString("author").takeIf { it.isNotBlank() },
                    description = item.optString("description").takeIf { it.isNotBlank() },
                    coverUrl = item.optString("coverUrl").takeIf { it.isNotBlank() },
                    detailUrl = item.optString("detailUrl").takeIf { it.isNotBlank() },
                    format = item.optString("format").takeIf { it.isNotBlank() },
                    language = item.optString("language").takeIf { it.isNotBlank() },
                    publishedAt = item.optString("publishedAt").takeIf { it.isNotBlank() },
                )
            }
        }
    }
}
