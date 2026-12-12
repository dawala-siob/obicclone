package id.mrobis.obicclone

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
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
import id.mrobis.obicclone.databinding.ActivityHistoryBinding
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
    private var pendingEditEntry: HistoryEntry? = null
    private var pendingEditLabel: String? = null
    private var pendingEditMarker: CloneMarkerColor = CloneMarkerColor.NONE
    private var pendingEditBadge: String? = null
    private var pendingEditIconTouched: Boolean = false
    private var pendingEditIconPath: String? = null

    private val pickEditIcon =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val entry = pendingEditEntry
            if (uri != null && entry != null) {
                importEditIcon(entry, uri)
            } else if (entry != null) {
                // Picker dibatalkan: kembali ke dialog edit dengan draft utuh.
                val label = pendingEditLabel
                val marker = pendingEditMarker
                val badge = pendingEditBadge
                val touched = pendingEditIconTouched
                val path = pendingEditIconPath
                pendingEditEntry = null
                pendingEditLabel = null
                pendingEditBadge = null
                pendingEditIconTouched = false
                pendingEditIconPath = null
                showEditIdentityDialog(entry, label, marker, badge, touched, path)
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
        badgeOverride: String? = null,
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
                        badgeOverride ?: record.badgeText.ifBlank {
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
        badgeOverride: String? = null,
        iconPathOverride: String? = null,
    ) {
        if (records.isEmpty()) return
        startActivity(
            Intent(this, CloneProgressActivity::class.java)
                .putExtra(CloneProgressActivity.EXTRA_MODE, mode)
                .putExtra(
                    CloneProgressActivity.EXTRA_JOBS_JSON,
                    jobsJson(records, labelOverride, markerOverride, badgeOverride, iconPathOverride),
                ),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showEditIdentityDialog(
        entry: HistoryEntry,
        draftLabel: String? = null,
        draftMarker: CloneMarkerColor? = null,
        draftBadge: String? = null,
        draftIconTouched: Boolean = false,
        draftIconPath: String? = null,
    ) {
        val record = entry.record
        var chosenMarker = draftMarker ?: record.markerColor
        var chosenBadge = draftBadge ?: record.badgeText
        var iconTouched = draftIconTouched
        var iconPathOverride = draftIconPath
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(4))
        }
        val previewView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            setBackgroundResource(R.drawable.bg_icon_squircle)
            val pad = dp(8)
            setPadding(pad, pad, pad, pad)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.cd_change_clone_icon)
            isClickable = true
            isFocusable = true
        }
        val statusView = TextView(this).apply {
            setTextAppearance(R.style.Text_ObiClone_Caption)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        fun currentIconPath(): String? = when {
            iconTouched -> iconPathOverride
            else -> customIconPath(record)
        }
        fun refreshDialogPreview() {
            val path = currentIconPath()
            val base = path?.let { iconBitmapFromFile(it) }
                ?: masterIconBitmap(record.originalPackage)
            if (base != null) {
                previewView.setImageBitmap(
                    CloneIconRenderer.renderPreview(base, chosenMarker, chosenBadge),
                )
            }
            statusView.text = getString(
                if (path != null) {
                    R.string.unit_custom_icon_status
                } else {
                    R.string.unit_master_icon_status
                },
            )
        }
        container.addView(previewView)
        container.addView(statusView)
        val nameInput = EditText(this).apply {
            setText(draftLabel ?: record.newLabel)
            hint = getString(R.string.label_app_name)
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        container.addView(nameInput)
        val badgeInput = EditText(this).apply {
            setText(chosenBadge)
            hint = getString(R.string.label_icon_badge)
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
            doAfterTextChanged { text ->
                chosenBadge = normalizedBadgeText(text?.toString().orEmpty())
                refreshDialogPreview()
            }
        }
        container.addView(badgeInput)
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
                setTextAppearance(R.style.Text_ObiClone_Caption)
                text = if (marker.argb == null) marker.label else "\u25CF ${marker.label}"
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(44),
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    chosenMarker = marker
                    styleMarkerChips()
                    refreshDialogPreview()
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
        val dialog = AlertDialog.Builder(this)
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
                        badgeOverride = chosenBadge,
                        iconPathOverride = if (iconTouched) {
                            iconPathOverride.orEmpty()
                        } else {
                            null
                        },
                    )
                }
            }
            .setNegativeButton(R.string.unit_edit_cancel, null)
            .create()
        fun saveDraftAndPickIcon() {
            pendingEditEntry = entry
            pendingEditLabel = nameInput.text?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
            pendingEditMarker = chosenMarker
            pendingEditBadge = chosenBadge
            pendingEditIconTouched = iconTouched
            pendingEditIconPath = iconPathOverride
            dialog.dismiss()
            pickEditIcon.launch("image/*")
        }
        previewView.setOnClickListener { saveDraftAndPickIcon() }
        val iconButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        iconButtons.addView(android.widget.Button(this).apply {
            text = getString(R.string.change_icon)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            )
            setOnClickListener { saveDraftAndPickIcon() }
        })
        iconButtons.addView(android.widget.Button(this).apply {
            text = getString(R.string.remove_icon)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                iconTouched = true
                iconPathOverride = null
                refreshDialogPreview()
            }
        })
        container.addView(iconButtons)
        refreshDialogPreview()
        dialog.show()
    }

    private fun iconBitmapFromFile(path: String): android.graphics.Bitmap? {
        val bytes = runCatching { File(path).readBytes() }.getOrNull() ?: return null
        return CloneIconRenderer.decodeAndNormalize(bytes)
    }

    private fun masterIconBitmap(packageName: String): android.graphics.Bitmap? {
        val drawable = AppIcons.load(this, packageName, dp(48)) ?: return null
        val size = dp(96).coerceAtLeast(1)
        val bitmap = android.graphics.Bitmap.createBitmap(
            size, size, android.graphics.Bitmap.Config.ARGB_8888,
        )
        drawable.setBounds(0, 0, size, size)
        drawable.draw(android.graphics.Canvas(bitmap))
        return bitmap
    }

    private fun importEditIcon(entry: HistoryEntry, uri: Uri) {
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } ?: throw IllegalStateException(getString(R.string.error_icon_empty))
                if (bytes.isEmpty()) {
                    throw IllegalStateException(getString(R.string.error_icon_empty))
                }
                val valid = withContext(Dispatchers.Default) {
                    CloneIconRenderer.decodeAndNormalize(bytes) != null
                }
                if (!valid) {
                    toast(getString(R.string.error_icon_invalid))
                    reopenEditDialog(entry, iconTouched = pendingEditIconTouched,
                        iconPath = pendingEditIconPath)
                    return@launch
                }
                val path = withContext(Dispatchers.IO) {
                    File(cacheDir, "edit_icon_${System.currentTimeMillis()}.img")
                        .apply { writeBytes(bytes) }
                        .absolutePath
                }
                if (isFinishing || isDestroyed) return@launch
                // Kembali ke dialog edit dengan pratinjau final; rebuild hanya
                // berjalan setelah pengguna mengetuk Simpan.
                reopenEditDialog(entry, iconTouched = true, iconPath = path)
            } catch (e: Exception) {
                toast(getString(R.string.error_icon_read, e.message ?: e.javaClass.simpleName))
                reopenEditDialog(entry, iconTouched = pendingEditIconTouched,
                    iconPath = pendingEditIconPath)
            } finally {
                pendingEditEntry = null
                pendingEditLabel = null
                pendingEditBadge = null
                pendingEditIconTouched = false
                pendingEditIconPath = null
            }
        }
    }

    private fun reopenEditDialog(
        entry: HistoryEntry,
        iconTouched: Boolean,
        iconPath: String?,
    ) {
        if (isFinishing || isDestroyed) return
        showEditIdentityDialog(
            entry = entry,
            draftLabel = pendingEditLabel,
            draftMarker = pendingEditMarker,
            draftBadge = pendingEditBadge,
            draftIconTouched = iconTouched,
            draftIconPath = iconPath,
        )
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
