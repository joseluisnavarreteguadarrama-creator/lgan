package com.gdguard.launcher

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.Formatter
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.gdguard.launcher.databinding.ActivityMainBinding
import com.gdguard.launcher.databinding.ItemBackupBinding
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Única Activity: lanzador del juego + guardián de progreso. */
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var manager: BackupManager
    private val io: ExecutorService = Executors.newSingleThreadExecutor()

    // El servicio guarda su último mensaje en Prefs; aquí se refleja en vivo.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_MSG) {
            runOnUiThread {
                showMessage(prefs.lastMessage, !prefs.lastMessage.startsWith("✘"))
                refreshBackups()
            }
        }
    }

    private val pickTree =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val uri = res.data?.data
            if (res.resultCode == RESULT_OK && uri != null) onTreePicked(uri) else onTreeCancelled()
        }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            refreshStatus()
        }

    // ------------------------------------------------------------------ ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        manager = BackupManager(this, prefs)

        b.btnLaunch.setOnClickListener { launchGame() }
        b.btnBackupNow.setOnClickListener {
            runOp(getString(R.string.msg_backing_up)) { manager.backupNow("manual") }
        }
        b.btnRestoreLast.setOnClickListener { confirmRestoreLast() }
        b.btnGuard.setOnClickListener { toggleGuard() }
        b.btnAllFiles.setOnClickListener { requestStorageAccess() }
        b.btnUsage.setOnClickListener { openUsageSettings() }
        b.btnPickFolder.setOnClickListener { pickGameFolder() }
        b.btnDiag.setOnClickListener { runDiagnostics() }

        b.swRoot.isChecked = prefs.rootMode
        b.swRoot.setOnCheckedChangeListener { btn, checked ->
            if (!checked) {
                prefs.rootMode = false
                return@setOnCheckedChangeListener
            }
            io.execute {
                val ok = RootShell.isAvailable()
                runOnUiThread {
                    if (ok) {
                        prefs.rootMode = true
                        showMessage(getString(R.string.msg_root_ok), true)
                    } else {
                        prefs.rootMode = false
                        btn.isChecked = false
                        showMessage(getString(R.string.msg_root_missing), false)
                    }
                }
            }
        }

        if (prefs.lastMessage.isNotEmpty()) {
            showMessage(prefs.lastMessage, !prefs.lastMessage.startsWith("✘"))
        }
    }

    override fun onResume() {
        super.onResume()
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        refreshStatus()
        refreshBackups()
    }

    override fun onPause() {
        prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener)
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ lanzar juego

    private fun launchGame() {
        val intent = packageManager.getLaunchIntentForPackage(Config.GAME_PKG)
        if (intent == null) {
            val msg = getString(R.string.msg_not_installed, Config.GAME_PKG)
            showMessage(msg, false)
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            showMessage("No se pudo abrir el juego: ${e.message}", false)
        }
    }

    // ------------------------------------------------------------------ guardián

    private fun toggleGuard() {
        if (GameWatcherService.running) {
            stopService(Intent(this, GameWatcherService::class.java))
            showMessage(getString(R.string.msg_guard_off), true)
        } else {
            if (!Perms.hasUsageAccess(this)) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.dlg_usage_title)
                    .setMessage(R.string.dlg_usage_msg)
                    .setPositiveButton(R.string.btn_open_settings) { _, _ -> openUsageSettings() }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                return
            }
            if (Build.VERSION.SDK_INT >= 33 && !Perms.hasNotificationPermission(this)) {
                permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
            ContextCompat.startForegroundService(this, Intent(this, GameWatcherService::class.java))
            showMessage(getString(R.string.msg_guard_on), true)
        }
        b.root.postDelayed({ refreshStatus() }, 600)
    }

    // ------------------------------------------------------------------ permisos

    private fun requestStorageAccess() {
        if (Perms.hasStorageAccess(this)) {
            showMessage(getString(R.string.msg_storage_ok), true)
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: Exception) {
                    showMessage(getString(R.string.msg_no_settings_screen), false)
                }
            }
        } else {
            permLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    private fun openUsageSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (e2: Exception) {
                showMessage(getString(R.string.msg_no_settings_screen), false)
            }
        }
    }

    // ------------------------------------------------------------------ SAF

    private fun pickGameFolder() {
        if (Build.VERSION.SDK_INT >= 33) {
            AlertDialog.Builder(this)
                .setTitle(R.string.dlg_saf13_title)
                .setMessage(R.string.dlg_saf13_msg)
                .setPositiveButton(R.string.btn_try_anyway) { _, _ -> launchTreePicker() }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        } else {
            launchTreePicker()
        }
    }

    private fun launchTreePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            try {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:Android/data/${Config.GAME_PKG}"
                    )
                )
            } catch (e: Exception) {
                // sin carpeta inicial; el usuario navega a mano
            }
        }
        try {
            pickTree.launch(intent)
        } catch (e: ActivityNotFoundException) {
            showMessage(getString(R.string.msg_no_picker), false)
        }
    }

    private fun onTreePicked(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            showMessage("No se pudo guardar el permiso de la carpeta: ${e.message}", false)
            return
        }
        prefs.safUri = uri.toString()
        io.execute {
            val dirs = GameDirs.candidates(this, prefs).filterIsInstance<SafGameDir>()
            val found = dirs.flatMap { it.existingTargets() }.distinct()
            val looksRight = uri.toString().contains(Config.GAME_PKG)
            val msg = when {
                found.isNotEmpty() ->
                    "Carpeta concedida. Encontré ${found.size} archivo(s): ${found.joinToString()}."
                !looksRight ->
                    "Carpeta concedida, pero no parece la del juego (debería terminar en " +
                        "Android/data/${Config.GAME_PKG}) y no contiene .dat."
                else ->
                    "Carpeta concedida, pero no contiene archivos .dat. Es normal si el juego guarda " +
                        "solo en su almacenamiento interno (/data/data), inaccesible sin root."
            }
            runOnUiThread { showMessage(msg, found.isNotEmpty()); refreshStatus() }
        }
    }

    private fun onTreeCancelled() {
        showMessage(getString(R.string.msg_saf_cancelled), false)
    }

    // ------------------------------------------------------------------ operaciones

    private fun confirmRestoreLast() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dlg_restore_title)
            .setMessage(R.string.dlg_restore_last_msg)
            .setPositiveButton(R.string.btn_restore) { _, _ ->
                runOp(getString(R.string.msg_restoring)) { manager.restoreLatest() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmRestore(e: BackupEntry) {
        AlertDialog.Builder(this)
            .setTitle(R.string.dlg_restore_title)
            .setMessage(getString(R.string.dlg_restore_one_msg, e.dir.name))
            .setPositiveButton(R.string.btn_restore) { _, _ ->
                runOp(getString(R.string.msg_restoring)) { manager.restore(e) }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runOp(busyMsg: String, op: () -> OpResult) {
        setBusy(true)
        showMessage(busyMsg, true)
        io.execute {
            val r = try {
                op()
            } catch (e: Exception) {
                OpResult(false, "Error inesperado: ${e.message ?: e.javaClass.simpleName}")
            }
            runOnUiThread {
                setBusy(false)
                showMessage(r.message, r.ok)
                refreshBackups()
                refreshStatus()
            }
        }
    }

    private fun runDiagnostics() {
        b.tvDiag.text = getString(R.string.msg_diag_running)
        io.execute {
            val text = try {
                Diagnostics.report(this, prefs, manager)
            } catch (e: Exception) {
                "Error generando el diagnóstico: ${e.message}"
            }
            runOnUiThread { b.tvDiag.text = text }
        }
    }

    // ------------------------------------------------------------------ UI

    private fun setBusy(busy: Boolean) {
        b.btnBackupNow.isEnabled = !busy
        b.btnRestoreLast.isEnabled = !busy
    }

    private fun showMessage(msg: String, ok: Boolean) {
        b.tvMessage.text = msg
        b.tvMessage.setTextColor(if (ok) Color.parseColor("#2E7D32") else Color.parseColor("#C62828"))
    }

    private fun refreshStatus() {
        fun mark(v: Boolean) = if (v) "✔" else "✘"
        val sb = StringBuilder()
        sb.append("${mark(Perms.hasStorageAccess(this))} Acceso a archivos (para /sdcard/${Config.BACKUP_DIR_NAME})\n")
        sb.append("${mark(Perms.hasUsageAccess(this))} Acceso de uso (detectar cierre del juego)\n")
        sb.append("${mark(prefs.safUri != null)} Carpeta del juego concedida (SAF)\n")
        sb.append("${mark(prefs.rootMode)} Modo root (opcional)\n")
        sb.append("${mark(GameWatcherService.running)} Guardián en ejecución")
        b.tvStatus.text = sb.toString()
        b.btnGuard.setText(if (GameWatcherService.running) R.string.btn_guard_stop else R.string.btn_guard_start)
    }

    private fun refreshBackups() {
        io.execute {
            val list = try {
                manager.listBackups()
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread { renderBackups(list) }
        }
    }

    private fun renderBackups(list: List<BackupEntry>) {
        b.llBackups.removeAllViews()
        if (list.isEmpty()) {
            val tv = TextView(this)
            tv.setText(R.string.msg_no_backups)
            b.llBackups.addView(tv)
            return
        }
        val df = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
        for (e in list) {
            val row = ItemBackupBinding.inflate(layoutInflater, b.llBackups, false)
            val kind = when (e.kind) {
                BackupEntry.Kind.AUTO -> "auto"
                BackupEntry.Kind.MANUAL -> "manual"
                BackupEntry.Kind.PRERESTORE -> "pre-restauración"
            }
            row.tvTitle.text = df.format(Date(e.timeMillis))
            row.tvSub.text = "$kind · ${e.fileCount} archivos · " +
                Formatter.formatShortFileSize(this, e.sizeBytes) + "\n" + e.dir.name
            row.btnRestore.isEnabled = e.fileCount > 0
            row.btnRestore.setOnClickListener { confirmRestore(e) }
            b.llBackups.addView(row.root)
        }
    }
}
