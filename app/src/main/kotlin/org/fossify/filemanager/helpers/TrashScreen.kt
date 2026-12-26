package org.fossify.filemanager.helpers

import android.widget.Toast
import androidx.core.view.isVisible
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beInvisible
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.handleDeletePasswordProtection
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.filemanager.R
import org.fossify.filemanager.activities.SimpleActivity
import org.fossify.filemanager.adapters.TrashAdapter
import org.fossify.filemanager.databinding.ActivityMainBinding
import org.fossify.filemanager.dialogs.DeleteDialog
import org.fossify.filemanager.dialogs.TrashItemDialog
import org.fossify.filemanager.extensions.getReadablePath
import org.fossify.filemanager.models.TrashItem

/**
 * Shows what is in the recycle bin. It covers the folders, but not the side panel next to them.
 *
 * @param onToggled called when it was opened or closed
 * @param onChanged called when something was restored or deleted for good
 */
class TrashScreen(
    private val activity: SimpleActivity,
    private val binding: ActivityMainBinding,
    private val onToggled: () -> Unit,
    private val onChanged: () -> Unit,
) {
    private val screen = binding.trashScreen
    private val trashHelper = TrashHelper(activity)
    private val loader = BackgroundLoader(activity, trashHelper::getItems, ::showItems)
    private val adapter = TrashAdapter(activity, screen.trashList, ::restore, ::askToDelete) { showItem(it as TrashItem) }
    private var isWorking = false

    val isOpen: Boolean
        get() = screen.root.isVisible

    init {
        screen.apply {
            trashList.adapter = adapter
            trashInfo.text = activity.getString(R.string.trash_info, TrashFolder.RETENTION_DAYS)
            trashToolbar.setNavigationContentDescription(R.string.back)
            trashToolbar.setNavigationOnClickListener { close() }
            trashEmpty.setOnClickListener { askToEmpty() }
        }
    }

    /** False if the app may not use all files. */
    fun isAvailable() = trashHelper.isAvailable()

    fun onResume() {
        val backgroundColor = activity.getProperBackgroundColor()
        val contrastColor = backgroundColor.getContrastColor()
        val primaryColor = activity.getProperPrimaryColor()
        screen.apply {
            trashAppbar.setBackgroundColor(backgroundColor)
            trashToolbar.setBackgroundColor(backgroundColor)
            trashToolbar.setTitleTextColor(contrastColor)
            trashToolbar.navigationIcon?.applyColorFilter(contrastColor)
            trashEmpty.setTextColor(contrastColor)
            trashInfo.setTextColor(activity.getProperTextColor())
            trashPlaceholder.setTextColor(activity.getProperTextColor())
            trashProgress.setIndicatorColor(primaryColor)
        }
        adapter.updateLook(activity.getProperTextColor())
        refresh()
    }

    fun open() {
        if (isOpen) {
            return
        }

        activity.hideKeyboard()
        // not gone, otherwise the folders would lose their position
        binding.mainCoordinator.beInvisible()
        // the last content could be outdated
        adapter.showItems(emptyList())
        updateButton()
        screen.trashPlaceholder.beGone()
        screen.trashProgress.show()
        screen.root.beVisible()
        refresh()
        onToggled()
    }

    fun close() {
        if (!isOpen) {
            return
        }

        adapter.finishActMode()
        screen.root.beGone()
        binding.mainCoordinator.beVisible()
        onToggled()
    }

    fun onBackPressed(): Boolean {
        val wasOpen = isOpen
        close()
        return wasOpen
    }

    /** Has to be called when something could have changed. */
    fun refresh() {
        if (isOpen) {
            loader.start()
        }
    }

    private fun showItems(items: List<TrashItem>) {
        adapter.showItems(items)
        screen.trashPlaceholder.beVisibleIf(items.isEmpty())
        if (!isWorking) {
            screen.trashProgress.hide()
        }
        updateButton()
    }

    private fun showItem(item: TrashItem) {
        TrashItemDialog(activity, item, restore = { restore(listOf(item)) }, delete = { askToDelete(listOf(item)) })
    }

    private fun askToDelete(items: List<TrashItem>) {
        activity.handleDeletePasswordProtection {
            DeleteDialog(activity, getName(items), canUseTrash = false, warning = R.string.deletion_is_final) {
                delete(items)
            }
        }
    }

    private fun askToEmpty() {
        val items = adapter.items
        activity.handleDeletePasswordProtection {
            ConfirmationDialog(activity, messageId = R.string.empty_recycle_bin_confirmation) {
                delete(items)
            }
        }
    }

    private fun restore(items: List<TrashItem>) = work {
        val restoredFiles = trashHelper.restore(items)
        when {
            restoredFiles.size < items.size -> {
                val failedItems = items.size - restoredFiles.size
                activity.getString(R.string.not_restored, getCount(failedItems))
            }

            // the original place or name could be taken, so say where it is
            items.size == 1 -> activity.getString(R.string.restored_to, getPlace(restoredFiles.single().path))
            else -> activity.getString(R.string.items_restored, getCount(items.size))
        }
    }

    private fun delete(items: List<TrashItem>) = work {
        val failedItems = items.size - trashHelper.delete(items)
        if (failedItems > 0) activity.getString(R.string.not_deleted, getCount(failedItems)) else null
    }

    /** Does something with files in the background and shows the message about it afterwards. */
    private fun work(action: () -> String?) {
        adapter.finishActMode()
        isWorking = true
        updateButton()
        screen.trashProgress.show()
        ensureBackgroundThread {
            val message = action()
            activity.runOnUiThread {
                isWorking = false
                if (message != null) {
                    activity.toast(message, Toast.LENGTH_LONG)
                }
                if (!activity.isDestroyed) {
                    refresh()
                    onChanged()
                }
            }
        }
    }

    private fun updateButton() {
        screen.trashEmpty.beVisibleIf(adapter.items.isNotEmpty() && !isWorking)
    }

    private fun getName(items: List<TrashItem>) = if (items.size == 1) "\"${items.single().name}\"" else getCount(items.size)

    private fun getCount(count: Int) = activity.resources.getQuantityString(R.plurals.delete_items, count, count)

    private fun getPlace(path: String) = activity.getReadablePath(path).replace("/", " / ")
}
