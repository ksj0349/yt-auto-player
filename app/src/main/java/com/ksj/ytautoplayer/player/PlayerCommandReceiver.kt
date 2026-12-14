package com.ksj.ytautoplayer.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ksj.ytautoplayer.PlayerActivity

/**
 * 차량 화면에서 보낸 명령을 폰 앱 안에서 처리한다.
 * 매니페스트에 exported=false로 등록되어 이 앱만 보낼 수 있다.
 */
class PlayerCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PlayerCommand.ACTION_OPEN_PLAYER -> {
                val url = intent.getStringExtra(PlayerCommand.EXTRA_URL)
                PlayerActivity.start(context, url)
            }

            PlayerCommand.ACTION_PLAYER_COMMAND -> {
                val command = intent.getStringExtra(PlayerCommand.EXTRA_COMMAND) ?: return
                PlayerBus.dispatch(command)
            }
        }
    }
}
