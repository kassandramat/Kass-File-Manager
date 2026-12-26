package org.fossify.filemanager.helpers

import org.fossify.filemanager.models.SidePanelItem
import org.fossify.filemanager.models.StorageLocation

/**
 * Decides which rows the side panel shows and which one is highlighted.
 * Free of any Android classes, so that it can be tested on its own.
 */
fun buildSidePanelItems(
    favorites: Collection<String>,
    areFavoritesExpanded: Boolean,
    locations: List<StorageLocation>,
    currentPath: String,
): List<SidePanelItem> {
    val shownPath = currentPath.withoutTrailingSlash()
    val favoriteItems = if (areFavoritesExpanded) {
        getFavoriteItems(favorites, locations, shownPath)
    } else {
        emptyList()
    }

    // highlight exactly one row, the favorite is the more specific one
    val isFavoriteSelected = favoriteItems.any { it.isSelected }
    val selectedLocation = if (isFavoriteSelected) null else findLocation(shownPath, locations)

    return buildList {
        add(SidePanelItem.FavoritesHeader(areFavoritesExpanded))
        if (areFavoritesExpanded && favoriteItems.isEmpty()) {
            add(SidePanelItem.FavoritesHint)
        }
        addAll(favoriteItems)
        add(SidePanelItem.Divider)
        locations.mapTo(this) { SidePanelItem.Storage(it, isSelected = it == selectedLocation) }
    }
}

private fun getFavoriteItems(
    favorites: Collection<String>,
    locations: List<StorageLocation>,
    shownPath: String,
): List<SidePanelItem.Favorite> {
    return favorites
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

/** For example "SD card / Music" for "/storage/1234-5678/Music/Jazz". */
private fun getParentLabel(path: String, location: StorageLocation?): String {
    if (path == location?.path) {
        return ""
    }

    val parent = path.substringBeforeLast('/')
    val folders = if (location != null) parent.removePrefix(location.path) else parent
    return (listOfNotNull(location?.label) + folders.split('/').filter { it.isNotEmpty() }).joinToString(" / ")
}

private fun findLocation(path: String, locations: List<StorageLocation>): StorageLocation? {
    return locations
        .filter { path == it.path || path.startsWith("${it.path}/") }
        .maxByOrNull { it.path.length }
}

private fun String.withoutTrailingSlash() = if (length > 1) trimEnd('/').ifEmpty { "/" } else this
