package id.mrobis.obicclone

/**
 * What the user asked for on the "Atur Clone" screen.
 */
data class CloneConfig(
    val originalPackage: String,
    val originalLabel: String,
    val newPackage: String,
    val newLabel: String,
    /** Raw PNG/JPEG bytes picked from the gallery, or null to keep the original icon. */
    val iconBytes: ByteArray?,
    /** Warna penanda pada ikon clone, supaya clone antar-unit gampang dibedakan. */
    val markerColor: CloneMarkerColor = CloneMarkerColor.NONE,
    /** Huruf awal/nomor unit yang digambar sebagai badge pada ikon clone. */
    val badgeText: String = "",
    /**
     * Drop the `com.google.android.gms.permission.AD_ID` permission from the
     * clone's manifest. Without it the system reports a zeroed advertising ID
     * to the app on Android 13+ (targetSdk 33+), so the clone is not linked to
     * the original install by the ad identifier.
     */
    val stripAdId: Boolean = false,
    /**
     * Patch hardcoded provider authorities, content:// URIs, custom permissions,
     * and account authenticator types in DEX string pools, and extract native
     * libraries so complex apps (e.g. Facebook) coexist cleanly with the original.
     */
    val compatMode: Boolean = true,
)

data class CloneResult(
    val originalPackage: String,
    val newPackage: String,
    val newLabel: String,
    val outputFileName: String,
    val outputFileSize: Long,
    val hadSplits: Boolean,
    /** Compatibility findings detected while reading the source manifest. */
    val compatNotes: List<String> = emptyList(),
    /** Per-clone identity facts the user can verify after installing. */
    val identityNotes: List<String> = emptyList(),
)

/**
 * One finished clone, remembered so it can be re-installed, have its
 * identity edited, and be rebuilt when the master app updates. Fields added
 * after the first release are optional with defaults so old history files
 * still load (masterVersionCode 0 means "unknown, from an old record").
 */
data class CloneRecord(
    val originalPackage: String,
    val originalLabel: String,
    val newPackage: String,
    val newLabel: String,
    val fileName: String,
    val createdAt: Long,
    val markerColor: CloneMarkerColor = CloneMarkerColor.NONE,
    val badgeText: String = "",
    /** Nama file ikon custom di filesDir/clone-icons, atau null bila ikon master. */
    val customIconFileName: String? = null,
    /** versionCode aplikasi master saat clone ini dibuat; 0 = catatan lama. */
    val masterVersionCode: Long = 0L,
    val masterVersionName: String? = null,
    val stripAdId: Boolean = false,
)

const val MAX_BATCH_CLONES = 20

data class BatchCloneSpec(
    val cloneNumber: Int,
    val newLabel: String,
    val newPackage: String,
    /** Nama unit usaha untuk clone ini, kosong pada batch nomor biasa. */
    val unitName: String = "",
    val markerColor: CloneMarkerColor = CloneMarkerColor.NONE,
    val badgeText: String = "",
    /** Berkas ikon custom khusus clone ini, atau null bila ikon master/global. */
    val iconPath: String? = null,
)

fun nextCloneNumber(originalPackage: String, existingPackages: Set<String>): Int {
    var n = 1
    while ("$originalPackage.clone$n" in existingPackages) {
        n++
    }
    return n
}

fun suggestClonePackage(originalPackage: String, existingPackages: Set<String>): String {
    val n = nextCloneNumber(originalPackage, existingPackages)
    return "$originalPackage.clone$n"
}

fun suggestCloneLabel(originalLabel: String, cloneNumber: Int = 1): String =
    "$originalLabel (Clone ${cloneNumber.coerceAtLeast(1)})"

private val DEFAULT_CLONE_LABEL_SUFFIX = Regex("""\s*\(Clone\s+(\d+)\)\s*$""", RegexOption.IGNORE_CASE)
private val PACKAGE_CLONE_SUFFIX = Regex("""\.clone(\d+)$""", RegexOption.IGNORE_CASE)

/**
 * Extracts a positive clone index from `com.foo.cloneN` or `App (Clone N)`, or
 * falls back to [fallback].
 */
fun extractCloneNumber(packageName: String, label: String = "", fallback: Int = 1): Int {
    PACKAGE_CLONE_SUFFIX.find(packageName.trim())
        ?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it >= 1 }
        ?.let { return it }
    DEFAULT_CLONE_LABEL_SUFFIX.find(label.trim())
        ?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?.takeIf { it >= 1 }
        ?.let { return it }
    return fallback.coerceAtLeast(1)
}

/**
 * Builds `1..MAX_BATCH_CLONES` non-colliding clone targets.
 *
 * - When `count == 1`, honors the user's exact [customLabelInput] and [customPackageInput].
 * - When `count > 1`, generates sequential non-colliding `.cloneN` package names
 *   and matching numbered labels (`App (Clone N)` for the default base label, or
 *   `CustomBase N` if the user entered a custom base name).
 */
