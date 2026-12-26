package org.fossify.filemanager.models

// the order is also the order in the side panel
enum class StorageType { INTERNAL, SD_CARD, USB }

/**
 * A storage device as it is listed in the side panel.
 *
 * @param uuid volume id, empty for the internal storage
 * @param isReadable false if Android does not let the app read the files directly
 * @param totalBytes capacity, 0 if it could not be determined
 */
data class StorageLocation(
    val path: String,
    val label: String,
    val type: StorageType,
    val uuid: String = "",
    val isReadable: Boolean = true,
    val totalBytes: Long = 0L,
    val freeBytes: Long = 0L,
) {
    companion object {
        private const val FULL_PERCENTAGE = 100
    }

    val hasKnownSize: Boolean
        get() = totalBytes > 0L

    val usedPercentage: Int
        get() = if (hasKnownSize) {
            ((totalBytes - freeBytes) * FULL_PERCENTAGE / totalBytes).toInt().coerceIn(0, FULL_PERCENTAGE)
        } else {
            0
        }
}
