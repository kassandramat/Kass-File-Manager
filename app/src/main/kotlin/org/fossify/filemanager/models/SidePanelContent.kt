package org.fossify.filemanager.models

/**
 * Everything the side panel knows.
 *
 * @param expandedPaths storage devices and folders whose subfolders the user wants to see
 * @param subfolders of the expanded folders, as far as they have been loaded
 * @param trash null if there is no recycle bin
 * @param currentPath of the folder that is shown at the moment, empty if there is none
 */
data class SidePanelContent(
    val favorites: Collection<String> = emptyList(),
    val areFavoritesExpanded: Boolean = true,
    val locations: List<StorageLocation> = emptyList(),
    val expandedPaths: Set<String> = emptySet(),
    val subfolders: Map<String, List<Subfolder>> = emptyMap(),
    val trash: TrashSummary? = null,
    val isTrashOpen: Boolean = false,
    val currentPath: String = "",
)
