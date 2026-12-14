package com.ksj.ytautoplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.ksj.ytautoplayer.player.PlayerBus
import com.ksj.ytautoplayer.player.PlayerCommand
import com.ksj.ytautoplayer.player.YoutubeUrlParser

/**
 * m.youtube.com을 띄우는 웹뷰 플레이어.
 *
 * - 상단 컨트롤 바: 뒤로, 홈, 새로고침, 재생/일시정지, 댓글, 라이브 채팅, 더보기
 * - 댓글/라이브 채팅은 오른쪽에서 미끄러지는 보조 웹뷰 패널로 보여 준다.
 * - 영상 전체 화면은 WebChromeClient의 custom view로 처리한다.
 */
class PlayerActivity : AppCompatActivity(), PlayerBus.Listener {

    private enum class PanelMode { NONE, COMMENTS, CHAT }

    private lateinit var webView: WebView
    private lateinit var panelContainer: View
    private lateinit var panelWebView: WebView
    private lateinit var panelTitle: TextView
    private lateinit var panelProgress: ProgressBar
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var headerTitle: TextView
    private lateinit var urlLabel: TextView
    private lateinit var backButton: ImageButton
    private lateinit var homeButton: ImageButton
    private lateinit var reloadButton: ImageButton
    private lateinit var playPauseButton: ImageButton
    private lateinit var commentsButton: ImageButton
    private lateinit var chatButton: ImageButton
    private lateinit var moreButton: ImageButton
    private lateinit var closePanelButton: ImageButton

