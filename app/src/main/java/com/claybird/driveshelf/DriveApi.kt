package com.claybird.driveshelf

import android.content.Context
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class DriveItem(val id: String, val name: String, val mimeType: String, val size: Long, val modified: String = "") {
    val isFolder get() = mimeType == "application/vnd.google-apps.folder"
}

private class AuthInterceptor(private val ctx: Context) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (!req.url.host.endsWith("googleapis.com")) return chain.proceed(req)
        if (req.header("X-Bookee-Write") != null) {
            return chain.proceed(req.newBuilder().removeHeader("X-Bookee-Write").header("Authorization", "Bearer " + Auth.writeToken(ctx)).build())
        }
        var resp = chain.proceed(req.newBuilder().header("Authorization", "Bearer " + Auth.token(ctx)).build())
        if (resp.code == 401) {
            resp.close()
            Auth.invalidate()
            resp = chain.proceed(req.newBuilder().header("Authorization", "Bearer " + Auth.token(ctx, force = true)).build())
        }
        return resp
    }
}

object DriveApi {
    private const val BASE = "https://www.googleapis.com/drive/v3"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
    private const val FOLDER = "application/vnd.google-apps.folder"
    private const val PROGRESS_FILE = "progress.json"

    lateinit var client: OkHttpClient
        private set

    @Synchronized
    fun init(ctx: Context) {
        if (!::client.isInitialized) {
            client = OkHttpClient.Builder()
                .addInterceptor(AuthInterceptor(ctx.applicationContext))
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }

    /** Streamed straight from Drive with Range requests; nothing is cached to disk. */
    fun mediaUrl(fileId: String) = "$BASE/files/$fileId?alt=media&supportsAllDrives=true"

    private fun getJson(url: String): JSONObject {
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("Drive ${r.code}: ${body.take(200)}")
            return JSONObject(body)
        }
    }

