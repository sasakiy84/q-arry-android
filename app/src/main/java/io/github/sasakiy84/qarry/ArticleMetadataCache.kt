package io.github.sasakiy84.qarry

import android.util.AtomicFile
import android.util.LruCache
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal data class MetadataLookup(val metadata: ArticleMetadata?, val fetchedAt: Long) {
    fun isFresh(now: Long = System.currentTimeMillis()): Boolean =
        now - fetchedAt in 0L until METADATA_LOOKUP_TTL
}

internal class ArticleMetadataCache(private val directory: File?) {
    private val memory = LruCache<String, MetadataLookup>(MAX_ENTRIES)

    fun peek(url: String): MetadataLookup? = memory.get(url)

    @Synchronized
    fun read(url: String): MetadataLookup? {
        peek(url)?.let { return it }
        val base = file(url) ?: return null
        if (!base.isFile || base.length() > MAX_ENTRY_BYTES) return null
        val entry = try {
            val stored = JSONObject(AtomicFile(base).readFully().toString(Charsets.UTF_8))
            MetadataLookup(
                ArticleMetadata(
                    stored.opt("title") as? String, stored.opt("description") as? String,
                    stored.opt("image") as? String, stored.optLong("updated").takeIf { stored.has("updated") },
                    stored.optLong("published").takeIf { stored.has("published") },
                ),
                stored.getLong("fetched"),
            )
        } catch (_: IOException) {
            return null
        } catch (_: JSONException) {
            return null
        }
        memory.put(url, entry)
        return entry
    }

    @Synchronized
    fun put(url: String, entry: MetadataLookup) {
        memory.put(url, entry)
        val metadata = entry.metadata ?: return
        val base = file(url) ?: return
        val bytes = JSONObject()
            .put("fetched", entry.fetchedAt).put("title", metadata.title)
            .put("description", metadata.description).put("image", metadata.imageUrl)
            .put("updated", metadata.updatedAt).put("published", metadata.publishedTime)
            .toString().toByteArray()
        if (bytes.size > MAX_ENTRY_BYTES) return
        val file = AtomicFile(base)
        val stream = try {
            file.startWrite()
        } catch (_: IOException) {
            return
        }
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (_: IOException) {
            file.failWrite(stream)
            return
        }
        directory?.listFiles { child -> child.extension == "json" }
            ?.sortedBy { it.lastModified() }?.dropLast(MAX_ENTRIES)?.forEach { it.delete() }
    }

    private fun file(url: String): File? = directory?.resolve(
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).toHexString() + ".json",
    )
}

private const val METADATA_LOOKUP_TTL = 30 * 60 * 1_000L
private const val MAX_ENTRIES = 256
private const val MAX_ENTRY_BYTES = 16 * 1024
