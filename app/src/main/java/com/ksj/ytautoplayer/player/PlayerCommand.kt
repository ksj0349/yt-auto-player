package com.ksj.ytautoplayer.player

import android.content.Context
import android.content.Intent

/**
 * 폰 플레이어와 차량 화면(Car App Service) 사이의 명령 규약.
 *
 * 차량 화면은 영상을 그릴 수 없으므로, 차량에서 누른 버튼을 브로드캐스트로 폰 앱에
 * 전달한다. 모두 같은 앱 안에서만 오가는 내부 명령이다.
 */
object PlayerCommand {

    const val ACTION_OPEN_PLAYER = "com.ksj.ytautoplayer.action.OPEN_PLAYER"
    const val ACTION_PLAYER_COMMAND = "com.ksj.ytautoplayer.action.PLAYER_COMMAND"

    const val EXTRA_URL = "com.ksj.ytautoplayer.extra.URL"
    const val EXTRA_COMMAND = "com.ksj.ytautoplayer.extra.COMMAND"

    const val COMMAND_HOME = "home"
    const val COMMAND_RELOAD = "reload"
    const val COMMAND_TOGGLE_CHAT = "toggle_chat"
    const val COMMAND_TOGGLE_COMMENTS = "toggle_comments"
    const val COMMAND_PLAY_PAUSE = "play_pause"

    /** 폰에서 플레이어 화면을 연다. url이 비어 있으면 마지막 화면을 유지한다. */
    fun openPlayer(context: Context, url: String? = null) {
        val intent = Intent(ACTION_OPEN_PLAYER)
        intent.setPackage(context.packageName)
        if (!url.isNullOrBlank()) {
            intent.putExtra(EXTRA_URL, url)
        }
        context.sendBroadcast(intent)
    }

    /** 이미 열려 있는 플레이어에 명령을 보낸다. */
    fun send(context: Context, command: String) {
        val intent = Intent(ACTION_PLAYER_COMMAND)
        intent.setPackage(context.packageName)
        intent.putExtra(EXTRA_COMMAND, command)
        context.sendBroadcast(intent)
    }
}
