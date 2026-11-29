package io.github.sasakiy84.qarry

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.safety.Safelist
import java.text.Normalizer

internal data class FeedDiscovery(
    val feeds: List<FeedDocument> = emptyList(),
    val website: WebsiteScopes? = null,
)

internal class WebsiteScopes(
    val url: String,
    val html: String,
    val options: List<WebsiteScope>,
    val optionsForTap: (Int) -> List<WebsiteScope>,
    val optionsForElement: (WebsiteElement) -> List<WebsiteScope>,
)

internal data class WebsiteElement(val href: String?, val text: List<String>, val nearby: List<String>)

internal data class WebsiteScope(
    val label: String,
    val feed: FeedDocument,
    val highlightIds: List<Int>,
)

internal fun websiteScopes(
    document: Document,
    url: String,
    etag: String?,
    modified: String?,
): WebsiteScopes? {
    val embedded = embeddedWebsiteLists(document, url).take(6)
    document.select("[$SCOPE_MARKER]").removeAttr(SCOPE_MARKER)
    val elements = document.body().select("a, article, button, dd, div, dt, h1, h2, h3, h4, h5, h6, img, li, p, section, span, table, td, time, tr")
        .filter { it.normalName() != "tr" || it.children().any { child -> child.normalName() == "td" } }
        .take(6_000)
    if (elements.isEmpty() && embedded.isEmpty()) return null
    val markers = elements.withIndex().associate { (index, element) ->
        element.attr(SCOPE_MARKER, index.toString())
        element to index
    }
    val embeddedMarkers = mutableMapOf<Int, Pair<EmbeddedList, List<Int>>>()
    val previewLists = Element("div")
    if (embedded.isNotEmpty()) {
        previewLists.addClass("qarry-embedded")
        previewLists.appendElement("h2").text("ページ内データの一覧")
    }
    var nextId = elements.size
    for (list in embedded) {
        val items = previewLists.appendElement("ol")
        val ids = list.articles.take(40).map { article ->
            val id = nextId++
            items.appendElement("li").attr(SCOPE_MARKER, id.toString())
                .appendElement("button").attr("type", "button").text(article.title.orEmpty())
            id
        }
        ids.forEach { embeddedMarkers[it] = list to ids }
    }
    val observedAt = System.currentTimeMillis()
    fun observed(feed: FeedDocument): FeedDocument = feed.copy(etag = etag, modified = modified, observedAt = observedAt)
    val options = automaticWebsiteScopes(document, url, markers).map { it.copy(feed = observed(it.feed)) }
    fun scopesForList(list: EmbeddedList, ids: List<Int>): List<WebsiteScope> = listOf(
        WebsiteScope("選んだ一覧", observed(list.feed(document, url, firstOnly = false)), ids),
        WebsiteScope("先頭の1件", observed(list.feed(document, url, firstOnly = true)), ids.take(1)),
    ).distinctBy { it.feed.articles.map(FeedArticle::key) }

    fun scopesForElements(targets: List<Element>): List<WebsiteScope> = targets
        .flatMap { tappedItemSelectors(document, url, it) }.distinct().mapNotNull { selector ->
            val feed = extractHtmlFeed(document, url, selector) ?: return@mapNotNull null
            val matched = matchedHtmlArticles(document.select(requireNotNull(feed.htmlItemSelector)), url)
            val heading = matched.firstOrNull()?.first?.sectionLabel()
            WebsiteScope(
                heading ?: "選んだ一覧", observed(feed.copy(htmlWatch = encodeWebsiteWatch(watchFor(matched)))),
                matched.mapNotNull { markers[it.first] },
            )
        }.distinctBy { it.feed.articles.map(FeedArticle::key).toSet() }
        .take(MAX_OPTIONS).mapIndexed { index, option ->
            if (index == 0) option else option.copy(label = "${option.label}（${index + 1}）")
        }

    return WebsiteScopes(
        url, renderPreview(document, previewLists), options,
        optionsForTap = { id ->
            val entry = embeddedMarkers[id]
            if (entry != null) scopesForList(entry.first, entry.second)
            else scopesForElements(listOfNotNull(elements.getOrNull(id)))
        },
        optionsForElement = { tapped ->
            val exactLinks = tapped.href?.let(::httpsUrl)?.let { href ->
                document.select("a[href]").filter { httpsUrl(it.absUrl("href")) == href }.take(8)
            }.orEmpty()
            val linkScopes = scopesForElements(exactLinks)
            if (linkScopes.isNotEmpty()) linkScopes else {
                val list = embeddedListFor(tapped, embedded)
                if (list != null) scopesForList(list, emptyList()) else {
                    val labels = tapped.text.map(::scopeText).toSet()
                    val matchingElements = elements.asSequence()
                        .filter { it.normalName() in setOf("a", "button", "h2", "h3", "h4", "td", "p") }
                        .filter { scopeText(it.text()) in labels }.take(8).toList()
                    scopesForElements(matchingElements)
                }
            }
        },
    )
}

private fun embeddedListFor(selection: WebsiteElement, lists: List<EmbeddedList>): EmbeddedList? {
    val text = selection.text.map(::scopeText).toSet()
    val nearby = selection.nearby.map(::scopeText).toSet()
    val matches = lists.mapNotNull { list ->
        val titles = list.articles.mapNotNull { it.title?.let(::scopeText) }.toSet()
        val hits = titles.count(text::contains)
        if (hits == 0) null else list to (hits * 100 + titles.count(nearby::contains))
    }
    val score = matches.maxOfOrNull { it.second } ?: return null
    return matches.singleOrNull { it.second == score }?.first
}

