package com.gdguard.launcher

/** Constantes globales de la app. */
object Config {
    const val GAME_PKG = "com.robtopx.geometryjump"

    /** Archivos de progreso de Geometry Dash que se respaldan. */
    val DAT_FILES = listOf(
        "CCGameManager.dat",
        "CCLocalLevels.dat",
        "CCGameManager2.dat",
        "CCLocalLevels2.dat"
    )

    const val BACKUP_DIR_NAME = "BackupsGD"
    const val PRERESTORE_DIR = "_prerestore"

    /** Cuántos respaldos automáticos se conservan (los más viejos se borran). */
    const val MAX_AUTO_BACKUPS = 30

    /** Espera tras detectar que el juego pasó a segundo plano, para dejar que termine de escribir. */
    const val DEBOUNCE_MS = 2500L

    /** Cada cuánto se consultan los eventos de uso del sistema. */
    const val POLL_MS = 2000L
}
