package fr.vintedassistant.mobile.data.local

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer

/** Copie de la base avant migration (issue #5, étape 3) : en-tête SQLite fabriqué, sans Android. */
class PreMigrationBackupTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fakeDb(version: Int): File {
        val bytes = ByteArray(4096)
        "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        ByteBuffer.wrap(bytes, 60, 4).putInt(version)
        bytes[4000] = 42
        return tmp.newFile("vinted_boost.db").apply { writeBytes(bytes) }
    }

    @Test
    fun readsTheSchemaVersionFromTheHeader() {
        assertEquals(16, PreMigrationBackup.schemaVersion(fakeDb(16)))
        assertNull(PreMigrationBackup.schemaVersion(tmp.newFile("vide.db")))
        assertNull(PreMigrationBackup.schemaVersion(File(tmp.root, "absente.db")))
    }

    @Test
    fun copiesAnOlderDatabaseWithItsJournal() {
        val db = fakeDb(16)
        File(db.path + "-wal").writeText("journal")
        val dir = File(tmp.root, PreMigrationBackup.DIR)
        val copy = PreMigrationBackup.copyIfOlder(db, 17, dir, now = 1_000)
        assertNotNull(copy)
        assertArrayEquals(db.readBytes(), copy!!.readBytes())
        assertEquals("journal", File(copy.path + "-wal").readText())
        assertEquals("vinted_boost.db-v16-1000", copy.name)
    }

    @Test
    fun noCopyWhenUpToDateOrNew() {
        val dir = File(tmp.root, PreMigrationBackup.DIR)
        assertNull(PreMigrationBackup.copyIfOlder(fakeDb(17), 17, dir))
        assertNull(PreMigrationBackup.copyIfOlder(File(tmp.root, "absente.db"), 17, dir))
        assertEquals(false, dir.exists())
    }

    @Test
    fun keepsOnlyTheMostRecentCopies() {
        val db = fakeDb(15)
        val dir = File(tmp.root, PreMigrationBackup.DIR)
        (1L..5L).forEach { PreMigrationBackup.copyIfOlder(db, 17, dir, now = it * 1_000) }
        assertEquals(listOf("vinted_boost.db-v15-3000", "vinted_boost.db-v15-4000", "vinted_boost.db-v15-5000"), dir.list()!!.sorted())
    }

    @Test
    fun copiesListeesPlusRecentesDabord() {
        val db = fakeDb(20)
        val dir = tmp.newFolder("copies")
        PreMigrationBackup.copyIfOlder(db, 21, dir, now = 1000)
        PreMigrationBackup.copyIfOlder(db, 21, dir, now = 2000)
        val l = PreMigrationBackup.list(dir)
        assertEquals(listOf(2000L, 1000L), l.map { it.at })
        assertEquals(20, l.first().version)
        assertEquals(db.length(), l.first().bytes)
        assertEquals(emptyList<PreMigrationBackup.Copy>(), PreMigrationBackup.list(File(dir, "absent")))
    }
}