fun buildBatchCloneSpecs(
    originalPackage: String,
    originalLabel: String,
    customLabelInput: String,
    customPackageInput: String,
    count: Int,
    existingPackages: Set<String>,
    selectedMarker: CloneMarkerColor = CloneMarkerColor.NONE,
    badgeText: String = "",
    iconPath: String? = null,
): List<BatchCloneSpec> {
    val total = count.coerceIn(1, MAX_BATCH_CLONES)
    if (total == 1) {
        val label = customLabelInput.trim().ifEmpty {
            suggestCloneLabel(originalLabel, nextCloneNumber(originalPackage, existingPackages))
        }
        val pkg = customPackageInput.trim().ifEmpty {
            suggestClonePackage(originalPackage, existingPackages)
        }
        val num = extractCloneNumber(
            packageName = pkg,
            label = label,
            fallback = nextCloneNumber(originalPackage, existingPackages),
        )
        return listOf(
            BatchCloneSpec(
                cloneNumber = num,
                newLabel = label,
                newPackage = pkg,
                markerColor = selectedMarker,
                badgeText = normalizedBadgeText(badgeText),
                iconPath = iconPath,
            ),
        )
    }

    val strippedBase = customLabelInput.trim()
        .replace(DEFAULT_CLONE_LABEL_SUFFIX, "")
        .trim()
        .ifEmpty { originalLabel.trim().ifEmpty { "Clone" } }
    val useStandardFormat = strippedBase.equals(originalLabel.trim(), ignoreCase = true)

    val reserved = HashSet<String>(existingPackages.size + total)
    reserved.addAll(existingPackages)
    reserved.add(originalPackage)

    val results = ArrayList<BatchCloneSpec>(total)
    var candidateNum = extractCloneNumber(
        packageName = customPackageInput,
        label = customLabelInput,
        fallback = 1,
    )
    // Start at 1 when default so missing lower slots (or sequential slots) are filled cleanly.
    if (customPackageInput.trim() == suggestClonePackage(originalPackage, existingPackages)) {
        candidateNum = nextCloneNumber(originalPackage, reserved)
    }

    while (results.size < total) {
        val pkg = "$originalPackage.clone$candidateNum"
        if (pkg !in reserved) {
            reserved += pkg
            val label = if (useStandardFormat) {
                suggestCloneLabel(strippedBase, candidateNum)
            } else {
                "$strippedBase $candidateNum"
            }
            val index = results.size
            results += BatchCloneSpec(
                cloneNumber = candidateNum,
                newLabel = label,
                newPackage = pkg,
                markerColor = markerForBatch(selectedMarker, index),
                badgeText = when {
                    badgeText.isNotBlank() -> normalizedBadgeText(badgeText)
                    selectedMarker != CloneMarkerColor.NONE -> candidateNum.toString()
                    else -> ""
                },
                iconPath = iconPath,
            )
        }
        candidateNum++
    }
    return results
}

/** Android package names: letters, digits, underscore, dots, at least one dot, no leading digit per segment. */
fun isValidPackageName(name: String): Boolean {
    if (name.isBlank() || name.length > 200) return false
    if (!name.contains('.')) return false
    return name.split('.').all { segment ->
        segment.isNotEmpty() &&
            segment.all { it.isLetterOrDigit() || it == '_' } &&
            !segment.first().isDigit()
    }
}

/** Pilihan warna penanda ikon clone. NONE berarti ikon tidak diberi penanda. */
enum class CloneMarkerColor(val label: String, val argb: Int?) {
    NONE("Tanpa", null),
    RED("Merah", 0xFFE53935.toInt()),
    GREEN("Hijau", 0xFF43A047.toInt()),
    BLUE("Biru", 0xFF1E88E5.toInt()),
    YELLOW("Kuning", 0xFFFDD835.toInt()),
    PURPLE("Ungu", 0xFF8E24AA.toInt()),
    ORANGE("Oranye", 0xFFFB8C00.toInt()),
    PINK("Merah muda", 0xFFEC407A.toInt()),
}

fun cloneMarkerFromName(name: String?): CloneMarkerColor =
    CloneMarkerColor.values().firstOrNull { it.name == name } ?: CloneMarkerColor.NONE

/**
 * Warna penanda untuk clone ke-[index] dalam satu batch. Clone pertama memakai
 * warna pilihan pengguna, clone berikutnya berputar ke warna lain supaya tiap
 * unit usaha langsung beda warna. NONE tetap NONE untuk semua clone.
 */
fun markerForBatch(selected: CloneMarkerColor, index: Int): CloneMarkerColor {
    if (selected == CloneMarkerColor.NONE) return CloneMarkerColor.NONE
    val palette = CloneMarkerColor.values().filter { it.argb != null }
    val start = palette.indexOf(selected).coerceAtLeast(0)
    return palette[(start + index.coerceAtLeast(0)) % palette.size]
}

