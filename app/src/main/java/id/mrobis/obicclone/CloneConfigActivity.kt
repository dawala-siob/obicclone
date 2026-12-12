package id.mrobis.obicclone

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import id.mrobis.obicclone.databinding.ActivityCloneConfigBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Layar 2 "Buat Salinan": supports single or multi-clone batching (`1..20`),
 * automatic distinct icon recoloring per clone, color presets, optional clone
 * number badges, and custom gallery icons.
 */
class CloneConfigActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCloneConfigBinding

    private var sourceApp: InstalledApp? = null
    private var customGalleryBitmap: Bitmap? = null
    private var installedOnDevice: Set<String> = emptySet()
    private var installedPackages: Set<String> = emptySet()

    private var cloneCount: Int = 1
    private var iconPath: String? = null
    private var advancedExpanded: Boolean = false
    private var stripAdId: Boolean = false
    private var markerColor: CloneMarkerColor = CloneMarkerColor.NONE
    private val markerChips = LinkedHashMap<CloneMarkerColor, TextView>()

    private var updatingInputs = false
    private val quickCountChips = LinkedHashMap<Int, TextView>()

    private data class UnitEdit(
        var label: String? = null,
        var markerColor: CloneMarkerColor? = null,
        var badgeText: String? = null,
        var iconPath: String? = null,
        /** True bila pengguna menghapus ikon custom untuk clone ini saja. */
        var iconRemoved: Boolean = false,
    )

    private val unitEdits = LinkedHashMap<String, UnitEdit>()
    private val batchEdits = LinkedHashMap<String, UnitEdit>()
    private var pendingIconKey: String? = null
    private var pendingIconIsUnit: Boolean = true

    private val pickIcon =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) importIcon(uri)
        }

    private val pickUnitIcon =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            val key = pendingIconKey
            val isUnit = pendingIconIsUnit
            pendingIconKey = null
            if (uri != null && key != null) importCloneIcon(key, isUnit, uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCloneConfigBinding.inflate(layoutInflater)
        setContentView(binding.root)

        cloneCount = (savedInstanceState?.getInt(STATE_CLONE_COUNT, 1) ?: 1)
            .coerceIn(1, MAX_BATCH_CLONES)
        iconPath = savedInstanceState?.getString(STATE_ICON_PATH)
        advancedExpanded = savedInstanceState?.getBoolean(STATE_ADVANCED_EXPANDED) ?: false
        stripAdId = savedInstanceState?.getBoolean(STATE_STRIP_AD_ID) ?: false
        markerColor = cloneMarkerFromName(savedInstanceState?.getString(STATE_MARKER_COLOR))
        restoreEdits(savedInstanceState?.getString(STATE_UNIT_EDITS), unitEdits)
        restoreEdits(savedInstanceState?.getString(STATE_BATCH_EDITS), batchEdits)

        setupQuickCountChips()
        setupMarkerChips()

        updatingInputs = true
        binding.countInput.setText(cloneCount.toString())
        binding.stripAdIdSwitch.isChecked = stripAdId
        updatingInputs = false

        binding.backButton.setOnClickListener { finish() }
        binding.decreaseCountButton.setOnClickListener { setCloneCount(cloneCount - 1, syncText = true) }
        binding.increaseCountButton.setOnClickListener { setCloneCount(cloneCount + 1, syncText = true) }
        binding.countInput.doAfterTextChanged { text ->
            if (updatingInputs) return@doAfterTextChanged
            val parsed = text?.toString()?.trim()?.toIntOrNull() ?: return@doAfterTextChanged
            val clamped = parsed.coerceIn(1, MAX_BATCH_CLONES)
            if (clamped != parsed) {
                setCloneCount(clamped, syncText = true)
            } else {
                setCloneCount(clamped, syncText = false)
            }
        }

        binding.unitNamesInput.doAfterTextChanged {
            if (!updatingInputs) refreshBatchStateAndPreviews(rebuildIcons = true)
        }
        binding.templateInput.doAfterTextChanged {
            if (!updatingInputs) refreshBatchStateAndPreviews(rebuildIcons = false)
        }
        binding.nameInput.doAfterTextChanged {
            if (!updatingInputs) refreshBatchStateAndPreviews(rebuildIcons = false)
        }
        binding.packageInput.doAfterTextChanged {
            if (!updatingInputs && cloneCount == 1) refreshBatchStateAndPreviews(rebuildIcons = true)
        }
        binding.badgeInput.doAfterTextChanged {
            if (!updatingInputs) refreshBatchStateAndPreviews(rebuildIcons = true)
        }

        binding.clearNameButton.setOnClickListener { binding.nameInput.setText("") }
        binding.resetPackageButton.setOnClickListener { resetPackage() }
        binding.changeIconButton.setOnClickListener { pickIcon.launch(ICON_MIME) }
        binding.iconPreview.setOnClickListener { pickIcon.launch(ICON_MIME) }
        binding.removeIconButton.setOnClickListener { removeCustomIcon() }
        binding.advancedHeader.setOnClickListener { setAdvancedExpanded(!advancedExpanded) }
        binding.stripAdIdSwitch.setOnCheckedChangeListener { _, checked -> stripAdId = checked }
        binding.createButton.setOnClickListener { startClone() }

        updatingInputs = true
        savedInstanceState?.getString(STATE_UNIT_NAMES)?.let {
            binding.unitNamesInput.setText(it)
        }
        savedInstanceState?.getString(STATE_TEMPLATE)?.let {
            binding.templateInput.setText(it)
        }
        savedInstanceState?.getString(STATE_BADGE)?.let {
            binding.badgeInput.setText(it)
        }
        updatingInputs = false
        renderAdvancedState()
        renderQuickCountChipStyles()
        iconPath?.let { customGalleryBitmap = decodeSampled(it, ICON_PX) }

        loadSource(savedInstanceState == null)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_CLONE_COUNT, cloneCount)
        outState.putString(STATE_ICON_PATH, iconPath)
        outState.putBoolean(STATE_ADVANCED_EXPANDED, advancedExpanded)
        outState.putBoolean(STATE_STRIP_AD_ID, stripAdId)
        outState.putString(STATE_MARKER_COLOR, markerColor.name)
        outState.putString(STATE_UNIT_NAMES, binding.unitNamesInput.text?.toString())
        outState.putString(STATE_TEMPLATE, binding.templateInput.text?.toString())
        outState.putString(STATE_UNIT_EDITS, encodeEdits(unitEdits))
        outState.putString(STATE_BATCH_EDITS, encodeEdits(batchEdits))
        outState.putString(STATE_BADGE, binding.badgeInput.text?.toString())
    }

    private fun setupQuickCountChips() {
        binding.quickCountContainer.removeAllViews()
        quickCountChips.clear()
        for (preset in QUICK_COUNTS) {
            val chip = createPillChip("${preset}x")
            chip.setOnClickListener { setCloneCount(preset, syncText = true) }
            binding.quickCountContainer.addView(chip)
            quickCountChips[preset] = chip
        }
    }

    private fun createPillChip(label: String): TextView {
        val chip = TextView(this)
        chip.setTextAppearance(R.style.Text_ObiClone_Caption)
        chip.text = label
        chip.gravity = Gravity.CENTER
        chip.setPadding(dp(12), 0, dp(12), 0)
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(44),
        ).apply {
            marginEnd = dp(6)
        }
        chip.layoutParams = lp
        return chip
    }

    private fun renderQuickCountChipStyles() {
        quickCountChips.forEach { (preset, chip) ->
            styleChip(chip, active = preset == cloneCount)
        }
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

    private fun setCloneCount(next: Int, syncText: Boolean) {
        val prevCount = cloneCount
        val clamped = next.coerceIn(1, MAX_BATCH_CLONES)
        cloneCount = clamped
        updatingInputs = true
        if (syncText) {
            val str = clamped.toString()
            if (binding.countInput.text?.toString() != str) {
                binding.countInput.setText(str)
                binding.countInput.setSelection(str.length)
            }
        }
        val app = sourceApp
        if (app != null) {
            val currentText = binding.nameInput.text?.toString()?.trim().orEmpty()
            val defaultSingle = suggestCloneLabel(
                app.label,
                nextCloneNumber(app.packageName, installedPackages),
            )
            if (prevCount == 1 && clamped > 1 && currentText == defaultSingle) {
                binding.nameInput.setText(app.label)
            } else if (prevCount > 1 && clamped == 1 && currentText.equals(app.label, ignoreCase = true)) {
                binding.nameInput.setText(defaultSingle)
                binding.packageInput.setText(suggestClonePackage(app.packageName, installedPackages))
            } else if (prevCount > 1 && clamped == 1) {
                binding.packageInput.setText(suggestClonePackage(app.packageName, installedPackages))
            }
        }
        updatingInputs = false
        renderQuickCountChipStyles()
        refreshBatchStateAndPreviews(rebuildIcons = true)
    }

    private fun loadSource(applyDefaults: Boolean) {
        val packageName = intent.getStringExtra(EXTRA_ORIGINAL_PACKAGE)
        if (packageName.isNullOrBlank()) {
            failAndClose()
            return
        }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val repository = AppRepository(this@CloneConfigActivity)
                val deviceSet = repository.installedPackageNames()
                val historyPackages = CloneStore(this@CloneConfigActivity)
                    .list()
                    .map { it.newPackage }
                val app = repository.findInstalledApp(packageName)
                LoadedSourceData(
                    app = app,
                    devicePackages = deviceSet,
                    allKnownPackages = deviceSet + historyPackages,
                )
            }
            if (isFinishing || isDestroyed) return@launch
            val app = loaded.app
            if (app == null) {
                failAndClose()
                return@launch
            }
            sourceApp = app
            installedOnDevice = loaded.devicePackages
            installedPackages = loaded.allKnownPackages
            renderSource(app)
            if (applyDefaults) {
                updatingInputs = true
                val cloneNum = nextCloneNumber(app.packageName, loaded.allKnownPackages)
                binding.nameInput.setText(suggestCloneLabel(app.label, cloneNum))
                binding.packageInput.setText(suggestClonePackage(app.packageName, loaded.allKnownPackages))
                updatingInputs = false
            }
            refreshBatchStateAndPreviews(rebuildIcons = true)
        }
    }

    private fun renderSource(app: InstalledApp) {
        binding.sourceName.text = app.label
        binding.sourcePackage.text = app.packageName
        binding.advancedVersionValue.text = app.displayVersion
        binding.advancedSplitsValue.text = if (app.splitCount == 0) {
            getString(R.string.advanced_splits_none)
        } else {
            getString(R.string.advanced_splits_count, app.splitCount)
        }
        binding.sourceIcon.setImageDrawable(AppIcons.load(this, app.packageName, dp(48)))
    }

    private fun currentBatchSpecs(): List<BatchCloneSpec> {
        val app = sourceApp ?: return emptyList()
        return buildBatchCloneSpecs(
            originalPackage = app.packageName,
            originalLabel = app.label,
            customLabelInput = currentLabel(),
            customPackageInput = if (cloneCount == 1) {
                currentPackage()
            } else {
                suggestClonePackage(app.packageName, installedPackages)
            },
            count = cloneCount,
            existingPackages = installedPackages,
            selectedMarker = markerColor,
            badgeText = binding.badgeInput.text?.toString().orEmpty(),
            iconPath = iconPath,
        ).map { spec ->
            val edit = batchEdits[spec.newPackage]
            if (edit == null) {
                spec
            } else {
                spec.copy(
                    newLabel = edit.label?.takeIf { it.isNotBlank() } ?: spec.newLabel,
                    markerColor = edit.markerColor ?: spec.markerColor,
                    badgeText = edit.badgeText ?: spec.badgeText,
                    iconPath = when {
                        edit.iconRemoved -> null
                        edit.iconPath != null -> edit.iconPath
                        else -> spec.iconPath
                    },
                )
            }
        }
    }


    private fun unitNames(): List<String> =
        parseUnitNames(binding.unitNamesInput.text?.toString().orEmpty())

    private fun isUnitMode(): Boolean = unitNames().isNotEmpty()

    private fun currentUnitSpecs(): List<BatchCloneSpec> {
        val app = sourceApp ?: return emptyList()
        val base = buildUnitCloneSpecs(
            originalPackage = app.packageName,
            originalLabel = app.label,
            nameTemplate = binding.templateInput.text?.toString().orEmpty(),
            unitNames = unitNames(),
            existingPackages = installedPackages,
            selectedMarker = markerColor,
        )
        return base.map { spec ->
            val edit = unitEdits[spec.unitName]
            spec.copy(
                newLabel = edit?.label?.takeIf { it.isNotBlank() } ?: spec.newLabel,
                markerColor = edit?.markerColor ?: spec.markerColor,
                badgeText = edit?.badgeText ?: spec.badgeText,
                iconPath = when {
                    edit?.iconRemoved == true -> null
                    edit?.iconPath != null -> edit.iconPath
                    else -> iconPath
                },
            )
        }
    }

    private fun encodeEdits(edits: Map<String, UnitEdit>): String {
        val array = org.json.JSONArray()
        edits.forEach { (key, edit) ->
            array.put(
                org.json.JSONObject()
                    .put("unit", key)
                    .put("label", edit.label ?: "")
                    .put("marker", edit.markerColor?.name ?: "")
                    .put("badge", edit.badgeText ?: "")
                    .put("iconPath", edit.iconPath ?: "")
                    .put("iconRemoved", edit.iconRemoved),
            )
        }
        return array.toString()
    }

    private fun restoreEdits(json: String?, into: MutableMap<String, UnitEdit>) {
        if (json.isNullOrBlank()) return
        try {
            val array = org.json.JSONArray(json)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val key = obj.optString("unit")
                if (key.isBlank()) continue
                into[key] = UnitEdit(
                    label = obj.optString("label").takeIf { it.isNotBlank() },
                    markerColor = obj.optString("marker")
                        .takeIf { it.isNotBlank() }
                        ?.let { cloneMarkerFromName(it) },
                    badgeText = obj.optString("badge").takeIf { it.isNotEmpty() },
                    iconPath = obj.optString("iconPath").takeIf { it.isNotBlank() },
                    iconRemoved = obj.optBoolean("iconRemoved"),
                )
            }
        } catch (_: Exception) {
            // State lama rusak: abaikan, pengguna bisa edit ulang.
        }
    }

    private fun baseIconBitmap(customPath: String?, useGlobalFallback: Boolean): Bitmap? {
        val app = sourceApp ?: return null
        val custom = customPath?.let { decodeSampled(it, ICON_PX) }
            ?: if (useGlobalFallback) customGalleryBitmap else null
        if (custom != null) return custom
        val size = dp(96).coerceAtLeast(1)
        val drawable = AppIcons.load(this, app.packageName, size) ?: return null
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bmp))
        return bmp
    }

    private fun drawPreviewIcon(
        base: Bitmap,
        marker: CloneMarkerColor,
        badge: String,
    ): Bitmap = CloneIconRenderer.renderPreview(base, marker, badge)

    private fun editKeyFor(spec: BatchCloneSpec, isUnit: Boolean): String =
        if (isUnit) spec.unitName else spec.newPackage

    private fun editsFor(isUnit: Boolean): LinkedHashMap<String, UnitEdit> =
        if (isUnit) unitEdits else batchEdits

    private fun pickIconForClone(spec: BatchCloneSpec, isUnit: Boolean) {
        pendingIconKey = editKeyFor(spec, isUnit)
        pendingIconIsUnit = isUnit
        pickUnitIcon.launch(ICON_MIME)
    }

    private fun renderClonePreview(specs: List<BatchCloneSpec>, isUnit: Boolean) {
        val container = binding.unitPreviewContainer
        container.removeAllViews()
        specs.forEachIndexed { index, spec ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { if (index > 0) topMargin = dp(8) }
            }
            val iconView = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setBackgroundResource(R.drawable.bg_icon_squircle)
                val pad = dp(6)
                setPadding(pad, pad, pad, pad)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = getString(R.string.cd_change_clone_icon)
                isClickable = true
                isFocusable = true
                setOnClickListener { pickIconForClone(spec, isUnit) }
            }
            baseIconBitmap(spec.iconPath, useGlobalFallback = false)?.let { base ->
                iconView.setImageBitmap(
                    drawPreviewIcon(base, spec.markerColor, spec.badgeText),
                )
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f,
                ).apply {
                    marginStart = dp(10)
                    marginEnd = dp(8)
                }
            }
            textCol.addView(TextView(this).apply {
                setTextAppearance(R.style.Text_ObiClone_ItemTitle)
                text = spec.newLabel
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(TextView(this).apply {
                setTextAppearance(R.style.Text_ObiClone_Caption)
                text = getString(
                    if (spec.iconPath != null) {
                        R.string.unit_custom_icon_status
                    } else {
                        R.string.unit_master_icon_status
                    },
                )
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            fun pillButton(labelRes: Int, onClick: () -> Unit) = TextView(this).apply {
                setTextAppearance(R.style.Text_ObiClone_Caption)
                gravity = Gravity.CENTER
                setPadding(dp(12), 0, dp(12), 0)
                setBackgroundResource(R.drawable.bg_pill_clone_touch)
                setTextColor(
                    ContextCompat.getColor(this@CloneConfigActivity, R.color.text_on_white),
                )
                text = getString(labelRes)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(44),
                ).apply { marginStart = dp(6) }
                setOnClickListener { onClick() }
            }
            row.addView(iconView)
            row.addView(textCol)
            row.addView(pillButton(R.string.unit_icon_button) {
                pickIconForClone(spec, isUnit)
            })
            row.addView(pillButton(R.string.unit_edit) {
                showCloneEditDialog(spec, isUnit)
            })
            container.addView(row)
        }
    }

    private fun showCloneEditDialog(spec: BatchCloneSpec, isUnit: Boolean) {
        val edits = editsFor(isUnit)
        val key = editKeyFor(spec, isUnit)
        val edit = edits.getOrPut(key) { UnitEdit() }
        var chosenMarker = edit.markerColor ?: spec.markerColor
        var chosenBadge = edit.badgeText ?: spec.badgeText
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
        fun refreshDialogPreview() {
            val currentSpec = (if (isUnit) currentUnitSpecs() else currentBatchSpecs())
                .firstOrNull { editKeyFor(it, isUnit) == key } ?: spec
            baseIconBitmap(currentSpec.iconPath, useGlobalFallback = false)?.let { base ->
                previewView.setImageBitmap(
                    drawPreviewIcon(base, chosenMarker, chosenBadge),
                )
            }
            statusView.text = getString(
                if (currentSpec.iconPath != null) {
                    R.string.unit_custom_icon_status
                } else {
                    R.string.unit_master_icon_status
                },
            )
        }
        container.addView(previewView)
        container.addView(statusView)
        val nameInput = EditText(this).apply {
            setText(edit.label ?: spec.newLabel)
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
                styleChip(chip, active = marker == chosenMarker)
                marker.argb?.let { argb ->
                    if (marker != chosenMarker) chip.setTextColor(argb)
                }
            }
        }
        for (marker in CloneMarkerColor.values()) {
            val chip = createPillChip(
                if (marker.argb == null) marker.label else "\u25CF ${marker.label}",
            )
            chip.setOnClickListener {
                chosenMarker = marker
                styleMarkerChips()
                refreshDialogPreview()
            }
            chipsRow.addView(chip)
            chips[marker] = chip
        }
        styleMarkerChips()
        container.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
            addView(chipsRow)
        })
        val dialog = AlertDialog.Builder(this)
            .setTitle(
                getString(
                    R.string.unit_edit_title,
                    if (isUnit) spec.unitName else spec.newLabel,
                ),
            )
            .setMessage(getString(R.string.unit_edit_message, spec.newPackage))
            .setView(container)
            .setPositiveButton(R.string.unit_edit_save) { _, _ ->
                edit.label = nameInput.text?.toString()?.trim()
                    ?.takeIf { it.isNotBlank() }
                edit.markerColor = chosenMarker
                edit.badgeText = chosenBadge
                refreshBatchStateAndPreviews(rebuildIcons = true)
            }
            .setNegativeButton(R.string.unit_edit_cancel, null)
            .create()
        fun saveDraftAndPickIcon() {
            edit.label = nameInput.text?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
            edit.markerColor = chosenMarker
            edit.badgeText = chosenBadge
            dialog.dismiss()
            pickIconForClone(spec, isUnit)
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
                edit.iconPath?.let { File(it).delete() }
                edit.iconPath = null
                edit.iconRemoved = true
                refreshDialogPreview()
                refreshBatchStateAndPreviews(rebuildIcons = true)
            }
        })
        container.addView(iconButtons)
        refreshDialogPreview()
        dialog.show()
    }

    private fun importCloneIcon(key: String, isUnit: Boolean, uri: Uri) {
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
                if (bytes == null || bytes.isEmpty()) {
                    toast(getString(R.string.error_icon_empty))
                    return@launch
                }
                val valid = withContext(Dispatchers.Default) {
                    CloneIconRenderer.decodeAndNormalize(bytes) != null
                }
                if (!valid) {
                    toast(getString(R.string.error_icon_invalid))
                    return@launch
                }
                val path = withContext(Dispatchers.IO) {
                    File(cacheDir, "clone_icon_${System.currentTimeMillis()}.img")
                        .apply { writeBytes(bytes) }
                        .absolutePath
                }
                if (isFinishing || isDestroyed) return@launch
                val edit = editsFor(isUnit).getOrPut(key) { UnitEdit() }
                edit.iconPath?.let { old -> if (old != path) File(old).delete() }
                edit.iconPath = path
                edit.iconRemoved = false
                refreshBatchStateAndPreviews(rebuildIcons = true)
            } catch (e: Exception) {
                toast(getString(R.string.error_icon_read, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun refreshBatchStateAndPreviews(rebuildIcons: Boolean) {
        if (sourceApp == null) return
        if (isUnitMode()) {
            val specs = currentUnitSpecs()
            updatingInputs = true
            binding.templateFieldLabel.visibility = View.VISIBLE
            binding.templateInput.visibility = View.VISIBLE
            binding.unitPreviewContainer.visibility = View.VISIBLE
            binding.nameInput.isEnabled = false
            binding.nameInput.alpha = 0.5f
            binding.packageInput.isEnabled = false
            binding.packageInput.alpha = 0.5f
            binding.resetPackageButton.visibility = View.GONE
            binding.batchSummaryText.visibility = View.VISIBLE
            binding.batchSummaryText.text = getString(
                R.string.unit_batch_summary,
                specs.size,
                specs.firstOrNull()?.newLabel.orEmpty(),
                specs.lastOrNull()?.newLabel.orEmpty(),
            )
            binding.createButton.text = getString(R.string.create_clone_unit_batch, specs.size)
            updatingInputs = false
            renderClonePreview(specs, isUnit = true)
            if (rebuildIcons) refreshIconPreview()
            return
        }
        binding.templateFieldLabel.visibility = View.GONE
        binding.templateInput.visibility = View.GONE
        binding.nameInput.isEnabled = true
        binding.nameInput.alpha = 1f
        val specs = currentBatchSpecs()
        if (specs.isEmpty()) return

        updatingInputs = true
        if (cloneCount == 1) {
            binding.nameFieldLabel.setText(R.string.label_app_name)
            binding.packageInput.isEnabled = true
            binding.packageInput.alpha = 1f
            binding.resetPackageButton.visibility = View.VISIBLE
            binding.batchSummaryText.visibility = View.GONE
            binding.unitPreviewContainer.visibility = View.GONE
            binding.createButton.setText(R.string.create_clone)
        } else {
            binding.nameFieldLabel.setText(R.string.label_base_app_name)
            binding.packageInput.isEnabled = false
            binding.packageInput.alpha = 0.72f
            binding.packageInput.setText(
                getString(
                    R.string.batch_package_range,
                    specs.first().newPackage,
                    specs.last().cloneNumber,
                ),
            )
            binding.resetPackageButton.visibility = View.GONE
            binding.batchSummaryText.visibility = View.VISIBLE
            binding.batchSummaryText.text = getString(
                R.string.batch_preview_summary,
                specs.size,
                specs.first().newLabel,
                specs.last().newLabel,
            )
            binding.createButton.text = getString(R.string.create_clone_batch, specs.size)
            binding.unitPreviewContainer.visibility = View.VISIBLE
        }
        updatingInputs = false
        if (cloneCount > 1) renderClonePreview(specs, isUnit = false)

        if (rebuildIcons) {
            refreshIconPreview()
        }
    }

    private fun setupMarkerChips() {
        binding.markerColorContainer.removeAllViews()
        markerChips.clear()
        for (marker in CloneMarkerColor.values()) {
            val chip = createPillChip(if (marker.argb == null) marker.label else "\u25CF ${marker.label}")
            chip.setOnClickListener {
                markerColor = marker
                renderMarkerChipStyles()
                refreshBatchStateAndPreviews(rebuildIcons = true)
            }
            binding.markerColorContainer.addView(chip)
            markerChips[marker] = chip
        }
        renderMarkerChipStyles()
    }

    private fun renderMarkerChipStyles() {
        markerChips.forEach { (marker, chip) ->
            styleChip(chip, active = marker == markerColor)
            marker.argb?.let { argb ->
                if (marker != markerColor) chip.setTextColor(argb)
            }
        }
    }

    private fun refreshIconPreview() {
        val app = sourceApp ?: return
        binding.removeIconButton.visibility =
            if (iconPath != null) View.VISIBLE else View.GONE
        binding.iconStatusText.text = getString(
            when {
                isUnitMode() -> R.string.icon_base_status
                iconPath != null -> R.string.icon_custom_status
                else -> R.string.icon_master_status
            },
        )
        val base = baseIconBitmap(iconPath, useGlobalFallback = true)
        if (base == null) {
            binding.iconPreview.setImageDrawable(AppIcons.load(this, app.packageName, dp(48)))
            return
        }
        val firstSpec = when {
            isUnitMode() -> currentUnitSpecs().firstOrNull()
            cloneCount > 1 -> currentBatchSpecs().firstOrNull()
            else -> null
        }
        val marker = firstSpec?.markerColor ?: markerColor
        val badge = firstSpec?.badgeText
            ?: normalizedBadgeText(binding.badgeInput.text?.toString().orEmpty())
        binding.iconPreview.setImageBitmap(drawPreviewIcon(base, marker, badge))
    }

    private fun removeCustomIcon() {
        iconPath?.let { File(it).delete() }
        iconPath = null
        customGalleryBitmap = null
        refreshBatchStateAndPreviews(rebuildIcons = true)
    }

    private fun resetPackage() {
        val app = sourceApp ?: return
        if (cloneCount == 1) {
            binding.packageInput.setText(suggestClonePackage(app.packageName, installedPackages))
        }
    }

    private fun setAdvancedExpanded(expanded: Boolean) {
        advancedExpanded = expanded
        renderAdvancedState()
    }

    private fun renderAdvancedState() {
        binding.advancedContent.visibility = if (advancedExpanded) View.VISIBLE else View.GONE
        binding.advancedChevron.animate()
            .rotation(if (advancedExpanded) 180f else 0f)
            .setDuration(200L)
            .start()
    }

    private fun startClone() {
        val error = validate()
        if (error != null) {
            toast(error)
            return
        }
        val app = sourceApp ?: return
        val unitMode = isUnitMode()
        val specs = if (unitMode) currentUnitSpecs() else currentBatchSpecs()
        if (specs.isEmpty()) return

        val first = specs.first()
        startActivity(
            Intent(this, CloneProgressActivity::class.java)
                .putExtra(CloneProgressActivity.EXTRA_ORIGINAL_PACKAGE, app.packageName)
                .putExtra(CloneProgressActivity.EXTRA_ORIGINAL_LABEL, app.label)
                .putExtra(CloneProgressActivity.EXTRA_NEW_PACKAGE, first.newPackage)
                .putExtra(CloneProgressActivity.EXTRA_NEW_LABEL, first.newLabel)
                .putStringArrayListExtra(
                    CloneProgressActivity.EXTRA_BATCH_PACKAGES,
                    ArrayList(specs.map { it.newPackage }),
                )
                .putStringArrayListExtra(
                    CloneProgressActivity.EXTRA_BATCH_LABELS,
                    ArrayList(specs.map { it.newLabel }),
                )
                .putExtra(CloneProgressActivity.EXTRA_ICON_PATH, iconPath)
                .putStringArrayListExtra(
                    CloneProgressActivity.EXTRA_BATCH_MARKERS,
                    ArrayList(specs.map { it.markerColor.name }),
                )
                .putStringArrayListExtra(
                    CloneProgressActivity.EXTRA_BATCH_BADGES,
                    ArrayList(specs.map { it.badgeText }),
                )
                .putStringArrayListExtra(
                    CloneProgressActivity.EXTRA_BATCH_ICON_PATHS,
                    ArrayList(specs.map { it.iconPath.orEmpty() }),
                )
                .putExtra(CloneProgressActivity.EXTRA_STRIP_AD_ID, stripAdId)
                .putExtra(CloneProgressActivity.EXTRA_MARKER_COLOR, markerColor.name),
        )
    }

    /** Returns the first user-facing problem, or null when the form is valid. */
    private fun validate(): String? {
        val app = sourceApp ?: return getString(R.string.error_app_not_found)
        if (isUnitMode()) {
            val specs = currentUnitSpecs()
            if (specs.isEmpty() || specs.size > MAX_BATCH_CLONES) {
                return getString(R.string.error_unit_count_invalid, MAX_BATCH_CLONES)
            }
            if (specs.any { it.newLabel.isBlank() }) {
                return getString(R.string.error_label_empty)
            }
            if (specs.any { !isValidPackageName(it.newPackage) }) {
                return getString(R.string.error_package_invalid)
            }
            return null
        }
        val rawCount = binding.countInput.text?.toString()?.trim()?.toIntOrNull()
        if (rawCount == null || rawCount !in 1..MAX_BATCH_CLONES) {
            return getString(R.string.error_count_invalid, MAX_BATCH_CLONES)
        }
        if (cloneCount == 1) {
            if (currentLabel().isEmpty()) return getString(R.string.error_label_empty)
            val pkg = currentPackage()
            if (!isValidPackageName(pkg)) return getString(R.string.error_package_invalid)
            if (pkg == app.packageName) return getString(R.string.error_package_same)
            if (pkg in installedOnDevice) return getString(R.string.error_package_installed)
            // A package that only exists in the clone history would silently
            // overwrite the old APK and duplicate its history row.
            if (pkg in installedPackages) return getString(R.string.error_package_in_history)
        }
        return null
    }

    private fun currentLabel(): String = binding.nameInput.text.toString().trim()

    private fun currentPackage(): String = binding.packageInput.text.toString().trim()

    private fun importIcon(uri: Uri) {
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
                if (bytes == null || bytes.isEmpty()) {
                    toast(getString(R.string.error_icon_empty))
                    return@launch
                }
                val decoded = withContext(Dispatchers.Default) {
                    CloneIconRenderer.decodeAndNormalize(bytes)
                }
                if (decoded == null) {
                    toast(getString(R.string.error_icon_invalid))
                    return@launch
                }
                val path = withContext(Dispatchers.IO) {
                    File(cacheDir, "picked_icon_${System.currentTimeMillis()}.img")
                        .apply { writeBytes(bytes) }
                        .absolutePath
                }
                if (isFinishing || isDestroyed) return@launch
                replaceIconFile(path)
                customGalleryBitmap = decoded
                refreshBatchStateAndPreviews(rebuildIcons = true)
            } catch (e: Exception) {
                toast(getString(R.string.error_icon_read, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun replaceIconFile(newPath: String) {
        val previous = iconPath
        iconPath = newPath
        if (previous != null && previous != newPath) File(previous).delete()
    }

    private fun decodeSampled(path: String, targetPx: Int): Bitmap? {
        val bytes = runCatching { File(path).readBytes() }.getOrNull() ?: return null
        val normalized = CloneIconRenderer.decodeAndNormalize(bytes) ?: return null
        return if (normalized.width == targetPx) {
            normalized
        } else {
            Bitmap.createScaledBitmap(normalized, targetPx, targetPx, true)
        }
    }

    private fun failAndClose() {
        toast(getString(R.string.error_app_not_found))
        finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        if (isFinishing || isDestroyed) return
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private data class LoadedSourceData(
        val app: InstalledApp?,
        val devicePackages: Set<String>,
        val allKnownPackages: Set<String>,
    )

    companion object {
        const val EXTRA_ORIGINAL_PACKAGE = "original_package"

        private val QUICK_COUNTS = listOf(1, 2, 3, 5, 10)

        private const val STATE_CLONE_COUNT = "state_clone_count"
        private const val STATE_ICON_PATH = "state_icon_path"
        private const val STATE_ADVANCED_EXPANDED = "state_advanced_expanded"
        private const val STATE_STRIP_AD_ID = "state_strip_ad_id"
        private const val STATE_MARKER_COLOR = "state_marker_color"
        private const val STATE_UNIT_NAMES = "state_unit_names"
        private const val STATE_TEMPLATE = "state_template"
        private const val STATE_UNIT_EDITS = "state_unit_edits"
        private const val STATE_BATCH_EDITS = "state_batch_edits"
        private const val STATE_BADGE = "state_badge"
        private const val ICON_MIME = "image/*"

        /** Target size for decoding a gallery image used as the clone icon. */
        private const val ICON_PX = 192
    }
}
