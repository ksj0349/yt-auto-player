package com.ksj.ytautoplayer

import android.os.Bundle
import android.widget.Button
import android.widget.RadioGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ksj.ytautoplayer.car.CarCategory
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
}
