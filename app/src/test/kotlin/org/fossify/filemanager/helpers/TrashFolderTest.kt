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

    private fun add(file: File, now: Long) = trash.add(listOf(file), now) == listOf(file)

    /** All files outside of the recycle bin with their content. */
    private fun files() = root.walkTopDown().onEnter { it != bin }.filter { it.isFile }
        .associate { it.relativeTo(root).path to it.readText() }

    private fun binContent() = bin.list()!!.toSet()

    @Test
    fun `deleting and restoring a file keeps everything`() {
        val letter = file("Download/Brief.txt", "Hallo")
        letter.setLastModified(1_600_000_000_000L)

        assertTrue(add(letter, now))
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
        assertEquals(setOf(".nomedia"), binContent())
    }

    @Test
    fun `a folder comes back with everything in it`() {
        file("Fotos/Urlaub/1.jpg", "eins")
        file("Fotos/Urlaub/Strand/2.jpg", "zwei")
        File(root, "Fotos/Urlaub/leer").mkdirs()
        val before = files()

        assertTrue(add(File(root, "Fotos/Urlaub"), now))
        assertTrue(files().isEmpty())
        val item = trash.getItems().single()
        assertEquals(8L, item.size)
        assertTrue(item.isFolder)

        assertNotNull(trash.restore(item))
        assertEquals(before, files())
        assertTrue(File(root, "Fotos/Urlaub/leer").isDirectory)
    }

    @Test
    fun `several files at once`() {
        val selected = listOf("Fotos/1.jpg", "Fotos/2.jpg", "Fotos/Ordner/3.jpg", "Musik/1.jpg", "oben.txt").map { file(it) }
        file("Fotos/bleibt.jpg")
        assertEquals(selected.toSet(), trash.add(selected, now).toSet())
        assertEquals(setOf("Fotos/bleibt.jpg"), files().keys)
        assertEquals("one folder for each original one", 4 * 2 + 1, bin.list()!!.size)
        assertEquals(selected.toSet(), trash.getItems().map { it.originalFile }.toSet())

        // the others keep their information if one of them is restored or deleted
        fun item(path: String) = trash.getItems().single { it.originalFile == File(root, path) }
        assertNotNull(trash.restore(item("Fotos/1.jpg")))
        assertTrue(trash.delete(item("Musik/1.jpg")))
        assertEquals(setOf("2.jpg", "3.jpg", "oben.txt"), trash.getItems().map { it.name }.toSet())
        trash.getItems().forEach { assertEquals(it.originalFile, trash.restore(it)) }
        assertEquals(setOf("Fotos/1.jpg", "Fotos/2.jpg", "Fotos/Ordner/3.jpg", "Fotos/bleibt.jpg", "oben.txt"), files().keys)
        assertTrue(files().all { (path, text) -> path == text })
        assertEquals(setOf(".nomedia"), binContent())
    }

    @Test
    fun `a selection with things that depend on each other`() {
        val folder = file("A/B/Brief.txt").parentFile!!
        val letter = File(folder, "Brief.txt")
        val missing = File(root, "A/gibt es nicht")

        // the folder goes first and takes the letter with it
        assertEquals(listOf(folder), trash.add(listOf(folder, letter, folder, missing), now))
        assertEquals("B", trash.getItems().single().name)
        assertNotNull(trash.restore(trash.getItems().single()))
        assertEquals(mapOf("A/B/Brief.txt" to "A/B/Brief.txt"), files())

        assertEquals(setOf(folder, letter), trash.add(listOf(letter, folder), now + 1).toSet())
        assertEquals(setOf("B", "Brief.txt"), trash.getItems().map { it.name }.toSet())
        trash.getItems().sortedBy { it.isFolder }.forEach { assertNotNull(trash.restore(it)) }
        assertEquals(listOf("A/B/Brief.txt"), files().values.toList())
    }

    @Test
    fun `restoring never replaces another file`() {
        for (number in 0..2) {
            add(file("Brief.txt", "alt $number"), now + number)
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
        add(File(root, "Fotos/v1.2"), now)
        file("Fotos/v1.2/neu.jpg")

        assertEquals("v1.2 (1)", trash.restore(trash.getItems().single())!!.name)
        assertEquals(setOf("Fotos/v1.2/neu.jpg", "Fotos/v1.2 (1)/alt.jpg"), files().keys)
    }

    @Test
    fun `the original folder is created again`() {
        val letter = file("A/B/C/Brief.txt")
        add(letter, now)
        File(root, "A").deleteRecursively()

        assertEquals(letter, trash.restore(trash.getItems().single()))
        assertTrue(letter.exists())
    }

    @Test
    fun `a file in the way of the original folder leads to the fallback folder`() {
        add(file("A/Brief.txt", "Hallo"), now)
        File(root, "A").delete()
        file("A", "eine Datei namens A")

        trash.restore(trash.getItems().single())
        assertEquals(mapOf("A" to "eine Datei namens A", "Wiederhergestellt/Brief.txt" to "Hallo"), files())
    }

    @Test
    fun `unusual names survive`() {
        val names = listOf(
            "Ärger & Spaß #1.txt", ".versteckt", "ohne Endung", "Punkt.", "a=b:c!.txt", "日本語 😀.jpg", " Leerzeichen ",
            "Zeile\nzwei.txt", "back\\slash.txt", "1798264800000-0.info", ".nomedia", "!", "#", "x".repeat(250)
        )
        names.forEachIndexed { index, name -> file("Ordner = #1/$name", "Inhalt $index") }
        names.dropLast(1).forEachIndexed { index, name -> file("Ordner in $name/x/Datei", "In Ordner $index") }
        val before = files()
        assertEquals(names.size * 2 - 1, before.size)
        val selected = root.listFiles()!!.filter { it.name.startsWith("Ordner in ") } + File(root, "Ordner = #1").listFiles()!!

        assertEquals(selected.toSet(), trash.add(selected, now).toSet())
        assertTrue(files().isEmpty())
        assertEquals(selected.map { it.name }.toSet(), trash.getItems().map { it.name }.toSet())
        trash.getItems().forEach { assertEquals(it.name, it.originalFile, trash.restore(it)) }
        assertEquals(before, files())
    }

    @Test
    fun `a name that would become too long leads to the fallback folder`() {
        val name = "x".repeat(255)
        add(file(name, "alt"), now)
        file(name, "neu")

        assertEquals(File(root, "Wiederhergestellt/$name"), trash.restore(trash.getItems().single()))
        assertEquals(mapOf(name to "neu", "Wiederhergestellt/$name" to "alt"), files())
    }

    @Test
    fun `changes by other apps`() {
        add(file("Brief.txt"), now)
        add(file("Foto.jpg"), now + 1)
        val (photo, letter) = trash.getItems()
        assertTrue(photo.file.delete())
        assertTrue(letter.file.delete())

        assertNull(trash.restore(photo))
        assertTrue(trash.delete(letter))
        assertTrue(trash.getItems().isEmpty())
        assertFalse("nothing to restore, no new folder", File(root, "Wiederhergestellt").exists())
        trash.deleteExpired(now + 2 * day)
        assertEquals(setOf(".nomedia"), binContent())
    }

    @Test
    fun `files of other apps in the folder are left alone`() {
        add(file("Brief.txt"), now)
        val strangers = listOf("fremd.txt", "fremde.information.txt", "2024-0.info.txt", "Ordner/a.txt", "2024-Urlaub/b.jpg", "20261224-1/c.jpg")
        strangers.forEach { path ->
            val stranger = File(bin, path)
            stranger.parentFile!!.mkdirs()
            stranger.writeText(path)
        }
        bin.listFiles()!!.forEach { it.setLastModified(now - 400 * day) }

        assertEquals(1, trash.deleteExpired(now + 40 * day))
        strangers.forEach { assertEquals(it, File(bin, it).readText()) }
        assertEquals(setOf("a.txt", "b.jpg", "c.jpg"), trash.getItems().map { it.name }.toSet())
        trash.getItems().forEach { assertEquals("Wiederhergestellt", trash.restore(it)!!.parentFile!!.name) }
    }

    @Test
    fun `a wrong clock does not make anything expire`() {
        add(file("1970.txt"), 86_400_000L)
        add(file("Zukunft.txt"), now + 4000 * day)
        assertEquals(0, trash.deleteExpired(now))
        assertEquals(0, trash.deleteExpired(86_400_000L))
        assertEquals(2, trash.getItems().size)
    }

    @Test
    fun `thousands of files`() {
        repeat(2000) { file("Kamera/$it.jpg") }
        repeat(100) { file("Kamera/Ordner $it/1.jpg") }
        val selected = File(root, "Kamera").listFiles()!!.toList()
        assertEquals(2100, trash.add(selected, now).size)
        assertEquals("a single folder and its information", 3, bin.list()!!.size)
        assertEquals(2100, trash.getItems().size)
        val start = System.nanoTime()
        repeat(20) { trash.getItems() }
        println("20 x Papierkorb mit 2100 Einträgen: ${(System.nanoTime() - start) / 1_000_000} ms")
        assertEquals(2100, trash.deleteExpired(now + 30 * day))
        assertEquals(setOf(".nomedia"), binContent())
    }

    @Test
    fun `the size of a folder is only calculated once`() {
        file("Ordner/a.txt", "12345")
        file("Datei.txt", "123")
        trash.add(listOf(File(root, "Ordner"), File(root, "Datei.txt")), now)
        assertEquals(mapOf("Ordner" to 5L, "Datei.txt" to 3L), trash.getItems().associate { it.name to it.size })

        // nothing is known about a storage device with another path, like after the app was started again
        val info = File(bin, "$now-0.info")
        assertTrue(info.readText().contains("size.Ordner=5"))
        info.writeText(info.readText().replace("size.Ordner=5", "size.Ordner=99"))
        val newRoot = File(temporaryFolder.root, "storage2")
        assertTrue(root.renameTo(newRoot))
        val items = TrashFolder(newRoot).getItems()
        assertEquals(mapOf("Ordner" to 99L, "Datei.txt" to 3L), items.associate { it.name to it.size })
        assertEquals(File(newRoot, "Ordner"), items.single { it.isFolder }.originalFile)
    }

    @Test
    fun `items without readable information are still listed`() {
        add(file("Download/Brief.txt", "Hallo"), now)
        add(file("Download/Foto.jpg", "Bild"), now + 1)
        File(bin, "$now-0.info").writeText("folder=\\u00zz")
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
        val folders = listOf("../outside", "/../../outside", "a/../../outside", ".KassPapierkorb", ".KassPapierkorb/x", "..")
        folders.forEachIndexed { number, folder ->
            add(file("Brief$number.txt"), now + number)
            File(bin, "${now + number}-0.info").writeText("folder=$folder")
        }

        trash.getItems().forEach { item ->
            assertNull(item.originalFile)
            assertTrue(trash.restore(item)!!.startsWith(File(root, "Wiederhergestellt")))
        }
        assertTrue(outside.list()!!.isEmpty())
        assertEquals(folders.size, files().size)
    }

    @Test
    fun `manipulated items are not touched`() {
        val outside = temporaryFolder.newFile("fremd.txt")
        add(file("Brief.txt"), now)
        val item = trash.getItems().single()
        listOf(outside, root, bin, item.file.parentFile!!, File(item.file, "x")).forEach {
            assertFalse(it.path, trash.delete(item.copy(file = it)))
            assertNull(it.path, trash.restore(item.copy(file = it)))
        }
        assertTrue(outside.exists())
        assertEquals(listOf(item), trash.getItems())
    }

    @Test
    fun `only items older than 30 days expire`() {
        trash.add(listOf(file("alt.txt"), file("auch alt.txt"), file("a/Ordner/alt.txt").parentFile!!), now - 30 * day)
        add(file("neu.txt"), now - 30 * day + 1)
        add(file("Zukunft.txt"), now + 400 * day)

        assertEquals(3, trash.deleteExpired(now))
        assertEquals(listOf("Zukunft.txt", "neu.txt"), trash.getItems().map { it.name })
        assertTrue(binContent().none { it.startsWith("${now - 30 * day}-") })
    }

    @Test
    fun `leftovers disappear, but not while something might be moving`() {
        add(file("Brief.txt"), now)
        File(bin, "${now - day}-7").mkdir()
        File(bin, "${now - day}-7.info").writeText("folder=x")
        File(bin, "${now - 1000}-3").mkdir()
        File(bin, "${now - day}-9.info").apply { writeText("folder=y"); setLastModified(now - day) }
        File(bin, "${now - day}-9.info.tmp").apply { writeText("folder=y"); setLastModified(now - day) }

        assertEquals(0, trash.deleteExpired(now))
        assertEquals(setOf(".nomedia", "$now-0", "$now-0.info", "${now - 1000}-3"), binContent())
        assertEquals(1, trash.getItems().size)
    }

    @Test
    fun `deleting for good removes only that item`() {
        file("Ordner/a.txt")
        file("Ordner/Unterordner/b.txt")
        trash.add(listOf(File(root, "Ordner"), file("bleibt auch.txt")), now)
        add(file("bleibt.txt"), now + 1)

        assertTrue(trash.delete(trash.getItems().single { it.isFolder }))
        assertEquals(listOf("bleibt.txt", "bleibt auch.txt"), trash.getItems().map { it.name })
        assertTrue(trash.delete(trash.getItems().last()))
        assertEquals(setOf(".nomedia", "${now + 1}-0", "${now + 1}-0.info"), binContent())
    }

    @Test
    fun `links are not followed`() {
        val outside = temporaryFolder.newFolder("outside")
        File(outside, "wichtig.txt").writeText("bleibt")
        File(root, "Ordner").mkdir()
        Files.createSymbolicLink(File(root, "Ordner/Link").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "Link").toPath(), outside.toPath())

        trash.add(listOf(File(root, "Ordner"), File(root, "Link")), now)
        assertEquals(2, trash.getItems().size)
        trash.getItems().forEach { assertTrue(trash.delete(it)) }
        assertEquals("bleibt", File(outside, "wichtig.txt").readText())
        assertFalse(File(root, "Link").exists())
    }

    @Test
    fun `some things cannot be deleted this way`() {
        val outside = temporaryFolder.newFile("fremd.txt")
        add(file("Brief.txt"), now)
        file("Android/data/app/x.txt")
        file("Android/media/chat/y.jpg")

        assertFalse("apps would lose their files", add(File(root, "Android"), now))
        assertTrue(add(File(root, "Android/media/chat/y.jpg"), now + 1))
        assertTrue(trash.delete(trash.getItems().first()))
        assertEquals("Android/data/app/x.txt", files().keys.single())

        val others = listOf(outside, root, bin, trash.getItems().single().file, File(root, "gibt es nicht"), File(root, "../fremd.txt"))
        assertTrue(trash.add(others, now).isEmpty())
        assertTrue(outside.exists())
        assertEquals(1, trash.getItems().size)
        assertEquals(setOf(".nomedia", "$now-0", "$now-0.info"), binContent())

        listOf(outside, root, bin, File(bin, "x/y"), File(root, "../fremd.txt"), File("${root.path}2/x"), File("/")).forEach {
            assertFalse(it.path, trash.isResponsibleFor(it))
        }
        listOf(File(root, "x"), File(root, "a/../b/c"), File(root, ".KassPapierkorb2")).forEach {
            assertTrue(it.path, trash.isResponsibleFor(it))
        }
        assertTrue(trash.isSystemFolder(File(root, "android")))
        assertTrue(trash.isSystemFolder(File(root, "x/../Android/")))
        assertFalse(trash.isSystemFolder(File(root, "Android/media")))
        assertFalse(trash.isSystemFolder(File(root, "Musik/Android")))
    }

    @Test
    fun `items of another storage are left alone`() {
        val other = TrashFolder(temporaryFolder.newFolder("card"))
        add(file("Brief.txt"), now)
        val item = trash.getItems().single()

        assertFalse(other.delete(item))
        assertNull(other.restore(item))
        assertTrue(other.add(listOf(file("Foto.jpg")), now).isEmpty())
        assertTrue(item.file.exists())
        assertEquals(setOf("Foto.jpg"), files().keys)
    }

    @Test
    fun `nothing gets lost if the recycle bin cannot be created`() {
        val letter = file("Brief.txt", "Hallo")
        bin.writeText("eine Datei statt eines Ordners")

        assertFalse(add(letter, now))
        assertEquals("Hallo", letter.readText())
        assertTrue(trash.getItems().isEmpty())
        assertEquals(0, trash.deleteExpired(now))
        assertEquals("eine Datei statt eines Ordners", bin.readText())
    }

    @Test
    fun `many threads at once`() {
        val threads = (0 until 8).map { thread ->
            Thread { repeat(50) { add(file("Ordner $thread/Datei $it.txt"), now) } }
        }
        val reader = Thread { repeat(50) { trash.getItems() } }
        (threads + reader).forEach { it.start() }
        (threads + reader).forEach { it.join() }

        assertTrue(files().isEmpty())
        assertEquals(400, trash.getItems().size)
        trash.getItems().forEach { assertNotNull(trash.restore(it)) }
        assertEquals(400, files().size)
        assertTrue(files().all { (path, text) -> path == text })
    }

    @Test
    fun `random operations never lose a file`() {
        val random = Random(42)
        val expected = HashSet<String>()
        var time = now
        repeat(4000) { step ->
            time += random.nextLong(0, 3)
            when (random.nextInt(5)) {
                0, 1 -> {
                    val folder = "abc".random(random).toString().let { if (random.nextBoolean()) it else "$it/d" }
                    val target = File(root, "$folder/${"xyz".random(random)}.txt")
                    if (!target.exists()) {
                        file(target.relativeTo(root).path, "Inhalt $step")
                        expected.add("Inhalt $step")
                    }
                }

                2, 3 -> {
                    val selected = root.walkTopDown().onEnter { it != bin }.filter { it != root && it != bin }.toList()
                        .shuffled(random).take(random.nextInt(1, 5))
                    val moved = trash.add(selected, time)
                    assertTrue(moved.isNotEmpty() || selected.isEmpty())
                    assertTrue(selected.none { it.exists() })
                }

                else -> trash.getItems().shuffled(random).take(random.nextInt(1, 5)).forEach {
                    assertNotNull(trash.restore(it))
                }
            }
        }

        val contents = root.walkTopDown().filter { it.isFile && it.readText().startsWith("Inhalt") }.map { it.readText() }.toList()
        assertEquals(expected.sorted(), contents.sorted())
        trash.getItems().forEach { assertNotNull(trash.restore(it)) }
        assertEquals(expected.sorted(), files().values.sorted())
        assertEquals(setOf(".nomedia"), binContent())
    }
}
