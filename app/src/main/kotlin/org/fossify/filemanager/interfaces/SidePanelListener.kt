package org.fossify.filemanager.interfaces

import org.fossify.filemanager.models.StorageLocation

interface SidePanelListener {
    fun favoritesHeaderClicked()

    fun editFavoritesClicked()

    /** A favorite or a folder below a storage device was clicked. */
    fun folderClicked(path: String)

    fun storageClicked(location: StorageLocation)

    /** The subfolders of a storage device or folder should be shown or hidden. */
    fun folderToggled(path: String)

    fun trashClicked()
}