    private fun list(query: String): List<DriveItem> {
        val out = mutableListOf<DriveItem>()
        var page: String? = null
        do {
            val b = "$BASE/files".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,size,modifiedTime)")
                .addQueryParameter("pageSize", "1000")
                .addQueryParameter("supportsAllDrives", "true")
                .addQueryParameter("includeItemsFromAllDrives", "true")
            page?.let { b.addQueryParameter("pageToken", it) }
            val j = getJson(b.build().toString())
            val arr = j.optJSONArray("files") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out += DriveItem(o.getString("id"), o.getString("name"), o.getString("mimeType"), o.optString("size", "0").toLongOrNull() ?: 0L, o.optString("modifiedTime"))
            }
            page = j.optString("nextPageToken").ifEmpty { null }
        } while (page != null)
        return out
    }

    fun listChildren(folderId: String): List<DriveItem> =
        list("'$folderId' in parents and trashed=false")

    /** Folder browser. "sharedWithMe" is a pseudo-parent for folders others shared with you. */
    fun listFolders(parentId: String): List<DriveItem> {
        val q = if (parentId == "sharedWithMe")
            "sharedWithMe=true and mimeType='$FOLDER' and trashed=false"
        else
            "'$parentId' in parents and mimeType='$FOLDER' and trashed=false"
        return list(q).sortedBy { it.name.lowercase() }
    }

    // ---- listening progress, stored as one small JSON file in the hidden appDataFolder ----

    private var progressFileId: String? = null

    private fun findProgressFileId(): String? {
        progressFileId?.let { return it }
        val b = "$BASE/files".toHttpUrl().newBuilder()
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name='$PROGRESS_FILE'")
            .addQueryParameter("fields", "files(id)")
        val arr = getJson(b.build().toString()).optJSONArray("files")
        val id = if (arr != null && arr.length() > 0) arr.getJSONObject(0).getString("id") else null
        progressFileId = id
        return id
    }

    fun readSync(): SyncData {
        val id = findProgressFileId() ?: return SyncData(emptyMap(), emptyList())
        client.newCall(Request.Builder().url("$BASE/files/$id?alt=media").build()).execute().use { r ->
            if (r.code == 404) { progressFileId = null; return SyncData(emptyMap(), emptyList(), emptyList()) }
            if (!r.isSuccessful) throw IOException("Drive ${r.code}")
            val o = JSONObject(r.body?.string().orEmpty())
            return SyncData(
                Store.parseProgress(o.optJSONArray("items") ?: JSONArray()),
                Store.parseBookmarks(o.optJSONArray("bookmarks") ?: JSONArray()).sortedBy { it.id },
                Store.parseHidden(o.optJSONArray("hidden") ?: JSONArray()).sortedBy { it.bookId },
            )
        }
    }

    fun writeSync(d: SyncData) {
        val arr = JSONArray()
        d.progress.values.forEach { arr.put(it.toJson()) }
        val marks = JSONArray()
        d.bookmarks.forEach { marks.put(it.toJson()) }
        val hid = JSONArray()
        d.hidden.forEach { hid.put(it.toJson()) }
        val json = JSONObject().put("v", 3).put("items", arr).put("bookmarks", marks).put("hidden", hid).toString()
        val jsonType = "application/json".toMediaType()
        val id = findProgressFileId()
        val req = if (id != null) {
            Request.Builder()
                .url("$UPLOAD/files/$id?uploadType=media")
                .patch(json.toRequestBody(jsonType))
                .build()
        } else {
            val meta = JSONObject().put("name", PROGRESS_FILE).put("parents", JSONArray().put("appDataFolder")).toString()
            val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
                .addPart(meta.toRequestBody(jsonType))
                .addPart(json.toRequestBody(jsonType))
                .build()
            Request.Builder().url("$UPLOAD/files?uploadType=multipart&fields=id").post(body).build()
        }
        client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("Drive ${r.code}: ${text.take(200)}")
            if (id == null) progressFileId = JSONObject(text).optString("id").ifEmpty { null }
        }
    }

    // ---- generic small JSON files in appDataFolder (ebook state lives in its own file) ----

    private val appFileIds = HashMap<String, String>()

    private fun findAppFileId(name: String): String? {
        synchronized(appFileIds) { appFileIds[name]?.let { return it } }
        val b = "$BASE/files".toHttpUrl().newBuilder()
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name='$name'")
            .addQueryParameter("fields", "files(id)")
        val arr = getJson(b.build().toString()).optJSONArray("files")
        val id = if (arr != null && arr.length() > 0) arr.getJSONObject(0).getString("id") else null
        if (id != null) synchronized(appFileIds) { appFileIds[name] = id }
        return id
    }

    fun readAppJson(name: String): JSONObject? {
        val id = findAppFileId(name) ?: return null
        client.newCall(Request.Builder().url("$BASE/files/$id?alt=media").build()).execute().use { r ->
            if (r.code == 404) { synchronized(appFileIds) { appFileIds.remove(name) }; return null }
            if (!r.isSuccessful) throw IOException("Drive ${r.code}")
            return JSONObject(r.body?.string().orEmpty())
        }
    }

    fun writeAppJson(name: String, json: String) {
        val jsonType = "application/json".toMediaType()
        val id = findAppFileId(name)
        val req = if (id != null) {
            Request.Builder().url("$UPLOAD/files/$id?uploadType=media").patch(json.toRequestBody(jsonType)).build()
        } else {
            val meta = JSONObject().put("name", name).put("parents", JSONArray().put("appDataFolder")).toString()
            val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
                .addPart(meta.toRequestBody(jsonType))
                .addPart(json.toRequestBody(jsonType))
                .build()
            Request.Builder().url("$UPLOAD/files?uploadType=multipart&fields=id").post(body).build()
        }
        client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IOException("Drive ${r.code}: ${text.take(200)}")
            if (id == null) JSONObject(text).optString("id").ifEmpty { null }?.let { synchronized(appFileIds) { appFileIds[name] = it } }
        }
    }

    /** Whole-file download for ebooks (they need random access, unlike streamed audio). */
    fun download(fileId: String, dest: java.io.File, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val tmp = java.io.File(dest.parentFile, dest.name + ".part")
        client.newCall(Request.Builder().url(mediaUrl(fileId)).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Drive ${r.code}")
            val body = r.body ?: throw IOException("Empty response")
            val total = body.contentLength()
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
        }
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
    }

    /** Creates a new file in a Drive folder (never overwrites or deletes anything). Returns the new file id. */
    fun uploadFile(parentId: String, name: String, bytes: ByteArray, mime: String): String {
        val meta = JSONObject().put("name", name).put("parents", JSONArray().put(parentId)).toString()
        val body = MultipartBody.Builder().setType("multipart/related".toMediaType())
            .addPart(meta.toRequestBody("application/json".toMediaType()))
            .addPart(bytes.toRequestBody(mime.toMediaType()))
            .build()
        val req = Request.Builder()
            .url("$UPLOAD/files?uploadType=multipart&fields=id&supportsAllDrives=true")
            .header("X-Bookee-Write", "1")
            .post(body)
            .build()
        client.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 403 || r.code == 404) throw IOException("You don't have edit access to that folder.")
            if (!r.isSuccessful) throw IOException("Drive ${r.code}: ${text.take(160)}")
            return JSONObject(text).getString("id")
        }
    }
}