    private var panelMode = PanelMode.NONE
    private var useDesktopUa = false
    private var currentUrl: String = YoutubeUrlParser.HOME_URL
    private var videoId: String? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)

        bindViews()
        setupControls()
        setupPanel()
        setupWebView()
        setupBackHandling()

        applyPanelWidth()
        panelContainer.translationX = panelWidthPx().toFloat()

        val startUrl = intent.getStringExtra(EXTRA_START_URL)
        loadUrl(if (startUrl.isNullOrBlank()) YoutubeUrlParser.HOME_URL else startUrl)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        webView.resumeTimers()
    }

    override fun onPause() {
        webView.onPause()
        webView.pauseTimers()
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        PlayerBus.listener = this
    }

    override fun onStop() {
        if (PlayerBus.listener === this) {
            PlayerBus.listener = null
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val url = intent.getStringExtra(EXTRA_START_URL)
        if (url.isNullOrBlank()) {
            webView.reload()
        } else {
            loadUrl(url)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPanelWidth()
        if (panelMode == PanelMode.NONE) {
            panelContainer.translationX = panelWidthPx().toFloat()
        }
    }

    override fun onDestroy() {
        if (PlayerBus.listener === this) {
            PlayerBus.listener = null
        }
        panelWebView.stopLoading()
        panelWebView.loadUrl("about:blank")
        panelWebView.removeAllViews()
        panelWebView.destroy()

        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.removeAllViews()
        webView.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- 화면 준비

    private fun bindViews() {
        webView = findViewById(R.id.webView)
        panelContainer = findViewById(R.id.panelContainer)
        panelWebView = findViewById(R.id.panelWebView)
        panelTitle = findViewById(R.id.panelTitle)
        panelProgress = findViewById(R.id.panelProgress)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        progressBar = findViewById(R.id.progressBar)
        headerTitle = findViewById(R.id.headerTitle)
        urlLabel = findViewById(R.id.urlLabel)
        backButton = findViewById(R.id.backButton)
        homeButton = findViewById(R.id.homeButton)
        reloadButton = findViewById(R.id.reloadButton)
        playPauseButton = findViewById(R.id.playPauseButton)
        commentsButton = findViewById(R.id.commentsButton)
        chatButton = findViewById(R.id.chatButton)
        moreButton = findViewById(R.id.moreButton)
        closePanelButton = findViewById(R.id.closePanelButton)
    }

    private fun setupControls() {
        backButton.setOnClickListener { handleBack() }
        homeButton.setOnClickListener { loadUrl(YoutubeUrlParser.HOME_URL) }
        reloadButton.setOnClickListener { webView.reload() }
        playPauseButton.setOnClickListener { performPlayPause() }
        commentsButton.setOnClickListener { togglePanel(PanelMode.COMMENTS) }
        chatButton.setOnClickListener { togglePanel(PanelMode.CHAT) }
        moreButton.setOnClickListener { showOverflowMenu() }
        closePanelButton.setOnClickListener { closePanel() }

        commentsButton.alpha = DISABLED_ALPHA
        chatButton.alpha = DISABLED_ALPHA
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    customView != null -> exitFullscreen()
                    panelMode != PanelMode.NONE -> closePanel()
                    webView.canGoBack() -> webView.goBack()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable)

        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.surface_dark))
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false

        val settings = webView.settings
        settings.setJavaScriptEnabled(true)
        settings.setDomStorageEnabled(true)
        settings.setDatabaseEnabled(true)
        settings.setSupportZoom(true)
        settings.setBuiltInZoomControls(true)
        settings.setDisplayZoomControls(false)
        settings.setLoadWithOverviewMode(true)
        settings.setUseWideViewPort(true)
        settings.setMediaPlaybackRequiresUserGesture(false)
        settings.setJavaScriptCanOpenWindowsAutomatically(false)
        settings.setSupportMultipleWindows(false)
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW)
        settings.setCacheMode(WebSettings.LOAD_DEFAULT)
        settings.setUserAgentString(MOBILE_USER_AGENT)

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_ON)
        }

        webView.webViewClient = PlayerWebViewClient()
        webView.webChromeClient = PlayerChromeClient()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPanel() {
        panelWebView.setBackgroundColor(ContextCompat.getColor(this, R.color.surface_elevated))
        val settings = panelWebView.settings
        settings.setJavaScriptEnabled(true)
        settings.setDomStorageEnabled(true)
        settings.setMediaPlaybackRequiresUserGesture(true)
        settings.setUserAgentString(DESKTOP_USER_AGENT)
        settings.setCacheMode(WebSettings.LOAD_DEFAULT)

        panelWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                panelProgress.visibility = View.GONE
                when (panelMode) {
                    PanelMode.COMMENTS -> injectCommentsLayout(view)
                    PanelMode.CHAT -> injectChatLayout(view)
                    PanelMode.NONE -> Unit
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError?
            ) {
                if (request.isForMainFrame) {
                    panelProgress.visibility = View.GONE
                    toast(getString(R.string.toast_panel_failed))
                }
            }
        }
    }

    // ------------------------------------------------------------------ 웹뷰 동작

    private fun loadUrl(url: String) {
        currentUrl = url
        webView.loadUrl(url)
    }

    private fun updateVideoContext(url: String) {
        val newId = YoutubeUrlParser.extractVideoId(url)
        val changed = newId != videoId
        videoId = newId

        if (!newId.isNullOrBlank()) {
            commentsButton.alpha = ENABLED_ALPHA
            chatButton.alpha = ENABLED_ALPHA
            urlLabel.text = getString(R.string.url_label_video, newId)
        } else {
            commentsButton.alpha = DISABLED_ALPHA
            chatButton.alpha = DISABLED_ALPHA
            urlLabel.setText(R.string.url_label_home)
        }

        if (!changed) return
        val id = newId
        if (id.isNullOrBlank()) return
        when (panelMode) {
            PanelMode.COMMENTS -> loadPanelUrl(YoutubeUrlParser.watchUrl(id), desktop = true)
            PanelMode.CHAT -> loadPanelUrl(YoutubeUrlParser.liveChatUrl(id), desktop = true)
            PanelMode.NONE -> Unit
        }
    }

    private fun handleExternalUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase().orEmpty()

        if (scheme == "javascript" || scheme == "data" || scheme == "blob") {
            // 웹뷰 밖으로 넘길 수 없는 주소는 그대로 웹뷰가 처리하도록 둔다.
            return false
        }
        if (scheme == "http" || scheme == "https") {
            if (staysInsideWebView(uri.host?.lowercase().orEmpty())) return false
            return openExternally(Intent(Intent.ACTION_VIEW, uri))
        }
        if (scheme == "intent") {
            return try {
                val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                startActivity(intent)
                true
            } catch (e: Exception) {
                false
            }
        }
        return openExternally(Intent(Intent.ACTION_VIEW, uri))
    }

    private fun staysInsideWebView(host: String): Boolean {
        if (host.isEmpty()) return false
        return host.endsWith("youtube.com") ||
            host.endsWith("youtu.be") ||
            host.endsWith("youtube-nocookie.com") ||
            host.endsWith("google.com") ||
            host.endsWith("google.co.kr") ||
            host.endsWith("gstatic.com") ||
            host.endsWith("googleusercontent.com") ||
            host.endsWith("ggpht.com")
    }

    private fun openExternally(intent: Intent): Boolean {
        return try {
            startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            toast(getString(R.string.toast_browser_failed))
            false
        }
    }

    private fun injectPlayerTweaks() {
        val js = """
            (function() {
              try {
                var styleId = 'ytap-style';
                if (document.getElementById(styleId)) { return; }
                var style = document.createElement('style');
                style.id = styleId;
                style.textContent = 'ytm-mealbar-promo-renderer, ytm-app-promo, ytd-mealbar-promo-renderer, .app-install-banner { display: none !important; }';
                (document.head || document.documentElement).appendChild(style);
              } catch (e) { }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    // -------------------------------------------------------------------- 패널

    private fun panelWidthPx(): Int {
        val width = resources.displayMetrics.widthPixels
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val fraction = if (landscape) 0.44f else 0.92f
        return (width * fraction).toInt()
    }

    private fun applyPanelWidth() {
        val params = panelContainer.layoutParams
        params.width = panelWidthPx()
        panelContainer.layoutParams = params
    }

    private fun togglePanel(mode: PanelMode) {
        if (mode == PanelMode.NONE || panelMode == mode) {
            closePanel()
            return
        }
        val id = videoId
        if (id.isNullOrBlank()) {
            toast(getString(R.string.toast_open_video_first))
            return
        }

        panelMode = mode
        commentsButton.isSelected = mode == PanelMode.COMMENTS
        chatButton.isSelected = mode == PanelMode.CHAT

        when (mode) {
            PanelMode.COMMENTS -> {
                panelTitle.setText(R.string.panel_comments_title)
                loadPanelUrl(YoutubeUrlParser.watchUrl(id), desktop = true)
            }

            PanelMode.CHAT -> {
                panelTitle.setText(R.string.panel_chat_title)
                loadPanelUrl(YoutubeUrlParser.liveChatUrl(id), desktop = true)
            }

            PanelMode.NONE -> Unit
        }
        openPanel()
    }

    private fun loadPanelUrl(url: String, desktop: Boolean) {
        panelProgress.visibility = View.VISIBLE
        panelWebView.settings.setUserAgentString(if (desktop) DESKTOP_USER_AGENT else MOBILE_USER_AGENT)
        panelWebView.loadUrl(url)
    }

    private fun openPanel() {
        panelContainer.visibility = View.VISIBLE
        panelContainer.translationX = panelWidthPx().toFloat()
        panelContainer.animate()
            .translationX(0f)
            .setDuration(PANEL_ANIMATION_MS)
            .start()
    }

    private fun closePanel() {
        if (panelMode == PanelMode.NONE && panelContainer.visibility != View.VISIBLE) return
        panelMode = PanelMode.NONE
        commentsButton.isSelected = false
        chatButton.isSelected = false
        panelContainer.animate()
            .translationX(panelWidthPx().toFloat())
            .setDuration(PANEL_ANIMATION_MS)
            .withEndAction {
                if (panelMode == PanelMode.NONE) {
                    panelContainer.visibility = View.GONE
                    panelProgress.visibility = View.GONE
                    panelWebView.stopLoading()
                    panelWebView.loadUrl("about:blank")
                }
            }
            .start()
    }

    private fun injectCommentsLayout(view: WebView) {
        val js = """
            (function() {
              try {
                var styleId = 'ytap-comments-style';
                if (!document.getElementById(styleId)) {
                  var style = document.createElement('style');
                  style.id = styleId;
                  style.textContent = 'ytd-masthead, #masthead-container, #player, ytd-player, ytd-watch-metadata, ytd-watch-flexy #secondary, #related, ytd-watch-next-secondary-results-renderer, #chat, #chat-container, ytd-live-chat-frame { display: none !important; } html, body { background: #1a1a1d !important; } #columns, #primary { margin: 0 !important; padding: 0 !important; max-width: 100% !important; }';
                  (document.head || document.documentElement).appendChild(style);
                }
                var target = document.querySelector('#comments');
                if (target) { target.scrollIntoView({ block: 'start' }); return 'ok'; }
                return 'none';
              } catch (e) { return 'error'; }
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { result ->
            if (result == null || result.contains("none") || result.contains("error")) {
                view.postDelayed({ view.evaluateJavascript(js, null) }, 1200L)
            }
        }
    }

    private fun injectChatLayout(view: WebView) {
        val js = """
            (function() {
              try {
                var styleId = 'ytap-chat-style';
                if (!document.getElementById(styleId)) {
                  var style = document.createElement('style');
                  style.id = styleId;
                  style.textContent = 'yt-live-chat-header-renderer, #header { display: none !important; } html, body, yt-live-chat-app { background: #1a1a1d !important; }';
                  (document.head || document.documentElement).appendChild(style);
                }
                var list = document.querySelector('#item-scroller, yt-live-chat-item-list-renderer #items, #items.yt-live-chat-item-list-renderer');
                if (list) { list.scrollTop = list.scrollHeight; return 'ok'; }
                return 'none';
              } catch (e) { return 'error'; }
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { result ->
            if (result == null || result.contains("none") || result.contains("error")) {
                view.postDelayed({ view.evaluateJavascript(js, null) }, 1500L)
            }
        }
    }

    // ------------------------------------------------------------------ 재생 제어

    private fun performPlayPause() {
        val js = """
            (function() {
              try {
                var videos = document.getElementsByTagName('video');
                if (!videos || videos.length === 0) { return 'none'; }
                var v = videos[0];
                if (v.paused) { v.play(); return 'playing'; }
                v.pause();
                return 'paused';
              } catch (e) { return 'error'; }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { result ->
            if (result == null || result.contains("none") || result.contains("error")) {
                toast(getString(R.string.toast_no_video))
            }
        }
    }

    private fun scrollMainPageToComments() {
        val js = """
            (function() {
              try {
                var entry = document.querySelector('ytm-comments-entry-point, #comments-button, ytd-comments-header-renderer');
                if (entry) { entry.scrollIntoView({ block: 'center' }); return 'ok'; }
                var section = document.querySelector('#comments, ytd-comments, ytm-comment-section-renderer');
                if (section) { section.scrollIntoView({ block: 'start' }); return 'ok'; }
                return 'none';
              } catch (e) { return 'error'; }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { result ->
            if (result == null || result.contains("none") || result.contains("error")) {
                toast(getString(R.string.toast_comments_not_found))
            }
        }
    }

    // ------------------------------------------------------------------ 전체 화면

    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customViewCallback = callback
        fullscreenContainer.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        fullscreenContainer.visibility = View.VISIBLE
        fullscreenContainer.requestFocus()
        hideSystemBars()
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        showSystemBars()
    }

    private fun hideSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun showSystemBars() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.show(WindowInsetsCompat.Type.systemBars())
    }

    // -------------------------------------------------------------------- 메뉴

    private fun showOverflowMenu() {
        val items = arrayOf(
            getString(
                if (useDesktopUa) R.string.menu_toggle_mobile else R.string.menu_toggle_desktop
            ),
            getString(R.string.menu_scroll_comments),
            getString(R.string.menu_open_browser)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.menu_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> toggleUserAgent()
                    1 -> scrollMainPageToComments()
                    2 -> openInBrowser()
                }
            }
            .show()
    }

    private fun toggleUserAgent() {
        useDesktopUa = !useDesktopUa
        val ua = if (useDesktopUa) DESKTOP_USER_AGENT else MOBILE_USER_AGENT
        webView.settings.setUserAgentString(ua)
        webView.reload()
        toast(getString(if (useDesktopUa) R.string.toast_desktop_mode else R.string.toast_mobile_mode))
    }

    private fun openInBrowser() {
        openExternally(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
    }

    // -------------------------------------------------------------- 차량 명령 처리

    override fun onCommand(command: String) {
        runOnUiThread {
            when (command) {
                PlayerCommand.COMMAND_HOME -> loadUrl(YoutubeUrlParser.HOME_URL)
                PlayerCommand.COMMAND_RELOAD -> webView.reload()
                PlayerCommand.COMMAND_TOGGLE_CHAT -> togglePanel(PanelMode.CHAT)
                PlayerCommand.COMMAND_TOGGLE_COMMENTS -> togglePanel(PanelMode.COMMENTS)
                PlayerCommand.COMMAND_PLAY_PAUSE -> performPlayPause()
                else -> Unit
            }
        }
    }

    private fun handleBack() {
        when {
            customView != null -> exitFullscreen()
            panelMode != PanelMode.NONE -> closePanel()
            webView.canGoBack() -> webView.goBack()
            else -> finish()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ 웹뷰 클라이언트

    private inner class PlayerWebViewClient : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            return handleExternalUrl(request.url.toString())
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            progressBar.visibility = View.VISIBLE
            if (!url.isNullOrBlank()) {
                currentUrl = url
                updateVideoContext(url)
            }
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            progressBar.visibility = View.GONE
            if (!url.isNullOrBlank()) {
                currentUrl = url
                updateVideoContext(url)
                if (YoutubeUrlParser.extractVideoId(url) != null) {
                    headerTitle.text = view.title ?: getString(R.string.player_title)
                }
            }
            injectPlayerTweaks()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            super.doUpdateVisitedHistory(view, url, isReload)
            if (!url.isNullOrBlank()) {
                currentUrl = url
                updateVideoContext(url)
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError?
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame) {
                progressBar.visibility = View.GONE
                toast(getString(R.string.toast_page_failed))
            }
        }
    }

    private inner class PlayerChromeClient : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progressBar.progress = newProgress
            progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            super.onReceivedTitle(view, title)
            val trimmed = title?.trim()
            if (!trimmed.isNullOrBlank() && trimmed != "YouTube") {
                headerTitle.text = trimmed
            }
        }

        override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
            enterFullscreen(view, callback)
        }

        override fun onHideCustomView() {
            exitFullscreen()
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            request.grant(request.resources)
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message
        ): Boolean = false
    }

    companion object {
        private const val EXTRA_START_URL = "com.ksj.ytautoplayer.extra.START_URL"
        private const val PANEL_ANIMATION_MS = 180L
        private const val ENABLED_ALPHA = 1.0f
        private const val DISABLED_ALPHA = 0.35f

        private const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 6) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/121.0.0.0 Mobile Safari/537.36"

        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/121.0.0.0 Safari/537.36"

        @JvmStatic
        fun start(context: Context, url: String? = null) {
            val intent = Intent(context, PlayerActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (!url.isNullOrBlank()) {
                intent.putExtra(EXTRA_START_URL, url)
            }
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                // 설치 상태가 깨진 경우 등. 조용히 넘어간다.
            }
        }
    }
}
