package org.fossify.filemanager.helpers

import org.fossify.filemanager.models.TrashItem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The recycle bin of one storage device, a hidden folder in its root. Deleting something only renames it, so it is fast
 * and needs no additional space, no matter how big it is. Each deleted file or folder gets a folder of its own, whose
 * name starts with the time of the deletion:
 *
 * .KassPapierkorb/1766728800000-0.info         where it came from
 * .KassPapierkorb/1766728800000-0/Letter.txt   the file or folder itself, unchanged
 *
 * Whatever goes wrong, a file must never get lost: the information is written before the file moves, restoring never
 * replaces another file, and something without readable information is still listed.
 *
 * Free of any Android classes, so that it can be tested on its own.
 */
class TrashFolder(private val storageRoot: File) {
    companion object {
        const val FOLDER_NAME = ".KassPapierkorb"
        const val RETENTION_DAYS = 30L
        val RETENTION_MS = TimeUnit.DAYS.toMillis(RETENTION_DAYS)

        // for things whose original folder is unknown or cannot be used anymore
        const val FALLBACK_FOLDER_NAME = "Wiederhergestellt"

        // the system and all apps keep their files there
        private const val SYSTEM_FOLDER_NAME = "Android"

        // keeps deleted pictures and songs out of other apps
        private const val NO_MEDIA_NAME = ".nomedia"

        private const val INFO_SUFFIX = ".info"
        private const val KEY_PATH = "path"
        private const val KEY_SIZE = "size"
        private const val MAX_ITEMS_AT_ONCE = 10_000

        // something might just be moving into the recycle bin if its folder is that young
        private val LEFTOVER_AGE_MS = TimeUnit.HOURS.toMillis(1)

        // Several parts of the app can look into the recycle bin at the same time. Items never change, so it is enough to
        // read them once.
        private val infoLock = Any()
        private val knownItems = ConcurrentHashMap<File, TrashItem>()
    }

    private val folder = File(storageRoot, FOLDER_NAME)

    /** Whether this is the right recycle bin for a file. Only looks at its path. */
    fun isResponsibleFor(file: File): Boolean {
        val original = file.absoluteFile.normalize()
        return original.startsWith(storageRoot) && original != storageRoot && !original.startsWith(folder)
    }

    /** The folder "Android" is needed by nearly all apps, moving it away would break them. */
    fun isSystemFolder(file: File) = file.parentFile == storageRoot && file.name.equals(SYSTEM_FOLDER_NAME, ignoreCase = true)

    /** Moves a file or folder into the recycle bin. If this fails, it is still at its place. */
    fun add(file: File, now: Long): Boolean {
        val original = file.absoluteFile.normalize()
        if (!isResponsibleFor(original) || isSystemFolder(original) || !original.exists()) {
            return false
        }

        val itemFolder = createItemFolder(now) ?: return false
        val info = getInfoFile(itemFolder.name)
        // it could take long to find out the size of a folder, that has to wait
        val size = if (original.isDirectory) null else original.length()
        val isMoved = writeInfo(info, original.relativeTo(storageRoot).path, size)
            && original.renameTo(File(itemFolder, original.name))
        if (!isMoved) {
            // this never deletes a folder with something in it
            itemFolder.delete()
            info.delete()
        }
        return isMoved
    }

    /** The most recently deleted item is the first one. */
    fun getItems(): List<TrashItem> {
        return getItemFolders()
            .mapNotNull { itemFolder ->
                knownItems[itemFolder] ?: readItem(itemFolder)?.also { knownItems[itemFolder] = it }
            }
            .sortedByDescending { it.deletedAt }
    }

    /**
     * Moves something back to its original folder. If there is another file with the same name in the meantime, it gets a
     * number instead of replacing that file.
     *
     * @return where it is now, null if it could not be restored and is still in the recycle bin
     */
    fun restore(item: TrashItem): File? {
        if (!isInside(item) || !item.file.exists()) {
            forget(item)
            return null
        }

        val fallbackFile = File(storageRoot, "$FALLBACK_FOLDER_NAME/${item.name}")
        val restoredFile = listOfNotNull(item.originalFile, fallbackFile).firstNotNullOfOrNull { moveOut(item, it) }
        if (restoredFile != null) {
            removeItemFolder(item.id)
        } else {
            forget(item)
        }
        return restoredFile
    }

    /** Deletes something for good. */
    fun delete(item: TrashItem): Boolean {
        val isDeleted = isInside(item) && (deleteTree(item.file) || !item.file.exists())
        if (isDeleted) {
            removeItemFolder(item.id)
        } else {
            forget(item)
        }
        return isDeleted
    }

    /** Deletes everything for good that has been in the recycle bin for too long. */
    fun deleteExpired(now: Long): Int {
        removeLeftovers(now)
        return getItemFolders()
            .filter { now - getCreationTime(it) >= RETENTION_MS }
            .mapNotNull { readItem(it) }
            .count { delete(it) }
    }

    private fun createItemFolder(now: Long): File? {
        if (!createFolder(folder)) {
            return null
        }

        val noMedia = File(folder, NO_MEDIA_NAME)
        if (!noMedia.exists()) {
            try {
                noMedia.createNewFile()
            } catch (_: IOException) {
                // most apps ignore hidden folders anyway
            }
        }

        for (number in 0 until MAX_ITEMS_AT_ONCE) {
            val itemFolder = File(folder, "$now-$number")
            // this fails if there already is such a folder, so nobody else uses it
            if (itemFolder.mkdir()) {
                return itemFolder
            } else if (!itemFolder.exists()) {
                return null
            }
        }
        return null
    }

