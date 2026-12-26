package fr.vintedassistant.mobile.data

import fr.vintedassistant.mobile.data.files.SmallFiles
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class SmallFilesTest {
    @Test
    fun `des ecritures en rafale gardent la derniere`() = runBlocking {
        val file = File.createTempFile("mots", ".txt")
        (1..200).map { SmallFiles.write(file, "mot $it") }.joinAll()
        assertEquals("mot 200", file.readText())
        assertFalse(File(file.path + ".tmp").exists())
        file.delete()
        Unit
    }
}
