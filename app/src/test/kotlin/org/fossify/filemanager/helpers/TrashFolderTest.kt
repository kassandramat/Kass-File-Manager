package org.fossify.filemanager.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Whatever happens, no file may get lost. These tests work with real files. */
class TrashFolderTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var root: File
    private lateinit var trash: TrashFolder
    private val bin get() = File(root, TrashFolder.FOLDER_NAME)
    private val now = 1_800_000_000_000L
    private val day = TimeUnit.DAYS.toMillis(1)

    @Before
    fun setUp() {
        root = temporaryFolder.newFolder("storage")
        trash = TrashFolder(root)
    }

    private fun file(path: String, text: String = path) = File(root, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
    }

    /** All files outside of the recycle bin with their content. */
    private fun files() = root.walkTopDown().onEnter { it != bin }.filter { it.isFile }
        .associate { it.relativeTo(root).path to it.readText() }

    @Test
    fun `deleting and restoring a file keeps everything`() {
        val letter = file("Download/Brief.txt", "Hallo")
        letter.setLastModified(1_600_000_000_000L)

        assertTrue(trash.add(letter, now))
        assertFalse(letter.exists())
        val item = trash.getItems().single()
        assertEquals("Brief.txt", item.name)
        assertEquals(letter, item.originalFile)
        assertEquals(now, item.deletedAt)
        assertEquals(5L, item.size)

        assertEquals(letter, trash.restore(item))
        assertEquals("Hallo", letter.readText())
        assertEquals(1_600_000_000_000L, letter.lastModified())
        assertTrue(trash.getItems().isEmpty())
        assertEquals(listOf(".nomedia"), bin.list()!!.toList())
    }

    @Test
    fun `a folder comes back with everything in it`() {
        file("Fotos/Urlaub/1.jpg", "eins")
        file("Fotos/Urlaub/Strand/2.jpg", "zwei")
        File(root, "Fotos/Urlaub/leer").mkdirs()
        val before = files()

        assertTrue(trash.add(File(root, "Fotos/Urlaub"), now))
        assertTrue(files().isEmpty())
        val item = trash.getItems().single()
        assertEquals(8L, item.size)
        assertTrue(item.isFolder)

        assertNotNull(trash.restore(item))
        assertEquals(before, files())
        assertTrue(File(root, "Fotos/Urlaub/leer").isDirectory)
    }

    @Test
    fun `restoring never replaces another file`() {
        for (number in 0..2) {
            trash.add(file("Brief.txt", "alt $number"), now + number)
        }
        file("Brief.txt", "neu")
        file("Brief (2).txt", "fremd")

        // the newest one comes first
        val restored = trash.getItems().map { trash.restore(it)!!.name }
        assertEquals(listOf("Brief (1).txt", "Brief (3).txt", "Brief (4).txt"), restored)
        assertEquals(
            mapOf(
                "Brief.txt" to "neu", "Brief (1).txt" to "alt 2", "Brief (2).txt" to "fremd",
                "Brief (3).txt" to "alt 1", "Brief (4).txt" to "alt 0"
            ),
            files()
        )
    }

    @Test
    fun `a restored folder is not mixed with another one`() {
        file("Fotos/v1.2/alt.jpg")
        trash.add(File(root, "Fotos/v1.2"), now)
        file("Fotos/v1.2/neu.jpg")

        assertEquals("v1.2 (1)", trash.restore(trash.getItems().single())!!.name)
        assertEquals(setOf("Fotos/v1.2/neu.jpg", "Fotos/v1.2 (1)/alt.jpg"), files().keys)
    }

    @Test
    fun `the original folder is created again`() {
        val letter = file("A/B/C/Brief.txt")
        trash.add(letter, now)
        File(root, "A").deleteRecursively()

        assertEquals(letter, trash.restore(trash.getItems().single()))
        assertTrue(letter.exists())
    }

    @Test
    fun `a file in the way of the original folder leads to the fallback folder`() {
        trash.add(file("A/Brief.txt", "Hallo"), now)
        File(root, "A").delete()
        file("A", "eine Datei namens A")

        trash.restore(trash.getItems().single())
        assertEquals(mapOf("A" to "eine Datei namens A", "Wiederhergestellt/Brief.txt" to "Hallo"), files())
    }

    @Test
    fun `unusual names survive`() {
        val names = listOf(
            "Ärger & Spaß #1.txt", ".versteckt", "ohne Endung", "Punkt.", "a=b:c!.txt", "日本語 😀.jpg", " Leerzeichen ",
            "Zeile\nzwei.txt", "back\\slash.txt", "1766728800000-0.info", ".nomedia", "x".repeat(250)
        )
        names.forEachIndexed { index, name -> file("Ordner/$name", "Inhalt $index") }
        val before = files()
        assertEquals(names.size, before.size)

        names.forEach { assertTrue(it, trash.add(File(root, "Ordner/$it"), now)) }
        assertTrue(files().isEmpty())
        assertEquals(names.toSet(), trash.getItems().map { it.name }.toSet())
        trash.getItems().forEach { assertNotNull(it.name, trash.restore(it)) }
        assertEquals(before, files())
    }

    @Test
    fun `a name that would become too long leads to the fallback folder`() {
        val name = "x".repeat(255)
        trash.add(file(name, "alt"), now)
        file(name, "neu")

        assertEquals(File(root, "Wiederhergestellt/$name"), trash.restore(trash.getItems().single()))
        assertEquals(mapOf(name to "neu", "Wiederhergestellt/$name" to "alt"), files())
    }

    @Test
    fun `changes by other apps`() {
        trash.add(file("Brief.txt"), now)
        trash.add(file("Foto.jpg"), now + 1)
        val (photo, letter) = trash.getItems()
        assertTrue(photo.file.delete())
        assertTrue(letter.file.delete())

        assertNull(trash.restore(photo))
        assertTrue(trash.delete(letter))
        assertTrue(trash.getItems().isEmpty())
        assertFalse("nothing to restore, no new folder", File(root, "Wiederhergestellt").exists())
        assertEquals(0, trash.deleteExpired(now + 2 * day))
        assertEquals(listOf(".nomedia"), bin.list()!!.filter { it != "${now + 1}-0.info" })
    }

    @Test
    fun `thousands of files`() {
        repeat(2000) { file("Kamera/$it.jpg") }
        File(root, "Kamera").listFiles()!!.forEach { assertTrue(trash.add(it, now)) }
        assertEquals(2000, trash.getItems().size)
        val start = System.nanoTime()
        repeat(20) { trash.getItems() }
        println("20 x Papierkorb mit 2000 Dateien: ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(2000, trash.deleteExpired(now + 30 * day))
        assertEquals(listOf(".nomedia"), bin.list()!!.toList())
    }

    @Test
    fun `items without readable information are still listed`() {
        trash.add(file("Download/Brief.txt", "Hallo"), now)
        trash.add(file("Download/Foto.jpg", "Bild"), now + 1)
        File(bin, "$now-0.info").writeText("path=\\u00zz")
        File(bin, "${now + 1}-0.info").delete()

        val items = trash.getItems()
        assertEquals(listOf("Foto.jpg", "Brief.txt"), items.map { it.name })
        assertEquals(listOf(null, null), items.map { it.originalFile })
        assertEquals(listOf(now + 1, now), items.map { it.deletedAt })

        items.forEach { assertNotNull(trash.restore(it)) }
        assertEquals(mapOf("Wiederhergestellt/Brief.txt" to "Hallo", "Wiederhergestellt/Foto.jpg" to "Bild"), files())
    }

    @Test
    fun `manipulated information does not lead out of the storage`() {
        val outside = temporaryFolder.newFolder("outside")
        val paths = listOf("../outside/x.txt", "/../../outside/x.txt", "", ".", "..", "a/..", ".KassPapierkorb/x")
        paths.forEachIndexed { number, path ->
            trash.add(file("Brief$number.txt"), now + number)
            File(bin, "${now + number}-0.info").writeText("path=$path")
        }

        trash.getItems().forEach { item ->
            assertNull(item.originalFile)
            assertTrue(trash.restore(item)!!.startsWith(File(root, "Wiederhergestellt")))
        }
        assertTrue(outside.list()!!.isEmpty())
        assertEquals(paths.size, files().size)
    }

    @Test
    fun `manipulated information does not delete other items`() {
        trash.add(file("wichtig.txt"), now)
        for ((number, path) in listOf(".", "..", "../..", "a/..").withIndex()) {
            trash.add(file("weg$number.txt"), now + 1 + number)
            File(bin, "${now + 1 + number}-0.info").writeText("path=$path")
        }

        trash.getItems().filter { it.name.startsWith("weg") }.forEach { assertTrue(trash.delete(it)) }
        assertEquals("wichtig.txt", trash.getItems().single().file.readText())
        assertEquals(setOf(".nomedia", "$now-0", "$now-0.info"), bin.list()!!.toSet())
    }

    @Test
    fun `only items older than 30 days expire`() {
        trash.add(file("alt.txt"), now - 30 * day)
        trash.add(file("neu.txt"), now - 30 * day + 1)
        trash.add(file("Zukunft.txt"), now + 400 * day)

        assertEquals(1, trash.deleteExpired(now))
        assertEquals(listOf("Zukunft.txt", "neu.txt"), trash.getItems().map { it.name })
        assertFalse(File(bin, "${now - 30 * day}-0").exists())
        assertFalse(File(bin, "${now - 30 * day}-0.info").exists())
    }

    @Test
    fun `leftovers disappear, but not while something might be moving`() {
        trash.add(file("Brief.txt"), now)
        File(bin, "${now - day}-7").mkdir()
        File(bin, "${now - day}-7.info").writeText("path=x")
        File(bin, "${now - 1000}-3").mkdir()
        File(bin, "${now - day}-9.info").apply { writeText("path=y"); setLastModified(now - day) }
        File(bin, "${now - day}-9.info.tmp").apply { writeText("path=y"); setLastModified(now - day) }

        assertEquals(0, trash.deleteExpired(now))
        assertEquals(
            setOf(".nomedia", "$now-0", "$now-0.info", "${now - 1000}-3"),
            bin.list()!!.toSet()
        )
        assertEquals(1, trash.getItems().size)
    }

    @Test
    fun `deleting for good removes only that item`() {
        file("Ordner/a.txt")
        file("Ordner/Unterordner/b.txt")
        trash.add(File(root, "Ordner"), now)
        trash.add(file("bleibt.txt"), now + 1)

        assertTrue(trash.delete(trash.getItems().last()))
        assertEquals(listOf("bleibt.txt"), trash.getItems().map { it.name })
        assertEquals(setOf(".nomedia", "${now + 1}-0", "${now + 1}-0.info"), bin.list()!!.toSet())
    }

    @Test
    fun `links are not followed`() {
        val outside = temporaryFolder.newFolder("outside")
        File(outside, "wichtig.txt").writeText("bleibt")
        File(root, "Ordner").mkdir()
        Files.createSymbolicLink(File(root, "Ordner/Link").toPath(), outside.toPath())

        trash.add(File(root, "Ordner"), now)
        assertTrue(trash.delete(trash.getItems().single()))
        assertEquals("bleibt", File(outside, "wichtig.txt").readText())
    }

    @Test
    fun `some things cannot be deleted this way`() {
        val outside = temporaryFolder.newFile("fremd.txt")
        trash.add(file("Brief.txt"), now)
        file("Android/data/app/x.txt")
        file("Android/media/chat/y.jpg")

        assertFalse("apps would lose their files", trash.add(File(root, "Android"), now))
        assertTrue(trash.add(File(root, "Android/media/chat/y.jpg"), now + 1))
        assertTrue(trash.delete(trash.getItems().first()))
        assertEquals("Android/data/app/x.txt", files().keys.single())

        assertFalse(trash.add(outside, now))
        assertFalse(trash.add(root, now))
        assertFalse(trash.add(bin, now))
        assertFalse(trash.add(trash.getItems().single().file, now))
        assertFalse(trash.add(File(root, "gibt es nicht"), now))
        assertFalse(trash.add(File(root, "../fremd.txt"), now))
        listOf(outside, root, bin, File(bin, "x/y"), File(root, "../fremd.txt"), File("${root.path}2/x"), File("/")).forEach {
            assertFalse(it.path, trash.isResponsibleFor(it))
        }
        listOf(File(root, "x"), File(root, "a/../b/c"), File(root, ".KassPapierkorb2")).forEach {
            assertTrue(it.path, trash.isResponsibleFor(it))
        }
        assertTrue(trash.isSystemFolder(File(root, "android")))
        assertFalse(trash.isSystemFolder(File(root, "Android/media")))
        assertFalse(trash.isSystemFolder(File(root, "Musik/Android")))
        assertTrue(outside.exists())
        assertEquals(1, trash.getItems().size)
        assertEquals(setOf(".nomedia", "$now-0", "$now-0.info"), bin.list()!!.toSet())
    }

    @Test
    fun `items of another storage are left alone`() {
        val other = TrashFolder(temporaryFolder.newFolder("card"))
        trash.add(file("Brief.txt"), now)
        val item = trash.getItems().single()

        assertFalse(other.delete(item))
        assertNull(other.restore(item))
        assertTrue(item.file.exists())
    }

    @Test
    fun `nothing gets lost if the recycle bin cannot be created`() {
        val letter = file("Brief.txt", "Hallo")
        bin.writeText("eine Datei statt eines Ordners")

        assertFalse(trash.add(letter, now))
        assertEquals("Hallo", letter.readText())
        assertTrue(trash.getItems().isEmpty())
        assertEquals(0, trash.deleteExpired(now))
    }

    @Test
    fun `many threads at once`() {
        val threads = (0 until 8).map { thread ->
            Thread { repeat(50) { trash.add(file("Ordner $thread/Datei $it.txt"), now) } }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertTrue(files().isEmpty())
        assertEquals(400, trash.getItems().size)
        trash.getItems().forEach { assertNotNull(trash.restore(it)) }
        assertEquals(400, files().size)
        assertTrue(files().all { (path, text) -> path == text })
    }

    @Test
    fun `random operations never lose a file`() {
        val random = Random(42)
        val expected = HashMap<String, Int>()
        var time = now
        repeat(3000) { step ->
            time += random.nextLong(0, 3)
            when (random.nextInt(4)) {
                0 -> {
                    val folder = "abc".random(random).toString().let { if (random.nextBoolean()) it else "$it/d" }
                    val target = File(root, "$folder/${"xyz".random(random)}.txt")
                    if (!target.exists()) {
                        file(target.relativeTo(root).path, "Inhalt $step")
                        expected["Inhalt $step"] = step
                    }
                }

                1, 2 -> root.walkTopDown().onEnter { it != bin }.filter { it != root && it != bin }.toList()
                    .randomOrNull(random)?.let { assertTrue(trash.add(it, time)) }

                else -> trash.getItems().randomOrNull(random)?.let { assertNotNull(trash.restore(it)) }
            }
        }

        val contents = root.walkTopDown().filter { it.isFile && it.readText().startsWith("Inhalt") }.map { it.readText() }.toList()
        assertEquals(expected.keys.sorted(), contents.sorted())
        trash.getItems().forEach { assertNotNull(trash.restore(it)) }
        assertEquals(expected.keys.sorted(), files().values.sorted())
    }
}
