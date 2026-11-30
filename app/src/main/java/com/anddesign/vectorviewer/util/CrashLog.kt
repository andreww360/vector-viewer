package com.anddesign.vectorviewer.util

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Guarda el motivo de un cierre inesperado para mostrarlo al abrir la app de nuevo
 * (así se puede copiar y enviar para corregirlo).
 */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
                file(app).writeText(
                    "AND Vector Viewer $version · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}\n" +
                        "Hilo: ${thread.name}\n\n" + e.stackTraceToString().take(12_000)
                )
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** Devuelve el último error guardado (y lo borra). */
    fun take(context: Context): String? {
        val f = file(context)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull().also { f.delete() }
    }
}
