package com.ksj.ytautoplayer.car

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ksj.ytautoplayer.MainActivity
import com.ksj.ytautoplayer.R

/**
 * v1.5.0: 차량 화면을 떠나도(네이버지도·앱서랍·후방카메라) 유튜브 소리가 백그라운드에서
 * 계속 재생되도록 프로세스를 살려 두는 **포그라운드 서비스(mediaPlayback)** 이자
 * **오디오 포커스 관리자**.
 *
 * - 재생 중 상태 알림(저중요도·무음)을 띄우고, 알림의 "종료" 버튼을 누르면
 *   [CarWebHolder.releaseAll] 로 WebView·VirtualDisplay·Presentation·오디오 포커스를 모두 정리한다.
 * - 오디오 포커스:
 *     * LOSS_TRANSIENT_CAN_DUCK(내비 안내 음성 등) → 멈추지 않는다(볼륨 유지).
 *     * LOSS_TRANSIENT(전화 수신 등) → 일시정지했다가 GAIN 이 오면 이어서 재생한다.
 *     * LOSS(다른 음악 앱이 영구 재생) → 일시정지하고 자동 재개하지 않는다.
 * - ON_STOP·onSurfaceDestroyed 에서는 이 서비스가 오디오 포커스를 버리지 않는다.
 */
class CarPlaybackService : Service() {

    private var audioFocusRequest: AudioFocusRequest? = null
    private var pausedForTransient = false
    private var wakeLock: PowerManager.WakeLock? = null

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // 다른 음악 앱이 포커스를 영구히 가져갔다: 일시정지하고 자동 재개하지 않는다.
                pausedForTransient = false
                CarWebHolder.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // 전화 수신 등: 잠시 멈췄다가 포커스가 돌아오면 이어서 재생한다.
                pausedForTransient = true
                CarWebHolder.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 내비 안내 음성 등: 영상을 멈추지 않고 볼륨만 유지한다.
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedForTransient) {
                    pausedForTransient = false
                    CarWebHolder.resume()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP) {
            handleStop()
            return START_NOT_STICKY
        }
        if (!CarWebHolder.isActive) {
            // 시스템 재시작 등으로 재생할 웹뷰가 없으면 서비스를 유지하지 않는다.
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        requestAudioFocus()
        acquireWakeLock()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        abandonAudioFocus()
        releaseWakeLock()
        isRunning = false
        super.onDestroy()
    }

    // ------------------------------------------------------------------ 포그라운드

    private fun startAsForeground() {
        val notification = buildNotification()
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            isRunning = true
        } catch (e: RuntimeException) {
            // Android 12+ 백그라운드 FGS 시작 제한·권한 거부 등으로 실패해도 앱이 죽지 않게 한다.
            stopSelf()
        }
    }

    private fun buildNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, CarPlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_playing_title))
            .setContentText(getString(R.string.notif_playing_text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .build()
    }

    private fun ensureChannel() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        } catch (e: RuntimeException) {
            // 채널을 만들지 못해도 서비스 자체는 동작한다.
        }
    }

    /** 알림의 "종료" 버튼: WebView·VirtualDisplay·AudioFocus·서비스를 모두 정리한다. */
    private fun handleStop() {
        CarWebHolder.releaseAll(this)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ------------------------------------------------------------------ 오디오 포커스

    private fun requestAudioFocus() {
        if (audioFocusRequest != null) return
        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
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
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            audioManager?.abandonAudioFocusRequest(request)
        } catch (e: RuntimeException) {
        }
    }

    // ------------------------------------------------------------------ CPU 유지

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire()
            wakeLock = lock
        } catch (e: RuntimeException) {
            wakeLock = null
        }
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        wakeLock = null
        try {
            if (lock.isHeld) lock.release()
        } catch (e: RuntimeException) {
        }
    }

    companion object {
        private const val CHANNEL_ID = "ytap_background_playback"
        private const val NOTIFICATION_ID = 1500
        private const val WAKE_LOCK_TAG = "yt-auto-player:playback"
        private const val ACTION_START = "com.ksj.ytautoplayer.action.PLAYBACK_START"
        private const val ACTION_STOP = "com.ksj.ytautoplayer.action.PLAYBACK_STOP"

        /** 포그라운드 서비스(백그라운드 재생)가 실행 중인지. MainActivity 버튼 표시에 쓴다. */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** 포그라운드 서비스를 시작한다. 이미 실행 중이면 알림·포커스만 갱신한다. */
        fun start(context: Context) {
            try {
                val intent = Intent(context, CarPlaybackService::class.java).setAction(ACTION_START)
                ContextCompat.startForegroundService(context, intent)
            } catch (e: RuntimeException) {
                // Android 12+ 백그라운드 FGS 시작 제한 등: 서비스 없이도 화면·재생은 유지한다.
            }
        }

        /** 서비스만 정리한다(웹뷰 정리는 [CarWebHolder.releaseAll] 이 먼저 한다). */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, CarPlaybackService::class.java))
            } catch (e: RuntimeException) {
            }
            isRunning = false
        }
    }
}
