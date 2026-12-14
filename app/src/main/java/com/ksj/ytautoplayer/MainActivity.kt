package com.ksj.ytautoplayer

import android.os.Bundle
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.ksj.ytautoplayer.player.YoutubeUrlParser

/** 앱을 열었을 때 나오는 시작 화면. */
class MainActivity : AppCompatActivity() {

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
    }

    private fun showCarGuide() {
        AlertDialog.Builder(this)
            .setTitle(R.string.car_guide_title)
            .setMessage(R.string.car_guide_message)
            .setPositiveButton(R.string.car_guide_close, null)
            .show()
    }
}
