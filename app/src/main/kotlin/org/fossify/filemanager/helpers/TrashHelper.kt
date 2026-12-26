package org.fossify.filemanager.helpers

import android.content.Context
import android.provider.MediaStore
import org.fossify.commons.extensions.isExternalStorageManager
import org.fossify.commons.extensions.isRestrictedSAFOnlyRoot
import org.fossify.commons.extensions.normalizeString
import org.fossify.commons.helpers.AlphanumericComparator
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
        return paths.all { path -> isMovable(path) && trashFolders.any { it.isResponsibleFor(File(path)) } }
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
        val movableFiles = paths.filter { isMovable(it) }.map { File(it) }
        val movedFiles = getTrashFolders().flatMap { it.add(movableFiles, now) }.toSet()
        return paths.filter { File(it) !in movedFiles && File(it).exists() }
    }

    /** The most recently deleted items are the first ones, those with the same time are sorted by name. */
    fun getItems(): List<TrashItem> {
        val comparator = compareByDescending<Pair<String, TrashItem>> { (_, item) -> item.deletedAt }
            .thenComparator { (firstName), (secondName) -> AlphanumericComparator().compare(firstName, secondName) }
        return getTrashFolders()
            .flatMap { it.getItems() }
            .map { it.name.normalizeString().lowercase() to it }
            .sortedWith(comparator)
            .map { (_, item) -> item }
    }

    fun getSummary(): TrashSummary {
        val items = getTrashFolders().flatMap { it.getItems() }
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

    /** Not even apps with access to all files can move something out of the folders of other apps. */
    private fun isMovable(path: String) = !context.isRestrictedSAFOnlyRoot(path)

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
