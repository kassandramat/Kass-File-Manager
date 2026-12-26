package org.fossify.filemanager.dialogs

import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.formatSize
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.RadioItem
import org.fossify.filemanager.R
import org.fossify.filemanager.extensions.getStorageRootPath
import org.fossify.filemanager.extensions.openStorageLocation
import org.fossify.filemanager.helpers.StorageLocationsHelper
import org.fossify.filemanager.models.StorageLocation

/**
 * Lets the user choose between the internal storage, SD cards and USB drives, and shows their free space.
 *
 * @param currentPath decides which storage is preselected
 * @param showRoot also offer the root folder of the system
 */
class StorageLocationDialog(
    private val activity: BaseSimpleActivity,
    private val currentPath: String,
    private val showRoot: Boolean,
    private val callback: (pickedPath: String) -> Unit,
) {
    companion object {
        private const val ROOT_PATH = "/"
    }

    init {
        ensureBackgroundThread {
            val locations = StorageLocationsHelper(activity).getLocations()
            activity.runOnUiThread {
                if (locations.size == 1 && !showRoot) {
                    callback(locations.first().path)
                } else if (!activity.isFinishing && !activity.isDestroyed) {
                    showDialog(locations)
                }
            }
        }
    }

    private fun showDialog(locations: List<StorageLocation>) {
        val items = locations.mapIndexedTo(ArrayList()) { index, location ->
            RadioItem(index, getTitle(location), location)
        }

        if (showRoot) {
            items.add(RadioItem(items.size, activity.getString(R.string.root), ROOT_PATH))
        }

        val currentRootPath = activity.getStorageRootPath(currentPath)
        val currentIndex = items.indexOfFirst { item ->
            val path = (item.value as? StorageLocation)?.path ?: ROOT_PATH
            path == currentRootPath
        }

        RadioGroupDialog(activity, items, currentIndex, R.string.select_storage) { value ->
            if (value is StorageLocation) {
                activity.openStorageLocation(value, callback)
            } else {
                callback(ROOT_PATH)
            }
        }
    }

    private fun getTitle(location: StorageLocation): String {
        return if (location.hasKnownSize) {
            activity.getString(R.string.storage_with_free_space, location.label, location.freeBytes.formatSize())
        } else {
            location.label
        }
    }
}
