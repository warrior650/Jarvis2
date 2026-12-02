package com.example.jarvis

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import java.text.Normalizer

/** Respuesta a una orden: texto para la notificación y si además se dice en voz alta. */
data class Reply(val text: String, val speak: Boolean = false)

/**
 * Interpreta las órdenes en español (ya sin la palabra "jarvis") y las ejecuta.
 * Para añadir órdenes nuevas basta con añadir otra rama en [run].
 */
class CommandProcessor(private val context: Context) {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val stream = AudioManager.STREAM_MUSIC
    private val memory = MemoryStore.get(context)
    private val phone = PhoneActions(context)

    companion object {
        // El reconocedor a veces entiende "jarvis" de otras formas
        private val WAKE_WORDS =
            listOf("jarvis", "yarvis", "jarbis", "yarbis", "charvis", "jarvi", "yarvi")

        private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
        private val NON_WORD = Regex("[^a-z0-9 ]")
        private val SPACES = Regex("\\s+")

        // Volumen y linterna
        private val RE_NUMBER = Regex("\\b(\\d{1,3})\\b")
        private val RE_MAX = Regex("\\b(maximo|tope)\\b")
        private val RE_MIN = Regex("\\b(minimo)\\b")
        private val RE_MUTE = Regex("\\b(silencio|silencia|silenciar|mutea|mute)\\b")
        private val RE_UNDO = Regex("\\b(quita|quitar|desactiva|desactivar|sin)\\b")
        private val RE_UP =
            Regex("\\b(sube|subir|subele|aumenta|aumentar|mas alto|mas fuerte|mas volumen)\\b")
        private val RE_DOWN =
            Regex("\\b(baja|bajar|bajale|reduce|reducir|disminuye|mas bajo|menos volumen)\\b")
        private val RE_TORCH = Regex("\\b(linterna|flash)\\b")
        private val RE_OFF = Regex("\\b(apaga|apagar|desactiva|desactivar|quita)\\b")

        // Apps y llamadas
        private val RE_OPEN = Regex("^(abre|abreme|abrir|lanza|inicia|arranca|ejecuta)\\s+(.+)$")
        private val RE_CALL =
            Regex("^(llama|llamar|llamame|telefonea|telefonear|marca)( a la| al| a)?\\s+(.+)$")

        // Memoria (la frase a guardar se corta del texto original, tolerando tildes)
        private val STORE_PREFIX = Regex(
            "^(recuerda que|recu[eé]rdame que|acu[eé]rdate de que|acu[eé]rdate de|apunta que|" +
                "anota que|ten en cuenta que|quiero que sepas que|sabes que|" +
                "te presento a|te voy a presentar a)[ ,:]*",
            RegexOption.IGNORE_CASE
        )
        private val RE_STORE_IMPLICIT = Regex("\\b(es mi|es mia|son mis|se llama)\\b")
        private val RE_QUERY = Regex(
            "^(quien es|quien era|quienes son|que sabes de|que sabes sobre|que recuerdas de|" +
                "que recuerdas sobre|te acuerdas de|hablame de|dime que sabes de|" +
                "dime lo que sabes de|cuentame de|que te dije de|que te conte de)\\s+(.+)$"
        )
        private val RE_RECALL_ALL = Regex(
            "^(que recuerdas|que sabes|que te he contado|que te conte|que tienes en la memoria)$"
        )
        private val RE_FORGET_ALL =
            Regex("^(olvidalo todo|olvida todo|borra toda tu memoria|borra tu memoria|borra la memoria)$")
        private val RE_FORGET =
            Regex("^(olvidate de|olvidate|olvida)\\s+(a |lo de |lo que sabes de |todo sobre )?(.+)$")

        fun normalize(s: String): String =
            Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
                .replace(DIACRITICS, "")
                .replace(NON_WORD, " ")
                .replace(SPACES, " ")
                .trim()

        /** Lo dicho tras la palabra de activación, normalizado; null si no aparece. */
        fun afterWakeWord(text: String): String? {
            val n = normalize(text)
            for (w in WAKE_WORDS) {
                val i = n.indexOf(w)
                if (i >= 0) return n.substring(i + w.length).trim()
            }
            return null
        }

        /** Igual, pero conservando mayúsculas y tildes (para guardar nombres en la memoria). */
        fun rawAfterWakeWord(text: String): String? {
            val low = text.lowercase()
            if (low.length != text.length) return afterWakeWord(text)
            for (w in WAKE_WORDS) {
                val i = low.indexOf(w)
                if (i >= 0) {
                    return text.substring(i + w.length)
                        .trimStart(' ', ',', '.', ':', ';', '!', '¡', '?', '¿')
                        .trim()
                }
            }
            return null
        }
    }

