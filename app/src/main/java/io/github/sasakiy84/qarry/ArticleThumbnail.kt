package io.github.sasakiy84.qarry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import okhttp3.Call
import java.io.IOException

@Composable
internal fun rememberArticleMetadata(articleUrl: String?, fetchIfMissing: Boolean = true): ArticleMetadata? {
    val library = LocalContext.current.feedLibrary()
    val pageUrl = remember(articleUrl) { httpsUrl(articleUrl) }
    val cacheOnly by library.previewCacheOnly.collectAsStateWithLifecycle()
    val canFetch = fetchIfMissing && !cacheOnly
    var metadata by remember(library, pageUrl) {
        mutableStateOf(pageUrl?.let(library::cachedArticleMetadata))
    }
    if (pageUrl != null) {
        LaunchedEffect(library, pageUrl, canFetch) {
            metadata = library.articleMetadata(pageUrl, fetchIfMissing = canFetch)
        }
    }
    return metadata
}

@Stable
internal class ArticleImage(preferredUrl: String?, fallbackUrl: String?, val cacheOnly: Boolean = false) {
    private val preferred = httpsUrl(preferredUrl)
    private val fallback = httpsUrl(fallbackUrl)?.takeUnless { it == preferred }
    private var preferredFailed by mutableStateOf(false)
    private var fallbackFailed by mutableStateOf(false)

    val url: String?
        get() = preferred?.takeUnless { preferredFailed } ?: fallback?.takeUnless { fallbackFailed }

    fun markFailed(url: String) {
        when (url) {
            preferred -> preferredFailed = true
            fallback -> fallbackFailed = true
        }
    }
}

@Composable
internal fun rememberArticleImage(preferredUrl: String?, fallbackUrl: String?): ArticleImage {
    val cacheOnly by LocalContext.current.feedLibrary().previewCacheOnly.collectAsStateWithLifecycle()
    return remember(preferredUrl, fallbackUrl, cacheOnly) { ArticleImage(preferredUrl, fallbackUrl, cacheOnly) }
}

internal fun ImageLoader.cachedThumbnailsOnly(): ImageLoader = newBuilder()
    .respectCacheHeaders(false)
    .networkCachePolicy(CachePolicy.DISABLED)
    .networkObserverEnabled(false)
    .callFactory { Call.Factory { throw IOException("No cached thumbnail") } }
    .build()

@Composable
internal fun ArticleThumbnail(image: ArticleImage, modifier: Modifier = Modifier) {
    val imageUrl = image.url
    var imageLoaded by remember(image, imageUrl) { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(1.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageLoaded) {
            Icon(
                painterResource(R.drawable.ic_articles),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (imageUrl != null) {
            val context = LocalContext.current
            val loader = if (image.cacheOnly) (context.applicationContext as QarryApplication).cachedThumbnailLoader
                else context.imageLoader
            AsyncImage(
                model = imageUrl,
                imageLoader = loader,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
                onSuccess = { imageLoaded = true },
                onError = { image.markFailed(imageUrl) },
            )
        }
    }
}
