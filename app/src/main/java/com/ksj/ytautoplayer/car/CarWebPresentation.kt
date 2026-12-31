package com.ksj.ytautoplayer.car

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import com.ksj.ytautoplayer.PlayerActivity
import com.ksj.ytautoplayer.R
import com.ksj.ytautoplayer.player.YoutubeUrlParser

/**
 * 차량 화면의 가상 디스플레이에 m.youtube.com 웹뷰를 그리는 Presentation.
 *
 * - 폰의 PlayerActivity와 같은 로그인 유지 설정(서드파티 쿠키 허용, 쿠키 flush, 웹뷰 기본 UA)을 쓴다.
 * - 차량 화면의 터치(onClick)·스크롤(onScroll)은 CarWebScreen이 이 클래스의 tap()/scrollBy()로 넘긴다.
 * - 모든 메서드는 메인 스레드에서 호출된다.
 *
 * v1.3.0 오버레이 아이콘 바:
 * - 루트 FrameLayout 바닥에 WebView를 MATCH_PARENT로 깔고(풀블리드, 크기를 줄이지 않음),
 *   그 위에 뒤로(←)·홈(🏠)·새로고침(↻) 반투명 다크 원형 버튼 3개를 상단 중앙에 겹쳐 올린다.
 * - 오버레이는 약 4초 뒤 페이드아웃되어 View.GONE이 된다(터치 가로채기 방지).
 * - 오버레이가 숨겨진 상태에서 화면을 터치하면 오버레이만 다시 보여 주고(첫 터치는 웹뷰로 넘기지 않음),
 *   오버레이가 보이는 상태에서 버튼을 누르면 뒤로/홈/새로고침을 실행한다.
 *   버튼 바깥을 누르면 기존처럼 웹뷰로 탭을 전달하고 4초 타이머를 다시 시작한다.
 *
 * v1.4.1 웹뷰 회색 화면 수정:
 * - Coolwalk 분할(WEATHER) 화면에서 웹뷰가 회색 스켈레톤에서 멈추던 문제를 막기 위해
 *   WebView 타이머/라이프사이클(onResume·resumeTimers)과 프레임 갱신(postInvalidate)을
 *   생성 직후·onStart·Surface 재연결 시점마다 보장한다.
 * - 강제 다크 보정(algorithmic darkening)을 끄고 하드웨어 레이어를 명시한다.
 * - 렌더러 프로세스가 죽으면(onRenderProcessGone) WebView를 새로 만들어 다시 불러온다.
 * - 로드 오류·지연 시 화면 중앙의 반투명 상태 배지로 원인(오류 코드·URL·progress)을
 *   보여 주고, 배지를 탭하면 다시 불러온다. 정상 로드되면 배지는 스스로 사라진다.
 *
 * v1.5.0 백그라운드 재생:
 * - 이 Presentation 은 [CarWebHolder] 가 소유하며 차량 화면(Screen)이 사라져도 파괴되지 않는다.
 * - document.hidden / visibilityState 를 항상 '보이는 상태' 로 고정하고 visibilitychange 를
 *   억제해, 표면이 잠시 떨어진 동안 웹뷰·유튜브가 스스로 영상을 멈추지 않게 방어한다.
 * - 오디오 포커스가 돌아오면 [resumeVideo] 로 하던 영상을 이어서 재생한다.
 */
