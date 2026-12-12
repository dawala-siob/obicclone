package id.mrobis.obicclone

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/**
 * Migrasi satu arah dari nama penyimpanan lama ke nama ObiClone.
 *
 * Identifier lama di berkas pemanggil hanya dipakai untuk membaca data
 * pengguna yang sudah ada. Data baru selalu ditulis dengan nama ObiClone,
 * dan berkas lama tidak dihapus sebelum salinan baru terbukti bisa dipakai.
 */
internal object LegacyMigration {

    /** Salin semua entri prefs lama bila prefs baru masih kosong. */
    fun migratePrefs(context: Context, newName: String, legacyName: String): SharedPreferences {
        val current = context.getSharedPreferences(newName, Context.MODE_PRIVATE)
        if (current.all.isNotEmpty()) return current
        val legacy = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
        if (legacy.all.isEmpty()) return current
        val editor = current.edit()
        for ((key, value) in legacy.all) {
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> editor.putStringSet(
                    key,
                    value.filterIsInstance<String>().toSet(),
                )
            }
        }
        // commit: migrasi kunci penandatangan tidak boleh hilang karena proses mati.
        editor.commit()
        return current
    }

    /**
     * Salin berkas lama ke nama baru lewat berkas sementara. Berkas lama
     * dibiarkan utuh sebagai cadangan sampai pemanggil memverifikasi salinan.
     */
    fun migrateFile(legacy: File, current: File): Boolean {
        if (current.exists()) return true
        if (!legacy.exists()) return false
        val temp = File(current.parentFile, "${current.name}.migrating")
        return try {
            legacy.inputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            }
            if (temp.renameTo(current)) {
                true
            } else {
                temp.copyTo(current, overwrite = false)
                temp.delete()
                current.exists()
            }
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }
}
