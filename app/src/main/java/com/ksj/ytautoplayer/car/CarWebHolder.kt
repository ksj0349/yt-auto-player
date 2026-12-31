package com.ksj.ytautoplayer.car

import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.car.app.SurfaceContainer
import com.ksj.ytautoplayer.R
import com.ksj.ytautoplayer.player.YoutubeUrlParser

/**
 * v1.5.0: 차량 화면의 WebView·VirtualDisplay·Presentation 을 **차량 화면(Screen)의 생명주기와
 * 분리해 프로세스 싱글턴으로 보존**하는 홀더.
 *
 * 왜 필요한가
 *  - v1.4.1 은 `CarWebScreen` 의 `ON_STOP` 에서 오디오 포커스를 버리고 영상을 일시정지했고,
 *    `onSurfaceDestroyed`(및 `ON_DESTROY`)에서 Presentation·WebView 를 완전히 파괴했다.
 *    그래서 네이버지도로 목적지를 찍거나 앱서랍·후방카메라로 잠시 전환하면 소리가 끊기고,
 *    돌아오면 `m.youtube.com` 을 처음부터 다시 불러왔다(리프레쉬).
 *  - 이제 VirtualDisplay·Presentation·WebView 는 이 object 가 한 번만 만들고 계속 살려 둔다.
 *    차량 표면(Car Surface)만 `setSurface(null)` ↔ `setSurface(newSurface)` 로 갈아 끼운다.
 *    화면이 다시 붙으면 같은 WebView 가 보던 시점 그대로 즉시 이어서 보인다.
 *  - 오디오 포커스와 포그라운드 알림(mediaPlayback)은 [CarPlaybackService] 가 맡는다.
 *
 * 모든 메서드는 메인 스레드에서 호출된다(SurfaceCallback·Screen 라이프콜은 메인 스레드).
 * 완전 종료는 알림의 "종료" 버튼, 폰 앱(MainActivity)의 "백그라운드 재생 중지" 버튼,
 * 또는 차량 오버레이 뒤로가기로 히스토리 끝까지 나왔을 때의 [releaseAll] 뿐이다.
 */
object CarWebHolder {

    private const val VIRTUAL_DISPLAY_NAME = "yt-auto-player-car"
    private const val MIN_VISIBLE_FRACTION = 0.4f
    private const val MAX_BOTTOM_INSET_FRACTION = 0.35f

    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: CarWebPresentation? = null
    private var currentSurface: Surface? = null
    private var displayWidth = 0
    private var displayHeight = 0
    private var displayDpi = 0
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null
    private var lastError: String? = null

    /** 현재 화면에 떠 있는 CarWebScreen. 뒤로가기로 완전 종료할 때 finish() 를 불러 줄 대상. */
    private var activeScreen: CarWebScreen? = null

    /** WebView·Presentation 이 살아 있는지(백그라운드 재생 중 포함). */
    val isActive: Boolean
        get() = presentation != null

    /** 최근 생성/재연결 오류(없으면 null). 화면의 오류 템플릿 표시용. */
    val error: String?
        get() = lastError

    fun clearError() {
        lastError = null
    }

    fun bind(context: Context) {
        appContext = context.applicationContext
    }

    fun attachScreen(screen: CarWebScreen) {
        activeScreen = screen
        bind(screen.carContext)
    }

    fun detachScreen(screen: CarWebScreen) {
        if (activeScreen === screen) activeScreen = null
    }

    // ------------------------------------------------------------- 화면 라이프콜

    /** Screen ON_START: 서비스·오디오 포커스가 살아 있게 하고 렌더링을 재개한다. */
    fun onScreenStarted() {
        if (!isActive) return
        val context = appContext ?: return
        // 화면이 실제로 보이는 동안 포그라운드 서비스를 미리 시작해 둔다.
        // (백그라운드로 넘어간 뒤에는 Android 12+ 에서 FGS 시작이 막힐 수 있다.)
        CarPlaybackService.start(context)
        presentation?.ensureActive()
        applySafeArea()
    }

    /** Screen ON_STOP: 아무것도 멈추지 않는다. 다른 앱·후방카메라로 가려져도 소리는 계속 나온다. */
    fun onScreenStopped() {
        // v1.5.0: 여기서 abandonAudioFocus()/pauseVideo() 를 절대 하지 않는다.
    }

    // ------------------------------------------------------------- Surface 수신

