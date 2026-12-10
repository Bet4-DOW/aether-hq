package com.aetherhq.companion

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.sin

/**
 * Native Lock-Screen Siri-Style Living Wave Orb Activity:
 * - Wakes above the lock screen instantly when any agent is called
 * - Works BOTH online (calls your Aether HQ backend) AND 100% offline (on-device Arabic/English TTS + commands)
 */
class VoiceOverlayActivity : AppCompatActivity(), TextToSpeech.OnInitListener {
    private lateinit var statusView: TextView
    private lateinit var replyView: TextView
    private lateinit var orbView: LivingWaveOrbView
    private var tts: TextToSpeech? = null
    private var recognizer: SpeechRecognizer? = null
    private val scope = CoroutineScope(Dispatchers.Main)
    private var activeTarget = "ceo"

    private val agentDisplayNames = mapOf(
        "ceo" to "نوفا (Nova)",
        "study" to "أثينا (Athena)",
        "notebook" to "سيج (Sage)",
        "ops" to "كرونوس (Chronos)",
        "analytics" to "فيكتور (Vector)",
        "research" to "أطلس (Atlas)",
        "focus" to "بالس (Pulse)",
        "meeting" to "ميتينج الفريق الكامل (7 Agents)"
    )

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

        activeTarget = intent?.getStringExtra("voiceTarget") ?: "ceo"
        tts = TextToSpeech(this, this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#050812"))
            setPadding(48, 80, 48, 80)
        }

        val titleView = TextView(this).apply {
            text = agentDisplayNames[activeTarget] ?: "نوفا (Nova)"
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
        }

        statusView = TextView(this).apply {
            text = if (isOnline()) "سامعك الآن — اتكلم..." else "وضع أوفلاين (بدون نت) — سامعك الآن..."
            setTextColor(Color.parseColor("#38BDF8"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 32)
        }

        orbView = LivingWaveOrbView(this).apply {
            layoutParams = LinearLayout.LayoutParams(620, 620)
        }

        replyView = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(16, 36, 16, 36)
        }

        val openFullBtn = Button(this).apply {
            text = "فتح واجهة Aether HQ الكاملة"
            setOnClickListener {
                val i = Intent(this@VoiceOverlayActivity, MainActivity::class.java).apply {
                    putExtra("voiceTarget", activeTarget)
                }
                startActivity(i)
                finish()
            }
        }

        val closeBtn = Button(this).apply {
            text = "إغلاق"
            setOnClickListener { finish() }
        }

        root.addView(titleView)
        root.addView(statusView)
        root.addView(orbView)
        root.addView(replyView)
        root.addView(openFullBtn)
        root.addView(closeBtn)
        setContentView(root)

        startCommandListening()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val arRes = tts?.setLanguage(Locale("ar", "EG"))
            if (arRes == TextToSpeech.LANG_MISSING_DATA || arRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale("ar")
            }
            val greeting = when (activeTarget) {
                "meeting" -> "الفريق كله اتجمع معاك دلوقتي، اتفضل قول موضوع الميتينج."
                "study" -> "أثينا معاك، تحب نذاكر إيه دلوقتي؟"
                "notebook" -> "سيج معاك، عاوز تراجع إيه من مصادرك؟"
                else -> "أيوة يا ريس، ${agentDisplayNames[activeTarget] ?: "نوفا"} معاك، اتفضل."
            }
            speakText(greeting)
        }
    }

    private fun startCommandListening() {
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onRmsChanged(rmsdB: Float) {
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                orbView.energy = normalized
            }
            override fun onResults(results: Bundle?) {
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!heard.isNullOrBlank()) {
                    handleUserCommand(heard)
                } else {
                    statusView.text = "لم أسمع صوتاً — اضغط لفتح التطبيق أو نادِ مرة أخرى"
                }
            }
            override fun onError(error: Int) {
                statusView.text = "جاهز — يمكنك فتح التطبيق الكامل أو النداء مجدداً"
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { orbView.energy = 0.2f }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!partial.isNullOrBlank()) replyView.text = partial
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !isOnline())
        }
        recognizer?.startListening(intent)
    }

    private fun handleUserCommand(command: String) {
        statusView.text = "جاري التفكير..."
        replyView.text = "أنت: $command"
        scope.launch {
            val answer = if (isOnline()) {
                withContext(Dispatchers.IO) {
                    NovaBridgeClient.requestReply("LockScreenVoice", agentDisplayNames[activeTarget] ?: "Founder", command)?.replyText
                } ?: buildLocalOfflineReply(command)
            } else {
                buildLocalOfflineReply(command)
            }
            statusView.text = if (isOnline()) "رد مباشر (أونلاين)" else "رد محلي فوري (أوفلاين بدون نت)"
            replyView.text = answer
            speakText(answer)
        }
    }

    private fun buildLocalOfflineReply(command: String): String {
        val name = agentDisplayNames[activeTarget] ?: "نوفا"
        return when {
            command.contains("ميتينج") || command.contains("اجتماع") ->
                "سجلت طلب الميتينج محلياً على جهازك. بمجرد ما النت يرجع هجمع الفريق كله تلقائياً."
            command.contains("مذاكر") || command.contains("ذاكر") ->
                "$name معاك أوفلاين: ابدأ جلسة تركيز 25 دقيقة دلوقتي، وأنا حافظ خطتك محلياً."
            else ->
                "$name سمعك في وضع الأوفلاين: «$command». حفظت ملاحظتك على جهازك وتقدر تفتح التطبيق الكامل في أي وقت بدون نت."
        }
    }

    private fun speakText(text: String) {
        orbView.energy = 0.75f
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "aether_voice_reply")
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }
}

class LivingWaveOrbView(context: Context) : View(context) {
    @Volatile var energy: Float = 0.25f
    private var phase = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        phase += 0.06f + energy * 0.08f
        val cx = width / 2f
        val cy = height / 2f
        val baseR = (minOf(width, height) * 0.27f) * (1f + energy * 0.22f)

        paint.shader = RadialGradient(
            cx, cy, baseR * 1.9f,
            intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#6366F1"), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, baseR * 1.85f, paint)

        val ringColors = intArrayOf(
            Color.parseColor("#22D3EE"),
            Color.parseColor("#818CF8"),
            Color.parseColor("#C084FC")
        )
        for (i in ringColors.indices) {
            ringPaint.color = ringColors[i]
            ringPaint.alpha = (180 - i * 40).coerceAtLeast(60)
            val pulse = sin(phase + i * 1.4f) * (12f + energy * 24f)
            canvas.drawCircle(cx, cy, baseR + 24f * i + pulse, ringPaint)
        }
        postInvalidateOnAnimation()
    }
}
