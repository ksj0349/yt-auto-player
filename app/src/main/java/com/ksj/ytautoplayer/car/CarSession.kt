package com.ksj.ytautoplayer.car

import android.content.Intent
import android.graphics.Rect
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

/** 차량 화면 세션. 화면 하나만 쓰므로 Screen을 바로 돌려준다. */
class CarSession : Session() {

    override fun onCreateScreen(intent: Intent): Screen = CarWebScreen(carContext)
}

/**
 * 차량 화면에 m.youtube.com 웹뷰를 띄우는 화면.
 *
 * 구조(v1.5.0):
 *  - NavigationTemplate + SurfaceCallback으로 차량 호스트가 준 Surface를 받는다.
 *  - VirtualDisplay·Presentation·WebView 는 [CarWebHolder] 가 프로세스 싱글턴으로 소유·보존한다.
 *    이 Screen 은 차량 호스트와의 창구일 뿐이며, 다른 앱 전환·앱서랍·후방카메라로 인한
 *    ON_STOP / onSurfaceDestroyed / ON_DESTROY 에서 WebView 를 파괴하거나 영상을 일시정지하지 않는다.
 *    (오디오 포커스와 포그라운드 알림은 [CarPlaybackService] 가 맡는다.)
 *  - 화면이 다시 붙으면 CarWebHolder 가 살아 있는 VirtualDisplay 에 새 Surface 만 갈아 끼워
 *    리프레쉬 없이 보던 시점부터 이어서 보여 준다.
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

    /** 이 화면에서 발생한 오류(WebView·가상 디스플레이 생성 오류는 CarWebHolder.error 로 들어온다). */
    private var screenError: String? = null

    init {
        CarWebHolder.attachScreen(this)
        try {
            val manager = appManager
            if (manager == null) {
                screenError = carContext.getString(R.string.car_error_no_app_manager)
            } else {
                manager.setSurfaceCallback(this)
            }
        } catch (e: RuntimeException) {
            screenError = describeError(e)
        }

        lifecycle.addObserver(object : LifecycleEventObserver {
            override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        // 화면이 실제로 보이는 동안 포그라운드 서비스(백그라운드 재생)를 챙긴다.
                        CarWebHolder.onScreenStarted()
                    }
                    Lifecycle.Event.ON_STOP -> {
                        // v1.5.0: ON_STOP 에서 오디오 포커스를 버리거나 영상을 일시정지하지 않는다.
                        // 네이버지도·앱서랍·후방카메라로 잠시 가려져도 소리는 계속 재생된다.
                        CarWebHolder.onScreenStopped()
                    }
                    Lifecycle.Event.ON_DESTROY -> {
                        try {
                            appManager?.setSurfaceCallback(null)
                        } catch (e: RuntimeException) {
                        }
                        // WebView·Presentation·VirtualDisplay 는 파괴하지 않는다(CarWebHolder 가 보존).
                        CarWebHolder.detachScreen(this@CarWebScreen)
                    }
                    else -> Unit
                }
            }
        })
    }

    // ------------------------------------------------------------------ 템플릿

    override fun onGetTemplate(): Template {
        return try {
            val error = screenError ?: CarWebHolder.error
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
        screenError = null
        CarWebHolder.clearError()
        if (!CarWebHolder.isActive) {
            // 표면을 다시 등록해 호스트가 표면을 다시 보내도록 유도한다.
            // (VirtualDisplay·Presentation 이 살아 있으면 onSurfaceAvailable 이 이어받는다.)
            try {
                appManager?.setSurfaceCallback(null)
                appManager?.setSurfaceCallback(this)
            } catch (e: RuntimeException) {
                screenError = describeError(e)
            }
        }
        try {
            invalidate()
        } catch (e: RuntimeException) {
        }
    }

    // ------------------------------------------------------------- Surface 수신

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        CarWebHolder.bind(carContext)
        val error = CarWebHolder.onSurfaceAvailable(surfaceContainer)
        val changed = error != null || screenError != null
        screenError = error
        if (changed) {
            try {
                invalidate()
            } catch (e: RuntimeException) {
            }
        }
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        CarWebHolder.onVisibleAreaChanged(visibleArea)
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        CarWebHolder.onStableAreaChanged(stableArea)
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        // v1.5.0: 화면 표면만 떼어 낸다. Presentation·WebView 파괴·pauseVideo 는 없다.
        CarWebHolder.onSurfaceDestroyed()
    }

    override fun onClick(x: Float, y: Float) {
        CarWebHolder.tap(x, y)
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        CarWebHolder.scrollBy(distanceX, distanceY)
    }
}
