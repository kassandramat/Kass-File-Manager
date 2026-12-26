package org.fossify.filemanager.dialogs

import android.app.Activity
import org.fossify.commons.extensions.formatDate
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.filemanager.R
import org.fossify.filemanager.databinding.DialogTrashItemBinding
import org.fossify.filemanager.extensions.getOriginalFolder
import org.fossify.filemanager.models.TrashItem

/** Shows where something in the recycle bin comes from and what can be done with it. */
class TrashItemDialog(
    activity: Activity,
    item: TrashItem,
    restore: () -> Unit,
    delete: () -> Unit,
) {
    init {
        val binding = DialogTrashItemBinding.inflate(activity.layoutInflater)
        binding.trashItemText.text = activity.getString(
            R.string.trash_item_info,
            activity.getOriginalFolder(item),
            item.deletedAt.formatDate(activity),
            item.size.formatSize()
        )

        activity.getAlertDialogBuilder()
            .setPositiveButton(R.string.restore) { _, _ -> restore() }
            .setNegativeButton(R.string.cancel, null)
            .setNeutralButton(R.string.delete_for_good) { _, _ -> delete() }
            .apply {
                activity.setupDialogStuff(binding.root, this, titleText = item.name)
            }
    }
}
