package com.claybird.driveshelf

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Authenticated Z-Library client based on the public bipinkrish/Zlibrary-API endpoint
 * contract. Credentials/tokens are stored in Android encrypted preferences.
 *
 * The upstream API is unofficial and can change; users can change the base domain in
 * a future settings surface without changing the provider contract.
 */
class ZLibraryClient(
    context: Context,
    domain: String = DEFAULT_DOMAIN,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(60, TimeUnit.SECONDS)
        .build(),
) {
    private val domain: String = normalizeDomain(domain) ?: DEFAULT_DOMAIN
    private val appContext: Context = context.applicationContext

    private val prefs by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "zlibrary_credentials",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    val isLoggedIn: Boolean get() = !prefs.getString("remix_userid", null).isNullOrBlank() &&
        !prefs.getString("remix_userkey", null).isNullOrBlank()

    suspend fun login(email: String, password: String): String = withContext(Dispatchers.IO) {
        require(email.isNotBlank() && password.isNotBlank()) { "Enter your Z-Library email and password." }
        val body = FormBody.Builder().add("email", email).add("password", password).build()
        val json = requestJson("/eapi/user/login", body, authenticated = false)
        saveSession(json)
        profileName(json)
    }

    /** Stores session tokens captured from a browser sign-in without calling the API. */
    fun saveTokens(userId: String, userKey: String) {
        require(userId.isNotBlank() && userKey.isNotBlank()) { "Both account token values are required." }
        prefs.edit().putString("remix_userid", userId).putString("remix_userkey", userKey).apply()
    }

    /** Forgets the stored session tokens on this device. */
    fun logout() {
        prefs.edit().clear().apply()
    }

    suspend fun loginWithTokens(userId: String, userKey: String): String = withContext(Dispatchers.IO) {
        require(userId.isNotBlank() && userKey.isNotBlank()) { "Both account token values are required." }
        val json = requestJson("/eapi/user/profile", authenticated = false, userId = userId, userKey = userKey)
        saveSession(json, userId, userKey)
        profileName(json)
    }

    suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = withContext(Dispatchers.IO) {
        check(isLoggedIn) { "Connect your Z-Library account in Settings first." }
        // The site's own search page, read in the signed-in hidden browser. The eAPI route is walled for this client.
        val pageResult = runCatching { searchPage(query) }
        pageResult.getOrNull()?.let { return@withContext it }
        try {
            searchApi(query)
        } catch (e: IOException) {
            throw IOException("Page search failed (" + pageResult.exceptionOrNull()?.message + "); API: " + e.message, e)
        }
    }

    private suspend fun searchPage(query: DiscoveryQuery): List<DiscoveryResult> {
        val q = java.net.URLEncoder.encode(query.text, "UTF-8").replace("+", "%20")
        val id = prefs.getString("remix_userid", null)?.takeIf { it.isNotBlank() } ?: webCookie("remix_userid")
        val key = prefs.getString("remix_userkey", null)?.takeIf { it.isNotBlank() } ?: webCookie("remix_userkey")
        val cookies = if (!id.isNullOrBlank() && !key.isNullOrBlank()) mapOf("remix_userid" to id, "remix_userkey" to key) else emptyMap()
        val url = "${domain.trimEnd('/')}/s/$q?page=${query.page}"
        val reply = ZLibraryWebFetch.searchPage(appContext, domain, url, cookies)
        val body = reply.body.trim()
        if (!body.startsWith("[")) {
            throw IOException("search page gave no results list (HTTP ${reply.status}): " + body.take(120).replace(Regex("\\s+"), " "))
        }
        val array = org.json.JSONArray(body)
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").trim()
            if (title.isBlank()) return@mapNotNull null
            val bookId = o.optString("id"); val hash = o.optString("hash")
            DiscoveryResult(
                id = "zlibrary:$bookId:$hash",
                source = DiscoverySource.Z_LIBRARY,
                title = title,
                author = o.optString("author").takeIf { it.isNotBlank() },
                coverUrl = o.optString("cover").takeIf { it.startsWith("http") },
                detailUrl = "${domain.trimEnd('/')}/book/$bookId/$hash",
                format = o.optString("ext").takeIf { it.isNotBlank() },
                language = o.optString("lang").takeIf { it.isNotBlank() },
                publishedAt = o.optString("year").takeIf { it.isNotBlank() },
                sizeBytes = parseDiscoverySizeBytes(o.optString("filesize").ifBlank { o.optString("size") }),
            )
        }
    }

    private fun searchApi(query: DiscoveryQuery): List<DiscoveryResult> {
        val body = FormBody.Builder()
            .add("page", query.page.toString())
            .add("limit", query.pageSize.toString())
            .build()
        val root = requestJson(
            "/eapi/book/search", body,
            authenticated = false, sendAuth = true,
            query = mapOf("message" to query.text),
        )
        val books = root.optJSONArray("books") ?: root.optJSONObject("data")?.optJSONArray("books")
            ?: throw IOException("Z-Library search returned an unexpected reply: " + root.toString().take(200))
        return (0 until books.length()).mapNotNull { index ->
            val book = books.optJSONObject(index) ?: return@mapNotNull null
            val title = book.optString("title").trim()
            val id = book.optString("id").trim()
            val hash = book.optString("hash").trim()
            if (title.isBlank() || id.isBlank() || hash.isBlank()) return@mapNotNull null
            val authors = book.optJSONArray("authors")
            val author = when {
                authors != null && authors.length() > 0 -> authors.optJSONObject(0)?.optString("author")?.takeIf { it.isNotBlank() }
                    ?: authors.optString(0).takeIf { it.isNotBlank() }
                else -> book.optString("author").takeIf { it.isNotBlank() }
            }
            DiscoveryResult(
                id = "zlibrary:$id:$hash",
                source = DiscoverySource.Z_LIBRARY,
                title = title,
                author = author,
                description = book.optString("description").takeIf { it.isNotBlank() },
                coverUrl = book.optString("cover").takeIf { it.startsWith("http") },
                detailUrl = "${domain.trimEnd('/')}/book/$id/$hash",
                format = book.optString("extension").takeIf { it.isNotBlank() },
                language = book.optString("language").takeIf { it.isNotBlank() },
                publishedAt = book.optString("year").takeIf { it.isNotBlank() },
                sizeBytes = parseDiscoverySizeBytes(book.optString("filesize").ifBlank { book.optString("size") }),
            )
        }
    }

    suspend fun download(result: DiscoveryResult, targetDirectory: File): File = withContext(Dispatchers.IO) {
        check(isLoggedIn) { "Connect your Z-Library account first." }
        require(result.source == DiscoverySource.Z_LIBRARY) { "This result is not from Z-Library." }
        val parts = result.id.removePrefix("zlibrary:").split(":", limit = 2)
        require(parts.size == 2) { "The Z-Library result is missing its book identifier." }
        val cookies = mapOf(
            "remix_userid" to prefs.getString("remix_userid", "").orEmpty(),
            "remix_userkey" to prefs.getString("remix_userkey", "").orEmpty(),
        )
        var apiFailure: String? = null
        // 1. The API's file endpoint, which returns a ready download link.
        var apiLink: String? = null
        var apiName: String? = null
        if (!apiBlocked) try {
            val metadata = requestJson("/eapi/book/${parts[0]}/${parts[1]}/file")
            val fileInfo = metadata.optJSONObject("file") ?: throw IOException("Z-Library did not return file information.")
            apiLink = fileInfo.optString("downloadLink").takeIf { it.startsWith("https://") }
            apiName = buildString {
                append(fileInfo.optString("description").ifBlank { result.title })
                result.author?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                fileInfo.optString("extension").takeIf { it.isNotBlank() }?.let { append(".$it") }
            }
        } catch (e: IOException) {
            apiFailure = e.message
        }
        targetDirectory.mkdirs()
        if (apiLink != null) {
            runCatching { saveFile(apiLink, null, null, null, apiName.orEmpty(), result, targetDirectory) }
                .onSuccess { return@withContext it }
                .onFailure { apiFailure = it.message }
        }
        // 2. The book page's own /dl/ link, read in the same browser engine that signs in.
        val pageUrl = result.detailUrl ?: "${domain.trimEnd('/')}/book/${parts[0]}/${parts[1]}"
        val dl = ZLibraryWebFetch.findDownloadLink(appContext, domain, pageUrl, cookies)
            ?: throw IOException("Could not find a download link on the Z-Library book page" +
                (apiFailure?.let { " (API: ${it.take(160)})" } ?: "") + ". The daily download limit may be used up.")
        val target = ZLibraryWebFetch.resolveDownload(appContext, domain, dl, cookies)
        saveFile(target.url, target.userAgent, target.cookie, target.contentDisposition, "", result, targetDirectory)
    }

    private fun saveFile(
        url: String,
        userAgent: String?,
        cookie: String?,
        contentDisposition: String?,
        nameHint: String,
        result: DiscoveryResult,
        targetDirectory: File,
    ): File {
        val httpUrl = url.toHttpUrlOrNull() ?: throw IOException("Invalid download URL.")
        val builder = Request.Builder().url(httpUrl).get().header("User-Agent", userAgent ?: USER_AGENT)
        if (!cookie.isNullOrBlank()) builder.header("Cookie", cookie)
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Z-Library file server returned HTTP ${response.code}.")
            val body = response.body ?: throw IOException("Z-Library returned an empty file.")
            val headerName = Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                .find(contentDisposition ?: response.header("Content-Disposition").orEmpty())?.groupValues?.get(1)
                ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
            val rawName = headerName?.takeIf { it.isNotBlank() }
                ?: nameHint.takeIf { it.isNotBlank() }
                ?: (result.title + (result.format?.let { ".${it.lowercase()}" } ?: ""))
            val safeName = rawName.map { ch -> if (ch in """\/:*?"<>|""") '_' else ch }.joinToString("").take(180)
            val destination = File(targetDirectory, safeName.ifBlank { "book-download" })
            body.byteStream().use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
            if (!destination.exists() || destination.length() == 0L) {
                destination.delete()
                throw IOException("The downloaded file was empty.")
            }
            return destination
        }
    }

    /** The host answered with a wall, a redirect loop, a non-JSON page, or was unreachable. */
    private class HostUnusable(message: String, cause: Throwable? = null) : IOException(message, cause)

    /** The API itself answered and refused the request (bad login, quota, ...). Other hosts won't differ. */
    private class ApiRejected(message: String) : IOException(message)

    private fun requestJson(
        path: String,
        body: okhttp3.RequestBody? = null,
        authenticated: Boolean = true,
        userId: String? = null,
        userKey: String? = null,
        query: Map<String, String> = emptyMap(),
        sendAuth: Boolean = true,
    ): JSONObject {
        fun attempt(host: String) = requestJsonAt(host, path, body, authenticated, userId, userKey, query, sendAuth)
        val tried = mutableListOf<String>()
        val trace = mutableListOf<String>()
        var last: IOException? = null
        fun tryHost(host: String): JSONObject? {
            if (host in tried) return null
            tried += host
            return try {
                attempt(host).also { lastWorkingHost = host }
            } catch (e: HostUnusable) {
                last = e
                trace += host.removePrefix("https://") + " -> " + (e.message ?: e.javaClass.simpleName) + (e.cause?.let { " [" + it.javaClass.simpleName + "]" } ?: "")
                null
            }
        }
        lastWorkingHost?.let { tryHost(it)?.let { json -> return json } }
        tryHost(domain)?.let { return it }
        // The website domain can be walled while other API domains answer; ask the API which ones exist.
        for (host in discoverHosts() + FALLBACK_DOMAINS) tryHost(host)?.let { return it }
        // The guard lets a real browser engine through even when plain HTTP is refused.
        val form = (body as? FormBody)?.let { fb -> (0 until fb.size).associate { fb.name(it) to fb.value(it) } }
        val pathAndQuery = "/" + path.removePrefix("/") + if (query.isEmpty()) "" else
            "?" + query.entries.joinToString("&") {
                java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
            }
        // If the sign-in only lives in the in-app browser (never saved with "I'm signed in"), use it from there.
        val id = userId ?: prefs.getString("remix_userid", null)?.takeIf { it.isNotBlank() } ?: webCookie("remix_userid")
        val key = userKey ?: prefs.getString("remix_userkey", null)?.takeIf { it.isNotBlank() } ?: webCookie("remix_userkey")
        val cookies = if (sendAuth && !id.isNullOrBlank() && !key.isNullOrBlank())
            mapOf("remix_userid" to id, "remix_userkey" to key) else emptyMap()
        val diag = " {tried: " + trace.joinToString(" | ") + "; sign-in cookies " +
            (if (cookies.isEmpty()) "NOT sent" else "sent") + "; webview host " + domain.removePrefix("https://") + "; path " + path + "}"
        val webReply = try {
            kotlinx.coroutines.runBlocking { ZLibraryWebFetch.fetch(appContext, domain, pathAndQuery, form, cookies) }
        } catch (e: Exception) {
            throw IOException(
                "Z-Library blocked direct requests (" + tried.joinToString { it.removePrefix("https://") } +
                    ") and the browser-engine retry failed: " + (e.message ?: e.javaClass.simpleName) + diag,
                e,
            )
        }
        if (webReply.status == 429 || webReply.status == 513) apiBlocked = true
        val json = try { JSONObject(webReply.body) } catch (e: Exception) {
            throw IOException(
                "Z-Library answered the browser-engine request with HTTP ${webReply.status} and a non-JSON page: " +
                    webReply.body.take(300).replace(Regex("\\s+"), " ") + diag,
            )
        }
        if (json.has("success") && !isSuccess(json.opt("success"))) {
            val detail = json.optString("message").ifBlank { json.optString("error") }
            throw IOException(detail.ifBlank { DOMAIN_HINT } + " [" + json.toString().take(240) + "]")
        }
        return json
    }

    private fun webCookie(name: String): String? = runCatching {
        android.webkit.CookieManager.getInstance().getCookie(domain)?.split(";")
            ?.map { it.trim() }?.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Domains the API advertises as serving content directly (not redirectors). Best effort. */
    private fun discoverHosts(): List<String> = try {
        val json = requestJsonAt(domain, "/eapi/info/domains", null, false, null, null, emptyMap(), false)
        val array = json.optJSONArray("domains") ?: json.optJSONObject("data")?.optJSONArray("domains")
        (0 until (array?.length() ?: 0)).mapNotNull { i ->
            val item = array?.optJSONObject(i) ?: return@mapNotNull null
            if (item.has("contentAvailable") && !item.optBoolean("contentAvailable", true)) return@mapNotNull null
            if (item.optBoolean("isRedirector", false)) return@mapNotNull null
            normalizeDomain(item.optString("domain"))
        }
    } catch (e: IOException) {
        emptyList()
    }

    private fun requestJsonAt(
        host: String,
        path: String,
        body: okhttp3.RequestBody?,
        authenticated: Boolean,
        userId: String?,
        userKey: String?,
        query: Map<String, String>,
        sendAuth: Boolean,
    ): JSONObject {
        val base = host.toHttpUrlOrNull() ?: throw HostUnusable("Invalid Z-Library domain.")
        val url = base.newBuilder().addPathSegments(path.removePrefix("/")).apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val shortHost = host.removePrefix("https://")
        val id = userId ?: prefs.getString("remix_userid", null)
        val key = userKey ?: prefs.getString("remix_userkey", null)
        val requestBuilder = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
        if (body != null) requestBuilder.header("Content-Type", "application/x-www-form-urlencoded")
        if (authenticated) {
            check(!id.isNullOrBlank() && !key.isNullOrBlank()) { "Connect your Z-Library account first." }
        }
        val withAuth = sendAuth && !id.isNullOrBlank() && !key.isNullOrBlank()
        if (withAuth) {
            // The eAPI documents header auth (remix-userid / remix-userkey); the cookies are also sent
            // because file downloads want them.
            requestBuilder.header("remix-userid", id!!)
            requestBuilder.header("remix-userkey", key!!)
        }
        if (body != null) requestBuilder.post(body) else requestBuilder.get()

        // A cookie jar (rather than a hand-written Cookie header) lets the server's own
        // "set a cookie and redirect" steps complete instead of looping until OkHttp gives up.
        val jar = MemoryCookieJar()
        fun cookie(name: String, value: String) =
            Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).path("/").secure().build()
        jar.add(cookie("siteLanguageV2", "en"))
        if (withAuth) {
            jar.add(cookie("remix_userid", id!!))
            jar.add(cookie("remix_userkey", key!!))
        }
        val trail = mutableListOf<String>()
        val client = http.newBuilder()
            .cookieJar(jar)
            .addNetworkInterceptor { chain ->
                val reply = chain.proceed(chain.request())
                trail += "${reply.code} ${chain.request().url.host}${chain.request().url.encodedPath}"
                reply
            }
            .build()
        return try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw HostUnusable("HTTP ${response.code} from $shortHost: ${raw.take(80).replace(Regex("\\s+"), " ")}")
                }
                val json = try { JSONObject(raw) } catch (e: Exception) {
                    throw HostUnusable("non-JSON reply from $shortHost: ${raw.take(80).replace(Regex("\\s+"), " ")}")
                }
                if (json.has("success") && !isSuccess(json.opt("success"))) {
                    val detail = json.optString("message").ifBlank { json.optString("error") }
                    // Include the server's reply (never the request, so no credentials) to make failures diagnosable.
                    throw ApiRejected(detail.ifBlank { DOMAIN_HINT } + " [" + shortHost + ": " + json.toString().take(240) + "]")
                }
                json
            }
        } catch (e: ApiRejected) {
            throw e
        } catch (e: HostUnusable) {
            throw e
        } catch (e: java.net.ProtocolException) {
            throw HostUnusable("redirect loop at $shortHost: " + trail.take(5).joinToString(" → "), e)
        } catch (e: IOException) {
            throw HostUnusable("$shortHost unreachable: ${e.message}", e)
        }
    }

    /** Minimal in-memory cookie store for a single API call. */
    private class MemoryCookieJar : CookieJar {
        private val cookies = java.util.concurrent.CopyOnWriteArrayList<Cookie>()

        fun add(cookie: Cookie) {
            cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            cookies.add(cookie)
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { add(it) }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
    }

    private fun saveSession(json: JSONObject, suppliedId: String? = null, suppliedKey: String? = null) {
        val user = json.optJSONObject("user") ?: throw IOException("Z-Library did not return an account profile.")
        val id = suppliedId ?: user.optString("id")
        val key = suppliedKey ?: user.optString("remix_userkey")
        if (id.isBlank() || key.isBlank()) throw IOException("Z-Library did not return valid session tokens.")
        prefs.edit().putString("remix_userid", id).putString("remix_userkey", key)
            .putString("display_name", user.optString("name")).apply()
    }

    /** Z-Library reports success as the number 1 (or 0), not a JSON boolean; org.json's optBoolean treats numbers as false. */
    private fun isSuccess(value: Any?): Boolean = when (value) {
        is Boolean -> value
        is Number -> value.toInt() != 0
        is String -> value == "1" || value.equals("true", ignoreCase = true)
        else -> false
    }

    private fun profileName(json: JSONObject): String =
        json.optJSONObject("user")?.optString("name")?.takeIf { it.isNotBlank() } ?: "Z-Library account connected"

    companion object {
        /** One of Z-Library's current main domains (others: z-lib.sk, z-library.im, z-lib.fm). */
        /** Set once the API route has been walled; downloads then go straight to the book page. */
        @Volatile var apiBlocked = false

        const val DEFAULT_DOMAIN = "https://z-library.sk"

        /** Tried after the configured domain when it is walled; API domains advertised by Z-Library itself. */
        private val FALLBACK_DOMAINS = listOf("https://z-library.sk", "https://1lib.sk", "https://z-lib.fm")

        @Volatile
        private var lastWorkingHost: String? = null

        private const val LEGACY_DEFAULT_DOMAIN = "https://z-library.biz"

        /** The saved domain, replacing blank values and the old default that is no longer a main domain. */
        fun savedDomain(stored: String?): String {
            val value = stored.orEmpty().trim().trimEnd('/')
            return if (value.isEmpty() || value.equals(LEGACY_DEFAULT_DOMAIN, ignoreCase = true)) DEFAULT_DOMAIN else value
        }

        private const val DOMAIN_HINT =
            "Z-Library rejected the request. Check your email and password, and make sure the " +
                "Z-Library domain in Settings is your own personal domain (listed on your Z-Library account page)."

        /** Accepts a bare host or HTTPS URL, and rejects paths, credentials, and query strings. */
        fun normalizeDomain(raw: String): String? {
            val input = raw.trim().trimEnd('/')
            if (input.isBlank()) return null
            val withScheme = if ("://" in input) input else "https://$input"
            val parsed = withScheme.toHttpUrlOrNull() ?: return null
            if (parsed.encodedPath != "/" || parsed.query != null || parsed.fragment != null ||
                parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
            return parsed.newBuilder().scheme("https").encodedPath("/").build().toString().trimEnd('/')
        }

        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    }
}


fun ZLibraryClient.asDiscoveryProvider(): DiscoveryProvider = object : DiscoveryProvider {
    override val source: DiscoverySource = DiscoverySource.Z_LIBRARY
    override suspend fun search(query: DiscoveryQuery): List<DiscoveryResult> = this@asDiscoveryProvider.search(query)
}
