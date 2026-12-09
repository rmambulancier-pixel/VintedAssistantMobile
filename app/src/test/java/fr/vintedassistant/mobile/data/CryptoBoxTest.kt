package fr.vintedassistant.mobile.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class CryptoBoxTest {
    @Test
    fun roundTripAndWrongPassword() {
        val data = ByteArray(300_000) { (it * 31 % 251).toByte() }
        val enc = ByteArrayOutputStream().also { CryptoBox.encrypt(ByteArrayInputStream(data), it, "motdepasse1".toCharArray()) }.toByteArray()
        assertTrue(CryptoBox.isEncrypted(enc))
        assertFalse(CryptoBox.isEncrypted("PK\u0003\u0004".toByteArray()))
        val dec = ByteArrayOutputStream().also { CryptoBox.decrypt(ByteArrayInputStream(enc), it, "motdepasse1".toCharArray()) }.toByteArray()
        assertArrayEquals(data, dec)
        val wrong = runCatching { CryptoBox.decrypt(ByteArrayInputStream(enc), ByteArrayOutputStream(), "mauvais-mdp".toCharArray()) }
        assertTrue(wrong.exceptionOrNull().toString(), wrong.exceptionOrNull() is CryptoBox.WrongPassword)
        val short = runCatching { CryptoBox.encrypt(ByteArrayInputStream(data), ByteArrayOutputStream(), "court".toCharArray()) }
        assertTrue(short.isFailure)
    }
}
