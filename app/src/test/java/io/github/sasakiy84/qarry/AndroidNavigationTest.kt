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
import androidx.compose.ui.semantics.SemanticsProperties
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidFeedRegistrationTest {
    @Test
    fun toolbarAndSystemBackBothReturnFromPreviewToTheEnteredUrl() = withLibrary { _, library ->
        Robolectric.buildActivity(ComponentActivity::class.java).setup().windowFocusChanged(true).use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme { QarryScreen(library) {} } }
            val screen = ComposeScreen(activity.window.decorView)
            screen.tap("フィード")
            screen.tap("追加")
            screen.enterText(address)
            screen.submitFromKeyboard()
            screen.text("登録する範囲")
            screen.tapDescription("戻る")
            assertEquals(address, screen.inputValue())

            screen.tap("登録候補を確認")
            screen.text("登録する範囲")
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(address, screen.inputValue())
            screen.tap("登録候補を確認")
            screen.tap("この範囲を登録")
            screen.find("フィード一覧に新しい購読が表示される") { "登録テスト" in it.text() }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnassignedQueueFilterTest {
    @Test
    fun filtersArticlesAndFeedsWithoutAQueueAndMarksOnlyThoseArticlesRead() = withLibrary { store, library ->
        store.queueName(null, "資料キュー")
        val queue = store.load(null, false, 10).queues.single()
        val queuedFeedId = store.subscribe(
            FeedDocument(address, "キュー設定済み配信元", null, listOf(FeedArticle("assigned", "キュー設定済みの記事", null, null, 3000))),
            queue.id,
        )
        val unassignedFeedId = store.subscribe(
            FeedDocument("https://example.org/feed", "キュー未設定の配信元", null, listOf(
                FeedArticle("unread", "キュー未設定の未読記事", null, null, 2000),
                FeedArticle("read", "キュー未設定の既読記事", null, null, 1000),
            )),
            null,
        )
        val alreadyRead = store.feedArticles(unassignedFeedId, 10).articles.last()
        store.setRead(alreadyRead.id, true)

        Robolectric.buildActivity(ComponentActivity::class.java).setup().windowFocusChanged(true).use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme { QarryScreen(library) {} } }
            val screen = ComposeScreen(activity.window.decorView)
            fun shows(label: String) = screen.nodes().any { label in it.text() }

            screen.find { "キュー設定済みの記事" in it.text() }
            screen.tap("キュー未設定のみ")
            screen.find { "キュー未設定の未読記事" in it.text() }
            assertFalse(shows("キュー設定済みの記事"))
            assertFalse(shows("キュー未設定の既読記事"))

            screen.tap("すべて既読にする")
            screen.dialogWith("キュー未設定のフィードの未読記事をすべて既読にします。").tap("既読にする")
            screen.text("未読の記事はありません")
            assertFalse(store.feedArticles(queuedFeedId, 10).articles.single().read)

            screen.tap("フィード")
            screen.find { "キュー設定済み配信元" in it.text() }
            screen.tap("キュー未設定のみ")
            screen.find { "キュー未設定の配信元" in it.text() }
            assertFalse(shows("キュー設定済み配信元"))

            screen.tap("記事")
            screen.text("未読の記事はありません")
            screen.tap("すべて")
            screen.find { "キュー設定済みの記事" in it.text() }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidQueueNavigationTest {
    @Test
    fun queueAndFeedLinksReturnInTheOrderOpenedAndTabsKeepTheirFilters() = withLibrary { store, library ->
        store.queueName(null, "資料キュー")
        val queue = store.load(null, false, 10).queues.single()
        store.subscribe(FeedDocument(address, "テスト配信元", null, listOf(FeedArticle("a", "資料記事", null, null, null))), queue.id)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().windowFocusChanged(true).use { controller ->
            val activity = controller.get()
            activity.setContent { MaterialTheme { QarryScreen(library) {} } }
            val screen = ComposeScreen(activity.window.decorView)

            screen.tap("資料キュー")
            screen.text("すべて")
            assertFalse(activity.onBackPressedDispatcher.hasEnabledCallbacks())
            screen.tap("キュー")
            screen.text("新規作成")
            screen.tapContaining("資料キュー")
            screen.tapContaining("資料記事")
            screen.tap("テスト配信元")
            screen.tap("資料キュー")
            screen.text("未読のみ")

            screen.tapDescription("戻る")
            screen.text("フィード詳細")
            activity.onBackPressedDispatcher.onBackPressed()
            screen.text("未読に戻す")
            screen.tapDescription("戻る")
            screen.text("未読の記事はありません")
            activity.onBackPressedDispatcher.onBackPressed()
            screen.text("新規作成")
            screen.tap("設定")
            screen.tap("閲覧履歴")
            screen.find { it.text().contains("資料記事") }
            activity.onBackPressedDispatcher.onBackPressed()
            screen.text("すべて")
            screen.find("資料キューが選択されたまま") {
                it.text() == "資料キュー" && it.config.getOrElse(SemanticsProperties.Selected) { false }
            }
            assertFalse(activity.onBackPressedDispatcher.hasEnabledCallbacks())
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidQueueFormTest {
    @Test
    fun keyboardDraftSurvivesRecreationAndQueueCreationReturnsToMembership() = withLibrary { store, _ ->
        store.subscribe(FeedDocument(address, "テスト配信元", null, emptyList()), null)
        Robolectric.buildActivity(MainActivity::class.java).setup().windowFocusChanged(true).use { controller ->
            val original = ComposeScreen(controller.get().window.decorView)
            original.tap("フィード")
            original.tapContaining("テスト配信元")
            original.tap("キューを設定")
            val first = original.dialogWith("キューがありません。")
            first.tap("キューを作成")
            original.dialogWith("キュー名").enterText("入力中のキュー")

            controller.recreate().windowFocusChanged(true)
            val screen = ComposeScreen(controller.get().window.decorView)
            val form = screen.dialogWith("キュー名")
            assertEquals("入力中のキュー", form.inputValue())
            form.tap("保存")
            val membership = screen.dialogWith("入力中のキュー")
            membership.tap("入力中のキュー")
            membership.tap("保存")
            screen.tap("入力中のキュー")
            screen.text("未読の記事はありません")
            screen.tapDescription("戻る")
            screen.text("フィード詳細")
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-w720dp-h360dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AndroidPreviewLayoutTest {
    @Test
    fun opensTheOriginalPageAndLetsTheUserChooseAnEmbeddedListInLandscape() {
        val embedded = """
            <script type="application/json">
              {"entries":[{"id":2,"title":"連載 2","url":"/serial/2"},{"id":1,"title":"連載 1","url":"/serial/1"}]}
            </script>
        """.trimIndent()
        val website = checkNotNull(websiteScopes(Jsoup.parse(html + embedded, address), address, null, null))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            var registered: FeedDocument? = null
            activity.setContent {
                MaterialTheme {
                    WebsiteScopePage(website, false, false, null, {}, { registered = it }, Modifier.fillMaxSize())
                }
            }
            val root = activity.window.decorView
            val screen = ComposeScreen(root, width = 720, height = 360)
            val button = screen.text("この範囲を登録")
            val preview = root.views().filterIsInstance<WebView>().single()
            assertTrue(button.boundsInRoot.left >= 360f && button.boundsInRoot.bottom <= 360f)
            assertEquals(address, shadowOf(preview).lastLoadedUrl)
            assertTrue(preview.settings.javaScriptEnabled)
            assertTrue(preview.settings.useWideViewPort)

            screen.tap("簡易プレビュー")
            screen.text("元ページを表示")
            assertTrue(root.views().filterIsInstance<WebView>().single().settings.blockNetworkLoads)

            screen.tap("元ページを表示")
            screen.text("簡易プレビュー")
            val live = root.views().filterIsInstance<WebView>().single()
            assertEquals(address, shadowOf(live).lastLoadedUrl)
            assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, live.settings.mixedContentMode)
            assertFalse(live.settings.allowFileAccess)

            screen.tap("ページから選ぶ")
            screen.text("プレビューで一覧の項目をタップ")
            live.webViewClient.onPageFinished(live, address)
            val item = JSONObject().put("text", JSONArray(listOf("連載 2"))).put("nearby", JSONArray(listOf("連載 1")))
            val tap = Uri.parse("qarry-preview://element/select").buildUpon()
                .appendQueryParameter("value", item.toString()).build()
            assertTrue(live.webViewClient.shouldOverrideUrlLoading(live, pickRequest(tap)))
            screen.text("連載 2")
            assertNull(registered)
            screen.tap("この範囲を登録")
            assertEquals(listOf("https://127.0.0.1:1/serial/2", "https://127.0.0.1:1/serial/1"),
                registered?.articles?.map { it.url })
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

private val address = "https://127.0.0.1:1/updates"

private val html = """
    <title>登録テスト</title><main id="updates">
      <article><a href="/posts/1">最初の記事</a></article>
      <article><a href="/posts/2">次の記事</a></article>
    </main>
""".trimIndent()

private fun withLibrary(block: (FeedStore, FeedLibrary) -> Unit) {
    val context = RuntimeEnvironment.getApplication()
    context.deleteDatabase("q-arry.db")
    val client = fixtureWebsiteClient(address) { html }
    FeedStore(context).use { block(it, FeedLibrary(it, client)) }
}
