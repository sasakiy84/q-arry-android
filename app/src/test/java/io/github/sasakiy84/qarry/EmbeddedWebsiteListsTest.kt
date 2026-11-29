package io.github.sasakiy84.qarry

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmbeddedWebsiteListsTest {
    private val url = "https://publisher.example/works/series"

    @Test
    fun tappedEmbeddedListCanBeSavedAndRefreshesOnlyTheConfirmedData() {
        var markup = page(2, 1)
        val client = fixtureWebsiteClient(url) { markup }
        val preview = client.inspectWebsite(url)
        assertTrue(preview.options.isEmpty())
        val rendered = Jsoup.parse(preview.html)
        assertTrue(rendered.select("script").isEmpty())
        val first = checkNotNull(rendered.selectFirst(".qarry-embedded li"))
        val chosen = preview.optionsForTap(first.attr(SCOPE_MARKER).toInt()).first().feed
        assertEquals(listOf("公開 2", "公開 1"), chosen.articles.map { it.title })
        assertEquals(listOf(url, url), chosen.articles.map { it.url })
        assertEquals(2, chosen.articles.map { it.key }.toSet().size)
        assertEquals(sourceTimestamp("2025-01-02T00:00:00+09:00"), chosen.articles.first().publishedTime)

        val exported = OpmlFeed(url, chosen.title, chosen.home, chosen.htmlItemSelector, chosen.htmlWatch)
        assertEquals(chosen.htmlWatch, readOpml(encodeOpml(listOf(exported)).inputStream()).feeds.single().htmlWatch)

        markup = page(3, 2, 1, leadingGroup = true)
        val updated = client.refresh(url, null, null, chosen.htmlItemSelector, chosen.htmlWatch)
        assertEquals(listOf("公開 3", "公開 2", "公開 1"), checkNotNull(updated).articles.map { it.title })
        assertEquals(chosen.articles.map { it.key }, updated.articles.drop(1).map { it.key })

        markup = page(8, 7)
        val error = assertThrows(FeedRequestException::class.java) {
            client.refresh(url, null, null, chosen.htmlItemSelector, chosen.htmlWatch)
        }
        assertEquals(WEBSITE_SCOPE_CHANGED, error.message)
    }

    @Test
    fun usesExplicitHttpsLinksFromAJsonList() {
        val html = """
            <h1>資料</h1><script type="application/json">
            {"reports":[{"id":1,"title":"報告 1","url":"/reports/1"},{"id":2,"title":"報告 2","url":"/reports/2"}]}
            </script>
        """.trimIndent()
        val view = checkNotNull(websiteScopes(Jsoup.parse(html, url), url, null, null))
        val marker = checkNotNull(Jsoup.parse(view.html).selectFirst(".qarry-embedded li")).attr(SCOPE_MARKER).toInt()
        assertEquals(
            listOf("https://publisher.example/reports/1", "https://publisher.example/reports/2"),
            view.optionsForTap(marker).first().feed.articles.map { it.url },
        )
    }

    private fun page(vararg ids: Int, leadingGroup: Boolean = false): String {
        val items = JSONArray(ids.map { id ->
            JSONObject().put("code", "entry-$id").put("name", "公開 $id")
                .put("publish_at", "2025-01-0${id}T00:00:00+09:00")
        })
        val groups = JSONArray()
        if (leadingGroup) groups.put(JSONObject().put("status", "ready"))
        groups.put(JSONObject().put("state", JSONObject().put("items", items)))
        val record = JSONObject().put("props", JSONObject().put("queries", groups))
        val chunk = JSONArray().put(1).put("a:$record\n")
        return """<h1>公開作品</h1><div><button>話一覧</button></div><script>self.__next_f.push($chunk)</script>"""
    }
}
