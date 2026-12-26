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
 * and needs no additional space, no matter how big it is. Everything that is deleted at the same time in the same folder
 * stays together, in a folder whose name starts with the time of the deletion:
 *
 * .KassPapierkorb/1798264800000-0.info         the original folder
 * .KassPapierkorb/1798264800000-0/Letter.txt   the files and folders themselves, unchanged
 *
 * Whatever goes wrong, a file must never get lost: the information is written before the files move, nothing ever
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

        // January 2026, before that the app had no recycle bin
        private const val EARLIEST_TIME = 1_767_225_600_000L

        private const val INFO_SUFFIX = ".info"
        private val infoRegex = Regex("(\\d+-\\d+)\\.info(?:\\.tmp)?")
        private const val KEY_FOLDER = "folder"
        private const val KEY_SIZE_PREFIX = "size."
        private const val MAX_GROUPS_AT_ONCE = 10_000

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
    fun isSystemFolder(file: File): Boolean {
        val original = file.absoluteFile.normalize()
        return original.parentFile == storageRoot && original.name.equals(SYSTEM_FOLDER_NAME, ignoreCase = true)
    }

    /**
     * Moves files and folders into the recycle bin.
     *
     * @return those that have been moved, all others are still at their place
     */
    fun add(files: List<File>, now: Long): List<File> {
        return files
            .filter { isResponsibleFor(it) && !isSystemFolder(it) && it.exists() }
            .groupBy { it.absoluteFile.normalize().parentFile!! }
            .flatMap { (originalFolder, group) -> moveIn(group, originalFolder, now) }
    }

    /** The most recently deleted items are the first ones. */
    fun getItems(): List<TrashItem> = getGroups().flatMap { getItems(it) }.sortedByDescending { it.deletedAt }

    /**
     * Moves something back to its original folder. If there is another file with the same name in the meantime, it gets a
     * number instead of replacing that file.
     *
     * @return where it is now, null if it could not be restored and is still in the recycle bin
     */
    fun restore(item: TrashItem): File? {
        if (!isInside(item) || !item.file.exists()) {
            return null
        }

        val fallbackFile = File(storageRoot, "$FALLBACK_FOLDER_NAME/${item.name}")
        val restoredFile = listOfNotNull(item.originalFile, fallbackFile).firstNotNullOfOrNull { moveOut(item, it) }
        if (restoredFile != null) {
            forget(item.file)
        }
        return restoredFile
    }

    /** Deletes something for good. */
    fun delete(item: TrashItem): Boolean = isInside(item) && delete(item.file)

    /**
     * Deletes everything for good that has been in the recycle bin for too long. This leaves out everything whose age is
     * not certain, because the clock was wrong or because it is from another app.
     */
    fun deleteExpired(now: Long): Int {
        removeLeftovers(now)
        return getGroups()
            .filter { group -> getDeletionTime(group)?.let { now - it >= RETENTION_MS } == true }
            .flatMap { it.listFiles().orEmpty().toList() }
            .count { delete(it) }
    }

    private fun moveIn(files: List<File>, originalFolder: File, now: Long): List<File> {
        val group = createGroup(now) ?: return emptyList()
        val info = Properties().apply {
            setProperty(KEY_FOLDER, originalFolder.relativeTo(storageRoot).path)
        }

        val movedFiles = if (writeInfo(group, info)) {
            files.filter { it.moveTo(File(group, it.absoluteFile.normalize().name)) }
        } else {
            emptyList()
        }

        if (movedFiles.isEmpty()) {
            removeIfEmpty(group)
        }
        return movedFiles
    }

    private fun createGroup(now: Long): File? {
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

        for (number in 0 until MAX_GROUPS_AT_ONCE) {
            val group = File(folder, "$now-$number")
            // this fails if there already is such a folder, so nobody else uses it
            if (group.mkdir()) {
                return group
            } else if (!group.exists()) {
                return null
            }
        }
        return null
    }

    private fun getGroups(): List<File> {
        return folder.list().orEmpty().filter { it != NO_MEDIA_NAME && !infoRegex.matches(it) }.map { File(folder, it) }
    }

    private fun getItems(group: File): List<TrashItem> {
        val files = group.list().orEmpty().map { File(group, it) }
        val newFiles = files.filterNot { knownItems.containsKey(it) }
        if (newFiles.isNotEmpty()) {
            readItems(group, newFiles).forEach { knownItems[it.file] = it }
        }
        return files.mapNotNull { knownItems[it] }
    }

    private fun readItems(group: File, files: List<File>): List<TrashItem> {
        val info = readInfo(group)
        val originalFolder = info.getProperty(KEY_FOLDER)
        val knownSizes = info.size
        val deletedAt = getDeletionTime(group) ?: group.lastModified()
        val items = files.map { file ->
            val isFolder = file.isDirectory
            TrashItem(
                file = file,
                isFolder = isFolder,
                originalFile = if (originalFolder != null) getOriginalFile("$originalFolder/${file.name}") else null,
                deletedAt = deletedAt,
                size = if (isFolder) getFolderSize(file, info) else file.length()
            )
        }

        if (info.size > knownSizes && originalFolder != null) {
            synchronized(infoLock) {
                writeInfo(group, info)
            }
        }
        return items
    }

    /** Looking at each file in a big folder takes long, so remember the result. */
    private fun getFolderSize(folder: File, info: Properties): Long {
        val key = KEY_SIZE_PREFIX + folder.name
        return info.getProperty(key)?.toLongOrNull() ?: getSize(folder).also { info.setProperty(key, it.toString()) }
    }

    private fun readInfo(group: File): Properties {
        val info = Properties()
        try {
            getInfoFile(group).inputStream().use { info.load(it) }
        } catch (_: IOException) {
            info.clear()
        } catch (_: IllegalArgumentException) {
            // the file is damaged
            info.clear()
        }
        return info
    }

    private fun writeInfo(group: File, info: Properties): Boolean {
        // the file is complete or not there at all, even if the device turns off right now
        val infoFile = getInfoFile(group)
        val newInfoFile = File("${infoFile.path}.tmp")
        val isWritten = try {
            newInfoFile.outputStream().use {
                info.store(it, null)
                it.fd.sync()
            }
            newInfoFile.renameTo(infoFile)
        } catch (_: IOException) {
            false
        }

        if (!isWritten) {
            newInfoFile.delete()
        }
        return isWritten
    }

    /** Other apps can write to the folder too, so do not trust paths that lead somewhere else. */
    private fun getOriginalFile(relativePath: String): File? {
        return File(storageRoot, relativePath).normalize().takeIf { isResponsibleFor(it) }
    }

    private fun getDeletionTime(group: File): Long? {
        return group.name.substringBefore('-').toLongOrNull()?.takeIf { it >= EARLIEST_TIME }
    }

    private fun isInside(item: TrashItem) = item.file.parentFile?.parentFile == folder

    private fun moveOut(item: TrashItem, target: File): File? {
        if (!createFolder(target.parentFile)) {
            return null
        }
        return getFreeName(target, item.isFolder).takeIf { item.file.moveTo(it) }
    }

    /** Renaming alone would silently replace another file. */
    private fun File.moveTo(target: File) = !target.exists() && renameTo(target)

    private fun delete(file: File): Boolean {
        val isDeleted = deleteTree(file) || !file.exists()
        if (isDeleted) {
            forget(file)
        }
        return isDeleted
    }

    /** Has to be called after something is gone from the recycle bin. */
    private fun forget(file: File) {
        knownItems.remove(file)
        removeIfEmpty(file.parentFile!!)
    }

    private fun removeIfEmpty(group: File) {
        // this never deletes a folder with something in it, but it would delete a file from another app
        if (group.isDirectory && group.delete()) {
            getInfoFile(group).delete()
        }
    }

    /** If the app was stopped at the wrong moment, an empty folder or its information can be left. */
    private fun removeLeftovers(now: Long) {
        getGroups()
            .filter { now - (getDeletionTime(it) ?: it.lastModified()) > LEFTOVER_AGE_MS }
            .forEach { removeIfEmpty(it) }
        folder.list().orEmpty()
            .filter { name -> infoRegex.matchEntire(name)?.let { !File(folder, it.groupValues[1]).exists() } == true }
            .map { File(folder, it) }
            .filter { it.isFile && now - it.lastModified() > LEFTOVER_AGE_MS }
            .forEach { it.delete() }
    }

    private fun getInfoFile(group: File) = File("${group.path}$INFO_SUFFIX")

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
