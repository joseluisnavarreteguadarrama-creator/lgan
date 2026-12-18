package com.gdguard.launcher

import java.io.File
import java.io.IOException

object RootShell {

    data class Result(val exit: Int, val out: String)

    /** Ejecuta un comando con `su -c` y devuelve código de salida y stdout+stderr. */
    fun run(cmd: String): Result {
        return try {
            val p = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().use { it.readText() }
            val code = p.waitFor()
            Result(code, out.trim())
        } catch (e: Exception) {
            Result(-1, e.message ?: e.toString())
        }
    }

    /** true solo si `su` existe Y realmente da uid=0. */
    fun isAvailable(): Boolean {
        val r = run("id")
        return r.exit == 0 && r.out.contains("uid=0")
    }

    /** Copia un archivo protegido a un archivo local. */
    @Throws(IOException::class)
    fun catTo(path: String, dest: File) {
        val p = ProcessBuilder("su", "-c", "cat '$path'")
            .redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
            .start()
        p.inputStream.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        val code = p.waitFor()
        if (code != 0) throw IOException("su/cat falló (código $code) leyendo $path")
    }

    /**
     * Escribe un archivo local en una ruta protegida y le pone como dueño al mismo
     * usuario que [ownerRef] (la carpeta de datos del juego), con contexto SELinux correcto.
     */
    @Throws(IOException::class)
    fun writeFrom(src: File, path: String, ownerRef: String) {
        val p = ProcessBuilder("su", "-c", "cat > '$path'").redirectErrorStream(true).start()
        p.outputStream.use { output ->
            src.inputStream().use { input -> input.copyTo(output) }
        }
        val msg = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code != 0) throw IOException("su/cat> falló (código $code) escribiendo $path: $msg")
        run(
            "chown \$(stat -c %u '$ownerRef'):\$(stat -c %g '$ownerRef') '$path'; " +
                "chmod 660 '$path'; restorecon '$path'"
        )
    }
}