private val scopeWhitespace = Regex("[\\s\\p{Z}]+")
private fun scopeText(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC).replace(scopeWhitespace, "").lowercase()

private fun automaticWebsiteScopes(
    document: Document, url: String, markers: Map<Element, Int>,
): List<WebsiteScope> {
    val selectors = suggestedItemSelectors(document, url)
    val primary = selectors.firstNotNullOfOrNull { extractHtmlFeed(document, url, it) } ?: return emptyList()
    val primaryKeys = primary.articles.map { it.key }.toSet()
    val primarySelector = requireNotNull(primary.htmlItemSelector)
    val rows = matchedHtmlArticles(document.select(primarySelector), url).map { it.first }
    val options = mutableListOf<WebsiteScope>()
    val keys = mutableSetOf<Set<String>>()

    fun add(label: String, feed: FeedDocument?, firstOnly: Boolean = false) {
        if (feed == null || options.size >= MAX_OPTIONS) return
        val selected = matchedHtmlArticles(document.select(requireNotNull(feed.htmlItemSelector)), url)
        val displayed = if (firstOnly) selected.take(1) else selected
        val articles = displayed.map { it.second }
        if (articles.isEmpty() || !keys.add(articles.map { it.key }.toSet())) return
        val ids = displayed.mapNotNull { (node, _) -> markers[node] }
        val displayLabel = if (options.any { it.label == label }) "$label（${options.size + 1}）" else label
        val watch = encodeWebsiteWatch(watchFor(selected, firstOnly))
        options.add(WebsiteScope(displayLabel, feed.copy(
            articles = articles, htmlWatch = watch,
        ), ids))
    }

    val groups = rows.groupBy { row ->
        if (row.normalName() == "tr") row.closest("table") else row.parent()
    }.filterKeys { it != null }.mapKeys { requireNotNull(it.key) }
    add(if (groups.size > 1) "一覧全体" else groups.keys.firstOrNull()?.sectionLabel() ?: "一覧全体", primary)
    if (groups.size > 1) {
        for ((index, entry) in groups.entries.withIndex()) {
            val (container, items) = entry
            val selector = if (container.normalName() == "table") {
                "${container.cssSelector()} > tbody > tr"
            } else {
                "${container.cssSelector()} > ${items.first().normalName()}"
            }
            val feed = extractHtmlFeed(document, url, selector)
            if (feed == null || feed.articles.size >= primaryKeys.size || feed.articles.any { it.key !in primaryKeys }) continue
            add(container.sectionLabel() ?: "範囲 ${index + 1}", feed)
        }
    }
    val hasSectionOptions = options.size > 1
    for (selector in selectors) {
        if (options.size >= MAX_OPTIONS) break
        val feed = extractHtmlFeed(document, url, selector) ?: continue
        if (hasSectionOptions && feed.articles.all { it.key in primaryKeys }) continue
        val firstItem = document.selectFirst(requireNotNull(feed.htmlItemSelector)) ?: continue
        add(firstItem.sectionLabel() ?: "候補 ${options.size + 1}", feed)
    }
    if (options.size == 1 && rows.size > 1) {
        add("先頭の1件", primary, firstOnly = true)
    }

    return options
}

private fun Element.sectionLabel(): String? {
    val caption = selectFirst("caption")?.text()?.takeIf(String::isNotBlank)
    if (caption != null) return caption.take(70)
    return precedingSectionHeading()?.text()?.take(70)?.takeIf(String::isNotBlank)
}

private fun renderPreview(document: Document, embedded: Element): String {
    val safeContent = Jsoup.clean(
        document.body().html(),
        Safelist.relaxed()
            .addTags("main", "section", "article", "figure", "figcaption", "caption", "time")
            .addTags("header", "nav", "aside", "footer", "dl", "dt", "dd", "button")
            .addAttributes(":all", SCOPE_MARKER)
            .removeAttributes("a", "href")
            .removeTags("img"),
    )
    return """
        <!doctype html><html lang="ja"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>
        body { margin: 12px; background: #fbfaf6; color: #1c2333; font: 15px/1.55 sans-serif; }
        h1,h2,h3,h4 { line-height: 1.35; margin: 16px 0 6px; }
        h1 { font-size: 21px; } h2,h3,h4 { font-size: 16px; }
        figure { margin: 8px 0 14px; }
        table { border-collapse: collapse; width: 100%; font-size: 13px; }
        th,td { border: 1px solid #d8dae2; padding: 6px; vertical-align: top; overflow-wrap: anywhere; }
        th { background: #eceef3; text-align: left; }
        [$SCOPE_MARKER] { scroll-margin-top: 12px; }
        .qarry-selected { background: #e3eaff; outline: 2px solid #2851c7; outline-offset: -2px; }
        tr.qarry-selected > td { background: #e3eaff; border-top-color: #2851c7; border-bottom-color: #2851c7; }
        .qarry-embedded ol { padding-left: 28px; }
        .qarry-embedded button { border: 0; background: transparent; color: inherit; font: inherit; text-align: start; padding: 10px 4px; }
        body.qarry-picking [$SCOPE_MARKER] { cursor: pointer; }
        </style></head><body>${embedded.outerHtml()}$safeContent</body></html>
    """.trimIndent()
}

internal const val SCOPE_MARKER = "data-qarry-item"
private const val MAX_OPTIONS = 12
