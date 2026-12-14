package com.ksj.ytautoplayer.player

import android.net.Uri

/**
 * 유튜브 주소를 다루는 작은 도우미.
 *
 * 지원하는 형태
 *  - https://m.youtube.com/watch?v=VIDEO_ID
 *  - https://www.youtube.com/watch?v=VIDEO_ID&t=30s
 *  - https://youtu.be/VIDEO_ID
 *  - https://www.youtube.com/shorts/VIDEO_ID
 *  - https://www.youtube.com/live/VIDEO_ID
 *  - https://www.youtube.com/embed/VIDEO_ID
 */
object YoutubeUrlParser {

    const val HOME_URL = "https://m.youtube.com/"

    private const val LIVE_CHAT_URL_FORMAT = "https://www.youtube.com/live_chat?is_popout=1&v=%s"
    private const val WATCH_URL_FORMAT = "https://www.youtube.com/watch?v=%s"

    private val VIDEO_ID_PATTERN = Regex("^[A-Za-z0-9_-]{6,20}$")

    /** 현재 주소에서 영상 ID를 뽑는다. 영상 페이지가 아니면 null. */
    fun extractVideoId(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val uri = try {
            Uri.parse(rawUrl)
        } catch (e: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null

        val host = uri.host?.lowercase() ?: return null
        val isYoutubeHost = host == "youtu.be" ||
            host.endsWith("youtube.com") ||
            host.endsWith("youtube-nocookie.com")
        if (!isYoutubeHost) return null

        val queryId = uri.getQueryParameter("v")
        if (isValidId(queryId)) return queryId

        val segments = uri.pathSegments
        if (host == "youtu.be") {
            if (segments.isNotEmpty() && isValidId(segments[0])) return segments[0]
            return null
        }

        if (segments.size >= 2) {
            val marker = segments[0].lowercase()
            val candidate = segments[1]
            if ((marker == "shorts" || marker == "live" || marker == "embed" || marker == "v") &&
                isValidId(candidate)
            ) {
                return candidate
            }
        }
        return null
    }

    /** 라이브 채팅 팝아웃 주소. */
    fun liveChatUrl(videoId: String): String = LIVE_CHAT_URL_FORMAT.format(videoId)

    /** 댓글 패널에서 쓰는 데스크톱 시청 주소. */
    fun watchUrl(videoId: String): String = WATCH_URL_FORMAT.format(videoId)

    /** 유튜브 안에서 머물러야 하는 주소인지 확인한다. */
    fun isYouTubeHost(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val host = try {
            Uri.parse(rawUrl).host?.lowercase()
        } catch (e: Exception) {
            null
        } ?: return false
        return host == "youtu.be" ||
            host.endsWith("youtube.com") ||
            host.endsWith("youtube-nocookie.com")
    }

    private fun isValidId(candidate: String?): Boolean {
        if (candidate == null) return false
        return VIDEO_ID_PATTERN.matches(candidate)
    }
}
