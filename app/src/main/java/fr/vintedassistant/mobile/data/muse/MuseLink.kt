package fr.vintedassistant.mobile.data.muse

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Réglages de l'accès de Muse : fichiers Drive choisis (export ZIP, `evenements.json`), synchronisation automatique,
 * serveur Tailscale. Le jeton d'accès est chiffré par une clé du coffre Android et n'est écrit nulle part ailleurs.
 */
class MuseLink(private val context: Context) {
    private val prefs = context.getSharedPreferences("muse", Context.MODE_PRIVATE)

    data class Status(val at: Long, val ok: Boolean, val text: String)

    private val _sync = MutableStateFlow(readStatus("sync"))
    val sync: StateFlow<Status?> = _sync
    private val _server = MutableStateFlow(readStatus("server"))
    val server: StateFlow<Status?> = _server
    private val _client = MutableStateFlow(readStatus("client"))
    /** Dernière connexion de Muse au serveur. */
    val client: StateFlow<Status?> = _client

    var zipUri: Uri?
        get() = prefs.getString("zip_uri", null)?.let(Uri::parse)
        set(v) = prefs.edit().putString("zip_uri", v?.toString()).apply()
    var eventsUri: Uri?
        get() = prefs.getString("events_uri", null)?.let(Uri::parse)
        set(v) = prefs.edit().putString("events_uri", v?.toString()).apply()
    var syncEnabled: Boolean
        get() = prefs.getBoolean("sync_enabled", false)
        set(v) = prefs.edit().putBoolean("sync_enabled", v).apply()
    var lastFullAt: Long
        get() = prefs.getLong("last_full_at", 0)
        set(v) = prefs.edit().putLong("last_full_at", v).apply()
    var serverEnabled: Boolean
        get() = prefs.getBoolean("server_enabled", false)
        set(v) = prefs.edit().putBoolean("server_enabled", v).apply()
    var port: Int
        get() = prefs.getInt("port", DEFAULT_PORT)
        set(v) = prefs.edit().putInt("port", v).apply()

    fun setSync(ok: Boolean, text: String, now: Long = System.currentTimeMillis()) = put("sync", Status(now, ok, text)).also { _sync.value = it }
    fun setServer(ok: Boolean, text: String, now: Long = System.currentTimeMillis()) = put("server", Status(now, ok, text)).also { _server.value = it }
    fun setClient(ok: Boolean, text: String, now: Long = System.currentTimeMillis()) = put("client", Status(now, ok, text)).also { _client.value = it }

    private fun put(key: String, s: Status): Status {
        prefs.edit().putLong("${key}_at", s.at).putBoolean("${key}_ok", s.ok).putString("${key}_text", s.text).apply()
        return s
    }

    private fun readStatus(key: String): Status? =
        prefs.getLong("${key}_at", 0).takeIf { it > 0 }?.let { Status(it, prefs.getBoolean("${key}_ok", false), prefs.getString("${key}_text", "").orEmpty()) }

    /** Garde l'accès au fichier choisi après un redémarrage. */
    fun keep(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    }

    /** Remplace le contenu du fichier choisi (Drive le renvoie ensuite de lui-même). */
    fun overwrite(uri: Uri, write: (java.io.OutputStream) -> Unit) {
        val resolver = context.contentResolver
        val out = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull() ?: resolver.openOutputStream(uri, "w")
            ?: throw java.io.IOException("Fichier Drive inaccessible")
        out.use(write)
    }

    fun overwrite(uri: Uri, file: File) = overwrite(uri) { out -> file.inputStream().use { it.copyTo(out) } }

    // ---------- Jeton ----------

    /** Jeton actuel ; en crée un au premier appel. */
    @Volatile private var cached: String? = null

    /** Jeton actuel, stable : gardé en mémoire, relu du coffre au besoin ; créé au premier appel. */
    fun token(): String = cached ?: synchronized(this) {
        cached ?: (prefs.getString("token", null)?.let(::open) ?: regenerateToken()).also { cached = it }
    }

    @Synchronized fun regenerateToken(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val t = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        prefs.edit().putString("token", seal(t)).commit()
        cached = t
        return t
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return gen.generateKey()
    }

    private fun seal(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }

    private fun open(sealed: String): String? = runCatching {
        val all = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12)) }
        String(c.doFinal(all, 12, all.size - 12))
    }.getOrNull()

    companion object {
        const val DEFAULT_PORT = 8765
        private const val ALIAS = "etal_muse"
        fun dir(context: Context) = File(context.filesDir, "muse").apply { mkdirs() }
    }
}