    /** Ejecuta la orden. Devuelve la respuesta, o null si no la entendió. */
    fun execute(cmd: String, raw: String = cmd): Reply? {
        return try {
            run(cmd, raw)
        } catch (e: SecurityException) {
            Reply("Android no me deja hacer eso (permiso)")
        }
    }

    private fun run(cmd: String, raw: String): Reply? {
        // ---------- Memoria ----------
        if (RE_FORGET_ALL.matches(cmd)) {
            memory.clear()
            return Reply("He borrado toda mi memoria", true)
        }
        RE_FORGET.find(cmd)?.let { m ->
            val topic = m.groupValues[3]
            val n = memory.forget(topic)
            return Reply(
                if (n > 0) "Vale, he olvidado lo que sabía de $topic" else "No tenía nada sobre $topic",
                true
            )
        }
        if (RE_RECALL_ALL.matches(cmd)) {
            val last = memory.all().takeLast(5)
            return Reply(
                if (last.isEmpty()) "Todavía no me has contado nada"
                else last.joinToString(". ") { it.text },
                true
            )
        }
        RE_QUERY.find(cmd)?.let { m ->
            val topic = m.groupValues[2]
            val found = memory.search(topic)
            return Reply(
                if (found.isEmpty()) "No sé nada de $topic todavía"
                else found.take(3).joinToString(". ") { it.text },
                true
            )
        }
        val prefix = STORE_PREFIX.find(raw)
        if (prefix != null || RE_STORE_IMPLICIT.containsMatchIn(cmd)) {
            var text = if (prefix != null) raw.substring(prefix.value.length) else raw
            text = text.trim().trimEnd('.', ',', ' ').replaceFirstChar { it.uppercase() }
            if (text.isNotEmpty()) {
                memory.add(text)
                return Reply("Vale, lo recordaré", true)
            }
        }

        // ---------- Llamadas y apps ----------
        RE_CALL.find(cmd)?.let { m ->
            return Reply(phone.call(m.groupValues[3]), true)
        }
        RE_OPEN.find(cmd)?.let { m ->
            val spoken = m.groupValues[2]
            val label = phone.openApp(spoken)
            return Reply(if (label != null) "Abriendo $label" else "No encuentro la app $spoken", true)
        }

        // ---------- Volumen, linterna ----------
        val max = audio.getStreamMaxVolume(stream)
        val cur = audio.getStreamVolume(stream)
        val step = maxOf(1, Math.round(max / 7f))
        val number = RE_NUMBER.find(cmd)?.groupValues?.get(1)?.toIntOrNull()

        return when {
            "volumen" in cmd && number != null -> {
                val pct = number.coerceIn(0, 100)
                setVolume(Math.round(max * pct / 100f))
                Reply("Volumen al $pct %")
            }
            "volumen" in cmd && RE_MAX.containsMatchIn(cmd) -> {
                setVolume(max)
                Reply("Volumen al máximo")
            }
            "volumen" in cmd && RE_MIN.containsMatchIn(cmd) -> {
                setVolume(1)
                Reply("Volumen al mínimo")
            }
            RE_TORCH.containsMatchIn(cmd) -> {
                val on = !RE_OFF.containsMatchIn(cmd)
                Reply(
                    if (setTorch(on)) (if (on) "Linterna encendida" else "Linterna apagada")
                    else "No pude controlar la linterna"
                )
            }
            RE_MUTE.containsMatchIn(cmd) -> {
                if (RE_UNDO.containsMatchIn(cmd)) {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    if (audio.getStreamVolume(stream) == 0) setVolume(max / 3)
                    Reply("Sonido activado")
                } else {
                    audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    Reply("Silenciado")
                }
            }
            RE_UP.containsMatchIn(cmd) -> {
                setVolume(cur + step)
                Reply("Volumen subido")
            }
            RE_DOWN.containsMatchIn(cmd) -> {
                setVolume(cur - step)
                Reply("Volumen bajado")
            }
            else -> null
        }
    }

    private fun setVolume(level: Int) {
        val max = audio.getStreamMaxVolume(stream)
        audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0)
        audio.setStreamVolume(stream, level.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
    }

    private fun setTorch(on: Boolean): Boolean {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return false
            cm.setTorchMode(id, on)
            true
        } catch (e: Exception) {
            false
        }
    }
}
