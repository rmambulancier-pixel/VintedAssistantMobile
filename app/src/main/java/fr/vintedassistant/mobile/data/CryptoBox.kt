package fr.vintedassistant.mobile.data

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chiffrement des sauvegardes qui quittent le téléphone (Drive, e-mail) : AES-256-GCM, clé tirée du mot de passe par
 * PBKDF2-HMAC-SHA256 (200 000 tours, sel aléatoire). Format : « ETALCHIF1 », sel (16 octets), IV (12), données.
 * Les données restées sur le téléphone sont déjà chiffrées par Android (chiffrement du stockage, dossier privé).
 * Mot de passe perdu = sauvegarde illisible : aucune porte dérobée.
 */
object CryptoBox {
    private val MAGIC = "ETALCHIF1".toByteArray(Charsets.US_ASCII)
    private const val ITERATIONS = 200_000

    class WrongPassword : IOException("Mot de passe incorrect, ou fichier abîmé.")

    fun isEncrypted(head: ByteArray): Boolean = head.size >= MAGIC.size && head.copyOf(MAGIC.size).contentEquals(MAGIC)

    private fun key(password: CharArray, salt: ByteArray) = SecretKeySpec(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(password, salt, ITERATIONS, 256)).encoded, "AES",
    )

    fun encrypt(input: InputStream, output: OutputStream, password: CharArray) {
        require(password.size >= 8) { "Mot de passe de 8 caractères au moins." }
        val rnd = SecureRandom()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        output.write(MAGIC); output.write(salt); output.write(iv)
        CipherOutputStream(output, cipher).use { input.copyTo(it) }
    }

    fun decrypt(input: InputStream, output: OutputStream, password: CharArray) {
        val head = ByteArray(MAGIC.size + 28)
        var read = 0
        while (read < head.size) { val n = input.read(head, read, head.size - read); if (n < 0) break; read += n }
        if (read < head.size || !isEncrypted(head)) throw IOException("Ce fichier n'est pas une sauvegarde chiffrée d'Étal.")
        val salt = head.copyOfRange(MAGIC.size, MAGIC.size + 16)
        val iv = head.copyOfRange(MAGIC.size + 16, MAGIC.size + 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv)) }
        try {
            CipherInputStream(input, cipher).use { it.copyTo(output) }
        } catch (e: IOException) {
            if (e.cause is AEADBadTagException || e.cause is javax.crypto.BadPaddingException) throw WrongPassword()
            throw e
        } catch (e: AEADBadTagException) {
            throw WrongPassword()
        }
    }
}
