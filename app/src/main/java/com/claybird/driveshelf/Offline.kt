@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.claybird.driveshelf

import android.content.Context
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Optional "keep this book on the phone". Streaming never writes to this cache; only a book you
 * explicitly pin is downloaded into it, and unpinning deletes it.
 */
object Offline {
    private var cache: SimpleCache? = null
    private val jobs = mutableMapOf<String, Job>()
    private val writers = mutableMapOf<String, CacheWriter>()

    /** bookId -> 0..1 while downloading. */
    val progress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** Books fully available offline. */
    val done = MutableStateFlow<Set<String>>(emptySet())

    @Synchronized
    fun cache(ctx: Context): SimpleCache {
        cache?.let { return it }
        val app = ctx.applicationContext
        val c = SimpleCache(File(app.filesDir, "offline"), NoOpCacheEvictor(), StandaloneDatabaseProvider(app))
        cache = c
        return c
    }

    private fun key(f: AudioFile) = DriveApi.mediaUrl(f.id)

    private fun isDone(ctx: Context, book: Book): Boolean {
        val c = cache(ctx)
        return book.files.isNotEmpty() && book.files.all { it.size > 0 && c.isCached(key(it), 0, it.size) }
    }

    /** Recompute which books are fully cached. Cheap; call after a library load. */
    fun refresh(ctx: Context, books: List<Book>) {
        val pins = Store.pinned()
        done.value = books.filter { it.id in pins && isDone(ctx, it) }.map { it.id }.toSet()
    }

    fun pin(ctx: Context, book: Book, scope: CoroutineScope) {
        Store.setPinned(book.id, true)
        jobs[book.id]?.cancel()
        jobs[book.id] = scope.launch(Dispatchers.IO) {
            val c = cache(ctx)
            val total = book.files.sumOf { it.size }.coerceAtLeast(1L)
            var before = 0L
            progress.value = progress.value + (book.id to 0f)
            try {
                for (f in book.files) {
                    val upstream = OkHttpDataSource.Factory(DriveApi.client)
                    val ds = CacheDataSource.Factory().setCache(c).setUpstreamDataSourceFactory(upstream).createDataSource()
                    val spec = DataSpec.Builder().setUri(key(f)).build()
                    val base = before
                    val w = CacheWriter(ds, spec, null) { _, bytesCached, _ ->
                        progress.value = progress.value + (book.id to ((base + bytesCached).toFloat() / total))
                    }
                    synchronized(writers) { writers[book.id] = w }
                    w.cache()
                    before += f.size
                }
            } catch (e: Exception) {
                // Cancelled or network error: leave what was cached; pinning again resumes.
            } finally {
                synchronized(writers) { writers.remove(book.id) }
                progress.value = progress.value - book.id
                refresh(ctx, Store.library())
            }
        }
    }

    /** A book was played to the end or marked finished: remove its offline copy, or queue the question for the app to ask. */
    fun onFinished(ctx: Context, bookId: String) {
        if (bookId !in Store.pinned()) return
        when (Store.finishedOffline) {
            "always" -> Store.library().firstOrNull { it.id == bookId }?.let { b -> Thread { unpin(ctx.applicationContext, b) }.start() }
            "never" -> {}
            else -> Store.addFinishPrompt(bookId)
        }
    }

    fun unpin(ctx: Context, book: Book) {
        Store.setPinned(book.id, false)
        jobs.remove(book.id)?.cancel()
        synchronized(writers) { writers[book.id]?.cancel() }
        done.value = done.value - book.id
        progress.value = progress.value - book.id
        val c = cache(ctx)
        book.files.forEach { runCatching { c.removeResource(key(it)) } }
    }
}
