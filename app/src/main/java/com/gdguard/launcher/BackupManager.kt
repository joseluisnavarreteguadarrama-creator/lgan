package com.gdguard.launcher

import android.content.Context
import android.os.Environment
import android.text.format.Formatter
import java.io.File
import java.security.MessageDigest
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class OpResult(val ok: Boolean, val message: String)

data class BackupEntry(
    val dir: File,
    val kind: Kind,
    val timeMillis: Long,
    val sizeBytes: Long,
    val fileCount: Int
) {
    enum class Kind { AUTO, MANUAL, PRERESTORE }
}

/**
 * Crea, lista y restaura respaldos. Todas las operaciones son bloqueantes:
 * llámalas desde un hilo secundario.
 */
class BackupManager(private val ctx: Context, private val prefs: Prefs) {

    private fun stamp(): String =
        SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())

    // ---------------------------------------------------------------- carpetas de respaldo

    private fun primaryRoot() = File(Environment.getExternalStorageDirectory(), Config.BACKUP_DIR_NAME)

    private fun fallbackRoot(): File? =
        ctx.getExternalFilesDir(null)?.let { File(it, Config.BACKUP_DIR_NAME) }

    private fun canUse(d: File): Boolean = try {
        (d.isDirectory || d.mkdirs()) && d.canWrite()
    } catch (e: Exception) {
        false
    }

    /**
     * /sdcard/BackupsGD si se puede escribir (requiere "Acceso a todos los archivos" en Android 11+);
     * si no, la carpeta propia de la app (Android/data/com.gdguard.launcher/files/BackupsGD).
     */
    fun storeRoot(): File? {
        val p = primaryRoot()
        if (canUse(p)) return p
        val f = fallbackRoot()
        if (f != null && canUse(f)) return f
        return null
    }

    // ---------------------------------------------------------------- listado

    fun listBackups(): List<BackupEntry> {
        val roots = listOfNotNull(primaryRoot(), fallbackRoot()).distinct()
        val out = mutableListOf<BackupEntry>()
        for (root in roots) {
            val children: Array<File>? = try {
                root.listFiles()
            } catch (e: Exception) {
                null
            }
            if (children == null) continue
            for (d in children) {
                if (!d.isDirectory) continue
                if (d.name == Config.PRERESTORE_DIR) {
                    d.listFiles()?.filter { it.isDirectory }?.forEach {
                        out += toEntry(it, BackupEntry.Kind.PRERESTORE)
                    }
                } else {
                    val kind = if (d.name.startsWith("auto_")) BackupEntry.Kind.AUTO else BackupEntry.Kind.MANUAL
                    out += toEntry(d, kind)
                }
            }
        }
        return out.sortedByDescending { it.timeMillis }
    }

    private fun toEntry(d: File, kind: BackupEntry.Kind): BackupEntry {
        val files = d.listFiles()?.filter { it.isFile && it.name in Config.DAT_FILES } ?: emptyList()
        return BackupEntry(d, kind, parseTime(d), files.sumOf { it.length() }, files.size)
    }

    private fun parseTime(d: File): Long {
        val m = Regex("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}").find(d.name)
        if (m != null) {
            try {
                val t = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse(m.value)
                if (t != null) return t.time
            } catch (e: ParseException) {
                // cae al lastModified
            }
        }
        return d.lastModified()
    }

    // ---------------------------------------------------------------- respaldar

    /** @param kind "auto" (desde el guardián, con deduplicación) o "manual". */
    @Synchronized
    fun backupNow(kind: String): OpResult {
        val store = storeRoot() ?: return OpResult(
            false,
            "No puedo escribir en /sdcard/${Config.BACKUP_DIR_NAME} ni en la carpeta propia de la app. " +
                "Concede «Acceso a todos los archivos» (botón de permisos)."
        )

        val sources = GameDirs.candidates(ctx, prefs)
        val src = sources.firstOrNull { it.existingTargets().isNotEmpty() }
            ?: return OpResult(false, explainNoSource(sources))
        val names = src.existingTargets()

        val dest = File(store, "${kind}_${stamp()}")
        if (!dest.mkdirs()) return OpResult(false, "No pude crear la carpeta ${dest.absolutePath}")

        val copied = mutableListOf<String>()
        val problems = mutableListOf<String>()
        for (n in names) {
            val out = File(dest, n)
            try {
                src.readTo(n, out)
                if (out.length() == 0L) {
                    out.delete()
                    problems += "$n está vacío (0 bytes): omitido"
                } else {
                    copied += n
                }
            } catch (e: Exception) {
                out.delete()
                problems += "$n: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        if (copied.isEmpty()) {
            dest.deleteRecursively()
            return OpResult(
                false,
                "Copia fallida o archivos vacíos; no se creó el respaldo.\n" + problems.joinToString("\n") { "• $it" }
            )
        }

        if (kind == "auto") {
            val prev = listBackups().firstOrNull {
                it.dir != dest && it.kind != BackupEntry.Kind.PRERESTORE
            }
            if (prev != null && digest(prev.dir) == digest(dest)) {
                dest.deleteRecursively()
                return OpResult(true, "Sin cambios desde el último respaldo (${prev.dir.name}).")
            }
            listBackups().filter { it.kind == BackupEntry.Kind.AUTO }
                .drop(Config.MAX_AUTO_BACKUPS)
                .forEach { it.dir.deleteRecursively() }
        }

        val size = Formatter.formatShortFileSize(ctx, dest.listFiles()?.sumOf { it.length() } ?: 0L)
        var msg = "Respaldo creado: ${dest.name} (${copied.size} archivos, $size) · origen ${src.label}"
        if (problems.isNotEmpty()) msg += "\nAvisos:\n" + problems.joinToString("\n") { "• $it" }
        return OpResult(true, msg)
    }

    private fun explainNoSource(sources: List<GameDir>): String {
        val sb = StringBuilder("No pude leer los archivos .dat del juego. Probé:\n")
        for (s in sources) {
            val state = if (!s.isAccessible()) "inaccesible o inexistente" else "accesible, pero sin .dat"
            sb.append("• ${s.label}: $state\n")
        }
        if (prefs.safUri == null) {
            sb.append("\nNo has concedido ninguna carpeta (SAF). ")
        }
        sb.append(
            "\nSin root, Android no deja leer /data/data/${Config.GAME_PKG}. Solo es posible si el juego " +
                "guarda en Android/data/${Config.GAME_PKG} y tienes acceso a esa carpeta. " +
                "Pulsa «Ejecutar diagnóstico» para ver el detalle."
        )
        return sb.toString()
    }

    private fun md5(f: File): String {
        val md = MessageDigest.getInstance("MD5")
        f.inputStream().use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun digest(dir: File): Map<String, String> =
        Config.DAT_FILES.mapNotNull { n ->
            val f = File(dir, n)
            if (f.isFile) n to md5(f) else null
        }.toMap()

    // ---------------------------------------------------------------- restaurar

    fun restoreLatest(): OpResult {
        val latest = listBackups().firstOrNull { it.kind != BackupEntry.Kind.PRERESTORE && it.fileCount > 0 }
            ?: return OpResult(false, "No hay respaldos que restaurar todavía.")
        return restore(latest)
    }

    @Synchronized
    fun restore(entry: BackupEntry): OpResult {
        val files = Config.DAT_FILES.map { File(entry.dir, it) }.filter { it.isFile && it.length() > 0 }
        if (files.isEmpty()) {
            return OpResult(false, "El respaldo ${entry.dir.name} está vacío (sin archivos .dat válidos). No se tocó nada.")
        }

        val candidates = GameDirs.candidates(ctx, prefs)
        val dest = candidates.firstOrNull { it.existingTargets().isNotEmpty() }
            ?: candidates.firstOrNull { it.isAccessible() }
            ?: return OpResult(
                false,
                "No hay ninguna carpeta del juego accesible donde restaurar (la carpeta no existe o no hay permisos).\n" +
                    "Concede la carpeta con «Conceder carpeta del juego (SAF)» o activa el modo root, " +
                    "y revisa el diagnóstico."
            )

        val store = storeRoot()
            ?: return OpResult(false, "No puedo escribir la copia de seguridad previa (_prerestore); restauración cancelada.")

        // 1) Guardar el estado actual en _prerestore/ antes de sobrescribir.
        var preMsg = "no había estado previo que guardar"
        val present = dest.existingTargets()
        if (present.isNotEmpty()) {
            val pre = File(File(store, Config.PRERESTORE_DIR), "pre_${stamp()}")
            if (!pre.mkdirs()) return OpResult(false, "No pude crear ${pre.absolutePath}; restauración cancelada.")
            var okCount = 0
            for (n in present) {
                try {
                    dest.readTo(n, File(pre, n))
                    okCount++
                } catch (e: Exception) {
                    // se cuenta como fallo abajo
                }
            }
            if (okCount < present.size) {
                pre.deleteRecursively()
                return OpResult(
                    false,
                    "No pude guardar el estado actual en _prerestore; restauración cancelada para no perder datos."
                )
            }
            preMsg = "estado previo guardado en ${Config.PRERESTORE_DIR}/${pre.name}"
        }

        // 2) Con root, cerrar el juego para que no sobrescriba al salir.
        if (dest is RootGameDir) RootShell.run("am force-stop ${Config.GAME_PKG}")

        // 3) Copiar.
        val failures = mutableListOf<String>()
        for (f in files) {
            try {
                dest.writeFrom(f, f.name)
            } catch (e: Exception) {
                failures += "${f.name}: ${e.message ?: e.javaClass.simpleName}"
            }
        }

        return if (failures.isEmpty()) {
            OpResult(
                true,
                "Restaurado ${entry.dir.name} (${files.size} archivos) en ${dest.label}; $preMsg. " +
                    "Abre el juego ahora para comprobarlo."
            )
        } else {
            OpResult(
                false,
                "Restauración incompleta en ${dest.label}:\n" + failures.joinToString("\n") { "• $it" } +
                    "\nTu estado anterior sigue en _prerestore ($preMsg)."
            )
        }
    }
}
