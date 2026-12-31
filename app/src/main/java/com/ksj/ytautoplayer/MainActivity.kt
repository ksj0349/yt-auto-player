package com.ksj.ytautoplayer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ksj.ytautoplayer.car.CarCategory
import com.ksj.ytautoplayer.car.CarPlaybackService
import com.ksj.ytautoplayer.car.CarWebHolder
import com.ksj.ytautoplayer.player.YoutubeUrlParser

/** 앱을 열었을 때 나오는 시작 화면. */
class MainActivity : AppCompatActivity() {

    /** 저장된 모드를 라디오 버튼에 반영하는 동안 변경 콜백이 토스트/저장을 하지 않게 막는다. */
    private var syncingCarMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<Button>(R.id.openPlayerButton).setOnClickListener {
            PlayerActivity.start(this)
        }

        findViewById<Button>(R.id.openHomeButton).setOnClickListener {
            PlayerActivity.start(this, YoutubeUrlParser.HOME_URL)
        }

        findViewById<Button>(R.id.carGuideButton).setOnClickListener {
            showCarGuide()
        }

        // v1.4.0: 저장된 차량 화면 모드와 실제 CarAppService 활성 상태를 맞춘 뒤 UI에 반영한다.
        CarCategory.sync(this)
        setupCarModeSwitch()

        // v1.5.0: 차량이 백그라운드에서 재생 중일 때만 보이는 "백그라운드 재생 중지" 카드.
        findViewById<Button>(R.id.stopBackgroundButton).setOnClickListener {
            CarWebHolder.releaseAll(this)
            CarPlaybackService.stop(this)
            updateBackgroundPlaybackUi()
            Toast.makeText(this, R.string.main_bg_stopped_toast, Toast.LENGTH_SHORT).show()
        }

        // Android 13+: 백그라운드 재생 알림 권한. 거부·실패해도 앱은 그대로 동작한다.
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        updateBackgroundPlaybackUi()
    }

    private fun updateBackgroundPlaybackUi() {
        val active = CarWebHolder.isActive || CarPlaybackService.isRunning
        findViewById<View>(R.id.bgPlaybackCard).visibility = if (active) View.VISIBLE else View.GONE
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS)
            }
        } catch (e: RuntimeException) {
            // 권한 요청을 못 해도 백그라운드 재생 자체는 동작한다.
        }
    }

    /** 차량 화면 모드 라디오(분할 WEATHER · 전체 NAVIGATION). */
    private fun setupCarModeSwitch() {
        val group = findViewById<RadioGroup>(R.id.carModeGroup)
        syncingCarMode = true
        group.check(
            if (CarCategory.read(this) == CarCategory.NAVIGATION) {
                R.id.carModeNavigation
            } else {
                R.id.carModeWeather
            }
        )
        syncingCarMode = false

        group.setOnCheckedChangeListener { _, checkedId ->
            if (syncingCarMode) return@setOnCheckedChangeListener
            val mode = if (checkedId == R.id.carModeNavigation) {
                CarCategory.NAVIGATION
            } else {
                CarCategory.WEATHER
            }
            CarCategory.applyMode(this, mode)
            Toast.makeText(this, R.string.car_mode_restart_notice, Toast.LENGTH_LONG).show()
        }
    }

    private fun showCarGuide() {
        AlertDialog.Builder(this)
            .setTitle(R.string.car_guide_title)
            .setMessage(R.string.car_guide_message)
            .setPositiveButton(R.string.car_guide_close, null)
            .show()
    }

    companion object {
        private const val REQ_POST_NOTIFICATIONS = 1500
    }
}
