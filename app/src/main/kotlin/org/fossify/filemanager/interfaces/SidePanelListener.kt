package org.fossify.filemanager.interfaces

import org.fossify.filemanager.models.StorageLocation

interface SidePanelListener {
    fun favoritesHeaderClicked()

    fun editFavoritesClicked()

    fun favoriteClicked(path: String)

    fun storageClicked(location: StorageLocation)
}
