package com.astryx.book.ui.screens
import com.astryx.book.utils.pageScript
import androidx.compose.runtime.rememberCoroutineScope
import com.astryx.book.utils.cannotReachPage
import com.astryx.book.ui.components.ConnectionErrorScreen
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import com.astryx.book.notifications.AppVisibility
import com.astryx.book.notifications.Posting
import com.astryx.book.notifications.rememberPostingStart
import com.eepiemi.materialbook.R
import com.eepiemi.materialbook.utils.DESKTOP_USER_AGENT
import com.astryx.book.utils.FullscreenController
import com.astryx.book.utils.MessagesLayerRoute
import com.astryx.book.utils.ShareMediaQueue
import com.astryx.book.utils.MusicCommand
import com.astryx.book.NativeShareController
import com.astryx.book.utils.StoryMusic
import com.astryx.book.utils.dragPage
import com.astryx.book.utils.ShareTarget
import com.astryx.book.utils.StoryBackgrounds
import com.eepiemi.materialbook.utils.PageStarts
import com.eepiemi.materialbook.utils.appWebViewParams
import com.astryx.book.utils.deadWebViewUrl
import com.astryx.book.utils.hardenWebView
import com.astryx.book.utils.isDesktopMessagesUrl
import com.astryx.book.utils.isReelCreatePage
import com.astryx.book.utils.OWN_STORY_URL
import com.astryx.book.utils.isStoriesPage
import com.astryx.book.utils.isStoryCreatePage
import com.astryx.book.utils.jsBridge.LayerBridge
import com.eepiemi.materialbook.utils.jsBridge.MaterialYouBridge
import com.eepiemi.materialbook.utils.jsBridge.MaterialbookSettings
import com.astryx.book.utils.jsBridge.PageBridges
import com.astryx.book.utils.jsBridge.PipBridge
import com.astryx.book.utils.jsBridge.ScreenBridge
import com.eepiemi.materialbook.utils.jsBridge.ThemeChange
import com.eepiemi.materialbook.utils.jsBridge.installClipboardBridge
import com.eepiemi.materialbook.utils.jsBridge.installDownloadBridge
import com.astryx.book.utils.jsBridge.installPageBridges
import com.astryx.book.utils.StoryReplyTap
import com.astryx.book.utils.tapPage
import com.astryx.book.utils.jsBridge.installShareMediaBridge
import com.astryx.book.utils.messagesLayerExit
import com.astryx.book.utils.messagesLayerRoute
import com.multiplatform.webview.request.RequestInterceptor
import com.multiplatform.webview.request.WebRequest
import com.multiplatform.webview.request.WebRequestInterceptResult
import com.multiplatform.webview.web.LoadingState
import com.multiplatform.webview.web.WebView
import com.multiplatform.webview.web.WebViewNavigator
import com.multiplatform.webview.web.WebViewState
import com.multiplatform.webview.web.rememberWebViewNavigator
import com.multiplatform.webview.web.rememberWebViewState
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Messages in desktop mode: the desktop Messages page in its own WebView, drawn over the
 * main one. The main view keeps its mobile page (and scroll position) underneath, so
 * closing the layer goes straight back to where the user was.
 *
 * - Facebook pages opened from a chat (a profile, a post) open in the layer too.
 * - Going to one of Facebook's sections (Home, Friends, the Reels tab, ...) from the desktop
 *   page, or opening a reel shared in a chat, closes the layer and shows it in the main view, on
 *   the mobile site ([onLeave], with the layer's page it left from).
 * - Back steps through the layer's own history (a profile back to the chat, a conversation back
 *   to the chat list), then closes the layer.
 * - Non-Facebook links go to [onExternalUrl], as in the main view.
 * - If the page's renderer process is lost, [onRendererGone] gets the page it was showing, to
 *   open a new layer there (by default the layer closes).
 */
/** The page PiP acts on (see MaterialbookWebView): the Messages layer's while it's open. */
class PipTarget(val navigator: WebViewNavigator, val state: WebViewState, val pageStarts: PageStarts)

