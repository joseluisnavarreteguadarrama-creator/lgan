package com.gdguard.launcher

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Una carpeta donde el juego podría tener sus .dat. Tres implementaciones:
 *  - [FileGameDir]: acceso directo por java.io.File (solo funciona en Android <= 10).
 *  - [SafGameDir]: carpeta concedida por el usuario con el Storage Access Framework.
 *  - [RootGameDir]: acceso con `su` (opcional, requiere root real).
 */
interface GameDir {
    val label: String

    /** La carpeta existe y se puede leer. */
    fun isAccessible(): Boolean

    /** Nombres de los .dat objetivo que existen en esta carpeta. */
    fun existingTargets(): List<String>

    @Throws(IOException::class)
    fun readTo(name: String, dest: File)

    @Throws(IOException::class)
    fun writeFrom(src: File, name: String)
}

class FileGameDir(private val dir: File, override val label: String = dir.absolutePath) : GameDir {

    override fun isAccessible(): Boolean = try {
        dir.isDirectory && dir.canRead()
    } catch (e: Exception) {
        false
    }

    override fun existingTargets(): List<String> {
        if (!isAccessible()) return emptyList()
        return Config.DAT_FILES.filter { File(dir, it).isFile }
    }

    override fun readTo(name: String, dest: File) {
        File(dir, name).inputStream().use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
    }

    override fun writeFrom(src: File, name: String) {
        if (!dir.isDirectory) throw IOException("La carpeta ${dir.absolutePath} no existe")
        src.inputStream().use { input ->
            File(dir, name).outputStream().use { output -> input.copyTo(output) }
        }
    }
}

class SafGameDir(
    private val ctx: Context,
    private val dir: DocumentFile,
    override val label: String
) : GameDir {

    override fun isAccessible(): Boolean = try {
        dir.exists() && dir.isDirectory && dir.canRead()
    } catch (e: Exception) {
        false
    }

    override fun existingTargets(): List<String> = try {
        val names = dir.listFiles().mapNotNull { it.name }.toSet()
        Config.DAT_FILES.filter { it in names }
    } catch (e: Exception) {
        emptyList()
    }

    override fun readTo(name: String, dest: File) {
        val doc = dir.findFile(name) ?: throw FileNotFoundException("$name no existe en la carpeta concedida")
        val input = ctx.contentResolver.openInputStream(doc.uri)
            ?: throw IOException("No se pudo abrir $name")
        input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
    }

    override fun writeFrom(src: File, name: String) {
        val target = dir.findFile(name)
            ?: dir.createFile("application/octet-stream", name)
            ?: throw IOException("No se pudo crear $name en la carpeta del juego (¿sin permiso de escritura?)")
        // "wt" = escribir y truncar, para no dejar bytes sobrantes de un archivo más largo.
        val out = ctx.contentResolver.openOutputStream(target.uri, "wt")
            ?: throw IOException("No se pudo abrir $name para escritura")
        out.use { o -> src.inputStream().use { i -> i.copyTo(o) } }
    }
}

class RootGameDir(private val path: String) : GameDir {

    override val label: String = "root: $path"

    override fun isAccessible(): Boolean =
        RootShell.run("test -d '$path' && echo ok").out.trim() == "ok"

    override fun existingTargets(): List<String> {
        val r = RootShell.run("ls '$path'")
        if (r.exit != 0) return emptyList()
        val names = r.out.lines().map { it.trim() }.toSet()
        return Config.DAT_FILES.filter { it in names }
    }

    override fun readTo(name: String, dest: File) = RootShell.catTo("$path/$name", dest)

    override fun writeFrom(src: File, name: String) =
        RootShell.writeFrom(src, "$path/$name", "/data/data/${Config.GAME_PKG}")
}

/** Construye la lista de carpetas candidatas, en orden de preferencia. */
object GameDirs {

    fun candidates(ctx: Context, prefs: Prefs): List<GameDir> {
        val list = mutableListOf<GameDir>()

        // 1) Root (opcional): es la ubicación real de los datos.
        if (prefs.rootMode) {
            list += RootGameDir("/data/data/${Config.GAME_PKG}/files")
            list += RootGameDir("/data/data/${Config.GAME_PKG}")
        }

        // 2) SAF: carpeta concedida manualmente por el usuario.
        val saved = prefs.safUri
        if (saved != null) {
            try {
                val tree = DocumentFile.fromTreeUri(ctx, Uri.parse(saved))
                if (tree != null) {
                    val base = locateGameFolder(tree)
                    list += SafGameDir(ctx, base, "SAF: ${base.name ?: saved}")
                    val files = base.findFile("files")
                    if (files != null && files.isDirectory) {
                        list += SafGameDir(ctx, files, "SAF: ${base.name ?: "?"}/files")
                    }
                }
            } catch (e: Exception) {
                // URI inválida o permiso revocado: se ignora, el diagnóstico lo reportará.
            }
        }

        // 3) Acceso directo por File (solo útil en Android <= 10).
        val ext = File(Environment.getExternalStorageDirectory(), "Android/data/${Config.GAME_PKG}")
        list += FileGameDir(ext)
        list += FileGameDir(File(ext, "files"))

        return list
    }

    /** Si el usuario eligió una carpeta más arriba (p. ej. Android/data), baja hasta la del juego. */
    private fun locateGameFolder(tree: DocumentFile): DocumentFile {
        try {
            if (tree.name == Config.GAME_PKG) return tree
            tree.findFile(Config.GAME_PKG)?.let { return it }
            tree.findFile("data")?.findFile(Config.GAME_PKG)?.let { return it }
            tree.findFile("Android")?.findFile("data")?.findFile(Config.GAME_PKG)?.let { return it }
        } catch (e: Exception) {
            // se devuelve el árbol tal cual
        }
        return tree
    }
}
