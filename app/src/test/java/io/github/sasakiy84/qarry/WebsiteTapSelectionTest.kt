package io.github.sasakiy84.qarry

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import org.jsoup.Jsoup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WebsiteTapSelectionTest {
    @Test
    fun tappingThePreviewOffersTheMatchingListBeforeRegistration() {
        val address = "https://publisher.example/series"
        val html = """
            <main><h2>おすすめ</h2><ul>
            <li><a href="/news/1">おすすめ 1</a></li>
            <li><a href="/news/2">おすすめ 2</a></li></ul></main>
            <script type="application/json">
            {"entries":[{"id":2,"title":"連載 2"},{"id":1,"title":"連載 1"}]}
            </script>
        """.trimIndent()
        val website = checkNotNull(websiteScopes(Jsoup.parse(html, address), address, null, null))
        var saved: FeedDocument? = null
        Robolectric.buildActivity(ComponentActivity::class.java).setup().windowFocusChanged(true).use { controller ->
            val activity = controller.get()
            activity.setContent {
                MaterialTheme {
                    WebsiteScopePage(website, false, false, null, {}, { saved = it }, Modifier.fillMaxSize())
                }
            }
            val root = activity.window.decorView
            val screen = ComposeScreen(root)
            screen.text("おすすめ 1")
            screen.tap("ページから選ぶ")
            screen.text("プレビューで一覧の項目をタップ")
            val webView = root.views().filterIsInstance<WebView>().single()
            assertEquals(address, shadowOf(webView).lastLoadedUrl)
            assertTrue(webView.settings.javaScriptEnabled)
            assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, webView.settings.mixedContentMode)
            assertFalse(webView.settings.allowFileAccess)
            webView.webViewClient.onPageFinished(webView, address)
            val item = JSONObject().put("text", JSONArray(listOf("連載 2"))).put("nearby", JSONArray(listOf("連載 1")))
            val tap = Uri.parse("qarry-preview://element/select").buildUpon().appendQueryParameter("value", item.toString()).build()
            assertTrue(webView.webViewClient.shouldOverrideUrlLoading(webView, pickRequest(tap)))
            screen.text("クエリパス（ページ内データ）")
            screen.text("連載 1")
            assertNull(saved)
            screen.tap("この範囲を登録")
            assertEquals(listOf("連載 2", "連載 1"), saved?.articles?.map { it.title })
        }
    }

    private fun pickRequest(uri: Uri): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = uri
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = true
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }
}
