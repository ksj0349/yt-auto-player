package com.ksj.ytautoplayer.car

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.ksj.ytautoplayer.R
import com.ksj.ytautoplayer.player.YoutubeUrlParser

/** 차량 화면 세션. 화면 하나만 쓰므로 Screen을 바로 돌려준다. */
class CarSession : Session() {

    override fun onCreateScreen(intent: Intent): Screen = CarWebScreen(carContext)
}

/**
 * 차량 화면에 m.youtube.com 웹뷰를 띄우는 화면.
 *
 * 구조:
 *  - NavigationTemplate + SurfaceCallback으로 차량 호스트가 준 Surface를 받는다.
 *  - 그 Surface를 출력 대상으로 VirtualDisplay를 만들고, 그 가상 디스플레이 위에
 *    Presentation(CarWebPresentation)으로 WebView를 띄운다.
 *  - 차량 터치·스크롤·버튼은 Presentation의 WebView로 전달한다.
 *
 * NavigationTemplate은 Android Auto가 지도·영상 같은 사용자 Surface를 그릴 수 있게 허용하는
 * 템플릿이며, 매니페스트에 NAVIGATION_TEMPLATES·ACCESS_SURFACE 권한과
 * android:minCarApiLevel=5(onClick 사용)가 선언되어 있어야 한다.
 *
 * v1.3.0: car-app 1.4.0의 NavigationTemplate.Builder.build()는 actionStrip이 없으면
 * IllegalStateException("Action strip for this template must be set")을 던지고,
 * ActionStrip.Builder.build()는 액션이 하나도 없으면 IllegalStateException을 던진다.
 * 그래서 호스트 action strip은 최소한의 표준 액션(Action.PAN) 하나만 둔다(터치스크린에서는
 * 표시되지 않음). 뒤로·홈·새로고침 버튼은 CarWebPresentation이 Surface 위에 오버레이로 그린다.
 */
class CarWebScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {

    private val appManager: AppManager? = try {
        carContext.getCarService(AppManager::class.java)
    } catch (e: RuntimeException) {
        null
    }

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: CarWebPresentation? = null
    private var currentSurface: Surface? = null
    private var displayWidth = 0
    private var displayHeight = 0
    private var displayDpi = 0
    private var visibleArea: Rect? = null
    private var stableArea: Rect? = null
    private var presentationError: String? = null

