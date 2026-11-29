package io.github.sasakiy84.qarry

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.nodes.Document
import java.security.MessageDigest

internal const val EMBEDDED_SELECTOR = "qarry-embedded-list"
internal const val EMBEDDED_WATCH_PREFIX = "2."

internal data class EmbeddedList(
    val path: String,
    val idField: String,
    val titleField: String,
    val linkField: String?,
    val articles: List<FeedArticle>,
) {
    fun feed(document: Document, url: String, firstOnly: Boolean): FeedDocument {
        val encoded = JSONObject()
            .put("path", path).put("id", idField).put("title", titleField).put("link", linkField.orEmpty())
            .put("firstOnly", firstOnly).put("keys", JSONArray(articles.map { it.key }))
        return websiteDocument(document, url, EMBEDDED_SELECTOR, if (firstOnly) articles.take(1) else articles)
            .copy(
                title = document.title().ifBlank { document.selectFirst("h1")?.text().orEmpty() }
                    .ifBlank { java.net.URI(url).host }.take(500),
                htmlWatch = EMBEDDED_WATCH_PREFIX + encoded,
            )
    }
}

internal fun embeddedWebsiteLists(document: Document, url: String, minItems: Int = 2): List<EmbeddedList> {
    val lists = mutableListOf<EmbeddedList>()
    var scanBudget = 12_000
    val now = System.currentTimeMillis()
    fun scan(node: Any?, path: String, depth: Int) {
        if (depth > 18 || path.length > 600 || scanBudget-- <= 0 || lists.size >= 30) return
        when (node) {
            is JSONObject -> for (key in node.keys()) {
                scan(node.opt(key), "$path/${key.replace("~", "~0").replace("/", "~1")}", depth + 1)
            }
            is JSONArray -> {
                node.toEmbeddedList(path, url, now, minItems)?.let(lists::add)
                for (index in 0 until minOf(node.length(), 500)) scan(node.opt(index), "$path/*", depth + 1)
            }
        }
    }
    for (script in document.select("script[type=application/json], script[type=application/ld+json]")) {
        scan(parseEmbeddedJson(script.data()), "JSON", 0)
    }
    val flight = buildString {
        for (script in document.select("script:not([src])")) {
            val text = script.data().trim().removeSuffix(";")
            if (!text.startsWith(FLIGHT_PUSH) || !text.endsWith(')')) continue
            val packet = parseEmbeddedJson(text.substring(FLIGHT_PUSH.length, text.lastIndex)) as? JSONArray ?: continue
            (packet.opt(1) as? String)?.let(::append)
        }
    }
    for (line in flight.lineSequence()) {
        val record = line.substringAfter(':', "").removePrefix("D")
        if (record.startsWith('{') || record.startsWith('[')) scan(parseEmbeddedJson(record), "React", 0)
    }
    return lists.distinctBy { it.articles.map(FeedArticle::key).toSet() }.sortedByDescending { list ->
        list.articles.count { it.publishedTime != null }.coerceAtMost(8) * 2 +
            (if (list.linkField != null) 4 else 0) + list.articles.size.coerceAtMost(8)
    }
}

private fun JSONArray.toEmbeddedList(path: String, url: String, now: Long, minItems: Int): EmbeddedList? {
    if (length() !in minItems..500) return null
    val rows = (0 until length()).map { optJSONObject(it) ?: return null }
    val id = idFields.firstOrNull { key ->
        val ids = rows.mapNotNull { it.text(key, 240) }
        ids.size == rows.size && ids.toSet().size == rows.size
    } ?: return null
    val title = titleFields.firstOrNull { key -> rows.all { it.text(key, 500) != null } } ?: return null
    val link = linkFields.firstOrNull { key -> rows.all { it.link(key, url) != null } }
    val digest = MessageDigest.getInstance("SHA-256")
    val articles = rows.mapNotNull { row ->
        val published = dateFields.firstNotNullOfOrNull { sourceTimestamp(row.text(it, 100)) }
        if (published != null && published > now) return@mapNotNull null
        val key = digest.digest("$path\u0000${row.text(id, 240)}".toByteArray()).toHexString()
        val image = imageFields.firstNotNullOfOrNull { field ->
            row.link(field, url) ?: row.optJSONObject(field)?.link("url", url)
        }
        FeedArticle(
            key = key,
            title = row.text(title, 500),
            url = link?.let { row.link(it, url) } ?: url,
            body = descriptionFields.firstNotNullOfOrNull { row.text(it, 2_000) },
            published = published,
            thumbnailUrl = image,
        )
    }
    return EmbeddedList(path, id, title, link, articles).takeIf { articles.isNotEmpty() }
}

private fun JSONObject.text(key: String, maxLength: Int): String? =
    (opt(key) as? String ?: (opt(key) as? Number)?.toString())
        ?.trim()?.takeIf { it.isNotEmpty() && it.length <= maxLength && it.first() != '$' }

private fun JSONObject.link(key: String, page: String): String? =
    text(key, 2_048)?.let { httpsUrl(resolveUrl(page, it)) }

internal fun refreshEmbeddedWebsite(
    page: Document, url: String, encoded: String,
): FeedDocument? {
    val saved = decodeEmbeddedWatch(encoded) ?: return null
    val path = saved.getString("path")
    val identities = saved.getJSONArray("keys")
    val previous = (0 until identities.length()).mapTo(hashSetOf()) { identities.optString(it) }
    val matched = embeddedWebsiteLists(page, url, minItems = 1).filter { list ->
        list.path == path && list.idField == saved.getString("id") && list.titleField == saved.getString("title") &&
            list.linkField.orEmpty() == saved.getString("link") &&
            list.articles.count { it.key in previous } >= minOf(2, previous.size, list.articles.size)
    }.singleOrNull() ?: return null
    return matched.feed(page, url, saved.getBoolean("firstOnly"))
}

internal fun decodeEmbeddedWatch(encoded: String): JSONObject? {
    if (!encoded.startsWith(EMBEDDED_WATCH_PREFIX) || encoded.length > 60_000) return null
    val watch = parseEmbeddedJson(encoded.removePrefix(EMBEDDED_WATCH_PREFIX)) as? JSONObject ?: return null
    val path = watch.opt("path") as? String ?: return null
    val link = watch.opt("link") as? String ?: return null
    if (path.isBlank() || path.length > 600 || watch.opt("id") !in idFields ||
        watch.opt("title") !in titleFields || (link.isNotEmpty() && link !in linkFields) ||
        watch.opt("firstOnly") !is Boolean
    ) return null
    val keys = watch.optJSONArray("keys") ?: return null
    if (keys.length() !in 1..500 || (0 until keys.length()).any { !articleKey.matches(keys.optString(it)) }) return null
    return watch
}

private fun parseEmbeddedJson(source: String): Any? = try {
    JSONTokener(source).nextValue()
} catch (_: JSONException) {
    null
} catch (_: StackOverflowError) {
    null
}

private const val FLIGHT_PUSH = "self.__next_f.push("
private val articleKey = Regex("[0-9a-f]{64}")
private val idFields = listOf("code", "identifier", "id", "@id", "guid", "slug", "url", "href")
private val titleFields = listOf("title", "headline", "name", "label")
private val linkFields = listOf("url", "href", "permalink", "link", "@id")
private val dateFields = listOf("publishedAt", "published_at", "publish_at", "datePublished", "releaseDate", "date")
private val imageFields = listOf("thumbnailUrl", "imageUrl", "thumbnail", "image")
private val descriptionFields = listOf("description", "summary", "excerpt", "promo_text")