@Composable
fun MessagesLayer(
    url: String,
    userScripts: String?,
    fullscreen: FullscreenController,
    isFullscreen: Boolean,
    modifier: Modifier = Modifier,
    background: Color,
    primaryColor: Int,
    onPrimaryColor: Int,
    onClose: () -> Unit,
    onExternalUrl: (String) -> Unit,
    pipEnabled: Boolean = false,
    hidden: Boolean = false,
    onPipTarget: (PipTarget?) -> Unit = {},
    onVideoPlayingChanged: (Boolean, Int, Int) -> Unit = { _, _, _ -> },
    onPipHandoffEvent: (event: String, data: String) -> Unit = { _, _ -> },
    onPipVideoGone: () -> Unit = {},
    trackVideoPlaying: Boolean = false,
    onScreenVideoPlayingChanged: (Boolean) -> Unit = {},
    onLeave: (mainUrl: String?, fromUrl: String?) -> Unit = { _, _ -> onClose() },
    onOpenSettings: () -> Unit = {},
    onThemeColor: (Color) -> Unit = {},
    textZoom: Int = 100,
    linkToSend: String? = null,
    onLinkToSendDone: () -> Unit = {},
    onRendererGone: (pageUrl: String?) -> Unit = { onClose() },
    onStoryPosting: (posting: Boolean, failed: Boolean) -> Unit = { _, _ -> },
    onHide: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val currentOnExternalUrl by rememberUpdatedState(onExternalUrl)
    val currentOnLeave by rememberUpdatedState(onLeave)
    val currentOnOpenSettings by rememberUpdatedState(onOpenSettings)
    val currentOnThemeColor by rememberUpdatedState(onThemeColor)
    val currentOnRendererGone by rememberUpdatedState(onRendererGone)
    val currentOnClose by rememberUpdatedState(onClose)

    // The user agent is applied by the library when it creates the WebView, before the
    // first load (setting it is idempotent, so doing it on every composition is fine).
    val layerPageStarts = remember { PageStarts() }
    val state = rememberWebViewState(url).also {
        it.webSettings.customUserAgentString = DESKTOP_USER_AGENT
    }
    // Opened for a reel share: the desktop reels page (where the reel creator opens) stays in
    // the layer instead of leaving for the main view's Reels tab.
    val reelShare = isReelCreatePage(url)
    // Opened for a story share: Facebook's stories page, where Share moves to, shows the new story
    // (open_own_story.js) once nothing is left to share, instead of closing the layer.
    val storyShare = isStoryCreatePage(url)
    // Opened for the user's own stories (a tap on "Your story is posted"): Facebook's stories page
    // stays in the layer and open_own_story.js opens them, as after a story share.
    val ownStory = url == OWN_STORY_URL
    // That page reached: Back then closes the layer, to the feed (stepping back would go to the
    // creator).
    var showSharedStory by remember { mutableStateOf(false) }
    // Share to story pressed and the story not posted yet (story_posting.js): the creator goes out
    // of sight ([onHide]) and goes on posting in the background, with a notification meanwhile
    // (Posting), as the Facebook app does.
    var storyPosting by remember { mutableStateOf(false) }
    // Its story failed to post: kept, out of sight, for another try.
    var storyFailed by remember { mutableStateOf(false) }
    val currentOnStoryPosting by rememberUpdatedState(onStoryPosting)
    val currentOnHide by rememberUpdatedState(onHide)
    val currentHidden by rememberUpdatedState(hidden)
    val postingStart = rememberPostingStart(Posting.Kind.STORY)
    fun startStoryPosting() {
        if (storyPosting) return
        storyPosting = true
        storyFailed = false
        currentOnStoryPosting(true, false)
        postingStart()
        currentOnHide()
    }
    // Said in a notification when the user can't see it: the creator out of sight, or the app.
    fun endStoryPosting(outcome: Posting.Outcome) {
        if (!storyPosting) return
        storyPosting = false
        storyFailed = outcome == Posting.Outcome.FAILED
        currentOnStoryPosting(false, storyFailed)
        val seen = !currentHidden && AppVisibility.onScreen
        Posting.ended(context, Posting.Kind.STORY, outcome, notify = outcome == Posting.Outcome.INTERRUPTED || !seen)
    }
    // The last chat the layer showed, for [onLeave]: a reel opened from it goes back there on
    // Back. Only Messages pages count: a reel shared in a chat comes as Facebook's share link
    // (/share/r/...), which redirects to the reel; kept as the page to go back to, Back opened the
    // link again and so the reel, on every press (seen on a Galaxy A56).
    var pageUrl by remember { mutableStateOf(url.takeIf { isDesktopMessagesUrl(it) }) }
    val navigator = rememberWebViewNavigator(
        requestInterceptor = object : RequestInterceptor {
            override fun onInterceptUrlRequest(
                request: WebRequest,
                navigator: WebViewNavigator
            ): WebRequestInterceptResult =
                when (val route = layerRoute(request.url, request.isForMainFrame, reelShare, ownStory)) {
                    MessagesLayerRoute.Allow -> {
                        if (request.isForMainFrame && isDesktopMessagesUrl(request.url)) pageUrl = request.url
                        WebRequestInterceptResult.Allow
                    }
                    is MessagesLayerRoute.Remap -> {
                        navigator.loadUrl(route.url)
                        WebRequestInterceptResult.Reject
                    }
                    is MessagesLayerRoute.External -> {
                        currentOnExternalUrl(route.url)
                        WebRequestInterceptResult.Reject
                    }
                    is MessagesLayerRoute.Leave -> {
                        currentOnLeave(route.mainUrl, pageUrl)
                        WebRequestInterceptResult.Reject
                    }
                }
        }
    )

    // Composed after the main view's handlers, so it gets Back first; disabled while a
    // video is fullscreen, so Back leaves fullscreen through the main view's handler, and under the
    // native share screen (a story staged for its music picker), whose Back is the screen's.
    val backScope = rememberCoroutineScope()
    BackHandler(enabled = !isFullscreen && !hidden && NativeShareController.current == null) {
        // Shown again while it posts (its notification, Create story): out of sight again.
        if (storyPosting) {
            onHide()
            return@BackHandler
        }
        if (showSharedStory) {
            onClose()
            return@BackHandler
        }
        // As the desktop site does at phone width (messages_layer_nav.js __astryxLayerBack): a
        // photo or an open popup closes, a chat goes back to the chat list (its own Back button), the chat list
        // closes the layer. Stepping back a page instead left the chat for "No chats selected"
        // (seen on a Galaxy A56). Anything else steps back a page.
        // Without an answer in time (askPageForBack) it steps back a page, as for "page": Back did
        // nothing while the layer's page was busy or its scripts hadn't run yet.
        askPageForBack(backScope, state, navigator, LAYER_BACK_JS) { done ->
            when (done) {
                "photo", "popup", "chat" -> Unit
                "list" -> currentOnClose()
                else -> {
                    // Asked of the WebView itself: opening a conversation is an in-page
                    // navigation, which navigator.canGoBack doesn't always pick up.
                    val canGoBack = runCatching { state.nativeWebView.canGoBack() }.getOrDefault(false)
                    if (canGoBack) navigator.navigateBack() else currentOnClose()
                }
            }
        }
    }

    // Kept out of sight behind a reel it left for (MessagesLayerState.hidden): the page stays as it
    // is, under the main view, and takes no touches.
    // Out of sight, it steps back to the chat: the site had already moved on to the reel (or its
    // share link) in the layer before the reel left for the main view.
    LaunchedEffect(hidden) {
        val webView = runCatching { state.nativeWebView }.getOrNull() ?: return@LaunchedEffect
        webView.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        // A story creator stays where it is: it's posting, or its story failed to.
        if (!hidden || storyPosting || storyFailed) return@LaunchedEffect
        // The page's own history: the site moves in-page (pushState), which WebView's doesn't
        // always count.
        navigator.evaluateJavaScript(STEP_BACK_TO_CHAT_JS) {}
    }

    // Text size (Settings), when it changes while the layer is open. Not on the story or reel
    // creator: its desktop layout is fitted to the screen, and larger text overflows it.
    val layerTextZoom = if (isStoryCreatePage(url) || isReelCreatePage(url)) 100 else textZoom
    LaunchedEffect(layerTextZoom) {
        runCatching { state.nativeWebView }.getOrNull()?.settings?.textZoom = layerTextZoom
    }

    // Same page scripts as the main view (download hook, theme, ...).
    val loadingState = state.loadingState
    // Next to loadingState in the effects below: see PageStarts.
    val pageStarts = layerPageStarts.count
    LaunchedEffect(loadingState, pageStarts, userScripts) {
        if (loadingState is LoadingState.Finished && userScripts != null) {
            // Marks the page as the layer's for the scripts that differ there (pinch_to_zoom.js).
            navigator.evaluateJavaScript("window.__astryxMessagesLayer = true;\n$userScripts") {}
        }
    }

    // A story share (ShareMedia): the desktop story creator takes the shared files one at a time,
    // laid out like the Facebook app's story editor (story_layout.js). A reel share: the reels
    // page's Create reel takes the shared video. A story prepared on the native share screen: the
    // creator loads meanwhile and takes the files once they come (ShareMediaQueue.version).
    LaunchedEffect(loadingState, pageStarts, ShareMediaQueue.version) {
        if (loadingState !is LoadingState.Finished) return@LaunchedEffect
        val page = state.lastLoadedUrl
        if (isStoryCreatePage(page)) {
            // viewport_meta.js first: story_layout.js sets the page's viewport through it.
            val scripts = listOf(R.raw.viewport_meta, R.raw.story_layout, R.raw.story_posting)
                .joinToString("\n") { resources.pageScript(it) }
            val done = JSONObject.quote(resources.getString(R.string.story_panel_done))
            navigator.evaluateJavaScript("window.__astryxStoryDone = $done;\n$scripts") {}
        }
        val target = when {
            isStoryCreatePage(page) && (ShareMediaQueue.pending(ShareTarget.STORY) || ShareMediaQueue.pressOnly != null) -> ShareTarget.STORY
            reelShare && isReelCreatePage(page) && ShareMediaQueue.pending(ShareTarget.REEL) -> ShareTarget.REEL
            else -> null
        }
        target?.let { navigator.evaluateJavaScript(shareMediaScript(resources, it)) {} }
    }

    // The native share screen's music picker (StoryMusic): its calls run on the story creator's page,
    // and the clip start's drags are real finger drags on this WebView.
    LaunchedEffect(Unit) {
        StoryMusic.commands.collect { command ->
            when (command) {
                // The page focused first: Facebook's search box takes typed text only in a focused page.
                is MusicCommand.Eval -> command.result.complete(
                    if (isStoryCreatePage(state.lastLoadedUrl)) {
                        if (command.focus) runCatching { state.nativeWebView.requestFocus() }
                        navigator.evaluated(command.script)
                    } else null
                )
                is MusicCommand.Drag -> {
                    val webView = runCatching { state.nativeWebView }.getOrNull()
                    if (webView == null) command.done.complete(Unit)
                    else dragPage(webView, command.fromX, command.toX, command.y, command.viewport) { command.done.complete(Unit) }
                }
            }
        }
    }

    // The desktop site's in-page navigation, for leaving to a section (see messagesLayerExit), each
    // chat's unsent message kept (chat_box.js), its popups kept open past their search box's focus
    // (layer_popups.js), the post Edit photos was pressed for found and its Edit post opened
    // (find_edited_post.js), and
    // its photo and stories viewers laid out for a phone (layer_photo_viewer.js, layer_story_viewer.js).
    LaunchedEffect(loadingState, pageStarts) {
        if (loadingState is LoadingState.Finished) {
            val script = listOf(R.raw.messages_layer_nav, R.raw.chat_box, R.raw.layer_popups, R.raw.layer_photo_viewer,
                R.raw.layer_story_viewer, R.raw.find_edited_post).joinToString("\n") { id ->
                resources.pageScript(id)
            }
            navigator.evaluateJavaScript(script) {}
            // The page's focus, as a tap on it gives: chat_box.js puts a chat's unsent message back
            // only into a focused page (the browser's insertText).
            runCatching { state.nativeWebView.requestFocus() }
        }
    }

    // After Share to story: the user's own stories, new one included, on Facebook's stories page.
    // The page may draw its Your story card a moment after it moves there: tried for up to 5 s, then
    // the layer closes as it would without this.
    LaunchedEffect(ownStory, loadingState) {
        if (ownStory && loadingState is LoadingState.Finished) showSharedStory = true
    }
    LaunchedEffect(showSharedStory) {
        if (!showSharedStory) return@LaunchedEffect
        val script = resources.pageScript(R.raw.open_own_story)
        repeat(SHARED_STORY_TRIES) {
            if (navigator.evaluated(script).contains("opened")) return@LaunchedEffect
            delay(SHARED_STORY_RETRY_MS)
        }
        currentOnLeave(null, pageUrl)
    }
    // The creator gone while its story was posting (the app closed, a lost renderer): so was the upload.
    DisposableEffect(Unit) {
        onDispose { endStoryPosting(Posting.Outcome.INTERRUPTED) }
    }

    // A post sent with Send as a message: the chat the user opens from the chat list gets the post's
    // link in its message box (put_link_in_chat.js, which watches the page for the box), for the user
    // to send. Asked again every moment until it's there, to drop the banner (and to start the
    // watcher on a page that loads anew). The post dropped (the banner's close), the watcher stops.
    val currentOnLinkToSendDone by rememberUpdatedState(onLinkToSendDone)
    LaunchedEffect(linkToSend, loadingState is LoadingState.Finished) {
        val link = linkToSend ?: return@LaunchedEffect
        if (loadingState !is LoadingState.Finished) return@LaunchedEffect
        val script = "window.__astryxLinkToSend = ${JSONObject.quote(link)};\n" +
            resources.pageScript(R.raw.put_link_in_chat)
        Log.d("Astryxbook", "Link to send: waiting for a chat")
        var placed = false
        try {
            while (true) {
                if (navigator.evaluated(script).contains("placed")) {
                    placed = true
                    Log.d("Astryxbook", "Link to send: in the chat's message box")
                    currentOnLinkToSendDone()
                    return@LaunchedEffect
                }
                delay(LINK_TO_SEND_RETRY_MS)
            }
        } finally {
            if (!placed) navigator.evaluateJavaScript("window.__astryxLinkToSend = null; 1") {}
        }
    }

    // PiP for videos in the layer (a shared reel, a video in a chat): the same detector as the
    // main view reports them (AstryxPage, or PipBridge on old WebViews), and while the layer is open PiP acts on its
    // page. When it closes, its videos are gone: say so, or leaving the app afterwards would
    // still count as "video playing".
    LaunchedEffect(loadingState, pageStarts, pipEnabled) {
        if (loadingState is LoadingState.Finished && pipEnabled) {
            val detector = resources.pageScript(R.raw.pip_video_detector)
            navigator.evaluateJavaScript(detector) {}
        }
    }
    // "Keep screen on: while a video plays" (see MaterialbookWebView).
    val currentOnScreenVideoPlayingChanged by rememberUpdatedState(onScreenVideoPlayingChanged)
    LaunchedEffect(loadingState, pageStarts, trackVideoPlaying) {
        if (loadingState is LoadingState.Loading) currentOnScreenVideoPlayingChanged(false)
        if (loadingState is LoadingState.Finished && trackVideoPlaying) {
            val script = resources.pageScript(R.raw.video_playing)
            navigator.evaluateJavaScript(script) {}
        }
    }

    val currentOnPipTarget by rememberUpdatedState(onPipTarget)
    val currentOnVideoPlayingChanged by rememberUpdatedState(onVideoPlayingChanged)
    DisposableEffect(navigator, state) {
        currentOnPipTarget(PipTarget(navigator, state, layerPageStarts))
        onDispose {
            currentOnPipTarget(null)
            currentOnVideoPlayingChanged(false, 0, 0)
            currentOnScreenVideoPlayingChanged(false)
        }
    }

    // Out of sight, it also goes under the main view, which then gets the taps: on top, even with
    // its WebView invisible, it would take them.
    Box(modifier = modifier.zIndex(if (hidden) -1F else 1F).background(if (hidden) Color.Transparent else background)) {
        WebView(
            modifier = Modifier.fillMaxSize(),
            state = state,
            navigator = navigator,
            // The WebView can't be used once its renderer is gone (see RendererGoneClient):
            // the caller replaces the layer, and onDispose below destroys this one.
            platformWebViewParams = appWebViewParams(fullscreen, layerPageStarts, onRendererGone = { dead ->
                currentOnRendererGone(deadWebViewUrl(dead) ?: state.lastLoadedUrl)
            }),
            captureBackPresses = false,
            // The layer is gone for good once closed: free its WebView (and its page).
            onDispose = { webView -> webView.destroy() },
            onCreated = { webView ->
                hardenWebView(state, webView)
                // A story share: the creator's text-story backgrounds aren't loaded (StoryBackgrounds).
                if (storyShare && (ShareMediaQueue.pending(ShareTarget.STORY) || ShareMediaQueue.preparing(ShareTarget.STORY))) {
                    StoryBackgrounds.skipIn(webView)
                }
                state.webSettings.androidWebSettings.textZoom = layerTextZoom
                // The story and reel creators (a story or reel share) are laid out for a desktop window:
                // at phone width their preview is off screen. Lay them out wide and fit them to the screen.
                if (isStoryCreatePage(url) || isReelCreatePage(url)) {
                    state.webSettings.androidWebSettings.useWideViewPort = true
                    webView.settings.loadWithOverviewMode = true
                }
                // Pinch to zoom, as in the main view: the desktop photo viewer shows a photo sent in a
                // chat small at phone width and has no zoom of its own for fingers (seen on a Galaxy
                // A56). Not in the creators, whose editors follow finger drags.
                if (!isStoryCreatePage(url) && !isReelCreatePage(url)) {
                    webView.settings.setSupportZoom(true)
                    webView.settings.builtInZoomControls = true
                    webView.settings.displayZoomControls = false
                }
                CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false)
                state.webSettings.apply {
                    isJavaScriptEnabled = true
                    androidWebSettings.apply {
                        domStorageEnabled = true
                        hideDefaultVideoPoster = true
                        mediaPlaybackRequiresUserGesture = false
                    }
                }
                webView.apply {
                    installDownloadBridge(this, context)
                    installClipboardBridge(this, context)
                    installShareMediaBridge(this, context)
                    addJavascriptInterface(MaterialYouBridge({ primaryColor }, { onPrimaryColor }), "MaterialYouBridge")
                    installPageBridges(
                        this,
                        PageBridges(
                            // The gear scripts.js adds to the desktop header opens the app's Settings.
                            settings = MaterialbookSettings { currentOnOpenSettings() },
                            // The page's theme-color (scripts.js), for the system bars over the layer.
                            theme = ThemeChange { currentOnThemeColor(Color(it)) },
                            pip = PipBridge(
                                { playing, width, height -> currentOnVideoPlayingChanged(playing, width, height) },
                                onPipHandoffEvent,
                                onPipVideoGone
                            ),
                            screen = ScreenBridge { currentOnScreenVideoPlayingChanged(it) },
                            layer = LayerBridge { newUrl ->
                                val exit = messagesLayerExit(newUrl)?.takeUnless { reelShare && isReelCreatePage(newUrl) }
                                ContextCompat.getMainExecutor(context).execute {
                                    if (ownStory && isStoriesPage(newUrl)) {
                                        showSharedStory = true
                                        return@execute
                                    }
                                    // After Share to story Facebook moves on to its stories page.
                                    val posted = storyShare && isStoriesPage(newUrl)
                                    if (posted) endStoryPosting(Posting.Outcome.POSTED)
                                    // Once only: the viewer may come back to the page when it ends.
                                    // Posted out of sight: the user has moved on, the layer closes.
                                    if (exit != null && posted && !showSharedStory && !ShareMediaQueue.pending(ShareTarget.STORY)) {
                                        if (currentHidden) currentOnClose() else showSharedStory = true
                                    } else if (exit != null) currentOnLeave(exit.mainUrl, pageUrl)
                                    else if (isDesktopMessagesUrl(newUrl)) pageUrl = newUrl
                                }
                            },
                            // A story opened from the main view for a reply: its message box tapped once.
                            tapReplyBox = { x, y, width ->
                                val given = StoryReplyTap.take()
                                Log.i("Astryxbook", "Story reply: the message box ${if (given) "tapped" else "not tapped (not asked for)"}")
                                if (given) tapPage(this, x, y, width)
                            },
                            storyPosting = { posting ->
                                if (posting) startStoryPosting() else endStoryPosting(Posting.Outcome.FAILED)
                            },
                        )
                    )
                    installPipVisibilityScript(this)
                    installStoryMusicScript(this)
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isVerticalScrollBarEnabled = false
                    isHorizontalScrollBarEnabled = false
                }
            }
        )
        // Facebook couldn't be reached: the Try again screen over the layer's page, as over the main
        // view's (which leaves it to the layer while the layer is on screen).
        if (state.cannotReachPage() && !hidden) {
            ConnectionErrorScreen(onRetry = { navigator.reload() }, modifier = Modifier.fillMaxSize().zIndex(2F))
        }
        if (loadingState is LoadingState.Loading && !hidden) {
            LinearProgressIndicator(
                progress = { loadingState.progress },
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
            )
        }
        // Over the desktop header while the post waits for a chat: what to do, and a way out.
        if (linkToSend != null && !hidden) {
            Surface(
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                shadowElevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.send_post_pick_chat),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onLinkToSendDone) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.send_post_cancel))
                    }
                }
            }
        }
    }
}

