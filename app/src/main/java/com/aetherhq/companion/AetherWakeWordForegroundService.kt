package com.aetherhq.companion

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat

/**
 * Silent Background Wake-Word Service:
 * - Automatically paused while MainActivity is open in foreground (so Live Voice WebView has 100% mic access — zero "Could not start audio source"!)
 * - Silences the annoying Android SpeechRecognizer start/stop beep cleanly
 * - Uses official Android High-Priority FullScreenIntent + Screen WakeLock so Honor/Samsung/Android 14 reliably wakes ABOVE the lock screen
 */
class AetherWakeWordForegroundService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastTriggerMs = 0L
    private var isStopped = false
    private var consecutiveErrors = 0

    companion object {
        const val ACTION_STOP_SERVICE = "com.aetherhq.companion.STOP_WAKE_SERVICE"
        @Volatile var isRunning = false
    }

    private val targetRules: List<Pair<String, List<String>>> = listOf(
        "meeting" to listOf("ميتينج", "ميتنج", "اجتماع", "تجمعوا", "اتجمعوا", "اجمع الفريق", "boardroom", "meeting"),
        "study" to listOf("أثينا", "اثينا", "اتينا", "athena"),
        "notebook" to listOf("سيج", "نوتبوك", "sage"),
        "ops" to listOf("كرونوس", "chronos"),
        "analytics" to listOf("فيكتور", "vector"),
        "research" to listOf("أطلس", "اطلس", "atlas"),
        "focus" to listOf("بالس", "pulse"),
        "ceo" to listOf("نوفا", "جوفا", "nova", "jova")
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        isStopped = false
        startForegroundNotification()
        acquirePartialWakeLock()
        mainHandler.postDelayed({ startListeningLoop() }, 500)
    }

    private fun startForegroundNotification() {
        val channelId = "aether_wake_silent_v2"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(channelId, "Aether HQ Voice Standby", NotificationManager.IMPORTANCE_MIN).apply {
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val stopIntent = Intent(this, AetherWakeWordForegroundService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPending = PendingIntent.getService(
            this, 2001, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Aether HQ — في وضع الاستعداد الصامت")
            .setContentText("نادِ: يا نوفا، يا أثينا، يا سيج، أو اعملوا ميتينج")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setSilent(true)
            .setOngoing(true)
            .addAction(0, "إيقاف الاستماع", stopPending)
            .build()
        startForeground(1001, notif)
    }

    private fun acquirePartialWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherHQ::VoiceWakeLock")
        wakeLock?.acquire(12 * 60 * 60 * 1000L)
    }

    private fun muteBeepBriefly(block: () -> Unit) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
        } catch (_: Exception) {}
        block()
        mainHandler.postDelayed({
            try {
                am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0)
                am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: Exception) {}
        }, 450)
    }

    private fun startListeningLoop() {
        if (isStopped) return
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                consecutiveErrors = 0
                handleSpeechBundle(results)
                scheduleRestart(1200L)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                consecutiveErrors = 0
                handleSpeechBundle(partialResults)
            }
            override fun onError(error: Int) {
                consecutiveErrors++
                val delayMs = when {
                    error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 4000L
                    consecutiveErrors >= 3 -> 3500L
                    else -> 2000L
                }
                scheduleRestart(delayMs)
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L)
        }
        muteBeepBriefly {
            try {
                recognizer?.startListening(intent)
            } catch (_: Exception) {
                scheduleRestart(3000L)
            }
        }
    }

    private fun handleSpeechBundle(bundle: Bundle?) {
        val heard = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.joinToString(" ")?.lowercase() ?: return
        val now = System.currentTimeMillis()
        if (now - lastTriggerMs < 5000L) return

        for ((target, patterns) in targetRules) {
            if (patterns.any { heard.contains(it) }) {
                lastTriggerMs = now
                launchLockScreenOrb(target)
                return
            }
        }
    }

    private fun launchLockScreenOrb(target: String) {
        // Release microphone immediately so VoiceOverlayActivity can record smoothly
        isStopped = true
        mainHandler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null

        // Wake the screen hardware briefly
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val screenLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "AetherHQ::WakeScreen"
            )
            screenLock.acquire(5000L)
        } catch (_: Exception) {}

        val fullScreenIntent = Intent(this, VoiceOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("voiceTarget", target)
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this, 3001, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val wakeChannelId = "aether_wake_call_v2"
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val callChannel = NotificationChannel(wakeChannelId, "Aether HQ Voice Wake", NotificationManager.IMPORTANCE_HIGH).apply {
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(callChannel)
        }

        val callNotif = NotificationCompat.Builder(this, wakeChannelId)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Aether HQ — معاك الآن")
            .setContentText("اضغط للتحدث فوراً")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setAutoCancel(true)
            .build()

        nm.notify(3002, callNotif)
        try {
            startActivity(fullScreenIntent)
        } catch (_: Exception) {}
        stopSelf()
    }

    private fun scheduleRestart(delayMs: Long) {
        if (isStopped) return
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.postDelayed({ startListeningLoop() }, delayMs)
    }

    override fun onDestroy() {
        isStopped = true
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        if (wakeLock?.isHeld == true) wakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
