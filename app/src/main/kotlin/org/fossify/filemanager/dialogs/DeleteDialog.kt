package org.fossify.filemanager.dialogs

import android.app.Activity
import androidx.annotation.StringRes
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.filemanager.R
import org.fossify.filemanager.databinding.DialogDeleteBinding

/**
 * Asks before something is deleted and says clearly if it cannot be restored afterwards.
 *
 * @param items what should be deleted, for example the name of a file or "5 items"
 * @param canUseTrash false if there is no recycle bin for the items
 * @param warning shown if the items will be deleted for good
 */
class DeleteDialog(
    private val activity: Activity,
    private val items: String,
    private val canUseTrash: Boolean,
    @StringRes warning: Int = if (canUseTrash) R.string.deletion_is_final else R.string.no_trash_here,
    private val callback: (useTrash: Boolean) -> Unit,
) {
    private val binding = DialogDeleteBinding.inflate(activity.layoutInflater)
    private val useTrash get() = canUseTrash && !binding.deleteSkipTrash.isChecked

    init {
        binding.deleteWarning.setText(warning)
        binding.deleteSkipTrash.beVisibleIf(canUseTrash)
        binding.deleteSkipTrash.setOnCheckedChangeListener { _, _ -> showConsequences() }
        showConsequences()

        activity.getAlertDialogBuilder()
            .setPositiveButton(R.string.yes) { _, _ -> callback(useTrash) }
            .setNegativeButton(R.string.no, null)
            .apply {
                activity.setupDialogStuff(binding.root, this)
            }
    }

    private fun showConsequences() {
        val question = if (useTrash) R.string.move_to_recycle_bin_confirmation else R.string.deletion_confirmation
        binding.deleteQuestion.text = activity.getString(question, items)
        binding.deleteWarning.beVisibleIf(!useTrash)
    }
}
