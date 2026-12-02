package com.example.jarvis

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Servicio en primer plano que escucha de forma continua.
 * Cuando oye "jarvis" + una orden, la ejecuta con [CommandProcessor].
 */
class JarvisService : Service(), RecognitionListener {

    companion object {
        const val CHANNEL_ID = "jarvis_channel"
        const val NOTIF_ID = 1
        const val ACTION_STOP = "com.example.jarvis.STOP"

        @Volatile
        var running = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private lateinit var processor: CommandProcessor
    private var wakeLock: PowerManager.WakeLock? = null
    private var awaitingUntil = 0L
    private var stopped = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = false

    override fun onCreate() {
        super.onCreate()
        processor = CommandProcessor(this)
        createChannel()

        val notif = buildNotification("Escuchando… di «Jarvis»")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        // Mantiene la CPU despierta con la pantalla apagada
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:listen")
            .apply { acquire() }

        tts = TextToSpeech(this) { st ->
            if (st == TextToSpeech.SUCCESS) {
                tts?.language = Locale("es", "ES")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = afterSpeaking()
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) = afterSpeaking()
                })
                ttsReady = true
            }
        }

        running = true
        startListening()
    }

    private fun afterSpeaking() {
        speaking = false
        handler.post { restart(400) }
    }

    private fun speak(text: String) {
        if (!ttsReady) return
        speaking = true
        recognizer?.cancel()          // no escucharse a sí mismo
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopped = true
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopped = true
        running = false
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    // ---------- Reconocimiento ----------

    private fun startListening() {
        if (stopped || speaking) return

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status("Falta el permiso de micrófono")
            stopSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status("Este móvil no tiene servicio de reconocimiento de voz")
            stopSelf()
            return
        }

        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
            it.setRecognitionListener(this)
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        }
        recognizer?.startListening(intent)
    }

    private fun restart(delayMs: Long = 300) {
        if (stopped || speaking) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ startListening() }, delayMs)
    }

    override fun onResults(results: Bundle?) {
        val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
        handleHeard(heard)
        if (!speaking) restart()
    }

    override fun onError(error: Int) {
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> restart(200)

            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                status("Falta el permiso de micrófono")
                stopSelf()
            }

            else -> restart(1500) // ocupado, red, cliente… reintenta con calma
        }
    }

    private fun handleHeard(list: List<String>) {
        if (list.isEmpty()) return
        val now = SystemClock.elapsedRealtime()

        // 1) Frase con "jarvis" + orden
        var heardWake = false
        var heardCommandText = false
        for (text in list) {
            val after = CommandProcessor.afterWakeWord(text) ?: continue
            heardWake = true
            if (after.isEmpty()) continue
            heardCommandText = true
            val raw = CommandProcessor.rawAfterWakeWord(text) ?: after
            val reply = processor.execute(after, raw)
            if (reply != null) {
                awaitingUntil = 0
                deliver(reply)
                return
            }
        }
        if (heardWake) {
            if (heardCommandText) {
                deliver(Reply("No te he entendido: «${list.first()}»"))
            } else {
                // Dijo solo "Jarvis": la siguiente frase es la orden
                awaitingUntil = now + 6000
                status("Te escucho…")
            }
            return
        }

        // 2) Orden suelta tras haber dicho solo "Jarvis"
        if (now < awaitingUntil) {
            awaitingUntil = 0
            for (text in list) {
                val reply = processor.execute(CommandProcessor.normalize(text), text.trim())
                if (reply != null) {
                    deliver(reply)
                    return
                }
            }
            deliver(Reply("No te he entendido: «${list.first()}»"))
        }
    }

    private fun deliver(reply: Reply) {
        status(reply.text)
        if (reply.speak) speak(reply.text)
    }

    // Callbacks que no usamos
    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}

    // ---------- Notificación ----------

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Jarvis", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun status(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, JarvisService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Detener", stop
        ).build()

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(stopAction)
            .build()
    }
}
