package id.mrobis.obicclone

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import id.mrobis.obicclone.databinding.ItemHistoryBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class HistoryEntry(
    val record: CloneRecord,
    val fileSize: Long,
    val fileExists: Boolean,
    val updateState: CloneUpdateState = CloneUpdateState.UNKNOWN,
    val masterVersionName: String? = null,
    val masterVersionCode: Long? = null,
)

/**
 * Rows for "Riwayat Clone" (DESAIN.md section 4, Layar 5).
 *
 * Tapping a row starts installation directly; the overflow menu offers
 * install, share, and delete.
 */
class HistoryAdapter(
    private var entries: List<HistoryEntry>,
    private val onInstall: (HistoryEntry) -> Unit,
    private val onShare: (HistoryEntry) -> Unit,
    private val onDelete: (HistoryEntry) -> Unit,
    private val onEditIdentity: (HistoryEntry) -> Unit = {},
    private val onUpdateClone: (HistoryEntry) -> Unit = {},
) : RecyclerView.Adapter<HistoryAdapter.ViewHolder>() {

    class ViewHolder(val binding: ItemHistoryBinding) : RecyclerView.ViewHolder(binding.root)

    private val dateFormat = SimpleDateFormat("d MMM yyyy HH:mm", Locale("id"))

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemHistoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = entries[position]
        val record = entry.record
        val context = holder.itemView.context

        val iconPx = (ICON_DP * holder.itemView.resources.displayMetrics.density).toInt()
        holder.binding.historyIcon.setImageDrawable(
            AppIcons.loadClonePreview(context, record.newPackage, iconPx)
                ?: AppIcons.load(context, record.newPackage, iconPx)
                ?: AppIcons.load(context, record.originalPackage, iconPx),
        )
        holder.binding.historyIcon.contentDescription = record.newLabel
        holder.binding.historyName.text = record.newLabel
        val baseMeta = if (entry.fileExists) {
            context.getString(
                R.string.history_meta_format,
                formatSize(entry.fileSize),
                dateFormat.format(Date(record.createdAt)),
            )
        } else {
            context.getString(R.string.history_missing_file)
        }
        val statusMeta = when (entry.updateState) {
            CloneUpdateState.OUTDATED -> context.getString(
                R.string.history_update_available,
                entry.masterVersionName ?: entry.masterVersionCode?.toString().orEmpty(),
            )
            CloneUpdateState.MASTER_MISSING ->
                context.getString(R.string.history_master_missing)
            CloneUpdateState.UP_TO_DATE ->
                context.getString(R.string.history_up_to_date)
            CloneUpdateState.UNKNOWN -> null
        }
        holder.binding.historyMeta.text =
            if (statusMeta == null) baseMeta else "$baseMeta • $statusMeta"
        holder.binding.historyStatus.visibility =
            if (entry.fileExists) View.VISIBLE else View.GONE

        holder.binding.root.setOnClickListener { onInstall(entry) }
        holder.binding.historyMenu.setOnClickListener { anchor ->
            showMenu(anchor, entry)
        }
    }

    override fun getItemCount(): Int = entries.size

    fun update(newEntries: List<HistoryEntry>) {
        val diff = DiffUtil.calculateDiff(
            object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = entries.size
                override fun getNewListSize(): Int = newEntries.size
                override fun areItemsTheSame(oldPos: Int, newPos: Int): Boolean =
                    entries[oldPos].record.newPackage == newEntries[newPos].record.newPackage
                override fun areContentsTheSame(oldPos: Int, newPos: Int): Boolean =
                    entries[oldPos].contentKey == newEntries[newPos].contentKey
            },
        )
        entries = newEntries
        diff.dispatchUpdatesTo(this)
    }

    private fun showMenu(anchor: View, entry: HistoryEntry) {
        val popup = PopupMenu(anchor.context, anchor)
        popup.menu.add(0, MENU_INSTALL, 0, R.string.history_install)
        if (entry.updateState == CloneUpdateState.OUTDATED) {
            popup.menu.add(0, MENU_UPDATE, 1, R.string.history_update_clone)
        }
        popup.menu.add(0, MENU_EDIT_IDENTITY, 2, R.string.history_edit_identity)
        popup.menu.add(0, MENU_SHARE, 3, R.string.history_share)
        popup.menu.add(0, MENU_DELETE, 4, R.string.history_delete)
        popup.menu.findItem(MENU_INSTALL).isEnabled = entry.fileExists
        popup.menu.findItem(MENU_SHARE).isEnabled = entry.fileExists
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_INSTALL -> onInstall(entry)
                MENU_UPDATE -> onUpdateClone(entry)
                MENU_EDIT_IDENTITY -> onEditIdentity(entry)
                MENU_SHARE -> onShare(entry)
                MENU_DELETE -> onDelete(entry)
            }
            true
        }
        popup.show()
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale("id"), "%.1f MB", mb)
        } else {
            String.format(Locale("id"), "%.0f KB", bytes / 1024.0)
        }
    }

    private val HistoryEntry.contentKey: String
        get() = "${record.newLabel}|${record.fileName}|${record.createdAt}|" +
            "$fileExists|$fileSize|$updateState|$masterVersionCode"

    private companion object {
        const val ICON_DP = 48
        const val MENU_INSTALL = 1
        const val MENU_SHARE = 2
        const val MENU_DELETE = 3
        const val MENU_EDIT_IDENTITY = 4
        const val MENU_UPDATE = 5
    }
}
