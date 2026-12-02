package com.example.jarvis

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.telecom.TelecomManager

/** Abrir aplicaciones y hacer llamadas. */
class PhoneActions(private val context: Context) {

    companion object {
        // Cómo suele "oír" el reconocedor algunos nombres
        private val ALIASES = mapOf(
            "guasap" to "whatsapp", "wasap" to "whatsapp", "guasa" to "whatsapp",
            "whatsap" to "whatsapp", "wasa" to "whatsapp",
            "yutub" to "youtube", "yutube" to "youtube",
            "ajustes del movil" to "ajustes", "configuracion" to "ajustes"
        )
        private val FILLER = Regex("\\b(la|el|los|las|aplicacion|app|de|mi)\\b")
        private val SPACES = Regex("\\s+")
        private val PHONE_NUMBER = Regex("^\\+?\\d{6,15}$")
    }

    private data class App(val label: String, val norm: String, val pkg: String)

    // ---------- Abrir apps ----------

    private fun launchableApps(): List<App> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0).map {
            val label = it.loadLabel(pm).toString()
            App(label, CommandProcessor.normalize(label), it.activityInfo.packageName)
        }
    }

    /** Abre la app cuyo nombre se parece a [spoken]. Devuelve su nombre, o null si no la encuentra. */
    fun openApp(spoken: String): String? {
        var q = CommandProcessor.normalize(spoken).replace(FILLER, " ").replace(SPACES, " ").trim()
        if (q.isEmpty()) return null
        q = ALIASES[q] ?: q

        val apps = launchableApps()
        val match = apps.firstOrNull { it.norm == q }
            ?: apps.filter { it.norm.contains(q) || (it.norm.length >= 4 && q.contains(it.norm)) }
                .minByOrNull { it.norm.length }
            ?: return null

        val launch = context.packageManager.getLaunchIntentForPackage(match.pkg) ?: return null
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return match.label
    }

    // ---------- Llamadas ----------

    /** Llama a un contacto (por nombre) o a un número. Devuelve el mensaje para el usuario. */
    fun call(spoken: String): String {
        if (!has(Manifest.permission.CALL_PHONE)) {
            return "Necesito el permiso de llamadas. Abre la app y pulsa Activar."
        }

        val digits = spoken.replace(" ", "")
        val number: String
        val name: String
        if (PHONE_NUMBER.matches(digits)) {
            number = digits
            name = digits
        } else {
            if (!has(Manifest.permission.READ_CONTACTS)) {
                return "Necesito el permiso de contactos. Abre la app y pulsa Activar."
            }
            val contact = findContact(spoken) ?: return "No encuentro a $spoken en tus contactos"
            name = contact.first
            number = contact.second
        }

        return try {
            place(number)
            "Llamando a $name"
        } catch (e: SecurityException) {
            "No pude llamar: permiso denegado"
        } catch (e: Exception) {
            "No pude iniciar la llamada"
        }
    }

    private fun place(number: String) {
        val uri = Uri.fromParts("tel", number, null)
        try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.placeCall(uri, Bundle())
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Busca en los contactos el que mejor coincide con lo dicho: (nombre, número). */
    private fun findContact(spoken: String): Pair<String, String>? {
        val full = CommandProcessor.normalize(spoken)
        val stripped = full.replace(Regex("^(mi|a|al|a la)\\s+"), "")
        val queries = listOf(full, stripped).filter { it.isNotEmpty() }.distinct()

        var best: Pair<String, String>? = null
        var bestScore = 0
        var bestLen = Int.MAX_VALUE

        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val number = c.getString(1) ?: continue
                val n = CommandProcessor.normalize(name)
                val score = queries.maxOf { scoreName(n, it) }
                if (score > bestScore || (score == bestScore && score > 0 && n.length < bestLen)) {
                    best = name to number
                    bestScore = score
                    bestLen = n.length
                }
            }
        }
        return if (bestScore > 0) best else null
    }

    private fun scoreName(n: String, q: String): Int = when {
        n == q -> 3
        n.split(" ").containsAll(q.split(" ")) -> 2
        n.contains(q) -> 1
        else -> 0
    }

    private fun has(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}
