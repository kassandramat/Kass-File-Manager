package org.fossify.filemanager.helpers

import org.fossify.filemanager.models.Subfolder
import java.io.File

/**
 * Loads the folders below the storage devices, but only as far as they are expanded in the side panel. Looking for
 * subfolders among thousands of files takes its time, so a folder is only read again after it changed.
 *
 * Free of any Android classes, so that it can be tested on its own.
 */
class FolderTree(private val nameComparator: Comparator<String>) {
    companion object {
        private const val MAX_CHECKED_FILES = 500

        // some file systems only save the time of changes with a precision of two seconds
        private const val UNRELIABLE_TIME_MS = 3000L
    }

    /** @param names null if it is only known whether there are any */
    private class CachedFolder(val lastModified: Long, val names: List<String>?, val hasSubfolders: Boolean)

    private var cachedFolders = HashMap<String, CachedFolder>()
    private var isShowingHidden = false

    /**
     * @param rootPaths the storage devices
     * @return the subfolders of all folders that are expanded and can be reached from a storage device
     */
    @Synchronized
    fun load(rootPaths: List<String>, expandedPaths: Set<String>, showHidden: Boolean): Map<String, List<Subfolder>> {
        val oldFolders = if (showHidden == isShowingHidden) cachedFolders else HashMap()
        isShowingHidden = showHidden
        // this forgets folders which are not visible anymore
        cachedFolders = HashMap()

        val result = HashMap<String, List<Subfolder>>()
        val waitingPaths = ArrayDeque(rootPaths)
        while (waitingPaths.isNotEmpty()) {
            val path = waitingPaths.removeFirst()
            if (path in expandedPaths && path !in result) {
                // the root of an SD card or USB drive often has no time of the last change
                val cachedFolder = if (path in rootPaths) null else oldFolders[path]
                val names = getSubfolderNames(path, cachedFolder)
                result[path] = names.map {
                    val subfolderPath = "${path.trimEnd('/')}/$it"
                    Subfolder(subfolderPath, it, hasSubfolders(subfolderPath, oldFolders[subfolderPath]))
                }
                waitingPaths.addAll(result.getValue(path).map { it.path })
            }
        }
        return result
    }

    private fun getSubfolderNames(path: String, cachedFolder: CachedFolder?): List<String> {
        val folder = File(path)
        val lastModified = folder.lastModified()
        val names = cachedFolder?.names?.takeIf { cachedFolder.isUpToDate(lastModified) }
            ?: folder.listFiles { file -> isShown(file.name) && file.isDirectory }.orEmpty()
                .map { it.name }
                .sortedWith(nameComparator)
        cachedFolders[path] = CachedFolder(lastModified, names, names.isNotEmpty())
        return names
    }

    private fun hasSubfolders(path: String, cachedFolder: CachedFolder?): Boolean {
        val folder = File(path)
        val lastModified = folder.lastModified()
        if (cachedFolder?.isUpToDate(lastModified) == true) {
            cachedFolders[path] = cachedFolder
            return cachedFolder.hasSubfolders
        }

        // only few folders have a dot in their name, but nearly all files, so this usually finds one with the first try
        val names = folder.list().orEmpty().filter { isShown(it) }.sortedBy { '.' in it }
        val hasSubfolders = names.take(MAX_CHECKED_FILES).any { File(folder, it).isDirectory } || names.size > MAX_CHECKED_FILES
        cachedFolders[path] = CachedFolder(lastModified, null, hasSubfolders)
        return hasSubfolders
    }

    private fun CachedFolder.isUpToDate(lastModified: Long): Boolean {
        return lastModified != 0L && lastModified == this.lastModified
            && System.currentTimeMillis() - lastModified > UNRELIABLE_TIME_MS
    }

    private fun isShown(name: String) = name != TrashFolder.FOLDER_NAME && (isShowingHidden || !name.startsWith('.'))
}
