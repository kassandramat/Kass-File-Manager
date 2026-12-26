package org.fossify.filemanager.helpers

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import org.fossify.commons.extensions.internalStoragePath
import org.fossify.commons.helpers.isRPlus
import org.fossify.filemanager.R
import org.fossify.filemanager.models.StorageLocation
import org.fossify.filemanager.models.StorageType
import java.io.File
import java.io.IOException

/** Finds the internal storage, SD cards and USB drives together with their free space. */
class StorageLocationsHelper(private val context: Context) {
    companion object {
        // Android mounts drives there which it hides from apps without access to all files
        private const val HIDDEN_VOLUMES_PATH = "/mnt/media_rw/"
    }

    private val storageManager = context.getSystemService(StorageManager::class.java)
    private val sdCardUuids = HashSet<String>()

    /** Reads from the storage devices, so do not call it on the main thread. */
    @Synchronized
    fun getLocations(): List<StorageLocation> {
        return storageManager.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { if (it.isPrimary) getInternalStorage() else getRemovableStorage(it) }
            .sortedWith(compareBy({ it.type }, { it.label }, { it.uuid }))
    }

    private fun getInternalStorage(): StorageLocation {
        val path = context.internalStoragePath
        val (totalBytes, freeBytes) = try {
            // the same numbers as in the Android settings, File would not count the space used by the system
            val statsManager = context.getSystemService(StorageStatsManager::class.java)
            val uuid = StorageManager.UUID_DEFAULT
            statsManager.getTotalBytes(uuid) to statsManager.getFreeBytes(uuid)
        } catch (_: IOException) {
            File(path).run { totalSpace to freeSpace }
        }

        return StorageLocation(
            path = path,
            label = context.getString(R.string.internal_storage),
            type = StorageType.INTERNAL,
            totalBytes = totalBytes,
            freeBytes = freeBytes
        )
    }

    private fun getRemovableStorage(volume: StorageVolume): StorageLocation? {
        val directory = if (isRPlus()) volume.directory else volume.uuid?.let { File("/storage", it) }
        if (directory == null) {
            return null
        }

        val uuid = volume.uuid ?: directory.name
        val type = if (isSdCard(directory, uuid)) StorageType.SD_CARD else StorageType.USB
        return StorageLocation(
            path = directory.absolutePath,
            label = when (type) {
                StorageType.USB -> getUsbLabel(context.getString(R.string.usb), volume.getDescription(context).orEmpty())
                else -> context.getString(R.string.sd_card)
            },
            type = type,
            uuid = uuid,
            isReadable = directory.canRead(),
            totalBytes = directory.totalSpace,
            freeBytes = directory.freeSpace
        )
    }

    /** According to its documentation getExternalFilesDirs() includes SD cards, but leaves out USB drives. */
    private fun isSdCard(directory: File, uuid: String): Boolean {
        if (directory.path.startsWith(HIDDEN_VOLUMES_PATH)) {
            return false
        }

        if (uuid !in sdCardUuids) {
            context.getExternalFilesDirs(null)
                .filterNotNull()
                .mapNotNullTo(sdCardUuids) { storageManager.getStorageVolume(it)?.uuid }
        }

        return uuid in sdCardUuids
    }
}
