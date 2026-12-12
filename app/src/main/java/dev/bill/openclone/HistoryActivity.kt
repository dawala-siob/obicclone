package dev.bill.openclone

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import dev.bill.openclone.databinding.ActivityHistoryBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Layar 5 "Riwayat Clone" (DESAIN.md section 4): every finished clone, with
 * search, Semua/Berhasil/Gagal filters and the shared bottom navigation.
 */
class HistoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHistoryBinding
    private lateinit var adapter: HistoryAdapter
    private lateinit var apkInstaller: ApkInstaller

    private var allEntries: List<HistoryEntry> = emptyList()
    private var pendingEditRecord: CloneRecord? = null
    private var pendingEditLabel: String? = null
    private var pendingEditMarker: CloneMarkerColor = CloneMarkerColor.NONE

    private val pickEditIcon =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val record = pendingEditRecord
            if (uri != null && record != null) {
                importEditIcon(record, uri)
            } else {
                pendingEditRecord = null
            }
        }
    private var query: String = ""
    private var filter: HistoryFilter = HistoryFilter.ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        apkInstaller = ApkInstaller(this) { _, status ->
            if (status == android.content.pm.PackageInstaller.STATUS_SUCCESS) {
                loadHistory()
            }
        }

        adapter = HistoryAdapter(
            entries = emptyList(),
            onInstall = ::install,
            onShare = ::share,
            onDelete = ::delete,
            onEditIdentity = ::showEditIdentityDialog,
            onUpdateClone = { entry -> startRebuild(listOf(entry.record), CloneProgressActivity.MODE_UPDATE) },
        )
        binding.updateAllButton.setOnClickListener { confirmUpdateAll() }
        binding.historyList.setHasFixedSize(true)
        binding.historyList.layoutManager = LinearLayoutManager(this)
        binding.historyList.adapter = adapter

        binding.searchInput.doAfterTextChanged { text ->
            query = text?.toString().orEmpty()
            applyFilters()
        }

        binding.chipAll.setOnClickListener { selectFilter(HistoryFilter.ALL) }
        binding.chipSuccess.setOnClickListener { selectFilter(HistoryFilter.SUCCESS) }
        binding.chipFailed.setOnClickListener { selectFilter(HistoryFilter.FAILED) }

        binding.bottomNav.select(BottomNavView.Tab.HISTORY)
        renderChips()
    }

    override fun onResume() {
        super.onResume()
        apkInstaller.onResume()
        loadHistory()
    }

    override fun onPause() {
        apkInstaller.onPause()
        super.onPause()
    }

    private fun loadHistory() {
        lifecycleScope.launch {
            val entries = withContext(Dispatchers.IO) {
                val clonesDir = File(filesDir, "clones")
                val repository = AppRepository(this@HistoryActivity)
                val masterCache = HashMap<String, InstalledApp?>()
                CloneStore(this@HistoryActivity).list().map { record ->
                    val file = File(clonesDir, record.fileName)
                    val exists = file.exists()
                    val master = if (record.originalPackage in masterCache) {
                        masterCache[record.originalPackage]
                    } else {
                        repository.findInstalledApp(record.originalPackage).also {
                            masterCache[record.originalPackage] = it
                        }
                    }
                    val installedClone = repository.findInstalledApp(record.newPackage)
                    HistoryEntry(
                        record = record,
                        fileSize = if (exists) file.length() else 0L,
                        fileExists = exists,
                        updateState = cloneUpdateState(
                            recordMasterVersionCode = record.masterVersionCode,
                            installedCloneVersionCode = installedClone?.versionCode ?: 0L,
                            currentMasterVersionCode = master?.versionCode,
                        ),
                        masterVersionName = master?.versionName,
                        masterVersionCode = master?.versionCode,
                    )
                }
            }
            if (isFinishing || isDestroyed) return@launch
            allEntries = entries
            renderUpdateAllButton()
            applyFilters()
        }
    }

    private fun selectFilter(next: HistoryFilter) {
        if (filter == next) return
        filter = next
        renderChips()
        applyFilters()
    }

    private fun applyFilters() {
        val q = query.trim().lowercase()
        val filtered = allEntries.asSequence()
            .filter { filter.matches(it) }
            .filter { q.isEmpty() || it.searchKey.contains(q) }
            .toList()

        adapter.update(filtered)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun renderChips() {
        val chips = mapOf(
            HistoryFilter.ALL to binding.chipAll,
            HistoryFilter.SUCCESS to binding.chipSuccess,
            HistoryFilter.FAILED to binding.chipFailed,
        )
        chips.forEach { (candidate, chip) -> styleChip(chip, candidate == filter) }
    }

    private fun styleChip(chip: TextView, active: Boolean) {
        chip.setBackgroundResource(
            if (active) R.drawable.bg_chip_active_touch else R.drawable.bg_chip_inactive_touch,
        )
        chip.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.text_on_white else R.color.text_secondary,
            ),
        )
        chip.isSelected = active
    }


    private fun renderUpdateAllButton() {
        val outdated = allEntries.count { it.updateState == CloneUpdateState.OUTDATED }
        binding.updateAllButton.visibility = if (outdated > 0) View.VISIBLE else View.GONE
        binding.updateAllButton.text = getString(R.string.history_update_all_count, outdated)
    }

    private fun confirmUpdateAll() {
        val outdated = allEntries.filter { it.updateState == CloneUpdateState.OUTDATED }
        if (outdated.isEmpty()) {
            toast(getString(R.string.history_no_updates))
            return
        }
        val missing = allEntries.filter { it.updateState == CloneUpdateState.MASTER_MISSING }
        if (missing.isEmpty()) {
            startRebuild(outdated.map { it.record }, CloneProgressActivity.MODE_UPDATE)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.history_update_all)
            .setMessage(
                getString(
                    R.string.history_update_skipped_message,
                    missing.size,
                    missing.joinToString("\n") { "- ${it.record.newLabel}" },
                    outdated.size,
                ),
            )
            .setPositiveButton(R.string.history_update_continue) { _, _ ->
                startRebuild(outdated.map { it.record }, CloneProgressActivity.MODE_UPDATE)
            }
            .setNegativeButton(R.string.unit_edit_cancel, null)
            .show()
    }

    private fun customIconPath(record: CloneRecord): String? =
        record.customIconFileName?.let { name ->
            File(File(filesDir, "clone-icons"), name)
                .takeIf { it.exists() }
                ?.absolutePath
        }

    private fun jobsJson(
        records: List<CloneRecord>,
        labelOverride: String? = null,
        markerOverride: CloneMarkerColor? = null,
        iconPathOverride: String? = null,
    ): String {
        val array = org.json.JSONArray()
        records.forEach { record ->
            array.put(
                org.json.JSONObject()
                    .put("masterPackage", record.originalPackage)
                    .put("masterLabel", record.originalLabel)
                    .put("newPackage", record.newPackage)
                    .put("newLabel", labelOverride ?: record.newLabel)
                    .put("markerColor", (markerOverride ?: record.markerColor).name)
                    .put(
                        "badgeText",
                        record.badgeText.ifBlank {
                            badgeTextForUnit(labelOverride ?: record.newLabel, 1)
                        },
                    )
                    .put("iconPath", iconPathOverride ?: customIconPath(record).orEmpty())
                    .put("stripAdId", record.stripAdId),
            )
        }
        return array.toString()
    }

    private fun startRebuild(
        records: List<CloneRecord>,
        mode: String,
        labelOverride: String? = null,
        markerOverride: CloneMarkerColor? = null,
        iconPathOverride: String? = null,
    ) {
        if (records.isEmpty()) return
        startActivity(
            Intent(this, CloneProgressActivity::class.java)
                .putExtra(CloneProgressActivity.EXTRA_MODE, mode)
                .putExtra(
                    CloneProgressActivity.EXTRA_JOBS_JSON,
                    jobsJson(records, labelOverride, markerOverride, iconPathOverride),
                ),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showEditIdentityDialog(entry: HistoryEntry) {
        val record = entry.record
        var chosenMarker = record.markerColor
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(4))
        }
        val nameInput = EditText(this).apply {
            setText(record.newLabel)
            hint = getString(R.string.label_app_name)
            setSingleLine(true)
        }
        container.addView(nameInput)
        val chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = LinkedHashMap<CloneMarkerColor, TextView>()
        fun styleMarkerChips() {
            chips.forEach { (marker, chip) ->
                val active = marker == chosenMarker
                chip.setBackgroundResource(
                    if (active) R.drawable.bg_chip_active_touch
                    else R.drawable.bg_chip_inactive_touch,
                )
                chip.setTextColor(
                    when {
                        active -> ContextCompat.getColor(this, R.color.text_on_white)
                        marker.argb != null -> marker.argb
                        else -> ContextCompat.getColor(this, R.color.text_secondary)
                    },
                )
            }
        }
        for (marker in CloneMarkerColor.values()) {
            val chip = TextView(this).apply {
                setTextAppearance(R.style.Text_OpenClone_Caption)
                text = if (marker.argb == null) marker.label else "\u25CF ${marker.label}"
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(44),
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    chosenMarker = marker
                    styleMarkerChips()
                }
            }
            chipsRow.addView(chip)
            chips[marker] = chip
        }
        styleMarkerChips()
        container.addView(
            HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
                addView(chipsRow)
            },
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.history_edit_identity_title, record.newLabel))
            .setMessage(getString(R.string.history_edit_identity_message, record.newPackage))
            .setView(container)
            .setPositiveButton(R.string.unit_edit_save) { _, _ ->
                val label = nameInput.text?.toString()?.trim().orEmpty()
                if (label.isBlank()) {
                    toast(getString(R.string.error_label_empty))
                } else {
                    startRebuild(
                        records = listOf(record),
                        mode = CloneProgressActivity.MODE_EDIT_IDENTITY,
                        labelOverride = label,
                        markerOverride = chosenMarker,
                    )
                }
            }
            .setNeutralButton(R.string.unit_edit_icon) { _, _ ->
                pendingEditRecord = record
                pendingEditLabel = nameInput.text?.toString()?.trim()
                    ?.takeIf { it.isNotBlank() }
                pendingEditMarker = chosenMarker
                pickEditIcon.launch("image/*")
            }
            .setNegativeButton(R.string.unit_edit_cancel, null)
            .show()
    }

    private fun importEditIcon(record: CloneRecord, uri: Uri) {
        lifecycleScope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException(getString(R.string.error_icon_empty))
                    File(cacheDir, "edit_icon_${System.currentTimeMillis()}.img")
                        .apply { writeBytes(bytes) }
                        .absolutePath
                }
                if (isFinishing || isDestroyed) return@launch
                startRebuild(
                    records = listOf(record),
                    mode = CloneProgressActivity.MODE_EDIT_IDENTITY,
                    labelOverride = pendingEditLabel,
                    markerOverride = pendingEditMarker,
                    iconPathOverride = path,
                )
            } catch (e: Exception) {
                toast(getString(R.string.error_icon_read, e.message ?: e.javaClass.simpleName))
            } finally {
                pendingEditRecord = null
                pendingEditLabel = null
            }
        }
    }

    private fun install(entry: HistoryEntry) {
        val file = File(File(filesDir, "clones"), entry.record.fileName)
        if (!file.exists()) {
            toast(getString(R.string.history_missing_file))
            return
        }
        apkInstaller.install(entry.record.newPackage, file, entry.record.newLabel)
    }

    private fun share(entry: HistoryEntry) {
        val file = File(File(filesDir, "clones"), entry.record.fileName)
        if (!file.exists()) {
            toast(getString(R.string.history_missing_file))
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = ApkInstaller.APK_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.share_apk)))
        } catch (_: Exception) {
            toast(getString(R.string.no_share_target))
        }
    }

    private fun delete(entry: HistoryEntry) {
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                CloneStore(this@HistoryActivity).remove(entry.record.newPackage)
                val clonesDir = File(filesDir, "clones")
                val file = File(clonesDir, entry.record.fileName)
                if (file.exists()) file.delete()
                val iconFile = AppIcons.clonePreviewFile(this@HistoryActivity, entry.record.newPackage)
                if (iconFile.exists()) iconFile.delete()
                entry.record.customIconFileName?.let { name ->
                    File(File(filesDir, "clone-icons"), name).delete()
                }
                AppIcons.evict(entry.record.newPackage)
            }
            if (isFinishing || isDestroyed) return@launch
            toast(getString(R.string.history_deleted))
            loadHistory()
        }
    }

    private fun toast(message: String) {
        if (isFinishing || isDestroyed) return
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private val HistoryEntry.searchKey: String
        get() = "${record.newLabel} ${record.originalPackage} ${record.newPackage}".lowercase()

    private enum class HistoryFilter(val success: Boolean?) {
        ALL(null),
        SUCCESS(true),
        FAILED(false);

        fun matches(entry: HistoryEntry): Boolean =
            success == null || entry.fileExists == success
    }
}
