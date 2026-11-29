package io.github.sasakiy84.qarry

import android.annotation.SuppressLint
import android.database.sqlite.SQLiteException
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditWebsiteScopePage(
    library: FeedLibrary,
    feed: Subscription,
    saving: Boolean,
    onSavingChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var preview by remember { mutableStateOf<WebsiteScopes?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(feed.url, attempt) {
        error = null
        try {
            preview = library.inspectWebsite(feed.url)
        } catch (failure: FeedRequestException) {
            error = failure.message
        }
    }
    val website = preview
    val message = error
    when {
        website != null -> WebsiteScopePage(
            website = website,
            busy = saving,
            alreadySubscribed = true,
            error = message,
            onChangeUrl = onCancel,
            onRegister = { chosen ->
                if (!saving) {
                    onSavingChange(true)
                    error = null
                    scope.launch {
                        try {
                            if (library.updateWebsiteScope(feed.id, chosen)) onSaved()
                            else error = "フィードが見つかりませんでした。"
                        } catch (_: SQLiteException) {
                            error = "更新範囲を保存できませんでした。"
                        } finally {
                            onSavingChange(false)
                        }
                    }
                }
            },
            modifier = modifier,
            backLabel = "キャンセル",
        )
        message != null -> Box(modifier, contentAlignment = Alignment.Center) {
            EmptyState(message, null, action = { attempt++ }, actionLabel = "もう一度探す")
        }
        else -> Box(modifier, contentAlignment = Alignment.Center) { LoadingIndicator("監視範囲を探しています") }
    }
}

@Composable
internal fun WebsiteScopePage(
    website: WebsiteScopes,
    busy: Boolean,
    alreadySubscribed: Boolean,
    error: String?,
    onChangeUrl: () -> Unit,
    onRegister: (FeedDocument) -> Unit,
    modifier: Modifier = Modifier,
    backLabel: String = "URLを変更",
) {
    var selection by rememberSaveable(website.url) { mutableStateOf<String?>(null) }
    var picking by remember(website) { mutableStateOf(website.options.isEmpty()) }
    var tapped by remember(website) { mutableStateOf<WebsiteTap?>(null) }
    var pickedOptions by remember(website) { mutableStateOf<List<WebsiteScope>?>(null) }
    var simplified by remember(website) { mutableStateOf(false) }
    var selecting by remember(website) { mutableStateOf(true) }
    val options = if (picking) pickedOptions.orEmpty() else website.options
    val matchingIndex = options.indexOfFirst { it.selectionKey == selection }
    val missingSelection = selection != null && matchingIndex < 0
    val selectedIndex = matchingIndex.coerceAtLeast(0)
    val selected = options.getOrNull(selectedIndex)
    val encodedWatch = selected?.feed?.htmlWatch
    val watch = remember(encodedWatch) { encodedWatch?.let(::decodeWebsiteWatch) }
    val dataPath = remember(encodedWatch) { encodedWatch?.let(::decodeEmbeddedWatch)?.optString("path") }
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val optionsState = rememberLazyListState()
    val articlesState = key(selected?.selectionKey) { rememberLazyListState() }
    fun setPicking(enabled: Boolean) {
        picking = enabled
        selecting = true
        selection = null
        tapped = null
        pickedOptions = null
    }
    fun reportTap(target: WebsiteTap) {
        if (target == tapped) return
        selection = null
        pickedOptions = null
        tapped = target
    }
    LaunchedEffect(website, tapped) {
        val target = tapped ?: return@LaunchedEffect
        pickedOptions = withContext(Dispatchers.Default) {
            when (target) {
                is WebsiteTap.Simplified -> website.optionsForTap(target.id)
                is WebsiteTap.Live -> website.optionsForElement(target.element)
            }
        }
    }
    BackHandler {
        if (!busy) {
            if (picking && website.options.isNotEmpty()) setPicking(false) else onChangeUrl()
        }
    }
    val preview: @Composable (Modifier) -> Unit = { panel ->
        key(website, simplified) {
            if (!simplified) {
                LiveWebsitePreview(
                    url = website.url,
                    picking = picking && selecting && !busy,
                    articles = selected?.feed?.articles.orEmpty(),
                    revealSelection = !picking,
                    modifier = panel,
                ) { reportTap(WebsiteTap.Live(it)) }
            } else {
                WebsitePreview(website.html, selected?.highlightIds.orEmpty(), picking && !busy, panel) {
                    reportTap(WebsiteTap.Simplified(it))
                }
            }
        }
    }
    val controls: @Composable (Modifier) -> Unit = { panel ->
        Column(panel) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("登録する範囲", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                if (!picking || website.options.isNotEmpty()) {
                    TextButton(onClick = { setPicking(!picking) }, enabled = !busy) {
                        Text(if (picking) "自動候補に戻る" else "ページから選ぶ")
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (picking && !simplified) {
                    TextButton(onClick = { selecting = !selecting }, enabled = !busy) {
                        Text(if (selecting) "ページを操作" else "項目を選ぶ")
                    }
                }
                TextButton(onClick = {
                    simplified = !simplified
                    if (picking) {
                        selecting = true
                        selection = null
                        pickedOptions = null
                        tapped = null
                    }
                }, enabled = !busy) {
                    Text(if (simplified) "元ページを表示" else "簡易プレビュー")
                }
            }
            LazyRow(
                state = optionsState,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(options.indices.toList()) { index ->
                    val option = options[index]
                    FilterChip(
                        selected = !missingSelection && index == selectedIndex,
                        onClick = { selection = option.selectionKey },
                        enabled = !busy,
                        label = {
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    option.label, Modifier.weight(1f, fill = false),
                                    maxLines = if (largeText) 2 else 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text("${option.feed.articles.size}件", maxLines = 1)
                            }
                        },
                        modifier = Modifier.widthIn(max = 235.dp),
                    )
                }
            }
            key(selectedIndex) {
                LazyColumn(Modifier.weight(1f), state = articlesState, contentPadding = PaddingValues(horizontal = 20.dp)) {
                    if (selected == null) item {
                        Text(
                            when {
                                !selecting && !simplified -> "項目を選ぶには選択モードに切り替えてください"
                                tapped == null -> "プレビューで一覧の項目をタップ"
                                pickedOptions == null -> "候補を探しています"
                                else -> "一覧を見つけられませんでした。別の項目をタップしてください。"
                            },
                            Modifier.padding(vertical = 12.dp).announceStatus(),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    selected?.feed?.htmlItemSelector?.let { selector ->
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    if (dataPath == null) "クエリパス（CSSセレクター）" else "クエリパス（ページ内データ）",
                                    Modifier.semantics { heading() },
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                if (watch?.table != null) watch.heading?.let { heading ->
                                    Text("見出し「${heading.text}」から表を特定", style = MaterialTheme.typography.bodySmall)
                                }
                                SelectionContainer {
                                    Text(
                                        dataPath ?: selector,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (dataPath != null && selected.feed.articles.all { it.url == website.url }) {
                                    Text("項目を開くと監視ページに移動します", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                    items(selected?.feed?.articles.orEmpty(), key = { it.key }) { article ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Text(
                                article.title ?: article.url.orEmpty(),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            articleTimestampLabel(article.updatedAt, article.publishedTime, discoveredAt = selected?.feed?.observedAt)
                                ?.let { date -> Text(date, style = MaterialTheme.typography.labelSmall) }
                            article.body?.let { description ->
                                Text(
                                    description, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
            (error ?: "前に選んだ範囲が見つかりません。範囲を選び直してください。".takeIf { missingSelection })?.let {
                Text(it, Modifier.padding(horizontal = 20.dp).announceStatus(), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onChangeUrl, enabled = !busy) { Text(backLabel) }
                Button(
                    onClick = { selected?.let { onRegister(it.feed) } },
                    enabled = selected != null && !busy && !missingSelection,
                ) {
                    Text(if (alreadySubscribed) "更新範囲を変更" else "この範囲を登録")
                }
            }
        }
    }
    BoxWithConstraints(modifier) {
        if (maxHeight < 440.dp && maxWidth >= 560.dp) {
            Row(Modifier.fillMaxSize()) {
                preview(Modifier.weight(1f).fillMaxHeight())
                VerticalDivider()
                controls(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            val previewWeight = when {
                maxHeight < 440.dp -> 0.35f
                largeText -> 0.5f
                else -> 1f
            }
            Column(Modifier.fillMaxSize()) {
                preview(Modifier.fillMaxWidth().weight(previewWeight))
                HorizontalDivider()
                controls(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

private val WebsiteScope.selectionKey: String get() = "$label\u0000${feed.htmlItemSelector}"

private sealed interface WebsiteTap {
    data class Simplified(val id: Int) : WebsiteTap
    data class Live(val element: WebsiteElement) : WebsiteTap
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebsitePreview(
    html: String, highlightIds: List<Int>, picking: Boolean, modifier: Modifier, onTap: (Int) -> Unit,
) {
    var ready by remember(html) { mutableStateOf(false) }
    val allowPicking by rememberUpdatedState(picking)
    val reportTap by rememberUpdatedState(onTap)
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                // The native list below exposes the selected articles in reading order.
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                isFocusableInTouchMode = false
                isFocusable = false
                settings.apply {
                    // The preview contains sanitized, local HTML. JavaScript only updates the selection.
                    javaScriptEnabled = true
                    blockNetworkLoads = true
                    allowFileAccess = false
                    allowContentAccess = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val uri = request.url
                        if (allowPicking && request.isForMainFrame && uri.scheme == "qarry-preview" && uri.host == "item") {
                            uri.pathSegments.singleOrNull()?.toIntOrNull()?.let(reportTap)
                        }
                        return true
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        ready = true
                    }
                }
                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        },
        modifier = modifier.then(if (picking) Modifier else Modifier.semantics { hideFromAccessibility() }),
        onRelease = { it.destroy() },
        update = { view ->
            view.importantForAccessibility = if (picking) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            view.isFocusable = picking
            val previewState = picking to highlightIds
            if (ready && view.tag != previewState) {
                view.tag = previewState
                view.evaluateJavascript(
                    """
                    (() => {
                      const ids = new Set(${highlightIds.joinToString(prefix = "[", postfix = "]")});
                      const entering = $picking && !document.body.classList.contains('qarry-picking');
                      document.body.classList.toggle('qarry-picking', $picking);
                      document.querySelectorAll('[$SCOPE_MARKER]').forEach(item => {
                        item.classList.toggle('qarry-selected', ids.has(Number(item.getAttribute('$SCOPE_MARKER'))));
                      });
                      const pick = (event) => {
                        if (!$picking) return;
                        const item = event.target.closest('[$SCOPE_MARKER]');
                        if (!item) return;
                        event.preventDefault();
                        window.location.href = 'qarry-preview://item/' + item.getAttribute('$SCOPE_MARKER');
                      };
                      document.onclick = pick;
                      document.onkeydown = event => {
                        if (event.key === 'Enter' || event.key === ' ') pick(event);
                      };
                      document.querySelectorAll('a[$SCOPE_MARKER], tr[$SCOPE_MARKER]').forEach(item => {
                        if ($picking) {
                          item.tabIndex = 0;
                          if (item.tagName === 'A') item.setAttribute('role', 'button');
                        } else {
                          item.removeAttribute('tabindex');
                          item.removeAttribute('role');
                        }
                      });
                      document.querySelector('.qarry-selected')?.scrollIntoView({block: 'start'});
                      if (entering && ids.size === 0) document.querySelector('.qarry-embedded')?.scrollIntoView();
                    })();
                    """.trimIndent(),
                    null,
                )
            }
        },
    )
}