/** Pisah daftar nama unit: satu nama per baris, kosong dan duplikat dibuang. */
fun parseUnitNames(text: String): List<String> {
    val seen = HashSet<String>()
    return text.lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() && seen.add(it.lowercase()) }
        .take(MAX_BATCH_CLONES)
}

/**
 * Slug package dari nama unit: huruf kecil, aksen dibuang, selain huruf/angka
 * jadi pemisah yang dibuang, diawali huruf. "Unit A" -> "unita",
 * "Toko 2" -> "toko2", "2R" -> "u2r".
 */
fun slugifyUnitName(unitName: String): String {
    val normalized = java.text.Normalizer.normalize(unitName, java.text.Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase()
    val slug = normalized.filter { it.isLetterOrDigit() }.take(24)
    return when {
        slug.isEmpty() -> "unit"
        slug.first().isDigit() -> "u$slug"
        else -> slug
    }
}

/** Badge ikon dari nama unit: huruf awal dua kata pertama, mis. "Unit A" -> "UA". */
fun badgeTextForUnit(unitName: String, fallbackNumber: Int): String {
    val initials = unitName.trim().split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar() }
        .joinToString("")
    return initials.ifEmpty { fallbackNumber.coerceAtLeast(1).toString() }
}

/**
 * Template nama clone. Placeholder: {app} nama master, {unit} nama unit,
 * {n} nomor urut. Tanpa placeholder, nama unit ditambahkan di belakang.
 */
fun applyCloneNameTemplate(
    template: String,
    appLabel: String,
    unitName: String,
    index: Int,
): String {
    val base = template.trim().ifEmpty { "{app} {unit}" }
    val rendered = base
        .replace("{app}", appLabel.trim())
        .replace("{unit}", unitName.trim())
        .replace("{n}", (index + 1).toString())
        .replace(Regex("\\s+"), " ")
        .trim()
    return when {
        rendered.isEmpty() -> unitName.trim()
        "{unit}" in base || unitName.isBlank() -> rendered
        else -> "$rendered ${unitName.trim()}"
    }
}

/**
 * Batch clone per unit usaha: package dari slug unit (bentrok diberi akhiran
 * angka), label dari template, warna penanda berputar mulai dari pilihan
 * pengguna (atau merah bila pengguna memilih Tanpa, supaya tiap unit tetap
 * beda warna), badge huruf awal unit.
 */
fun buildUnitCloneSpecs(
    originalPackage: String,
    originalLabel: String,
    nameTemplate: String,
    unitNames: List<String>,
    existingPackages: Set<String>,
    selectedMarker: CloneMarkerColor,
): List<BatchCloneSpec> {
    val units = unitNames.map { it.trim() }.filter { it.isNotEmpty() }
        .take(MAX_BATCH_CLONES)
    val reserved = HashSet(existingPackages).apply { add(originalPackage) }
    val startMarker = if (selectedMarker == CloneMarkerColor.NONE) {
        CloneMarkerColor.RED
    } else {
        selectedMarker
    }
    return units.mapIndexed { index, unit ->
        val slug = slugifyUnitName(unit)
        var pkg = "$originalPackage.$slug"
        var suffix = 2
        while (pkg in reserved) {
            pkg = "$originalPackage.$slug$suffix"
            suffix++
        }
        reserved += pkg
        BatchCloneSpec(
            cloneNumber = index + 1,
            newLabel = applyCloneNameTemplate(nameTemplate, originalLabel, unit, index),
            newPackage = pkg,
            unitName = unit,
            markerColor = markerForBatch(startMarker, index),
            badgeText = badgeTextForUnit(unit, index + 1),
        )
    }
}

enum class CloneUpdateState {
    UP_TO_DATE,
    OUTDATED,
    MASTER_MISSING,
    UNKNOWN,
}

/**
 * Status update satu clone. [recordMasterVersionCode] adalah versi master
 * saat clone dibuat (0 untuk catatan lama); untuk catatan lama dipakai
 * [installedCloneVersionCode] sebagai patokan. Master tidak terpasang
 * dilaporkan terpisah supaya bisa dilewati dengan alasan jelas.
 */
fun cloneUpdateState(
    recordMasterVersionCode: Long,
    installedCloneVersionCode: Long,
    currentMasterVersionCode: Long?,
): CloneUpdateState {
    if (currentMasterVersionCode == null) return CloneUpdateState.MASTER_MISSING
    val base = when {
        recordMasterVersionCode > 0L -> recordMasterVersionCode
        installedCloneVersionCode > 0L -> installedCloneVersionCode
        else -> return CloneUpdateState.UNKNOWN
    }
    return if (currentMasterVersionCode > base) {
        CloneUpdateState.OUTDATED
    } else {
        CloneUpdateState.UP_TO_DATE
    }
}