class CarWebPresentation(
    context: Context,
    display: Display,
    private val startUrl: String
) : Presentation(context, display, android.R.style.Theme_DeviceDefault_NoActionBar) {

    private var root: FrameLayout? = null
    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var overlay: LinearLayout? = null
    private var btnBack: ImageView? = null
    private var btnHome: ImageView? = null
    private var btnRefresh: ImageView? = null
    private var overlayVisible = false
    private var badge: TextView? = null
    private var badgeShowing = false
    private var loadProgress = 0
    private var mainFrameError = false
    private var rendererRestartScheduled = false
    private val overlayHandler = Handler(Looper.getMainLooper())
    private val hideOverlayRunnable = Runnable { hideOverlay() }
    private val badgeHideRunnable = Runnable { hideBadge() }
    private val pageWatchdogRunnable = Runnable { checkPageStalled() }
    private var scrollAccX = 0f
    private var scrollAccY = 0f

    /** 오버레이 뒤로 버튼으로 웹뷰 히스토리를 다 되돌렸을 때 차량 화면 종료를 요청한다. */
    var onExitRequested: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(false)
        setCanceledOnTouchOutside(false)
        window?.let { w ->
            w.addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            w.setGravity(Gravity.FILL)
            w.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            w.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            WindowCompat.setDecorFitsSystemWindows(w, false)
        }

        val frame = FrameLayout(context)
        frame.setBackgroundColor(Color.BLACK)
        setContentView(
            frame,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root = frame
        setupWebView(frame)
        setupOverlay(frame)
        setupBadge(frame)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(frame: FrameLayout) {
        val wv = WebView(context)
        wv.setBackgroundColor(Color.BLACK)
        // 가상 디스플레이(Presentation) 위에서도 프레임이 확실히 합성되도록 하드웨어 레이어를 명시한다.
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        wv.overScrollMode = View.OVER_SCROLL_NEVER
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false

        // 폰 PlayerActivity와 같은 로그인 유지 설정: 구글 로그인에는 서드파티 쿠키가 필요하다.
        try {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(wv, true)
        } catch (e: RuntimeException) {
            // 쿠키 저장소를 아직 쓸 수 없어도 화면은 띄운다.
        }

        val settings = wv.settings
        settings.setJavaScriptEnabled(true)
        settings.setDomStorageEnabled(true)
        settings.setDatabaseEnabled(true)
        settings.setSaveFormData(true)
        settings.setMediaPlaybackRequiresUserGesture(false)
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW)
        settings.setCacheMode(WebSettings.LOAD_DEFAULT)
        settings.setLoadWithOverviewMode(true)
        settings.setUseWideViewPort(true)
        settings.setJavaScriptCanOpenWindowsAutomatically(false)
        settings.setSupportMultipleWindows(false)
        // Pixel 6 고정 UA 없이 폰 웹뷰의 실제 기본 UA(Chrome 버전, wv 토큰 제거)를 쓴다.
        settings.setUserAgentString(mobileUserAgent(context))

        // v1.4.1: 유튜브 모바일은 자체 다크 모드를 쓴다. 강제 다크 보정(algorithmic darkening)을
        // 켜면 밝은 로딩 스켈레톤이 회색 덩어리로 왜곡될 수 있어 쓰지 않는다.

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handleExternalUrl(request.url.toString())

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                mainFrameError = false
                loadProgress = 0
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                // 로그인·시청 기록 쿠키를 이 시점에 디스크로 내린다.
                flushCookies()
                injectPlayerTweaks(view)
                // 가상 디스플레이 프레임 갱신을 보장한다.
                try {
                    view.postInvalidate()
                } catch (e: RuntimeException) {
                }
                // onPageFinished 뒤 10초 안에 progress 가 100 에 못 미치면 상태 배지로 알린다.
                overlayHandler.removeCallbacks(pageWatchdogRunnable)
                overlayHandler.postDelayed(pageWatchdogRunnable, PAGE_STALL_DELAY_MS)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (!request.isForMainFrame) return
                mainFrameError = true
                overlayHandler.removeCallbacks(pageWatchdogRunnable)
                val code = error?.errorCode
                val desc = error?.description?.toString().orEmpty()
                val detail = listOfNotNull(
                    code?.let { "$it" },
                    desc.takeIf { it.isNotBlank() }
                ).joinToString(" ")
                showBadge(
                    "로딩 오류: ${detail.ifBlank { "알 수 없음" }}\n" +
                        "${shortUrl(request.url.toString())}\n탭하여 다시 시도"
                )
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse?
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (!request.isForMainFrame) return
                val status = errorResponse?.statusCode ?: 0
                if (status < 400) return
                mainFrameError = true
                overlayHandler.removeCallbacks(pageWatchdogRunnable)
                showBadge(
                    "HTTP 오류 $status\n" +
                        "${shortUrl(request.url.toString())}\n탭하여 다시 시도"
                )
            }

            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                if (view !== webView) {
                    // 이미 교체한 이전 WebView 의 콜백이면 정리만 하고 처리한 것으로 본다.
                    cleanupWebView(view)
                    return true
                }
                val crashed = try {
                    detail?.didCrash() ?: false
                } catch (e: RuntimeException) {
                    false
                }
                scheduleRecreateWebView(if (crashed) "렌더러 크래시 — 다시 여는 중…" else "렌더러 재시작 — 다시 여는 중…")
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                loadProgress = newProgress
                if (newProgress >= 80) {
                    try {
                        view.postInvalidate()
                    } catch (e: RuntimeException) {
                    }
                }
                if (newProgress >= 100 && !mainFrameError) {
                    overlayHandler.removeCallbacks(pageWatchdogRunnable)
                    hideBadge()
                }
            }

            override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                // 전체 화면 영상은 오버레이 아이콘 바 아래에 넣어 아이콘이 가려지지 않게 한다.
                val insertIndex = overlay?.let { frame.indexOfChild(it) }?.takeIf { it >= 0 }
                    ?: frame.childCount
                frame.addView(
                    view,
                    insertIndex,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }

            override fun onHideCustomView() {
                hideCustomView()
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                try {
                    request.grant(request.resources)
                } catch (e: RuntimeException) {
                }
            }

            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message
            ): Boolean = false
        }

        // 오버레이·배지 아래에 넣는다(재생성 때도 순서 유지).
        val insertIndex = overlay?.let { frame.indexOfChild(it) }?.takeIf { it >= 0 }
            ?: frame.childCount
        frame.addView(
            wv,
            insertIndex,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        webView = wv
        loadProgress = 0
        mainFrameError = false
        wv.loadUrl(startUrl)
        // pauseTimers() 는 프로세스 전역이라 다른 화면/웹뷰가 멈춰 있을 수 있다. 새 웹뷰는 바로 재개한다.
        try {
            wv.onResume()
            wv.resumeTimers()
        } catch (e: RuntimeException) {
        }
        overlayHandler.removeCallbacks(pageWatchdogRunnable)
        overlayHandler.postDelayed(pageWatchdogRunnable, INITIAL_LOAD_TIMEOUT_MS)
    }

    // ------------------------------------------------------------------ 상태 배지

    private fun setupBadge(frame: FrameLayout) {
        val view = TextView(context)
        view.setTextColor(Color.WHITE)
        view.textSize = BADGE_TEXT_SP
        view.gravity = Gravity.CENTER
        view.maxWidth = dp(BADGE_MAX_WIDTH_DP)
        val padH = dp(14)
        val padV = dp(10)
        view.setPadding(padH, padV, padH, padV)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(BADGE_BACKGROUND)
            setStroke(dp(1).coerceAtLeast(1), BADGE_STROKE)
        }
        view.visibility = View.GONE
        view.isClickable = true
        view.isFocusable = false
        view.setOnClickListener { retryFromBadge() }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        frame.addView(view, params)
        badge = view
        badgeShowing = false
    }

    /** 화면 중앙에 작고 반투명한 상태 배지를 보여 준다. autoHideMs 가 있으면 잠시 뒤 자동 숨김. */
    private fun showBadge(message: String, autoHideMs: Long? = null) {
        val view = badge ?: return
        overlayHandler.removeCallbacks(badgeHideRunnable)
        view.animate().cancel()
        view.text = message
        view.alpha = 1f
        view.visibility = View.VISIBLE
        badgeShowing = true
        if (autoHideMs != null) {
            overlayHandler.postDelayed(badgeHideRunnable, autoHideMs)
        }
    }

    private fun hideBadge() {
        overlayHandler.removeCallbacks(badgeHideRunnable)
        if (!badgeShowing) return
        badgeShowing = false
        val view = badge ?: return
        if (view.visibility != View.VISIBLE) return
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .setDuration(BADGE_FADE_MS)
            .withEndAction {
                if (!badgeShowing) {
                    view.visibility = View.GONE
                    view.alpha = 1f
                }
            }
            .start()
    }

    /** 배지가 보이는 동안 배지 영역을 탭하면 다시 불러온다. */
    private fun badgeHit(x: Float, y: Float): Boolean {
        val frame = root ?: return false
        val view = badge ?: return false
        if (!badgeShowing || view.visibility != View.VISIBLE) return false
        if (view.width <= 0 || view.height <= 0) return false
        val rect = Rect(0, 0, view.width, view.height)
        return try {
            frame.offsetDescendantRectToMyCoords(view, rect)
            rect.inset(-dp(BADGE_HIT_SLOP_DP), -dp(BADGE_HIT_SLOP_DP))
            rect.contains(x.toInt(), y.toInt())
        } catch (e: RuntimeException) {
            false
        }
    }

    /** 초기 로드·onPageFinished 이후 progress 가 100 에 못 미치면 원인 한 줄을 배지로 보여 준다. */
    private fun checkPageStalled() {
        val wv = webView ?: return
        if (mainFrameError || loadProgress >= 100) return
        val url = try {
            shortUrl(wv.url ?: startUrl)
        } catch (e: RuntimeException) {
            shortUrl(startUrl)
        }
        showBadge(
            "로딩 멈춤: ${loadProgress}% · $url\n탭하여 다시 시도",
            STALL_BADGE_AUTO_HIDE_MS
        )
    }

    private fun shortUrl(url: String): String {
        val trimmed = url.removePrefix("https://").removePrefix("http://")
        return if (trimmed.length > 48) trimmed.take(46) + "…" else trimmed
    }

    private fun retryFromBadge() {
        reload()
    }

    /** 렌더러가 죽었을 때 기존 웹뷰를 정리하고 새 WebView 로 다시 만든다. */
    private fun scheduleRecreateWebView(message: String) {
        if (rendererRestartScheduled) return
        rendererRestartScheduled = true
        overlayHandler.post {
            rendererRestartScheduled = false
            recreateWebView(message)
        }
    }

    private fun recreateWebView(message: String) {
        val frame = root ?: return
        overlayHandler.removeCallbacks(pageWatchdogRunnable)
        if (customView != null) hideCustomView()
        val old = webView
        webView = null
        if (old != null) cleanupWebView(old)
        setupWebView(frame)
        showBadge(message)
    }

    private fun cleanupWebView(old: WebView) {
        try {
            root?.removeView(old)
        } catch (e: RuntimeException) {
        }
        try {
            old.stopLoading()
        } catch (e: RuntimeException) {
        }
        try {
            old.destroy()
        } catch (e: RuntimeException) {
        }
    }

    /** 차량 화면이 다시 보이거나 Surface 가 다시 붙을 때 웹뷰 타이머와 프레임 갱신을 보장한다. */
    fun ensureActive() {
        val wv = webView ?: return
        injectVisibilityShield(wv)
        try {
            wv.onResume()
            wv.resumeTimers()
            wv.postInvalidate()
        } catch (e: RuntimeException) {
        }
        try {
            root?.invalidate()
        } catch (e: RuntimeException) {
        }
    }

    // ------------------------------------------------------------------ 오버레이 바

    private fun setupOverlay(frame: FrameLayout) {
        val bar = LinearLayout(context)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.isClickable = false
        bar.isFocusable = false
        bar.visibility = View.GONE
        bar.alpha = 0f

        val back = createOverlayButton(R.drawable.ic_back, R.string.cd_back)
        val home = createOverlayButton(R.drawable.ic_home, R.string.cd_home)
        val refresh = createOverlayButton(R.drawable.ic_refresh, R.string.cd_reload)
        val size = dp(OVERLAY_BUTTON_DP)
        val gap = dp(OVERLAY_BUTTON_GAP_DP)
        bar.addView(back, LinearLayout.LayoutParams(size, size))
        bar.addView(home, LinearLayout.LayoutParams(size, size).apply { marginStart = gap })
        bar.addView(refresh, LinearLayout.LayoutParams(size, size).apply { marginStart = gap })

        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = dp(OVERLAY_TOP_MARGIN_DP)
        }
        frame.addView(bar, params)
        overlay = bar
        btnBack = back
        btnHome = home
        btnRefresh = refresh
    }

    private fun createOverlayButton(iconRes: Int, descriptionRes: Int): ImageView {
        val button = ImageView(context)
        button.setImageResource(iconRes)
        button.contentDescription = context.getString(descriptionRes)
        button.scaleType = ImageView.ScaleType.FIT_CENTER
        val padding = dp(OVERLAY_ICON_PADDING_DP)
        button.setPadding(padding, padding, padding, padding)
        val circle = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(OVERLAY_BUTTON_BACKGROUND)
            setStroke(dp(1).coerceAtLeast(1), OVERLAY_BUTTON_STROKE)
        }
        button.background = circle
        button.isClickable = false
        button.isFocusable = false
        return button
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()

    /** 오버레이를 즉시 보여 주고 4초 자동 숨김 타이머를 시작한다. */
    private fun showOverlay() {
        val bar = overlay ?: return
        overlayHandler.removeCallbacks(hideOverlayRunnable)
        bar.animate().cancel()
        bar.visibility = View.VISIBLE
        bar.alpha = 1f
        overlayVisible = true
        overlayHandler.postDelayed(hideOverlayRunnable, OVERLAY_HIDE_DELAY_MS)
    }

    /** 4초가 지나면 페이드아웃 후 GONE 처리해 아래 웹뷰 터치를 가로채지 않게 한다. */
    private fun hideOverlay(animate: Boolean = true) {
        overlayHandler.removeCallbacks(hideOverlayRunnable)
        val bar = overlay ?: return
        overlayVisible = false
        bar.animate().cancel()
        if (!animate) {
            bar.visibility = View.GONE
            bar.alpha = 1f
            return
        }
        bar.animate()
            .alpha(0f)
            .setDuration(OVERLAY_FADE_MS)
            .withEndAction {
                if (!overlayVisible) {
                    bar.visibility = View.GONE
                    bar.alpha = 1f
                }
            }
            .start()
    }

    /** 오버레이가 보이는 동안 타이머를 4초로 되돌린다. */
    private fun resetOverlayTimer() {
        overlayHandler.removeCallbacks(hideOverlayRunnable)
        if (overlayVisible) {
            overlayHandler.postDelayed(hideOverlayRunnable, OVERLAY_HIDE_DELAY_MS)
        }
    }

    private enum class OverlayButton { BACK, HOME, REFRESH }

    /** 표면 좌표(x, y)가 오버레이 버튼의 히트 영역 안인지 판정한다. */
    private fun hitTest(x: Float, y: Float): OverlayButton? {
        val frame = root ?: return null
        val xi = x.toInt()
        val yi = y.toInt()
        val slop = dp(OVERLAY_HIT_SLOP_DP)
        val rect = Rect()
        val buttons = listOf(
            btnBack to OverlayButton.BACK,
            btnHome to OverlayButton.HOME,
            btnRefresh to OverlayButton.REFRESH
        )
        for ((view, action) in buttons) {
            val button = view ?: continue
            if (boundsInRoot(frame, button, slop, rect) && rect.contains(xi, yi)) {
                return action
            }
        }
        return null
    }

    /** 버튼의 사각형을 루트(FrameLayout) 좌표로 바꾼다. 루트가 창의 (0,0)을 채우므로 표면 좌표와 같다. */
    private fun boundsInRoot(frame: FrameLayout, child: View, slop: Int, out: Rect): Boolean {
        if (child.visibility != View.VISIBLE || child.width <= 0 || child.height <= 0) return false
        out.set(0, 0, child.width, child.height)
        try {
            frame.offsetDescendantRectToMyCoords(child, out)
        } catch (e: RuntimeException) {
            return false
        }
        out.inset(-slop, -slop)
        return true
    }

    /**
     * 실제 웹뷰(Chrome) 버전을 그대로 쓰는 모바일 UA.
     * PlayerActivity.mobileUserAgent()와 같은 규칙이다(기본 UA에서 `wv` 표시만 떼어 낸다).
     */
    private fun mobileUserAgent(context: Context): String {
        val base = WebSettings.getDefaultUserAgent(context).replace("; wv", "")
        return if (base.contains("Mobile")) {
            base
        } else {
            base.replace("Safari/537.36", "Mobile Safari/537.36")
        }
    }

    private fun flushCookies() {
        try {
            CookieManager.getInstance().flush()
        } catch (e: RuntimeException) {
            // 쿠키 저장소가 아직 준비되지 않은 경우. 다음 시점에 다시 시도한다.
        }
    }

    private fun injectPlayerTweaks(view: WebView) {
        injectVisibilityShield(view)
        val js = "(function(){try{" +
            "var styleId='ytap-style';" +
            "if(document.getElementById(styleId)){return;}" +
            "var style=document.createElement('style');" +
            "style.id=styleId;" +
            "style.textContent='ytm-mealbar-promo-renderer, ytm-app-promo, ytd-mealbar-promo-renderer, .app-install-banner { display: none !important; }';" +
            "(document.head||document.documentElement).appendChild(style);" +
            "}catch(e){}})();"
        try {
            view.evaluateJavascript(js, null)
        } catch (e: RuntimeException) {
        }
    }

    /**
     * v1.5.0: 웹뷰가 백그라운드(차량 표면 분리) 상태를 스스로 인지해 유튜브가 영상을 일시정지하지
     * 않도록 document.hidden / visibilityState 를 항상 '보이는 상태'로 고정하고 visibilitychange
     * 이벤트를 억제한다. 페이지마다 한 번만(window.__ytapVis) 정의한다.
     */
    private fun injectVisibilityShield(view: WebView) {
        val js = "(function(){try{" +
            "if(window.__ytapVis){return;}" +
            "window.__ytapVis=true;" +
            "try{Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});}catch(e){}" +
            "try{Object.defineProperty(document,'webkitHidden',{get:function(){return false;},configurable:true});}catch(e){}" +
            "try{Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});}catch(e){}" +
            "try{Object.defineProperty(document,'webkitVisibilityState',{get:function(){return 'visible';},configurable:true});}catch(e){}" +
            "document.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "document.addEventListener('webkitvisibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "window.addEventListener('visibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "window.addEventListener('webkitvisibilitychange',function(e){e.stopImmediatePropagation();},true);" +
            "}catch(e){}})();"
        try {
            view.evaluateJavascript(js, null)
        } catch (e: RuntimeException) {
        }
    }

    // ------------------------------------------------------------------ 경로 처리

    private fun handleExternalUrl(url: String): Boolean {
        val uri = try {
            Uri.parse(url)
        } catch (e: RuntimeException) {
            return false
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "javascript" || scheme == "data" || scheme == "blob") {
            return false
        }
        if (scheme == "http" || scheme == "https") {
            val host = uri.host?.lowercase().orEmpty()
            if (staysInsideWebView(host)) return false
            // 유튜브 바깥 링크는 차량 화면에서 열지 않고 폰 플레이어로 넘긴다.
            openOnPhone(url)
            return true
        }
        return true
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

    private fun openOnPhone(url: String) {
        try {
            PlayerActivity.start(context, url)
        } catch (e: RuntimeException) {
            // 차량에서 폰 액티비티를 띄울 수 없는 상황이면 조용히 무시한다.
        }
    }

    // ------------------------------------------------------------- 차량 입력 전달

    /**
     * 하단 시스템 바(Android Auto 작업표시줄)가 가리는 높이만큼만 루트 아래쪽에 여백을 준다.
     * 상단·좌우는 패딩을 두지 않아 웹뷰가 Surface 전체(풀블리드)를 채운다.
     */
    fun setBottomInset(bottom: Int) {
        val frame = root ?: return
        val inset = bottom.coerceAtLeast(0)
        try {
            if (frame.paddingBottom != inset) {
                frame.setPadding(0, 0, 0, inset)
            }
        } catch (e: RuntimeException) {
        }
    }

    /**
     * 차량 화면의 탭(x, y: 표면 좌표) 처리.
     *  - 오버레이가 숨겨져 있으면: 오버레이만 다시 보여 주고 이 탭은 웹뷰로 넘기지 않는다(영상 오클릭 방지).
     *  - 오버레이가 보이면: 버튼 히트 영역이면 뒤로/홈/새로고침을 실행하고,
     *    버튼 바깥이면 웹뷰로 탭을 전달한다. 두 경우 모두 4초 타이머를 다시 시작한다.
     */
    fun tap(x: Float, y: Float) {
        if (badgeHit(x, y)) {
            retryFromBadge()
            return
        }
        if (overlay != null && !overlayVisible) {
            showOverlay()
            return
        }
        resetOverlayTimer()
        when (hitTest(x, y)) {
            OverlayButton.BACK -> {
                if (!goBack()) onExitRequested?.invoke()
            }
            OverlayButton.HOME -> goHome()
            OverlayButton.REFRESH -> reload()
            null -> dispatchTapToWebView(x, y)
        }
    }

    private fun dispatchTapToWebView(x: Float, y: Float) {
        val target: View = customView ?: webView ?: return
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + TAP_DURATION_MS, MotionEvent.ACTION_UP, x, y, 0)
        try {
            target.dispatchTouchEvent(down)
            target.dispatchTouchEvent(up)
        } catch (e: RuntimeException) {
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    /**
     * 차량 화면의 스크롤 이동량만큼 웹뷰를 움직인다.
     * 호스트가 주는 distanceX/distanceY는 스크롤될 내용의 이동량이라 부호를 그대로 쓴다.
     */
    fun scrollBy(distanceX: Float, distanceY: Float) {
        val target: View = customView ?: webView ?: return
        scrollAccX += distanceX
        scrollAccY += distanceY
        val dx = scrollAccX.toInt()
        val dy = scrollAccY.toInt()
        if (dx == 0 && dy == 0) return
        scrollAccX -= dx
        scrollAccY -= dy
        try {
            if (dy != 0 && target.canScrollVertically(if (dy > 0) 1 else -1)) {
                target.scrollBy(0, dy)
            }
            if (dx != 0 && target.canScrollHorizontally(if (dx > 0) 1 else -1)) {
                target.scrollBy(dx, 0)
            }
        } catch (e: RuntimeException) {
        }
    }

    // --------------------------------------------------------------- 차량 버튼 동작

    fun reload() {
        val wv = webView
        if (wv == null) {
            recreateWebView("다시 불러오는 중…")
            return
        }
        overlayHandler.removeCallbacks(pageWatchdogRunnable)
        mainFrameError = false
        loadProgress = 0
        try {
            wv.stopLoading()
            wv.onResume()
            wv.resumeTimers()
            val target = wv.url?.takeIf { it.isNotBlank() } ?: startUrl
            wv.loadUrl(target)
            wv.postInvalidate()
            showBadge("다시 불러오는 중…")
            overlayHandler.postDelayed(pageWatchdogRunnable, INITIAL_LOAD_TIMEOUT_MS)
        } catch (e: RuntimeException) {
            recreateWebView("다시 불러오는 중…")
        }
    }

    fun goHome() {
        val wv = webView ?: return
        try {
            overlayHandler.removeCallbacks(pageWatchdogRunnable)
            mainFrameError = false
            loadProgress = 0
            hideBadge()
            wv.onResume()
            wv.resumeTimers()
            wv.loadUrl(YoutubeUrlParser.HOME_URL)
            overlayHandler.postDelayed(pageWatchdogRunnable, INITIAL_LOAD_TIMEOUT_MS)
        } catch (e: RuntimeException) {
        }
    }

    /** 웹뷰 뒤로 가기. 전체 화면 영상은 닫고, 더 갈 페이지가 없으면 false를 돌려준다. */
    fun goBack(): Boolean {
        if (customView != null) {
            val callback = customViewCallback
            customViewCallback = null
            try {
                callback?.onCustomViewHidden()
            } catch (e: RuntimeException) {
            }
            hideCustomView()
            return true
        }
        val wv = webView ?: return false
        return try {
            if (wv.canGoBack()) {
                overlayHandler.removeCallbacks(pageWatchdogRunnable)
                mainFrameError = false
                loadProgress = 0
                hideBadge()
                wv.goBack()
                overlayHandler.postDelayed(pageWatchdogRunnable, INITIAL_LOAD_TIMEOUT_MS)
                true
            } else {
                false
            }
        } catch (e: RuntimeException) {
            false
        }
    }

    /** 재생 중인 영상을 일시정지한다(오디오 포커스 상실 시). */
    fun pauseVideo() {
        val wv = webView ?: return
        val js = "(function(){try{" +
            "var v=document.getElementsByTagName('video');" +
            "for(var i=0;i<v.length;i++){v[i].pause();}" +
            "}catch(e){}})();"
        try {
            wv.evaluateJavascript(js, null)
        } catch (e: RuntimeException) {
        }
    }

    /**
     * v1.5.0: 오디오 포커스가 돌아왔을 때(전화 종료 등) 일시정지된 영상을 이어서 재생한다.
     * 사용자가 직접 멈춘 영상이 아니면 재생을 시도하고, 브라우저가 거부하면 조용히 넘어간다.
     */
    fun resumeVideo() {
        val wv = webView ?: return
        val js = "(function(){try{" +
            "var v=document.getElementsByTagName('video');" +
            "for(var i=0;i<v.length;i++){" +
            "if(v[i].paused){var p=v[i].play();if(p&&p.catch){p.catch(function(){});}}" +
            "}" +
            "}catch(e){}})();"
        try {
            wv.evaluateJavascript(js, null)
        } catch (e: RuntimeException) {
        }
    }

    private fun hideCustomView() {
        val view = customView ?: return
        customView = null
        customViewCallback = null
        try {
            root?.removeView(view)
        } catch (e: RuntimeException) {
        }
    }

    /** Presentation을 닫고 웹뷰·쿠키를 정리한다. 여러 번 불러도 안전하다. */
    fun release() {
        overlayHandler.removeCallbacks(hideOverlayRunnable)
        overlayHandler.removeCallbacks(badgeHideRunnable)
        overlayHandler.removeCallbacks(pageWatchdogRunnable)
        rendererRestartScheduled = false
        val wv = webView
        webView = null
        customView = null
        customViewCallback = null
        overlay = null
        btnBack = null
        btnHome = null
        btnRefresh = null
        badge = null
        badgeShowing = false
        overlayVisible = false
        scrollAccX = 0f
        scrollAccY = 0f
        flushCookies()
        try {
            wv?.stopLoading()
        } catch (e: RuntimeException) {
        }
        try {
            if (isShowing) dismiss()
        } catch (e: RuntimeException) {
        }
        try {
            wv?.destroy()
        } catch (e: RuntimeException) {
        }
        root = null
        // destroy() 사이에 갱신된 쿠키까지 남기고 끝낸다.
        flushCookies()
    }

    override fun onStart() {
        super.onStart()
        // pauseTimers() 는 프로세스 전역이라, 화면이 다시 열리면 타이머와 렌더링을 반드시 재개한다.
        ensureActive()
        // 화면이 열릴 때 오버레이를 보여 주고 4초 뒤 자동으로 숨긴다.
        showOverlay()
    }

    override fun onStop() {
        overlayHandler.removeCallbacks(hideOverlayRunnable)
        hideOverlay(animate = false)
        super.onStop()
        flushCookies()
    }

    companion object {
        private const val TAP_DURATION_MS = 60L

        // 로드 감시·상태 배지 (v1.4.1)
        private const val INITIAL_LOAD_TIMEOUT_MS = 15_000L
        private const val PAGE_STALL_DELAY_MS = 10_000L
        private const val STALL_BADGE_AUTO_HIDE_MS = 12_000L
        private const val BADGE_FADE_MS = 250L
        private const val BADGE_TEXT_SP = 13f
        private const val BADGE_MAX_WIDTH_DP = 280
        private const val BADGE_HIT_SLOP_DP = 6
        private val BADGE_BACKGROUND = Color.argb(0xD0, 0x20, 0x20, 0x20)
        private val BADGE_STROKE = Color.argb(0x66, 0xFF, 0xFF, 0xFF)

        // 오버레이 자동 숨김
        private const val OVERLAY_HIDE_DELAY_MS = 4_000L
        private const val OVERLAY_FADE_MS = 250L

        // 오버레이 버튼 모양(단위 dp). 차 안에서 누르기 편하도록 지름 60dp로 크게 잡는다.
        private const val OVERLAY_BUTTON_DP = 60
        private const val OVERLAY_BUTTON_GAP_DP = 12
        private const val OVERLAY_ICON_PADDING_DP = 15
        private const val OVERLAY_TOP_MARGIN_DP = 10
        private const val OVERLAY_HIT_SLOP_DP = 6

        private val OVERLAY_BUTTON_BACKGROUND = Color.argb(0x99, 0, 0, 0)
        private val OVERLAY_BUTTON_STROKE = Color.argb(0x55, 0xFF, 0xFF, 0xFF)
    }
}
