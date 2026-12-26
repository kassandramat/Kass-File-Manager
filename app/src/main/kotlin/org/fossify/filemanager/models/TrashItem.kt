package org.fossify.filemanager.models

import java.io.File

/**
 * A deleted file or folder in the recycle bin.
 *
 * @param file where it is now
 * @param originalFile where it was, null if this is not known anymore
 * @param size in case of a folder with everything in it
 */
data class TrashItem(
    val id: String,
    val file: File,
    val isFolder: Boolean,
    val originalFile: File?,
    val deletedAt: Long,
    val size: Long,
) {
    val name: String
        get() = file.name
}

data class TrashSummary(val count: Int, val size: Long)
