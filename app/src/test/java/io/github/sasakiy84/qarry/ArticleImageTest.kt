package io.github.sasakiy84.qarry

import android.app.Application
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ArticleImageTest {
    @Test
    fun articleImageFallsBackToTheFeedImageThenThePlaceholderIfLoadingFails() {
        val ogUrl = "https://publisher.example/og.jpg"
        val feedUrl = "https://publisher.example/feed.jpg"
        val image = ArticleImage(ogUrl, feedUrl)
        assertEquals(ogUrl, image.url)
        image.markFailed(ogUrl)
        assertEquals(feedUrl, image.url)
        image.markFailed(feedUrl)
        assertNull(image.url)
        assertEquals(feedUrl, ArticleImage(null, feedUrl).url)
        assertEquals(feedUrl, ArticleImage("http://publisher.example/og.jpg", feedUrl).url)
    }

    @Test
    fun cacheOnlyKeepsStoredOgpAcrossLibraryRestartsAndSkipsUncachedPages() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val cachedUrl = "https://publisher.example/saved"
        val missingUrl = "https://publisher.example/missing"
        var requests = 0
        val client = fixtureWebsiteClient(cachedUrl) {
            requests++
            """<html><head><meta property="og:title" content="保存したタイトル"></head></html>"""
        }
        val offline = FeedClient { error("A cached-only preview attempted to connect") }
        FeedStore(context).use { store ->
            val library = FeedLibrary(store, client, context = context)
            assertFalse(library.previewCacheOnly.value)
            assertNull(library.cachedArticleMetadata(cachedUrl))
            assertEquals(0, requests)
            assertEquals("保存したタイトル", library.articleMetadata(cachedUrl)?.title)
            assertEquals("保存したタイトル", library.cachedArticleMetadata(cachedUrl)?.title)
            assertEquals("保存したタイトル", library.articleMetadata(cachedUrl)?.title)
            assertEquals(1, requests)
            library.setPreviewCacheOnly(true)

            val restarted = FeedLibrary(store, offline, context = context)
            assertTrue(restarted.previewCacheOnly.value)
            assertEquals("保存したタイトル", restarted.articleMetadata(cachedUrl)?.title)
            assertNull(restarted.articleMetadata(missingUrl))
        }
    }
}
