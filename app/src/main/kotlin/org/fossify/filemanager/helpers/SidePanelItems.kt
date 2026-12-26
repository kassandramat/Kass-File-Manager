package org.fossify.filemanager.helpers

import org.fossify.filemanager.models.SidePanelContent
import org.fossify.filemanager.models.SidePanelItem
import org.fossify.filemanager.models.StorageLocation

/**
 * Decides which rows the side panel shows and which one is highlighted.
 * Free of any Android classes, so that it can be tested on its own.
 */
fun buildSidePanelItems(content: SidePanelContent): List<SidePanelItem> {
    val shownPath = if (content.isTrashOpen) "" else content.currentPath.withoutTrailingSlash()
    val favoriteItems = if (content.areFavoritesExpanded) getFavoriteItems(content, shownPath) else emptyList()

    // highlight exactly one row, the favorite is the more specific one
    val isFavoriteSelected = favoriteItems.any { it.isSelected }
    val storageItems = content.locations.flatMap { getStorageItems(it, content) }
    val selectedPath = if (isFavoriteSelected) null else getClosestPath(shownPath, storageItems)

    return buildList {
        add(SidePanelItem.FavoritesHeader(content.areFavoritesExpanded))
        if (content.areFavoritesExpanded && favoriteItems.isEmpty()) {
            add(SidePanelItem.FavoritesHint)
        }
        addAll(favoriteItems)
        add(SidePanelItem.Divider(1))
        storageItems.mapTo(this) {
            when (it) {
                is SidePanelItem.Storage -> it.copy(isSelected = it.location.path == selectedPath)
                is SidePanelItem.Folder -> it.copy(isSelected = it.path == selectedPath)
                else -> it
            }
        }
        if (content.trash != null) {
            add(SidePanelItem.Divider(2))
            add(SidePanelItem.Trash(content.trash, isSelected = content.isTrashOpen))
        }
    }
}

private fun getFavoriteItems(content: SidePanelContent, shownPath: String): List<SidePanelItem.Favorite> {
    val locations = content.locations
    return content.favorites
        .distinctBy { it.withoutTrailingSlash() }
        .map { favorite ->
            val path = favorite.withoutTrailingSlash()
            val location = findLocation(path, locations)
            // there are no locations until they have been loaded for the first time
            val isMissing = location == null && locations.isNotEmpty() && getRemovableVolumePath(path) != null
            SidePanelItem.Favorite(
                path = favorite,
                name = if (path == location?.path) location.label else path.substringAfterLast('/').ifEmpty { path },
                parent = getParentLabel(path, location),
                isAvailable = !isMissing,
                isSelected = shownPath.isNotEmpty() && path == shownPath,
            )
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, SidePanelItem.Favorite::name).thenBy { it.path })
}

/** The storage device, followed by its folders as far as they are expanded. */
private fun getStorageItems(location: StorageLocation, content: SidePanelContent): List<SidePanelItem> = buildList {
    val isExpanded = location.path in content.expandedPaths
    add(SidePanelItem.Storage(location, isExpanded, isSelected = false))
    addSubfolders(location.path, 1, content)
}

private fun MutableList<SidePanelItem>.addSubfolders(path: String, level: Int, content: SidePanelContent) {
    if (path !in content.expandedPaths) {
        return
    }

    content.subfolders[path].orEmpty().forEach { folder ->
        val isExpanded = folder.hasSubfolders && folder.path in content.expandedPaths
        add(SidePanelItem.Folder(folder.path, folder.name, level, folder.hasSubfolders, isExpanded, isSelected = false))
        addSubfolders(folder.path, level + 1, content)
    }
}

/** The visible storage device or folder that contains the shown one, or is it itself. */
private fun getClosestPath(shownPath: String, items: List<SidePanelItem>): String? {
    return items
        .mapNotNull {
            when (it) {
                is SidePanelItem.Storage -> it.location.path
                is SidePanelItem.Folder -> it.path
                else -> null
            }
        }
        .filter { shownPath.isInside(it) }
        .maxByOrNull { it.length }
}

/** The position of a storage device or folder and of everything that is expanded below it. */
fun getRowsBelow(path: String, items: List<SidePanelItem>): IntRange {
    val first = items.indexOfFirst { it.isRowOf(path) }
    if (first == -1) {
        return IntRange.EMPTY
    }

    val count = items.drop(first + 1).takeWhile { it is SidePanelItem.Folder && it.path.isInside(path) }.size
    return first..first + count
}

private fun SidePanelItem.isRowOf(path: String) = when (this) {
    is SidePanelItem.Storage -> location.path == path
    is SidePanelItem.Folder -> this.path == path
    else -> false
}

/** For example "SD card / Music" for "/storage/1234-5678/Music/Jazz". */
fun getParentLabel(path: String, location: StorageLocation?): String {
    if (path == location?.path) {
        return ""
    }

    val parent = path.substringBeforeLast('/')
    val folders = if (location != null) parent.removePrefix(location.path) else parent
    return (listOfNotNull(location?.label) + folders.split('/').filter { it.isNotEmpty() }).joinToString(" / ")
}

fun findLocation(path: String, locations: List<StorageLocation>): StorageLocation? {
    return locations.filter { path.isInside(it.path) }.maxByOrNull { it.path.length }
}

private fun String.isInside(path: String) = this == path || startsWith("${path.trimEnd('/')}/")

private fun String.withoutTrailingSlash() = if (length > 1) trimEnd('/').ifEmpty { "/" } else this
