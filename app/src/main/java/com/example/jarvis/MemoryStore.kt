package com.example.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Memoria del asistente: guarda frases ("Julián, es mi amigo") en un fichero
 * privado de la app (memory.json) y las recupera buscando por palabras clave.
 * Es un singleton para que el servicio y la pantalla compartan los mismos datos.
 */
class MemoryStore private constructor(context: Context) {

    data class Note(val text: String, val time: Long)

    private val file = File(context.filesDir, "memory.json")
    private val notes = mutableListOf<Note>()

    companion object {
        @Volatile
        private var instance: MemoryStore? = null

        fun get(context: Context): MemoryStore =
            instance ?: synchronized(this) {
                instance ?: MemoryStore(context.applicationContext).also { instance = it }
            }

        private val STOP_WORDS = setOf(
            "que", "sabes", "sobre", "del", "los", "las", "una", "uno", "unos", "unas",
            "mis", "por", "con", "quien", "quienes", "era", "dime", "hablame", "cuentame",
            "acuerdas", "recuerdas", "como", "cual", "cuales", "mio", "mia", "tus", "para"
        )

        private fun terms(topic: String): List<String> =
            CommandProcessor.normalize(topic).split(" ")
                .filter { it.length >= 3 && it !in STOP_WORDS }
    }

    init {
        load()
    }

    @Synchronized
    fun add(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        notes += Note(t, System.currentTimeMillis())
        save()
    }

    @Synchronized
    fun all(): List<Note> = notes.toList()

    /** Notas que mencionan alguna de las palabras del tema, las más relevantes primero. */
    @Synchronized
    fun search(topic: String): List<Note> {
        val terms = terms(topic)
        if (terms.isEmpty()) return emptyList()
        return notes
            .map { n ->
                val words = CommandProcessor.normalize(n.text).split(" ").toSet()
                n to terms.count { it in words }
            }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<Note, Int>> { it.second }
                    .thenByDescending { it.first.time }
            )
            .map { it.first }
    }

    /** Borra las notas que mencionan el tema. Devuelve cuántas borró. */
    @Synchronized
    fun forget(topic: String): Int {
        val found = search(topic).toSet()
        if (found.isEmpty()) return 0
        notes.removeAll(found)
        save()
        return found.size
    }

    @Synchronized
    fun clear() {
        notes.clear()
        save()
    }

    private fun save() {
        try {
            val arr = JSONArray()
            notes.forEach { arr.put(JSONObject().put("text", it.text).put("time", it.time)) }
            file.writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    private fun load() {
        try {
            if (!file.exists()) return
            val arr = JSONArray(file.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                notes += Note(o.getString("text"), o.optLong("time"))
            }
        } catch (_: Exception) {
        }
    }
}
