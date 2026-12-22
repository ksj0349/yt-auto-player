package com.ksj.ytautoplayer.car

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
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
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.car.app.CarContext
import androidx.core.view.WindowCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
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
 */
class CarWebPresentation(
    carContext: CarContext,
    display: Display,
    private val startUrl: String
) : Presentation(carContext, display, android.R.style.Theme_DeviceDefault_NoActionBar) {

    private var root: FrameLayout? = null
    private var webView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var overlay: LinearLayout? = null
    private var btnBack: ImageView? = null
    private var btnHome: ImageView? = null
    private var btnRefresh: ImageView? = null
    private var overlayVisible = false
    private val overlayHandler = Handler(Looper.getMainLooper())
    private val hideOverlayRunnable = Runnable { hideOverlay() }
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
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(frame: FrameLayout) {
        val wv = WebView(context)
        wv.setBackgroundColor(Color.BLACK)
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

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            try {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, true)
            } catch (e: RuntimeException) {
                // 다크 보정은 지원하지 않으면 건너뛴다.
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                handleExternalUrl(request.url.toString())

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                // 로그인·시청 기록 쿠키를 이 시점에 디스크로 내린다.
                flushCookies()
                injectPlayerTweaks(view)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                // 로드 실패 시 웹뷰의 기본 오류 화면이 남는다.
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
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

        frame.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        webView = wv
        wv.loadUrl(startUrl)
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
        try {
            webView?.reload()
        } catch (e: RuntimeException) {
        }
    }

    fun goHome() {
        try {
            webView?.loadUrl(YoutubeUrlParser.HOME_URL)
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
                wv.goBack()
                true
            } else {
                false
            }
        } catch (e: RuntimeException) {
            false
        }
    }

    /** 재생 중인 영상을 일시정지한다(오디오 포커스 상실·화면 중지 시). */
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
        val wv = webView
        webView = null
        customView = null
        customViewCallback = null
        overlay = null
        btnBack = null
        btnHome = null
        btnRefresh = null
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
