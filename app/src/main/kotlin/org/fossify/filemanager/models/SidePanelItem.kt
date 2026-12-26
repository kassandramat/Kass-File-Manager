package org.fossify.filemanager.models

sealed class SidePanelItem {
    /** Identifies the row, no matter how its content changes. */
    abstract val key: String

    data class FavoritesHeader(val isExpanded: Boolean) : SidePanelItem() {
        override val key = "favorites_header"
    }

    data object FavoritesHint : SidePanelItem() {
        override val key = "favorites_hint"
    }

    /** @param isAvailable false if the folder is on an SD card or USB drive that is missing at the moment */
    data class Favorite(
        val path: String,
        val name: String,
        val parent: String,
        val isAvailable: Boolean,
        val isSelected: Boolean,
    ) : SidePanelItem() {
        override val key = "favorite:$path"
    }

    data object Divider : SidePanelItem() {
        override val key = "divider"
    }

    data class Storage(
        val location: StorageLocation,
        val isSelected: Boolean,
    ) : SidePanelItem() {
        override val key = "storage:${location.type}:${location.uuid}"
    }
}
