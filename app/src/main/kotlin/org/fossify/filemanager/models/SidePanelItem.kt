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

    data class Divider(val number: Int) : SidePanelItem() {
        override val key = "divider:$number"
    }

    data class Storage(
        val location: StorageLocation,
        val isExpanded: Boolean,
        val isSelected: Boolean,
    ) : SidePanelItem() {
        override val key = "storage:${location.type}:${location.uuid}"
    }

    /** @param level 1 for the folders directly on a storage device, 2 for those in them and so on */
    data class Folder(
        val path: String,
        val name: String,
        val level: Int,
        val isExpandable: Boolean,
        val isExpanded: Boolean,
        val isSelected: Boolean,
    ) : SidePanelItem() {
        override val key = "folder:$path"
    }

    data class Trash(val summary: TrashSummary, val isSelected: Boolean) : SidePanelItem() {
        override val key = "trash"
    }
}
