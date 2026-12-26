package org.fossify.filemanager.helpers

import org.fossify.filemanager.models.SidePanelContent
import org.fossify.filemanager.models.SidePanelItem
import org.fossify.filemanager.models.StorageLocation
import org.fossify.filemanager.models.StorageType
import org.fossify.filemanager.models.Subfolder
import org.fossify.filemanager.models.TrashSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidePanelItemsTest {
    private val internal = StorageLocation(
        "/storage/emulated/0", "Interner Speicher", StorageType.INTERNAL,
        totalBytes = 512_000_000_000, freeBytes = 198_700_000_000
    )
    private val card = StorageLocation(
        "/storage/1234-5678", "SD-Karte", StorageType.SD_CARD, "1234-5678",
        totalBytes = 250_000_000_000, freeBytes = 14_800_000_000
    )
    private val usb = StorageLocation("/mnt/media_rw/ABCD-0001", "USB", StorageType.USB, "ABCD-0001")
    private val content = SidePanelContent(locations = listOf(internal, card, usb), currentPath = internal.path)

    private fun build(content: SidePanelContent) = buildSidePanelItems(content).also { items ->
        assertEquals("unique keys", items.size, items.map { it.key }.toSet().size)
    }

    private fun List<SidePanelItem>.favorites() = filterIsInstance<SidePanelItem.Favorite>()

    private fun List<SidePanelItem>.selected() = mapNotNull {
        when {
            it is SidePanelItem.Favorite && it.isSelected -> it.key
            it is SidePanelItem.Storage && it.isSelected -> it.key
            it is SidePanelItem.Folder && it.isSelected -> it.key
            it is SidePanelItem.Trash && it.isSelected -> it.key
            else -> null
        }
    }

    @Test
    fun `order of the rows`() {
        val rows = build(content.copy(trash = TrashSummary(0, 0))).map { it::class.simpleName }
        assertEquals(
            listOf("FavoritesHeader", "FavoritesHint", "Divider", "Storage", "Storage", "Storage", "Divider", "Trash"), rows
        )
        assertEquals(6, build(content).size)
        assertFalse(build(content.copy(areFavoritesExpanded = false)).contains(SidePanelItem.FavoritesHint))
    }

    @Test
    fun `favorites are sorted and show where they are`() {
        val favorites = setOf(
            "/storage/1234-5678/Musik/jazz", "/storage/emulated/0/Pictures", "/storage/emulated/0/Download/",
            "/storage/1234-5678", "/data/local", "/"
        )
        val items = build(content.copy(favorites = favorites, currentPath = "/storage/emulated/0/Download")).favorites()
        assertEquals(listOf("/", "Download", "jazz", "local", "Pictures", "SD-Karte"), items.map { it.name })
        assertEquals(
            listOf("", "Interner Speicher", "SD-Karte / Musik", "data", "Interner Speicher", ""), items.map { it.parent }
        )
        assertEquals(1, build(content.copy(favorites = setOf("/a/b", "/a/b/"))).favorites().size)
    }

    @Test
    fun `exactly one row is highlighted`() {
        val favorites = content.copy(favorites = setOf("/storage/emulated/0/Download/"), currentPath = "/storage/emulated/0/Download")
        assertEquals(listOf("storage:INTERNAL:"), build(content).selected())
        assertEquals(listOf("favorite:/storage/emulated/0/Download/"), build(favorites).selected())
        assertEquals(listOf("storage:INTERNAL:"), build(favorites.copy(areFavoritesExpanded = false)).selected())
        assertEquals(listOf("storage:USB:ABCD-0001"), build(content.copy(currentPath = "/mnt/media_rw/ABCD-0001/a")).selected())
        assertTrue(build(content.copy(currentPath = "/storage/1234-56789/x")).selected().isEmpty())
        assertTrue(build(content.copy(currentPath = "")).selected().isEmpty())
        assertEquals(listOf("trash"), build(favorites.copy(trash = TrashSummary(1, 1), isTrashOpen = true)).selected())
    }

    @Test
    fun `favorites on missing drives`() {
        val favorites = setOf("/mnt/media_rw/9999-0000/Fotos", "/storage/7777-0000/Lieder", "/storage/emulated/0/Weg", "/storage/1234-5678/Da")
        val items = build(content.copy(favorites = favorites)).favorites()
        assertEquals(mapOf("Da" to true, "Fotos" to false, "Lieder" to false, "Weg" to true), items.associate { it.name to it.isAvailable })

        // nothing is known before the first loading
        assertTrue(build(SidePanelContent(favorites = favorites)).favorites().all { it.isAvailable })
    }

    private val tree = content.copy(
        expandedPaths = setOf(internal.path, "${internal.path}/Music", "${card.path}/Alben", "${internal.path}/Documents"),
        subfolders = mapOf(
            internal.path to listOf(
                Subfolder("${internal.path}/Documents", "Documents", false), Subfolder("${internal.path}/Music", "Music", true)
            ),
            "${internal.path}/Music" to listOf(Subfolder("${internal.path}/Music/Jazz", "Jazz", true)),
        )
    )

    @Test
    fun `folders of expanded storage devices`() {
        val items = build(tree)
        val folders = items.filterIsInstance<SidePanelItem.Folder>()
        assertEquals(listOf("Documents" to 1, "Music" to 1, "Jazz" to 2), folders.map { it.name to it.level })
        assertEquals("a folder without subfolders cannot be expanded", listOf(false, true, false), folders.map { it.isExpanded })
        assertEquals(listOf(false, true, true), folders.map { it.isExpandable })
        assertEquals(listOf(true, false, false), items.filterIsInstance<SidePanelItem.Storage>().map { it.isExpanded })
        assertEquals("directly below its storage device", 3, items.indexOf(folders.first()) - items.indexOfFirst { it is SidePanelItem.FavoritesHeader } - 1)

        val collapsed = tree.copy(expandedPaths = tree.expandedPaths - internal.path)
        assertTrue(build(collapsed).none { it is SidePanelItem.Folder })
    }

    @Test
    fun `the closest visible folder is highlighted`() {
        fun selected(path: String) = build(tree.copy(currentPath = path)).selected().single().substringAfterLast('/')
        assertEquals("Jazz", selected("/storage/emulated/0/Music/Jazz"))
        assertEquals("Jazz", selected("/storage/emulated/0/Music/Jazz/Live/1999"))
        assertEquals("Music", selected("/storage/emulated/0/Music/Jazzy"))
        assertEquals("Documents", selected("/storage/emulated/0/Documents/"))
        assertEquals("storage:INTERNAL:", selected("/storage/emulated/0/Download"))
        assertEquals("storage:SD_CARD:1234-5678", selected("/storage/1234-5678/Alben"))
    }

    @Test
    fun `rows below a folder`() {
        val items = build(tree)
        fun names(path: String) = getRowsBelow(path, items).map {
            when (val item = items[it]) {
                is SidePanelItem.Storage -> item.location.label
                is SidePanelItem.Folder -> item.name
                else -> item.key
            }
        }
        assertEquals(listOf("Interner Speicher", "Documents", "Music", "Jazz"), names(internal.path))
        assertEquals(listOf("Music", "Jazz"), names("${internal.path}/Music"))
        assertEquals(listOf("Documents"), names("${internal.path}/Documents"))
        assertEquals(listOf("SD-Karte"), names(card.path))
        assertTrue(names("${internal.path}/Pictures").isEmpty())
        assertTrue(names("").isEmpty())
    }

    @Test
    fun `used space`() {
        assertEquals(61, internal.usedPercentage)
        assertEquals(94, card.usedPercentage)
        assertEquals(0, usb.usedPercentage)
        assertFalse(usb.hasKnownSize)
        assertEquals(0, internal.copy(freeBytes = 600_000_000_000).usedPercentage)
    }
}
