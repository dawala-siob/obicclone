package id.mrobis.obicclone

import android.content.Context
import android.os.Build
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Metadata pembaruan dari version.json pada release `terbaru` di GitHub. */
data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String?,
    val notes: String?,
)

/** Parsing murni (tanpa org.json) supaya bisa diuji unit test JVM. */
fun parseVersionJson(json: String): UpdateInfo? {
    val versionCode = Regex(""""versionCode"\s*:\s*(\d+)""")
        .find(json)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    val versionName = jsonStringField(json, "versionName") ?: return null
    val apkUrl = jsonStringField(json, "apkUrl") ?: return null
    if (!apkUrl.startsWith("https://")) return null
    return UpdateInfo(
        versionCode = versionCode,
        versionName = versionName,
        apkUrl = apkUrl,
        sha256 = jsonStringField(json, "sha256")?.lowercase(),
        notes = jsonStringField(json, "notes"),
    )
}

private fun jsonStringField(json: String, field: String): String? {
    val match = Regex(""""$field"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(json) ?: return null
    return match.groupValues[1]
        .replace("\\\"", "\"")
        .replace("\\n", "\n")
        .replace("\\\\", "\\")
        .takeIf { it.isNotBlank() }
}

fun isUpdateNewer(remoteVersionCode: Int, currentVersionCode: Int): Boolean =
    remoteVersionCode > currentVersionCode

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Pembaruan otomatis ObiClone dari GitHub (dawala-siob/obicclone).
 *
 * Aplikasi memeriksa version.json pada release `terbaru`, mengunduh APK
 * sendiri, memverifikasi SHA-256, lalu menyerahkannya ke [ApkInstaller]
 * yang sudah ada. Pengguna tetap mengetuk konfirmasi pasang sekali,
 * sesuai aturan Android. Internet hanya dipakai untuk jalur ini;
 * fungsi clone tetap sepenuhnya offline.
 */
object AppUpdater {

    const val VERSION_URL =
        "https://github.com/dawala-siob/obicclone/releases/download/terbaru/version.json"

    private const val PREFS_NAME = "obicclone_updater"

    // Identifier migrasi legacy: hanya untuk membaca jadwal cek versi lama.
    private const val LEGACY_PREFS_NAME = "openclone_updater"
    private const val KEY_LAST_AUTO_CHECK = "last_auto_check_ms"
    private const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    fun currentVersionCode(context: Context): Int {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            info.versionCode
        }
    }

    fun currentVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    /**
     * Periksa pembaruan lalu tampilkan dialog bila ada versi baru.
     *
     * [manual] = true dari tombol Settings: selalu memberi umpan balik
     * (memeriksa / sudah terbaru / gagal). [manual] = false dari
     * MainActivity: dibatasi sekali sehari dan diam saja bila gagal
     * atau offline, supaya tidak mengganggu.
     */
    fun checkAndPrompt(activity: AppCompatActivity, manual: Boolean, installer: ApkInstaller) {
        if (!manual && !shouldAutoCheck(activity)) return
        if (manual) {
            Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show()
        }
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { fetchUpdateInfo() } }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            markAutoChecked(activity)
            val info = result.getOrNull()
            when {
                info == null -> if (manual) {
                    Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_LONG).show()
                }
                isUpdateNewer(info.versionCode, currentVersionCode(activity)) ->
                    showUpdateDialog(activity, info, installer)
                manual ->
                    Toast.makeText(
                        activity,
                        activity.getString(
                            R.string.update_up_to_date,
                            currentVersionName(activity),
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
            }
        }
    }

    private fun shouldAutoCheck(context: Context): Boolean {
        val last = LegacyMigration.migratePrefs(context, PREFS_NAME, LEGACY_PREFS_NAME)
            .getLong(KEY_LAST_AUTO_CHECK, 0L)
        return System.currentTimeMillis() - last >= AUTO_CHECK_INTERVAL_MS
    }

    private fun markAutoChecked(context: Context) {
        LegacyMigration.migratePrefs(context, PREFS_NAME, LEGACY_PREFS_NAME)
            .edit()
            .putLong(KEY_LAST_AUTO_CHECK, System.currentTimeMillis())
            .apply()
    }

    private fun fetchUpdateInfo(): UpdateInfo? {
        val connection = (URL(VERSION_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ObiClone-Updater")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            return parseVersionJson(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun showUpdateDialog(
        activity: AppCompatActivity,
        info: UpdateInfo,
        installer: ApkInstaller,
    ) {
        val message = buildString {
            append(
                activity.getString(
                    R.string.update_available_body,
                    currentVersionName(activity),
                    info.versionName,
                ),
            )
            if (!info.notes.isNullOrBlank()) {
                append("\n\n")
                append(info.notes)
            }
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.update_available_title)
            .setMessage(message)
            .setNegativeButton(R.string.update_later, null)
            .setPositiveButton(R.string.update_download_install) { _, _ ->
                downloadAndInstall(activity, info, installer)
            }
            .show()
    }

    private fun downloadAndInstall(
        activity: AppCompatActivity,
        info: UpdateInfo,
        installer: ApkInstaller,
    ) {
        val dialog = showDownloadDialog(activity, info)
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    downloadApk(activity, info) { percent ->
                        activity.runOnUiThread { dialog.update(percent) }
                    }
                }
            }
            dialog.dismiss()
            if (activity.isFinishing || activity.isDestroyed) return@launch
            val file = result.getOrNull()
            if (file == null) {
                val error = result.exceptionOrNull()
                val message = if (error?.message == ERROR_HASH_MISMATCH) {
                    activity.getString(R.string.update_hash_mismatch)
                } else {
                    activity.getString(R.string.update_download_failed)
                }
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.update_available_title)
                    .setMessage(message)
                    .setPositiveButton(R.string.action_close, null)
                    .show()
                return@launch
            }
            installer.install(
                targetPackage = activity.packageName,
                apkFile = file,
                displayLabel = "ObiClone ${info.versionName}",
            )
        }
    }

    private fun downloadApk(
        activity: AppCompatActivity,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
    ): File {
        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "ObiClone-${info.versionName}.apk")
        val temp = File(dir, target.name + ".part")
        val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "ObiClone-Updater")
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (total > 0L) {
                            val percent = ((downloaded * 100L) / total).toInt()
                                .coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (temp.length() == 0L) {
            temp.delete()
            throw IOException("EMPTY_DOWNLOAD")
        }
        if (!info.sha256.isNullOrBlank() && sha256Hex(temp) != info.sha256) {
            temp.delete()
            throw IOException(ERROR_HASH_MISMATCH)
        }
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        return target
    }

    private class DownloadDialog(
        private val dialog: AlertDialog,
        private val label: TextView,
        private val progress: LinearProgressIndicator,
        private val activity: AppCompatActivity,
        private val versionName: String,
    ) {
        fun update(percent: Int) {
            if (activity.isFinishing || activity.isDestroyed) return
            label.text = activity.getString(
                R.string.update_downloading_progress,
                versionName,
                percent,
            )
            progress.setProgressCompat(percent.coerceIn(0, 100), true)
        }

        fun dismiss() {
            runCatching { dialog.dismiss() }
        }
    }

    private fun showDownloadDialog(
        activity: AppCompatActivity,
        info: UpdateInfo,
    ): DownloadDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val label = TextView(activity).apply {
            setTextAppearance(R.style.Text_ObiClone_Detail)
            text = activity.getString(
                R.string.update_downloading_progress,
                info.versionName,
                0,
            )
        }
        val progress = LinearProgressIndicator(activity).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            trackCornerRadius = dp(4)
            trackThickness = dp(6)
            setIndicatorColor(ContextCompat.getColor(activity, R.color.accent_white))
            trackColor = ContextCompat.getColor(activity, R.color.switch_off_bg)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(14) }
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
            addView(label)
            addView(progress)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.update_downloading_title)
            .setView(container)
            .setCancelable(false)
            .create()
        runCatching { dialog.show() }
        return DownloadDialog(dialog, label, progress, activity, info.versionName)
    }

    private const val ERROR_HASH_MISMATCH = "SHA256_MISMATCH"
}
