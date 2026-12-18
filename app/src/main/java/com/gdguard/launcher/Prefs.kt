package com.gdguard.launcher

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {

    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("gdguard", Context.MODE_PRIVATE)

    /** URI (árbol SAF) de la carpeta del juego que concedió el usuario. */
    var safUri: String?
        get() = sp.getString(KEY_SAF, null)
        set(value) {
            val ed = sp.edit()
            if (value == null) ed.remove(KEY_SAF) else ed.putString(KEY_SAF, value)
            ed.apply()
        }

    /** Modo root opcional. */
    var rootMode: Boolean
        get() = sp.getBoolean(KEY_ROOT, false)
        set(value) {
            sp.edit().putBoolean(KEY_ROOT, value).apply()
        }

    /** Último mensaje del servicio guardián (la Activity lo muestra en vivo). */
    var lastMessage: String
        get() = sp.getString(KEY_MSG, "") ?: ""
        set(value) {
            sp.edit().putString(KEY_MSG, value).apply()
        }

    companion object {
        const val KEY_SAF = "saf_uri"
        const val KEY_ROOT = "root_mode"
        const val KEY_MSG = "last_message"
    }
}
