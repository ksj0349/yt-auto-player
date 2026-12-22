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
import androidx.car.app.model.CarIcon
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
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
        // NavigationTemplate의 ActionStrip은 액션 4개 이하, 글자 제목 액션 4개 이하,
        // 기본(primary) 액션 1개 이하만 허용한다. 아이콘만 있는 커스텀 액션 3개는 이 안에 든다.
        val actionStrip = ActionStrip.Builder()
            .addAction(iconAction(R.drawable.ic_back) { goBack() })
            .addAction(iconAction(R.drawable.ic_home) { presentation?.goHome() })
            .addAction(iconAction(R.drawable.ic_refresh) { presentation?.reload() })
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }

    private fun iconAction(iconRes: Int, onClick: () -> Unit): Action =
        Action.Builder()
            .setIcon(
                CarIcon.Builder(
                    IconCompat.createWithResource(carContext, iconRes)
                ).build()
            )
            .setOnClickListener { onClick() }
            .build()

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

    private fun goBack() {
        if (presentation?.goBack() == true) return
        finish()
    }

    // ------------------------------------------------------------- Surface 수신

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface
        val previous = currentSurface
        // 이전 표면·가상 디스플레이·웹뷰를 정리한다(같은 Surface 인스턴스면 Surface 자체는 유지).
        releasePresentation(releaseSurface = previous != null && previous !== surface)

        if (surface == null || !surface.isValid ||
            surfaceContainer.width <= 0 || surfaceContainer.height <= 0 || surfaceContainer.dpi <= 0
        ) {
            if (surface != null) releaseSurfaceSafely(surface)
            currentSurface = null
            displayWidth = 0
            displayHeight = 0
            displayDpi = 0
            return
        }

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
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        this.stableArea = Rect(stableArea)
        applySafeArea()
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
            presentation = webPresentation
            presentationError = null
            webPresentation.show()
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

    private fun applySafeArea() {
        val current = presentation ?: return
        val w = displayWidth
        val h = displayHeight
        if (w <= 0 || h <= 0) return
        val bounds = safeBounds(w, h)
        current.setContentPadding(
            bounds.left,
            bounds.top,
            (w - bounds.right).coerceAtLeast(0),
            (h - bounds.bottom).coerceAtLeast(0)
        )
    }

    private fun safeBounds(w: Int, h: Int): Rect {
        val full = Rect(0, 0, w, h)
        if (w <= 0 || h <= 0) return full
        val bounds = Rect(full)
        val visible = visibleArea?.takeIf { !it.isEmpty }?.let { clampRect(it, w, h) }
        if (visible != null && !bounds.intersect(visible)) return full
        val stable = stableArea?.takeIf { !it.isEmpty }?.let { clampRect(it, w, h) }
        if (stable != null && !bounds.intersect(stable)) return full
        // 호스트가 비정상적으로 작은 영역을 보내면 무시하고 전체 화면을 쓴다.
        val minWidth = (w * MIN_VISIBLE_FRACTION).toInt()
        val minHeight = (h * MIN_VISIBLE_FRACTION).toInt()
        if (bounds.width() < minWidth || bounds.height() < minHeight) return full
        return bounds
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
    }
}
