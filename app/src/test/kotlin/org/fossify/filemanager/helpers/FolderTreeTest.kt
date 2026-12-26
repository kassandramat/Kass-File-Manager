package org.fossify.filemanager.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FolderTreeTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var root: File
    private val tree = FolderTree(String.CASE_INSENSITIVE_ORDER)

    @Before
    fun setUp() {
        root = temporaryFolder.newFolder("storage")
        listOf("Music/Jazz/Live", "Music/Rock", "download", "Documents", ".config/x", TrashFolder.FOLDER_NAME + "/1-0/Geheim")
            .forEach { File(root, it).mkdirs() }
        File(root, "Documents/Notiz.txt").writeText("x")
        File(root, "Datei ohne Endung").writeText("x")
        age()
    }

    /** Changes are only noticed for sure if the last one is a while ago. */
    private fun age(time: Long = 1_700_000_000_000L) = root.walkBottomUp().forEach { it.setLastModified(time) }

    private fun path(name: String) = File(root, name).path

    private fun load(vararg expanded: String, showHidden: Boolean = false) =
        tree.load(listOf(root.path), expanded.map { if (it.isEmpty()) root.path else path(it) }.toSet(), showHidden)
            .mapKeys { it.key.removePrefix(root.path).trimStart('/') }
            .mapValues { entry -> entry.value.map { it.name + if (it.hasSubfolders) "+" else "" } }

    @Test
    fun `nothing is loaded while everything is collapsed`() {
        assertTrue(load().isEmpty())
    }

    @Test
    fun `only folders are listed and sorted by name`() {
        assertEquals(mapOf("" to listOf("Documents", "download", "Music+")), load(""))
    }

    @Test
    fun `deeper folders`() {
        val expected = mapOf(
            "" to listOf("Documents", "download", "Music+"),
            "Music" to listOf("Jazz+", "Rock"),
            "Music/Jazz" to listOf("Live")
        )
        assertEquals(expected, load("", "Music", "Music/Jazz"))
        assertEquals("the second time from the cache", expected, load("", "Music", "Music/Jazz"))
    }

    @Test
    fun `expanded folders in a collapsed one are not loaded`() {
        assertEquals(setOf(""), load("", "Music/Jazz").keys)
        assertTrue(load("Music").isEmpty())
    }

    @Test
    fun `hidden folders only if wanted, but never the recycle bin`() {
        assertEquals(listOf(".config+", "Documents", "download", "Music+"), load("", showHidden = true)[""])
        assertEquals(listOf("Documents", "download", "Music+"), load("")[""])
    }

    @Test
    fun `changes are noticed`() {
        load("", "Music")
        File(root, "Music/Blues").mkdir()
        File(root, "Documents/Rechnungen").mkdir()
        assertEquals(listOf("Blues", "Jazz+", "Rock"), load("", "Music")["Music"])
        assertEquals(listOf("Documents+", "download", "Music+"), load("", "Music")[""])

        File(root, "Music").deleteRecursively()
        assertEquals(mapOf("" to listOf("Documents+", "download")), load("", "Music"))
    }

    @Test
    fun `quick changes one after the other are noticed`() {
        for (number in 1..5) {
            File(root, "Music/Neu $number").mkdir()
            // like a file system with a precision of two seconds
            File(root, "Music").setLastModified(System.currentTimeMillis() / 2000 * 2000)
            assertEquals(number + 2, load("", "Music").getValue("Music").size)
        }
    }

    @Test
    fun `the storage itself is always read, SD cards often have no time of changes there`() {
        load("")
        File(root, "Neu").mkdir()
        root.setLastModified(1_700_000_000_000L)
        assertEquals(listOf("Documents", "download", "Music+", "Neu"), load("")[""])
    }

    @Test
    fun `missing storage`() {
        assertEquals(mapOf("/gibt/es/nicht" to emptyList<Any>()), tree.load(listOf("/gibt/es/nicht"), setOf("/gibt/es/nicht"), false))
    }

    @Test
    fun `folders with many files`() {
        val camera = File(root, "Camera").apply { mkdir() }
        repeat(20_000) { File(camera, "IMG_$it.jpg").createNewFile() }
        age()
        assertEquals("not worth to find out", listOf("Camera+", "Documents", "download", "Music+"), load("")[""])
        assertEquals("known after expanding it", emptyList<String>(), load("", "Camera")["Camera"])

        File(camera, "Zuletzt").mkdir()
        assertEquals(listOf("Camera+", "Documents", "download", "Music+"), load("")[""])

        load("", "Camera")
        age()
        load("", "Camera")
        val start = System.nanoTime()
        repeat(50) { load("", "Camera") }
        println("50 x Baum mit 20000 Dateien aus dem Zwischenspeicher: ${(System.nanoTime() - start) / 1_000_000} ms")
    }
}