    private var audioFocusRequest: AudioFocusRequest? = null
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
            focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        ) {
            presentation?.pauseVideo()
        }
    }

    init {
        try {
            val manager = appManager
            if (manager == null) {
                presentationError = carContext.getString(R.string.car_error_no_app_manager)
            } else {
                manager.setSurfaceCallback(this)
            }
        } catch (e: RuntimeException) {
            presentationError = describeError(e)
        }

        lifecycle.addObserver(object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        if (presentation != null) requestAudioFocus()
                    }
                    Lifecycle.Event.ON_STOP -> {
                        abandonAudioFocus()
                        presentation?.pauseVideo()
                    }
                    Lifecycle.Event.ON_DESTROY -> {
                        try {
                            appManager?.setSurfaceCallback(null)
                        } catch (e: RuntimeException) {
                        }
                        releasePresentation()
                    }
                    else -> Unit
                }
            }
        })
    }

    // ------------------------------------------------------------------ 템플릿

    override fun onGetTemplate(): Template {
        return try {
            val error = presentationError
            if (error != null) buildErrorTemplate(error) else buildNavigationTemplate()
        } catch (e: RuntimeException) {
            // 템플릿 검증 예외가 onGetTemplate 밖으로 나가면 차량 화면이
            // "치명적인 오류로 실행할 수 없습니다"로 꺼진다. 같은 예외가 날 수 없는
            // 단순 메시지 화면으로 대체해 세션이 살아 있게 한다.
            try {
                buildErrorTemplate(describeError(e))
            } catch (e2: RuntimeException) {
                MessageTemplate.Builder(carContext.getString(R.string.car_error_message))
                    .setTitle(carContext.getString(R.string.car_screen_title))
                    .build()
            }
        }
    }

    private fun buildNavigationTemplate(): Template {
        // car-app 1.4.0: NavigationTemplate은 actionStrip이 필수라 setActionStrip을 뺄 수 없고,
        // ActionStrip은 액션이 최소 1개여야 한다. 그래서 상단을 차지하던 ←·🏠·↻ 커스텀 액션 3개를
        // 표준 PAN 액션 1개로 줄인다. PAN 버튼은 터치스크린에서 표시되지 않고, Android Auto는
        // 상호작용이 없으면 액션 스트립을 스스로 숨기므로 영상 화면을 가리지 않는다.
        // (버튼 동작은 CarWebPresentation의 오버레이 아이콘 바가 맡는다.)
        val actionStrip = ActionStrip.Builder()
            .addAction(Action.PAN)
            .build()

        // 터치·스크롤 콜백(onClick/onScroll)을 받으려면 map action strip에 Action.PAN이 있어야 한다.
        // (터치스크린에서는 이 PAN 버튼이 표시되지 않는다.)
        val mapActionStrip = ActionStrip.Builder()
            .addAction(Action.PAN)
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .setMapActionStrip(mapActionStrip)
            .build()
    }

    private fun buildErrorTemplate(reason: String): Template {
        val message = carContext.getString(R.string.car_error_message) + "\n\n" +
            carContext.getString(R.string.car_error_reason, reason)
        return MessageTemplate.Builder(message)
            .setTitle(carContext.getString(R.string.car_screen_title))
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.car_error_retry))
                    .setOnClickListener { retryAfterError() }
                    .build()
            )
            .build()
    }

    private fun describeError(e: RuntimeException): String {
        val message = e.message?.takeIf { it.isNotBlank() }
        return if (message != null) "${e.javaClass.simpleName}: $message" else e.javaClass.simpleName
    }

    private fun retryAfterError() {
        presentationError = null
        if (presentation == null) {
            if (currentSurface == null) {
                // 표면이 아직 없다면 콜백을 다시 등록해 호스트가 표면을 다시 보내도록 유도한다.
                try {
                    appManager?.setSurfaceCallback(null)
                    appManager?.setSurfaceCallback(this)
                } catch (e: RuntimeException) {
                    presentationError = describeError(e)
                }
            } else {
                createPresentation()
            }
        }
        try {
            invalidate()
        } catch (e: RuntimeException) {
        }
    }

    // ------------------------------------------------------------- Surface 수신

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface
        val previous = currentSurface

        if (surface == null || !surface.isValid ||
            surfaceContainer.width <= 0 || surfaceContainer.height <= 0 || surfaceContainer.dpi <= 0
        ) {
            releasePresentation(releaseSurface = previous != null)
            if (surface != null) releaseSurfaceSafely(surface)
            currentSurface = null
            displayWidth = 0
            displayHeight = 0
            displayDpi = 0
            return
        }

        // v1.4.1: 크기·dpi가 그대로이고 Surface 인스턴스만 바뀐 경우(분할화면 전환 등)에는
        // VirtualDisplay·WebView를 새로 만들지 않고 출력 Surface만 교체한다.
        // 매번 WebView를 부수면 로딩이 끊기고 회색 화면으로 남기 쉽다.
        val display = virtualDisplay
        val sameGeometry = display != null && presentation != null &&
            surfaceContainer.width == displayWidth &&
            surfaceContainer.height == displayHeight &&
            surfaceContainer.dpi == displayDpi
        if (sameGeometry) {
            var reused = true
            if (previous !== surface && display != null) {
                reused = try {
                    display.setSurface(surface)
                    true
                } catch (e: RuntimeException) {
                    false
                }
            }
            if (reused) {
                currentSurface = surface
                if (previous != null && previous !== surface) releaseSurfaceSafely(previous)
                presentation?.ensureActive()
                applySafeArea()
                return
            }
        }

        // 이전 표면·가상 디스플레이·웹뷰를 정리한다(같은 Surface 인스턴스면 Surface 자체는 유지).
        releasePresentation(releaseSurface = previous != null && previous !== surface)

        currentSurface = surface
        displayWidth = surfaceContainer.width
        displayHeight = surfaceContainer.height
        displayDpi = surfaceContainer.dpi
        visibleArea = null
        stableArea = null
        presentationError = null
        createPresentation()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = Rect(visibleArea)
        applySafeArea()
        presentation?.ensureActive()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        this.stableArea = Rect(stableArea)
        applySafeArea()
        presentation?.ensureActive()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        val destroyed = surfaceContainer.surface
        val held = currentSurface
        releasePresentation(releaseSurface = false)
        currentSurface = null
        displayWidth = 0
        displayHeight = 0
        displayDpi = 0
        visibleArea = null
        stableArea = null
        if (held != null) releaseSurfaceSafely(held)
        if (destroyed != null && destroyed !== held) releaseSurfaceSafely(destroyed)
    }

    override fun onClick(x: Float, y: Float) {
        presentation?.tap(x, y)
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        presentation?.scrollBy(distanceX, distanceY)
    }

    // ------------------------------------------------------- VirtualDisplay/Presentation

    private fun createPresentation() {
        val surface = currentSurface ?: return
        val width = displayWidth
        val height = displayHeight
        val dpi = displayDpi
        if (!surface.isValid || width <= 0 || height <= 0 || dpi <= 0) return
        try {
            val displayManager = carContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                ?: throw IllegalStateException(carContext.getString(R.string.car_error_no_display_manager))
            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            val display = displayManager.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                width,
                height,
                dpi,
                surface,
                flags
            ) ?: throw IllegalStateException(carContext.getString(R.string.car_error_virtual_display))
            virtualDisplay = display

            val presentationDisplay = display.display
                ?: throw IllegalStateException(carContext.getString(R.string.car_error_virtual_display))
            val webPresentation = CarWebPresentation(
                carContext = carContext,
                display = presentationDisplay,
                startUrl = YoutubeUrlParser.HOME_URL
            )
            // 오버레이 뒤로 버튼으로 웹뷰 히스토리를 다 되돌렸으면 차량 화면을 닫는다.
            webPresentation.onExitRequested = { finish() }
            presentation = webPresentation
            presentationError = null
            webPresentation.show()
            webPresentation.ensureActive()
            requestAudioFocus()
            applySafeArea()
        } catch (e: RuntimeException) {
            presentationError = describeError(e)
            releasePresentation(releaseSurface = false)
            // 템플릿을 다시 요청받아 에러 원인을 MessageTemplate로 보여 준다.
            try {
                invalidate()
            } catch (e2: RuntimeException) {
            }
        }
    }

    private fun releasePresentation(releaseSurface: Boolean = true) {
        abandonAudioFocus()
        val current = presentation
        presentation = null
        try {
            current?.release()
        } catch (e: RuntimeException) {
        }
        val display = virtualDisplay
        virtualDisplay = null
        try {
            display?.release()
        } catch (e: RuntimeException) {
        }
        if (releaseSurface) {
            val surface = currentSurface
            currentSurface = null
            if (surface != null) releaseSurfaceSafely(surface)
        }
    }

    private fun releaseSurfaceSafely(surface: Surface) {
        try {
            surface.release()
        } catch (e: RuntimeException) {
        }
    }

    // ------------------------------------------------------------------ 안전 영역

    /**
     * v1.3.0: 상단·좌우 여백은 두지 않는다(풀블리드).
     * - v1.2.0은 visibleArea와 stableArea를 교집합해 상단 액션 스트립 높이만큼 루트를 패딩했다.
     *   Android Auto가 액션 스트립을 숨겨도 stableArea는 늘 작은 사각형으로 남기 때문에
     *   영상이 계속 작아 보였다.
     * - 이제 WebView는 Surface 전체를 채우고, 하단 작업표시줄(시스템 바)이 가리는 높이만 패딩한다.
     *   상단 아이콘은 CarWebPresentation의 오버레이 버튼이 4초 뒤 스스로 사라졌다가 터치하면 나타난다.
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

    // ------------------------------------------------------------------ 오디오 포커스

    private fun requestAudioFocus() {
        if (audioFocusRequest != null) return
        try {
            val audioManager = carContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioManager.requestAudioFocus(request)
            audioFocusRequest = request
        } catch (e: RuntimeException) {
            // 오디오 포커스를 받지 못해도 화면과 재생은 계속 시도한다.
            audioFocusRequest = null
        }
    }

    private fun abandonAudioFocus() {
        val request = audioFocusRequest ?: return
        audioFocusRequest = null
        try {
            val audioManager = carContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.abandonAudioFocusRequest(request)
        } catch (e: RuntimeException) {
        }
    }

    companion object {
        private const val VIRTUAL_DISPLAY_NAME = "yt-auto-player-car"
        private const val MIN_VISIBLE_FRACTION = 0.4f
        private const val MAX_BOTTOM_INSET_FRACTION = 0.35f
    }
}
