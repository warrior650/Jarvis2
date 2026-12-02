package com.example.jarvis

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pad = (24 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        root.addView(TextView(this).apply {
            text = "Jarvis"
            textSize = 32f
        })

        statusView = TextView(this).apply {
            textSize = 18f
            setPadding(0, pad / 2, 0, pad / 2)
        }
        root.addView(statusView)

        root.addView(TextView(this).apply {
            text = "Ejemplos:\n" +
                "• «Jarvis, sube el volumen»\n" +
                "• «Jarvis, baja el volumen»\n" +
                "• «Jarvis, volumen al 50»\n" +
                "• «Jarvis, volumen al máximo»\n" +
                "• «Jarvis, silencio» / «quita el silencio»\n" +
                "• «Jarvis, enciende la linterna»\n" +
                "• «Jarvis, abre WhatsApp»\n" +
                "• «Jarvis, llama a mamá» / «llama al 600123456»\n" +
                "• «Jarvis, te presento a Julián, es mi amigo»\n" +
                "• «Jarvis, ¿quién es Julián?»\n" +
                "• «Jarvis, olvida a Julián» / «olvídalo todo»"
            textSize = 15f
            setPadding(0, 0, 0, pad)
        })

        root.addView(Button(this).apply {
            text = "Activar asistente"
            setOnClickListener { ensurePermissionsAndStart() }
        })
        root.addView(Button(this).apply {
            text = "Detener asistente"
            setOnClickListener {
                stopService(Intent(this@MainActivity, JarvisService::class.java))
                refreshStatus()
            }
        })
        root.addView(Button(this).apply {
            text = "Permitir abrir apps con la pantalla apagada"
            setOnClickListener { requestOverlayPermission() }
        })
        root.addView(Button(this).apply {
            text = "Ver / borrar lo que recuerda"
            setOnClickListener { showMemory() }
        })
        root.addView(Button(this).apply {
            text = "Evitar que Android lo cierre (batería)"
            setOnClickListener { requestIgnoreBatteryOptimizations() }
        })

        setContentView(root)

        // Primera ejecución: pide permisos y deja el asistente activo
        ensurePermissionsAndStart()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun ensurePermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        for (p in listOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) needed += p
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), 1)
        } else {
            startAssistant()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startAssistant()
        } else {
            statusView.text = "Sin permiso de micrófono no puedo escucharte."
        }
    }

    private fun startAssistant() {
        startForegroundService(Intent(this, JarvisService::class.java))
        statusView.postDelayed({ refreshStatus() }, 500)
    }

    private fun refreshStatus() {
        statusView.text =
            if (JarvisService.running) "● Escuchando (puedes apagar la pantalla)"
            else "○ Detenido"
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
    }

    private fun showMemory() {
        val store = MemoryStore.get(this)
        val notes = store.all()
        val text = if (notes.isEmpty()) "Todavía no recuerdo nada."
        else notes.joinToString("\n\n") { "• " + it.text }
        AlertDialog.Builder(this)
            .setTitle("Memoria (${notes.size})")
            .setMessage(text)
            .setPositiveButton("Cerrar", null)
            .setNegativeButton("Borrar todo") { _, _ -> store.clear() }
            .show()
    }

    private fun requestIgnoreBatteryOptimizations() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }
}
