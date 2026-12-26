package org.fossify.filemanager.helpers

import android.content.Context
import android.provider.MediaStore
import org.fossify.commons.extensions.isExternalStorageManager
import org.fossify.commons.extensions.isRestrictedSAFOnlyRoot
import org.fossify.filemanager.extensions.config
import org.fossify.filemanager.models.TrashItem
import org.fossify.filemanager.models.TrashSummary
import java.io.File
import kotlin.math.abs

/**
 * The recycle bins of the internal storage and the SD card as one. USB drives have none: a hidden folder would keep them
 * full without anybody noticing it on another device.
 *
 * Moving files needs the access to all files, without it there is no recycle bin. Except for the first ones the functions
 * can take long, so do not call them on the main thread.
 */
class TrashHelper(private val context: Context) {
    companion object {
        /** Keeps deleted files out of queries to the MediaStore. */
        const val NOT_IN_TRASH = "${MediaStore.MediaColumns.DATA} NOT LIKE '%/${TrashFolder.FOLDER_NAME}/%'"

        private const val APP_FOLDERS = "/Android/data/"
    }

    fun isAvailable() = isExternalStorageManager()

    /** False if there is something among it that can only be deleted for good. */
    fun isAvailableFor(paths: List<String>): Boolean {
        val trashFolders = getTrashFolders()
        return paths.all { getTrashFolder(it, trashFolders) != null }
    }

    /** Whether the folder is among it that is needed by nearly all apps. */
    fun containsSystemFolder(paths: List<String>): Boolean {
        val trashFolders = getTrashFolders()
        return paths.any { path -> trashFolders.any { it.isSystemFolder(File(path)) } }
    }

    /** @return everything that could not be moved into the recycle bin and is still at its place */
    fun add(paths: List<String>): List<String> {
        // the clock can be wrong after the battery was empty, but it never was earlier than at the last check
        val now = maxOf(System.currentTimeMillis(), context.config.lastTrashCheck)
        val trashFolders = getTrashFolders()
        return paths.filter { path ->
            val file = File(path)
            val isMoved = getTrashFolder(path, trashFolders)?.add(file, now) == true
            !isMoved && file.exists()
        }
    }

    /** The most recently deleted item is the first one. */
    fun getItems(): List<TrashItem> = getTrashFolders().flatMap { it.getItems() }.sortedByDescending { it.deletedAt }

    fun getSummary(): TrashSummary {
        val items = getItems()
        return TrashSummary(items.size, items.sumOf { it.size })
    }

    /** @return where the items are now, nothing for those which are still in the recycle bin */
    fun restore(items: List<TrashItem>): List<File> {
        val trashFolders = getTrashFolders()
        return items.mapNotNull { item -> trashFolders.firstNotNullOfOrNull { it.restore(item) } }
    }

    /** @return how many items have been deleted for good */
    fun delete(items: List<TrashItem>): Int {
        val trashFolders = getTrashFolders()
        return items.count { item -> trashFolders.any { it.delete(item) } }
    }

    /** Has to be called now and then to delete everything for good that has been in the recycle bin for too long. */
    fun deleteExpired() {
        val now = System.currentTimeMillis()
        val lastCheck = context.config.lastTrashCheck
        context.config.lastTrashCheck = maxOf(now, lastCheck)

        // Either nobody used the app for a long time or the clock is wrong. The next check can be sure about it.
        if (abs(now - lastCheck) < TrashFolder.RETENTION_MS) {
            getTrashFolders().forEach { it.deleteExpired(now) }
        }
    }

    private fun getTrashFolder(path: String, trashFolders: List<TrashFolder>): TrashFolder? {
        // other apps cannot move anything out of these folders, even with the access to all files
        val isMovable = !context.isRestrictedSAFOnlyRoot(path)
        return if (isMovable) trashFolders.firstOrNull { it.isResponsibleFor(File(path)) } else null
    }

    /** According to its documentation getExternalFilesDirs() includes SD cards, but leaves out USB drives. */
    private fun getTrashFolders(): List<TrashFolder> {
        if (!isAvailable()) {
            return emptyList()
        }

        return context.getExternalFilesDirs(null)
            .filterNotNull()
            .filter { APP_FOLDERS in it.path }
            .map { TrashFolder(File(it.path.substringBefore(APP_FOLDERS))) }
    }
}
