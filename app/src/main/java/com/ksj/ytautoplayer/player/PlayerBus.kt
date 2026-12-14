package com.ksj.ytautoplayer.player

/**
 * 리시버(브로드캐스트)와 화면(액티비티) 사이의 얇은 연결고리.
 *
 * 액티비티가 살아 있을 때만 listener가 등록되므로, 플레이어가 없는데 명령이 오면
 * 조용히 무시된다. 그래서 액티비티를 붙잡고 있는 누수도 생기지 않는다.
 */
object PlayerBus {

    interface Listener {
        fun onCommand(command: String)
    }

    @Volatile
    var listener: Listener? = null

    fun dispatch(command: String) {
        listener?.onCommand(command)
    }
}