    private fun writeInfo(info: File, relativePath: String, size: Long?): Boolean {
        val properties = Properties().apply {
            setProperty(KEY_PATH, relativePath)
            if (size != null) {
                setProperty(KEY_SIZE, size.toString())
            }
        }

        // the file is complete or not there at all, even if the device turns off right now
        val newInfo = File("${info.path}.tmp")
        return try {
            newInfo.outputStream().use {
                properties.store(it, null)
                it.fd.sync()
            }
            newInfo.renameTo(info)
        } catch (_: IOException) {
            newInfo.delete()
            false
        }
    }

    private fun getItemFolders(): List<File> {
        return folder.list().orEmpty().filter { it != NO_MEDIA_NAME && !it.contains(INFO_SUFFIX) }.map { File(folder, it) }
    }

    private fun readItem(itemFolder: File): TrashItem? {
        val info = getInfoFile(itemFolder.name)
        val properties = readInfo(info)
        val relativePath = properties.getProperty(KEY_PATH).orEmpty()
        val file = findFile(itemFolder, relativePath) ?: return null
        val size = properties.getProperty(KEY_SIZE)?.toLongOrNull() ?: getSize(file).also {
            if (relativePath.isNotEmpty()) {
                synchronized(infoLock) {
                    writeInfo(info, relativePath, it)
                }
            }
        }

        return TrashItem(
            id = itemFolder.name,
            file = file,
            isFolder = file.isDirectory,
            originalFile = getOriginalFile(relativePath),
            deletedAt = getCreationTime(itemFolder),
            size = size
        )
    }

    private fun readInfo(info: File): Properties {
        val properties = Properties()
        try {
            info.inputStream().use { properties.load(it) }
        } catch (_: IOException) {
            properties.clear()
        } catch (_: IllegalArgumentException) {
            // the file is damaged
            properties.clear()
        }
        return properties
    }

    /** Only files that are really in the folder, damaged information could contain a name like "..". */
    private fun findFile(itemFolder: File, relativePath: String): File? {
        val files = itemFolder.listFiles().orEmpty()
        return files.firstOrNull { it.name == relativePath.substringAfterLast('/') } ?: files.firstOrNull()
    }

    /** Other apps can write to the folder too, so do not trust paths that lead somewhere else. */
    private fun getOriginalFile(relativePath: String): File? {
        return File(storageRoot, relativePath).normalize().takeIf { isResponsibleFor(it) }
    }

    private fun getCreationTime(itemFolder: File): Long {
        return itemFolder.name.substringBefore('-').toLongOrNull() ?: itemFolder.lastModified()
    }

    private fun isInside(item: TrashItem) = item.file.parentFile == File(folder, item.id)

    private fun moveOut(item: TrashItem, target: File): File? {
        if (!createFolder(target.parentFile)) {
            return null
        }
        return getFreeName(target, item.isFolder).takeIf { item.file.renameTo(it) }
    }

    /** Another app might have changed something, so look at it again the next time. */
    private fun forget(item: TrashItem) {
        knownItems.remove(File(folder, item.id))
    }

    private fun removeItemFolder(id: String) {
        val itemFolder = File(folder, id)
        knownItems.remove(itemFolder)
        // this never deletes a folder with something in it
        if (itemFolder.delete()) {
            getInfoFile(id).delete()
        }
    }

    /** If the app was stopped at the wrong moment, an empty folder or its information can be left. */
    private fun removeLeftovers(now: Long) {
        val files = folder.listFiles().orEmpty()
        files.filter { it.isDirectory && now - getCreationTime(it) > LEFTOVER_AGE_MS && it.list()?.isEmpty() == true }
            .forEach { removeItemFolder(it.name) }
        files.filter { it.isFile && it.name.contains(INFO_SUFFIX) && now - it.lastModified() > LEFTOVER_AGE_MS }
            .filter { !File(folder, it.name.substringBefore(INFO_SUFFIX)).exists() }
            .forEach { it.delete() }
    }

    private fun getInfoFile(id: String) = File(folder, "$id$INFO_SUFFIX")

    /** The second check is for the case that someone else creates the folder at the same time. */
    private fun createFolder(file: File?) = file != null && (file.isDirectory || file.mkdirs() || file.isDirectory)

    /** "Letter.txt", "Letter (1).txt", "Letter (2).txt" and so on. */
    private fun getFreeName(file: File, isFolder: Boolean): File {
        // the dot of a hidden file like ".config" does not start an extension
        val dotIndex = if (isFolder) 0 else file.name.lastIndexOf('.')
        val name = if (dotIndex > 0) file.name.substring(0, dotIndex) else file.name
        val extension = if (dotIndex > 0) file.name.substring(dotIndex) else ""
        return generateSequence(0) { it + 1 }
            .map { if (it == 0) file else File(file.parentFile, "$name ($it)$extension") }
            .first { !it.exists() && !isLink(it) }
    }

    private fun getSize(file: File): Long {
        return if (isRealFolder(file)) file.listFiles().orEmpty().sumOf { getSize(it) } else file.length()
    }

    private fun deleteTree(file: File): Boolean {
        if (isRealFolder(file)) {
            file.listFiles()?.forEach { deleteTree(it) }
        }
        return file.delete()
    }

    /** Following a link would delete the files in another folder. */
    private fun isRealFolder(file: File) = file.isDirectory && !isLink(file)

    private fun isLink(file: File) = try {
        Files.isSymbolicLink(file.toPath())
    } catch (_: InvalidPathException) {
        false
    }
}
