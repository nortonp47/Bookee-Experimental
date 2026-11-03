package com.claybird.driveshelf

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class AudioFile(val id: String, val name: String, val size: Long)

data class Book(val id: String, val title: String, val files: List<AudioFile>)

data class Progress(
    val bookId: String,
    val fileIndex: Int,
    val positionMs: Long,
    val updatedAt: Long,
    val finished: Boolean,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("b", bookId).put("i", fileIndex).put("p", positionMs)
        .put("t", updatedAt).put("f", finished)

    companion object {
        fun fromJson(o: JSONObject) = Progress(
            o.getString("b"), o.getInt("i"), o.getLong("p"), o.getLong("t"), o.optBoolean("f", false),
        )
    }
}

/** Everything persisted on the phone is small JSON in SharedPreferences. No audio is ever stored. */
object Store {
    private lateinit var sp: SharedPreferences

    @Synchronized
    fun init(ctx: Context) {
        if (!::sp.isInitialized) {
            sp = ctx.applicationContext.getSharedPreferences("driveshelf", Context.MODE_PRIVATE)
        }
    }

    var rootId: String?
        get() = sp.getString("root_id", null)
        set(v) { sp.edit().putString("root_id", v).apply() }

    var rootName: String?
        get() = sp.getString("root_name", null)
        set(v) { sp.edit().putString("root_name", v).apply() }

    var speed: Float
        get() = sp.getFloat("speed", 1f)
        set(v) { sp.edit().putFloat("speed", v).apply() }

    @Synchronized
    fun library(): List<Book> {
        val raw = sp.getString("library", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val fs = o.getJSONArray("files")
                Book(
                    o.getString("id"), o.getString("title"),
                    (0 until fs.length()).map { j ->
                        val f = fs.getJSONObject(j)
                        AudioFile(f.getString("id"), f.getString("name"), f.optLong("size"))
                    },
                )
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveLibrary(books: List<Book>) {
        val arr = JSONArray()
        books.forEach { b ->
            val fs = JSONArray()
            b.files.forEach { f -> fs.put(JSONObject().put("id", f.id).put("name", f.name).put("size", f.size)) }
            arr.put(JSONObject().put("id", b.id).put("title", b.title).put("files", fs))
        }
        sp.edit().putString("library", arr.toString()).apply()
    }

    @Synchronized
    fun progress(): Map<String, Progress> {
        val raw = sp.getString("progress", null) ?: return emptyMap()
        return runCatching { parseProgress(JSONArray(raw)) }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun saveProgress(p: Progress) {
        writeProgress(progress() + (p.bookId to p))
    }

    /** Newest entry per book wins. Returns the merged map and stores it. */
    @Synchronized
    fun mergeProgress(remote: Map<String, Progress>): Map<String, Progress> {
        val merged = progress().toMutableMap()
        for ((k, r) in remote) {
            val l = merged[k]
            if (l == null || r.updatedAt > l.updatedAt) merged[k] = r
        }
        writeProgress(merged)
        return merged
    }

    private fun writeProgress(m: Map<String, Progress>) {
        val arr = JSONArray()
        m.values.forEach { arr.put(it.toJson()) }
        sp.edit().putString("progress", arr.toString()).apply()
    }

    fun parseProgress(arr: JSONArray): Map<String, Progress> =
        (0 until arr.length()).map { Progress.fromJson(arr.getJSONObject(it)) }.associateBy { it.bookId }
}
