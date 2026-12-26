package org.fossify.filemanager.helpers

private val removableVolumeRegex = Regex("^(?:/storage|/mnt/media_rw)/([^/]+)")
private val internalStorageNames = setOf("emulated", "self")
private val trashRegex =
    Regex("^(?:/storage/emulated/\\d+|/storage/(?!emulated/)[^/]+)/${Regex.escape(TrashFolder.FOLDER_NAME)}(?:/|\\z)")

/**
 * Root folder of the SD card or USB drive that contains the path, null for any other path. Android mounts them in
 * "/storage" or, if only apps with access to all files may use them like USB drives, in "/mnt/media_rw".
 */
fun getRemovableVolumePath(path: String): String? {
    val match = removableVolumeRegex.find(path) ?: return null
    return match.value.takeUnless { match.groupValues[1] in internalStorageNames }
}

/** Drives without a name are described as "SanDisk USB drive", the others only by their name, for example "PHOTOS". */
fun getUsbLabel(usb: String, description: String): String {
    return when {
        description.isBlank() -> usb
        description.contains(usb, ignoreCase = true) -> description
        else -> "$usb ($description)"
    }
}

/** The folder of the recycle bin on the internal storage or an SD card, or something in it. */
fun isTrashPath(path: String) = trashRegex.containsMatchIn(path)
