package com.gdguard.launcher

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.pm.PackageInfoCompat
import java.io.File

/** Genera el informe de diagnóstico. Bloqueante: llamar desde un hilo secundario. */
object Diagnostics {

    private fun yn(b: Boolean) = if (b) "sí" else "no"

    @Suppress("DEPRECATION")
    fun report(ctx: Context, prefs: Prefs, manager: BackupManager): String {
        val sb = StringBuilder()
        sb.appendLine("=== DIAGNÓSTICO ===")
        sb.appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ABI ${Build.SUPPORTED_ABIS.joinToString()}")

        // Juego instalado
        try {
            val info = ctx.packageManager.getPackageInfo(Config.GAME_PKG, 0)
            sb.appendLine("Geometry Dash: instalado, versión ${info.versionName ?: "?"} (code ${PackageInfoCompat.getLongVersionCode(info)})")
        } catch (e: PackageManager.NameNotFoundException) {
            sb.appendLine("Geometry Dash: NO instalado (${Config.GAME_PKG})")
        }

        // Permisos
        sb.appendLine()
        sb.appendLine("-- Permisos de esta app --")
        sb.appendLine("Acceso a todos los archivos / almacenamiento: ${yn(Perms.hasStorageAccess(ctx))}")
        sb.appendLine("Acceso de uso (detectar cierre del juego): ${yn(Perms.hasUsageAccess(ctx))}")
        sb.appendLine("Notificaciones: ${yn(Perms.hasNotificationPermission(ctx))}")
        val root = RootShell.isAvailable()
        sb.appendLine("Root real (su con uid=0): ${yn(root)} · modo root activado: ${yn(prefs.rootMode)}")
        sb.appendLine("Guardián en ejecución: ${yn(GameWatcherService.running)}")

        // Respaldos
        sb.appendLine()
        sb.appendLine("-- Carpeta de respaldos --")
        val store = manager.storeRoot()
        sb.appendLine(
            if (store == null) "NO se puede escribir en /sdcard/${Config.BACKUP_DIR_NAME} ni en la carpeta de la app"
            else "Se usa: ${store.absolutePath}"
        )
        sb.appendLine("Respaldos encontrados: ${manager.listBackups().size}")

        // Rutas
        sb.appendLine()
        sb.appendLine("-- Rutas del juego (acceso directo, sin root) --")
        val sd = Environment.getExternalStorageDirectory()
        val paths = listOf(
            File("/data/data/${Config.GAME_PKG}"),
            File("/data/user/0/${Config.GAME_PKG}"),
            File(sd, "Android/data/${Config.GAME_PKG}"),
            File(sd, "Android/data/${Config.GAME_PKG}/files")
        )
        for (p in paths) {
            val exists = try { p.exists() } catch (e: Exception) { false }
            val readable = try { p.canRead() } catch (e: Exception) { false }
            val listed = try { p.list() } catch (e: Exception) { null }
            val dats = listed?.filter { it in Config.DAT_FILES }.orEmpty()
            sb.appendLine(
                "${if (listed != null) "[LEGIBLE]" else "[BLOQUEADA]"} ${p.path}\n" +
                    "     existe=${yn(exists)} legible=${yn(readable)} " +
                    "listable=${yn(listed != null)} .dat=${if (dats.isEmpty()) "ninguno" else dats.joinToString()}"
            )
        }

        // SAF
        sb.appendLine()
        sb.appendLine("-- Carpeta concedida por SAF --")
        sb.appendLine(prefs.safUri ?: "(ninguna concedida)")

        // Candidatos
        sb.appendLine()
        sb.appendLine("-- Orígenes evaluados para respaldar --")
        var anyData = false
        for (c in GameDirs.candidates(ctx, prefs)) {
            val acc = c.isAccessible()
            val t = if (acc) c.existingTargets() else emptyList()
            if (t.isNotEmpty()) anyData = true
            sb.appendLine("• ${c.label}: accesible=${yn(acc)} · .dat: ${if (t.isEmpty()) "ninguno" else t.joinToString()}")
        }

        sb.appendLine()
        sb.appendLine("-- ¿Por qué sin root no se puede leer /data/data/? --")
        sb.appendLine(
            "Cada app de Android corre con su propio usuario de Linux. Su carpeta en /data/data/<paquete> " +
                "tiene permisos 0700 (solo ese usuario) y además SELinux la etiqueta con una categoría propia " +
                "de esa app, así que otra app es rechazada aunque tenga todos los permisos de almacenamiento. " +
                "Solo pueden entrar root, el propio juego o, con `run-as`, apps marcadas como depurables. " +
                "`adb shell` tampoco sirve: es el usuario «shell», no root. " +
                "Desde Android 11 además se oculta Android/data de otras apps (y desde 13 el selector SAF " +
                "también lo bloquea)."
        )

        sb.appendLine()
        sb.appendLine("-- Conclusión --")
        sb.appendLine(
            when {
                anyData -> "Hay una ruta legible con .dat: el respaldo automático puede funcionar."
                root && !prefs.rootMode -> "Tienes root real: activa el «Modo root» para leer /data/data."
                else -> "Ninguna ruta legible contiene los .dat. Si el juego guarda solo en /data/data (lo " +
                    "habitual), sin root no hay forma de respaldar desde esta app. Usa la nube de RobTop " +
                    "(cuenta + Guardar) y sal del juego con el botón Atrás o desde su menú, no deslizando en recientes."
            }
        )
        return sb.toString()
    }
}
