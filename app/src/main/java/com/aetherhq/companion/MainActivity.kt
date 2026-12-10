package com.aetherhq.companion

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.util.Locale

/**
 * Aether HQ Standalone Native Android App (Tablet + Phone Edition — Option 1):
 * - Exposes window.AetherAndroid JavascriptInterface directly to the WebView for TRUE OS control:
 *   1) Real Android Clock Alarms (AlarmClock.ACTION_SET_ALARM)
 *   2) Real Study Mode Do Not Disturb (NotificationManager.setInterruptionFilter)
 *   3) Direct App Launching (WhatsApp, Telegram, YouTube, Clock, Gmail, Calendar, Settings)
 *   4) Native Offline Arabic/English TTS
 *   5) 1-Tap Android OS Permission Screens (Notifications, DND, Accessibility)
 * - Clean Chrome User-Agent + Third-Party Cookies + Native Popup WebView Overlay (smooth Google Sign-In)
 * - Responsive Tablet & Large-Screen split-window ready (zero reload on rotation!)
 */
class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {
    private lateinit var rootContainer: FrameLayout
    private lateinit var webView: WebView
    private var activePopupView: WebView? = null
    private var nativeTts: TextToSpeech? = null
    private val appBaseUrl = "https://ais-dev-4lsdpqgt4whj2d5cyjgg7y-389422631685.europe-west2.run.app"

    private fun cleanChromeUserAgent(rawUa: String): String {
        return rawUa
            .replace("; wv", "")
            .replace(Regex("Version/[0-9.]+\\s*"), "")
            .trim()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS),
            101
        )

        nativeTts = TextToSpeech(this, this)

        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#090C12"))
        }

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#090C12"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(true)
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.userAgentString = cleanChromeUserAgent(settings.userAgentString)
            settings.cacheMode = if (isOnline()) WebSettings.LOAD_DEFAULT else WebSettings.LOAD_CACHE_ELSE_NETWORK
            cookieManager.setAcceptThirdPartyCookies(this, true)

            // Expose Option 1 Native OS Control Bridge as window.AetherAndroid
            addJavascriptInterface(AetherOsBridge(), "AetherAndroid")

            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    request.grant(request.resources)
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    closePopupIfOpen()
                    val popup = WebView(this@MainActivity).apply {
                        setBackgroundColor(Color.parseColor("#090C12"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(true)
                        settings.userAgentString = cleanChromeUserAgent(settings.userAgentString)
                        cookieManager.setAcceptThirdPartyCookies(this, true)
                        webViewClient = WebViewClient()
                        webChromeClient = object : WebChromeClient() {
                            override fun onCloseWindow(window: WebView?) {
                                closePopupIfOpen()
                            }
                        }
                    }
                    activePopupView = popup
                    rootContainer.addView(
                        popup,
                        FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                        )
                    )
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    transport.webView = popup
                    resultMsg.sendToTarget()
                    return true
                }
            }
        }

        rootContainer.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootContainer)
        loadTargetFromIntent(intent)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = nativeTts?.setLanguage(Locale("ar", "EG"))
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                nativeTts?.language = Locale("ar")
            }
        }
    }

    inner class AetherOsBridge {
        @JavascriptInterface
        fun isNativeApp(): Boolean = true

        @JavascriptInterface
        fun getDeviceSummary(): String = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"

        @JavascriptInterface
        fun setSystemAlarm(hour: Int, minute: Int, label: String): Boolean {
            return try {
                val safeHour = hour.coerceIn(0, 23)
                val safeMin = minute.coerceIn(0, 59)
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, safeHour)
                    putExtra(AlarmClock.EXTRA_MINUTES, safeMin)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Aether HQ Alarm" })
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun setStudyDnd(enable: Boolean): Boolean {
            return try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !nm.isNotificationPolicyAccessGranted) {
                    val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(intent)
                    return false
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    nm.setInterruptionFilter(
                        if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                        else NotificationManager.INTERRUPTION_FILTER_ALL
                    )
                    true
                } else {
                    false
                }
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun openApp(appQuery: String): Boolean {
            return try {
                val q = appQuery.lowercase(Locale.ROOT).trim()
                val knownPackages = mapOf(
                    "whatsapp" to "com.whatsapp",
                    "واتساب" to "com.whatsapp",
                    "telegram" to "org.telegram.messenger",
                    "تيليجرام" to "org.telegram.messenger",
                    "youtube" to "com.google.android.youtube",
                    "يوتيوب" to "com.google.android.youtube",
                    "gmail" to "com.google.android.gm",
                    "calendar" to "com.google.android.calendar",
                    "chrome" to "com.android.chrome",
                    "clock" to "com.google.android.deskclock",
                    "الساعة" to "com.google.android.deskclock"
                )
                val pkg = knownPackages.entries.firstOrNull { q.contains(it.key) }?.value
                if (pkg != null) {
                    val launch = packageManager.getLaunchIntentForPackage(pkg)
                    if (launch != null) {
                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(launch)
                        return true
                    }
                }
                if (q.contains("setting") || q.contains("إعدادات")) {
                    startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return true
                }
                false
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun speakAloud(text: String): Boolean {
            return try {
                nativeTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "aether_native_tts")
                true
            } catch (_: Exception) {
                false
            }
        }

        @JavascriptInterface
        fun openPermissionScreen(kind: String): Boolean {
            return try {
                val action = when (kind) {
                    "notifications" -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                    "dnd" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
                    "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                    else -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                }
                startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        stopService(Intent(this, AetherWakeWordForegroundService::class.java))
    }

    override fun onStop() {
        super.onStop()
        val svc = Intent(this, AetherWakeWordForegroundService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(svc)
            } else {
                startService(svc)
            }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        nativeTts?.shutdown()
        super.onDestroy()
    }

    private fun closePopupIfOpen() {
        activePopupView?.let { popup ->
            rootContainer.removeView(popup)
            popup.destroy()
            activePopupView = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activePopupView != null) {
            closePopupIfOpen()
            return
        }
        if (webView.canGoBack()) {
            webView.goBack()
            return
        }
        super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        loadTargetFromIntent(intent)
    }

    private fun loadTargetFromIntent(intent: Intent?) {
        val voiceTarget = intent?.getStringExtra("voiceTarget")
        val url = if (!voiceTarget.isNullOrBlank()) {
            "$appBaseUrl/?voiceTarget=$voiceTarget"
        } else {
            appBaseUrl
        }
        webView.loadUrl(url)
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