    /**
     * 차량 Surface 가 (다시) 붙었다.
     *  - 이미 VirtualDisplay·Presentation 이 살아 있으면 크기만 맞추고 Surface 를 갈아 끼운다.
     *    WebView 는 파괴·재생성하지 않으므로 리프레쉬 없이 보던 시점부터 이어진다.
     *  - 정말 최초이거나 이전에 완전히 정리된 경우에만 새로 만든다.
     * @return 오류 메시지(성공 시 null)
     */
    fun onSurfaceAvailable(surfaceContainer: SurfaceContainer): String? {
        val context = appContext ?: return null
        val surface = surfaceContainer.surface
        val width = surfaceContainer.width
        val height = surfaceContainer.height
        val dpi = surfaceContainer.dpi

        if (surface == null || !surface.isValid || width <= 0 || height <= 0 || dpi <= 0) {
            // 잘못된 표면은 출력만 떼어 두고 웹뷰·재생은 그대로 유지한다.
            onSurfaceDestroyed()
            return null
        }

        val display = virtualDisplay
        val current = presentation
        if (display != null && current != null) {
            val resized = width != displayWidth || height != displayHeight || dpi != displayDpi
            try {
                if (resized) {
                    display.resize(width, height, dpi)
                    displayWidth = width
                    displayHeight = height
                    displayDpi = dpi
                }
                if (currentSurface !== surface) {
                    display.setSurface(surface)
                }
                currentSurface = surface
                lastError = null
                current.ensureActive()
                applySafeArea()
                return null
            } catch (e: RuntimeException) {
                // 가상 디스플레이가 이미 죽었다면 아래에서 새로 만든다.
                releasePresentationInternal()
            }
        }

        return createPresentation(context, surface, width, height, dpi)
    }

    /**
     * 차량 Surface 가 사라졌다(다른 앱 전환·앱서랍·후방카메라·세션 종료).
     * **Presentation·WebView 를 절대 파괴하지 않고 pauseVideo() 도 부르지 않는다.**
     * 가상 디스플레이에서 출력 Surface 만 떼어 두어 오디오 재생과 페이지 상태를 유지한다.
     */
    fun onSurfaceDestroyed() {
        val display = virtualDisplay
        try {
            display?.setSurface(null)
        } catch (e: RuntimeException) {
        }
        currentSurface = null
        // 표면이 없어도 웹뷰 타이머·렌더링이 멈추지 않게 깨워 둔다.
        presentation?.ensureActive()
        // Surface 객체는 호스트가 소유하므로 여기서 release() 하지 않고 참조만 끊는다.
    }

    fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = Rect(visibleArea)
        applySafeArea()
        presentation?.ensureActive()
    }

    fun onStableAreaChanged(stableArea: Rect) {
        this.stableArea = Rect(stableArea)
        applySafeArea()
        presentation?.ensureActive()
    }

    // ------------------------------------------------------------- 입력 전달

    fun tap(x: Float, y: Float) {
        presentation?.tap(x, y)
    }

    fun scrollBy(distanceX: Float, distanceY: Float) {
        presentation?.scrollBy(distanceX, distanceY)
    }

    // ------------------------------------------------------------- 오디오 제어

    /** 다른 앱이 오디오 포커스를 가져갔을 때(영구·일시) 영상 일시정지. */
    fun pause() {
        presentation?.pauseVideo()
    }

    /** 일시정지 후 오디오 포커스가 돌아오면 하던 영상을 이어서 재생한다. */
    fun resume() {
        presentation?.ensureActive()
        presentation?.resumeVideo()
    }

    // ------------------------------------------------------- VirtualDisplay/Presentation

    private fun createPresentation(
        context: Context,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int
    ): String? {
        if (!surface.isValid || width <= 0 || height <= 0 || dpi <= 0) return null
        try {
            val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                ?: throw IllegalStateException(context.getString(R.string.car_error_no_display_manager))
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            val display = displayManager.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width,
                height,
                dpi,
                surface,
                flags
            ) ?: throw IllegalStateException(context.getString(R.string.car_error_virtual_display))
            val presentationDisplay = display.display
            if (presentationDisplay == null) {
                try {
                    display.release()
                } catch (e: RuntimeException) {
                }
                throw IllegalStateException(context.getString(R.string.car_error_virtual_display))
            }
            virtualDisplay = display
            currentSurface = surface
            displayWidth = width
            displayHeight = height
            displayDpi = dpi
            visibleArea = null
            stableArea = null

            // application context 로 Presentation 을 만든다(CarContext 는 세션이 끝나면 버려질 수 있음).
            // 테마를 명시했으므로 외관은 v1.4.1 과 같다.
            val webPresentation = CarWebPresentation(
                context = context,
                display = presentationDisplay,
                startUrl = YoutubeUrlParser.HOME_URL
            )
            // 오버레이 뒤로 버튼으로 웹뷰 히스토리를 다 되돌렸으면 차량 화면을 닫고 재생을 끝낸다.
            webPresentation.onExitRequested = { handleBackExit() }
            presentation = webPresentation
            lastError = null
            webPresentation.show()
            webPresentation.ensureActive()
            applySafeArea()
            // 백그라운드 재생용 포그라운드 서비스 + 오디오 포커스 시작.
            CarPlaybackService.start(context)
            return null
        } catch (e: RuntimeException) {
            lastError = describeError(e)
            releasePresentationInternal()
            return lastError
        }
    }

    private fun releasePresentationInternal() {
        val current = presentation
        presentation = null
        try {
            current?.release()
        } catch (e: RuntimeException) {
        }
        val display = virtualDisplay
        virtualDisplay = null
        try {
            display?.setSurface(null)
        } catch (e: RuntimeException) {
        }
        try {
            display?.release()
        } catch (e: RuntimeException) {
        }
        currentSurface = null
        displayWidth = 0
        displayHeight = 0
        displayDpi = 0
        visibleArea = null
        stableArea = null
    }

    /**
     * 완전 종료: WebView·VirtualDisplay·Presentation·오디오 포커스·포그라운드 서비스를 모두 정리한다.
     * 알림의 "종료" 버튼, 폰 앱의 "백그라운드 재생 중지" 버튼에서 부른다.
     */
    fun releaseAll(context: Context? = appContext) {
        val ctx = context ?: appContext
        releasePresentationInternal()
        activeScreen = null
        if (ctx != null) CarPlaybackService.stop(ctx)
    }

    /**
     * 차량 오버레이 뒤로 버튼으로 히스토리 끝까지 돌아온 경우: 사용자가 의도적으로 나간 것이다.
     * 화면을 finish() 하고 백그라운드 재생도 함께 끝낸다(다른 앱 전환·후방카메라와 구분).
     */
    private fun handleBackExit() {
        mainHandler.post {
            val screen = activeScreen
            activeScreen = null
            releaseAll(appContext)
            try {
                screen?.finish()
            } catch (e: RuntimeException) {
            }
        }
    }

    // ------------------------------------------------------------------ 안전 영역

    /**
     * v1.3.0: 상단·좌우 여백은 두지 않는다(풀블리드).
     * 하단 작업표시줄(시스템 바)이 가리는 높이만 패딩한다(상세 설명은 v1.3.0 주석 참고).
     */
    private fun applySafeArea() {
        val current = presentation ?: return
        val w = displayWidth
        val h = displayHeight
        if (w <= 0 || h <= 0) return
        current.setBottomInset(bottomInsetFor(w, h))
    }

    /** visibleArea·stableArea 중 유효한 사각형의 아래 끝을 기준으로 하단 여백만 계산한다. */
    private fun bottomInsetFor(w: Int, h: Int): Int {
        val minHeight = (h * MIN_VISIBLE_FRACTION).toInt()
        var lowest = h
        var found = false
        for (rect in listOfNotNull(visibleArea, stableArea)) {
            val clamped = clampRect(rect, w, h) ?: continue
            // 호스트가 비정상적으로 작은 영역을 보내면 그 사각형은 무시한다.
            if (clamped.height() < minHeight) continue
            if (!found || clamped.bottom < lowest) {
                lowest = clamped.bottom
                found = true
            }
        }
        if (!found) return 0
        val inset = (h - lowest).coerceAtLeast(0)
        return if (inset > (h * MAX_BOTTOM_INSET_FRACTION).toInt()) 0 else inset
    }

    private fun clampRect(source: Rect, w: Int, h: Int): Rect? {
        val clamped = Rect(
            source.left.coerceIn(0, w),
            source.top.coerceIn(0, h),
            source.right.coerceIn(0, w),
            source.bottom.coerceIn(0, h)
        )
        return if (clamped.width() > 0 && clamped.height() > 0) clamped else null
    }

    private fun describeError(e: RuntimeException): String {
        val message = e.message?.takeIf { it.isNotBlank() }
        val name = e.javaClass.simpleName
        return if (message != null) "$name: $message" else name
    }
}
