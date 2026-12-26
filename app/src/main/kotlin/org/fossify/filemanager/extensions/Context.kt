package org.fossify.filemanager.extensions

import android.content.Context
import android.os.storage.StorageManager
import org.fossify.commons.extensions.getBasePath
import org.fossify.commons.extensions.humanizePath
import org.fossify.commons.extensions.isPathOnOTG
import org.fossify.commons.extensions.isPathOnSD
import org.fossify.filemanager.R
import org.fossify.filemanager.helpers.Config
import org.fossify.filemanager.helpers.PRIMARY_VOLUME_NAME
import org.fossify.filemanager.helpers.getRemovableVolumePath
import java.util.Locale

val Context.config: Config get() = Config.newInstance(applicationContext)

fun Context.isPathOnRoot(path: String): Boolean {
    return !(path.startsWith(config.internalStoragePath) || isPathOnOTG(path) || isPathOnSD(path)
        || getRemovableVolumePath(path) != null)
}

/**
 * Root folder of a USB drive that is opened directly, null for any other path. The commons library only knows USB
 * drives which were picked in the system file dialog.
 */
fun Context.getUsbDrivePath(path: String): String? {
    return if (isPathOnSD(path) || isPathOnOTG(path)) null else getRemovableVolumePath(path)
}

/** Like [getBasePath], but it also knows USB drives which are opened directly. */
fun Context.getStorageRootPath(path: String): String = getUsbDrivePath(path) ?: path.getBasePath(this)

/** Like [humanizePath], but it also knows USB drives which are opened directly. */
fun Context.getReadablePath(path: String): String {
    val usbDrivePath = getUsbDrivePath(path) ?: return humanizePath(path)
    return getString(R.string.usb) + path.trimEnd('/').removePrefix(usbDrivePath)
}

fun Context.getAllVolumeNames(): List<String> {
    val volumeNames = mutableListOf(PRIMARY_VOLUME_NAME)
    val storageManager = getSystemService(Context.STORAGE_SERVICE) as StorageManager
    getExternalFilesDirs(null)
        .mapNotNull { storageManager.getStorageVolume(it) }
        .filterNot { it.isPrimary }
        .mapNotNull { it.uuid?.lowercase(Locale.US) }
        .forEach {
            volumeNames.add(it)
        }
    return volumeNames
}
