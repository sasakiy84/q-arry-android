package io.github.sasakiy84.qarry

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LiveWebsitePreview(
    url: String,
    picking: Boolean,
    articles: List<FeedArticle>,
    revealSelection: Boolean,
    modifier: Modifier,
    onTap: (WebsiteElement) -> Unit,
) {
    val context = LocalContext.current
    val pickerScript = remember(context) { context.assets.open("website-scope-picker.js").bufferedReader().use { it.readText() } }
    var loaded by remember(url) { mutableIntStateOf(0) }
    var loading by remember(url) { mutableStateOf(true) }
    var failed by remember(url) { mutableStateOf(false) }
    val allowPicking by rememberUpdatedState(picking)
    val reportTap by rememberUpdatedState(onTap)
    val page = remember(url) { Uri.parse(url) }
    val targets = remember(url, articles) {
        JSONArray(articles.take(80).map { article ->
            JSONObject().put("title", article.title.orEmpty())
                .put("href", article.url?.takeUnless { it == url } ?: JSONObject.NULL)
        })
    }
    Box(modifier) {
        AndroidView(
            factory = { viewContext ->
                WebView(viewContext).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        domStorageEnabled = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        allowFileAccess = false
                        allowContentAccess = false
                    }
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val address = request.url
                            if (address.scheme == "qarry-preview") {
                                if (request.isForMainFrame && allowPicking && page.sameSite(Uri.parse(view.url.orEmpty()))) {
                                    websiteElementFromAddress(address)?.let(reportTap)
                                }
                                return true
                            }
                            return address.scheme != "https" || (request.isForMainFrame && !page.sameSite(address))
                        }

                        override fun onPageStarted(view: WebView, address: String, favicon: Bitmap?) {
                            if (!page.sameSite(Uri.parse(address))) {
                                view.stopLoading()
                                failed = true
                            } else {
                                failed = false
                                loading = true
                            }
                            view.tag = null
                        }

                        override fun onPageFinished(view: WebView, address: String) {
                            if (page.sameSite(Uri.parse(address))) {
                                loaded++
                                loading = false
                            }
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) failed = true
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            if (request.isForMainFrame) failed = true
                        }
                    }
                    loadUrl(url)
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.destroy() },
            update = { view ->
                val command = "$loaded:$picking:$revealSelection:$targets"
                if (!loading && loaded > 0 && !failed && view.tag != command) {
                    view.tag = command
                    view.evaluateJavascript("($pickerScript)($picking,$targets,$revealSelection);", null)
                }
            },
        )
        if (failed) {
            Text("元ページを読み込めませんでした。", Modifier.align(Alignment.Center).announceStatus())
        } else if (loading) {
            Text("元ページを読み込んでいます", Modifier.align(Alignment.Center).announceStatus())
        }
    }
}

private fun Uri.sameSite(other: Uri): Boolean =
    other.scheme == "https" && host == other.host && effectivePort == other.effectivePort && other.userInfo == null

private val Uri.effectivePort: Int get() = if (port == -1) 443 else port

internal fun websiteElementFromAddress(uri: Uri): WebsiteElement? {
    if (uri.scheme != "qarry-preview" || uri.host != "element" || uri.path != "/select") return null
    val encoded = uri.getQueryParameter("value")?.takeIf { it.length <= 16_000 } ?: return null
    val payload = try {
        JSONObject(encoded)
    } catch (_: JSONException) {
        return null
    }
    fun texts(field: String): List<String> {
        val values = payload.optJSONArray(field) ?: return emptyList()
        return (0 until minOf(values.length(), 16)).mapNotNull { index ->
            (values.opt(index) as? String)?.trim()?.take(140)?.takeIf(String::isNotEmpty)
        }
    }
    val href = httpsUrl(payload.optString("href"))
    val text = texts("text")
    if (text.isEmpty() && href == null) return null
    return WebsiteElement(href, text, texts("nearby"))
}
