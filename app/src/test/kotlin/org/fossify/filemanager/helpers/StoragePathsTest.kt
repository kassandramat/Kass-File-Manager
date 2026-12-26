package org.fossify.filemanager.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePathsTest {
    @Test
    fun `removable volumes`() {
        val volumes = mapOf(
            "/storage/1234-5678" to "/storage/1234-5678",
            "/storage/1234-5678/a/b" to "/storage/1234-5678",
            "/mnt/media_rw/ABCD-1/x" to "/mnt/media_rw/ABCD-1",
            "/storage/01D5E0A1B2C3D4E5/x" to "/storage/01D5E0A1B2C3D4E5",
            "/storage/emulated2/x" to "/storage/emulated2",
            "/storage/emulated/0/a" to null,
            "/storage/self/primary" to null,
            "/storage" to null,
            "/storage/" to null,
            "/mnt/media_rw" to null,
            "/data/storage/1234-5678" to null,
            "/" to null,
            "" to null,
        )
        volumes.forEach { (path, volume) -> assertEquals(path, volume, getRemovableVolumePath(path)) }
    }

    @Test
    fun `names of USB drives`() {
        assertEquals("USB", getUsbLabel("USB", ""))
        assertEquals("USB", getUsbLabel("USB", " "))
        assertEquals("SanDisk USB-Speicher", getUsbLabel("USB", "SanDisk USB-Speicher"))
        assertEquals("USB (FOTOS)", getUsbLabel("USB", "FOTOS"))
    }

    @Test
    fun `paths in the recycle bin`() {
        listOf(
            "/storage/emulated/0/.KassPapierkorb", "/storage/emulated/0/.KassPapierkorb/1-0/x.txt",
            "/storage/1234-5678/.KassPapierkorb/1-0", "/storage/emulated/10/.KassPapierkorb",
            "/storage/emulated/0/.KassPapierkorb/1-0/Zeile\nzwei.txt"
        ).forEach { assertTrue(it, isTrashPath(it)) }
        listOf(
            "/storage/emulated/0", "/storage/emulated/0/.KassPapierkorb2", "/storage/emulated/0/Sicherung/.KassPapierkorb/1-0/x.txt",
            "/storage/emulated/.KassPapierkorb", "/.KassPapierkorb", "/storage/emulated/0/Download/x.txt", "",
            "/storage/emulated/0/.KassPapierkorb\n"
        ).forEach { assertFalse(it, isTrashPath(it)) }
    }
}