// A layer hidden behind a reel steps back to its chat: one page at a time (the reel, its share link,
// at most three), each step once the previous one has landed (popstate). Once at a time: run twice,
// it stepped past the chat.
private const val STEP_BACK_TO_CHAT_JS =
    "(function () { if (window.__astryxSteppingBack) return; window.__astryxSteppingBack = true;" +
        " var steps = 0; function step() {" +
        " if (location.pathname.indexOf('/messages') === 0 || steps >= 3) {" +
        " window.removeEventListener('popstate', step); window.__astryxSteppingBack = false; return; }" +
        " steps++; history.back(); }" +
        " window.addEventListener('popstate', step); step(); })()"

// put_link_in_chat.js, asked this often until the chat's message box holds the link (the page's own
// watcher puts it in).
private const val LINK_TO_SEND_RETRY_MS = 300L

// open_own_story.js: up to 5 s for the stories page's Your story card.
private const val SHARED_STORY_TRIES = 10
private const val SHARED_STORY_RETRY_MS = 500L

// Back on the layer's page (messages_layer_nav.js): "photo", "chat", "list" or "page".
private const val LAYER_BACK_JS =
    "(function () { return window.__astryxLayerBack ? window.__astryxLayerBack() : 'page'; })()"

// The layer's route for [url]; during a reel share the desktop reels page stays in the layer, and
// opened for the user's own stories ([ownStory]) the stories page does.
private fun layerRoute(url: String, isMainFrame: Boolean, reelShare: Boolean, ownStory: Boolean): MessagesLayerRoute {
    val route = messagesLayerRoute(url, isMainFrame)
    if (route !is MessagesLayerRoute.Leave) return route
    return if ((reelShare && isReelCreatePage(url)) || (ownStory && isStoriesPage(url))) MessagesLayerRoute.Allow else route
}
