package fr.vintedassistant.mobile.data.ebay

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Réglages et jetons eBay, sur ce téléphone seulement. Les secrets (clé Cert ID, jetons) sont chiffrés avec une
 * clé du coffre Android (Keystore), qui ne quitte jamais l'appareil : une copie du fichier ne les révèle pas.
 */
class EbayVault(context: Context) {
    private val prefs = context.getSharedPreferences("ebay", Context.MODE_PRIVATE)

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

    private fun secret(name: String): String = prefs.getString(name, null)?.let { open(it) }.orEmpty()
    private fun putSecret(name: String, value: String) {
        prefs.edit().apply { if (value.isBlank()) remove(name) else putString(name, seal(value)) }.apply()
    }

    var clientId: String
        get() = prefs.getString("client_id", "").orEmpty()
        set(v) = prefs.edit().putString("client_id", v.trim()).apply()
    var clientSecret: String
        get() = secret("client_secret")
        set(v) = putSecret("client_secret", v.trim())
    var ruName: String
        get() = prefs.getString("ru_name", "").orEmpty()
        set(v) = prefs.edit().putString("ru_name", v.trim()).apply()
    var postalCode: String
        get() = prefs.getString("postal_code", "").orEmpty()
        set(v) = prefs.edit().putString("postal_code", v.trim()).apply()
    var city: String
        get() = prefs.getString("city", "").orEmpty()
        set(v) = prefs.edit().putString("city", v.trim()).apply()

    var accessToken: String
        get() = secret("access")
        set(v) = putSecret("access", v)
    var accessExpiry: Long
        get() = prefs.getLong("access_exp", 0)
        set(v) = prefs.edit().putLong("access_exp", v).apply()
    var refreshToken: String
        get() = secret("refresh")
        set(v) = putSecret("refresh", v)
    var refreshExpiry: Long
        get() = prefs.getLong("refresh_exp", 0)
        set(v) = prefs.edit().putLong("refresh_exp", v).apply()

    var fulfillmentPolicy: String
        get() = prefs.getString("p_fulfillment", "").orEmpty()
        set(v) = prefs.edit().putString("p_fulfillment", v).apply()
    var paymentPolicy: String
        get() = prefs.getString("p_payment", "").orEmpty()
        set(v) = prefs.edit().putString("p_payment", v).apply()
    var returnPolicy: String
        get() = prefs.getString("p_return", "").orEmpty()
        set(v) = prefs.edit().putString("p_return", v).apply()
    var locationReady: Boolean
        get() = prefs.getBoolean("location", false)
        set(v) = prefs.edit().putBoolean("location", v).apply()

    /** Dernière lecture des commandes (millisecondes). */
    var lastOrderSync: Long
        get() = prefs.getLong("orders_sync", 0)
        set(v) = prefs.edit().putLong("orders_sync", v).apply()
    var lastSyncReport: String
        get() = prefs.getString("sync_report", "").orEmpty()
        set(v) = prefs.edit().putString("sync_report", v).apply()

    /** Dernier contrôle des annonces (relecture de chaque offre chez eBay), en millisecondes. */
    var lastListingCheck: Long
        get() = prefs.getLong("listing_check", 0)
        set(v) = prefs.edit().putLong("listing_check", v).apply()

    /** La connexion en cours inclut la lecture des statistiques (affichages, visites). */
    var statsGranted: Boolean
        get() = prefs.getBoolean("stats", false)
        set(v) = prefs.edit().putBoolean("stats", v).apply()

    /** Offre directe (« Faire une offre ») avec réponse automatique, sur les annonces publiées par Étal. */
    var bestOffer: Boolean
        get() = prefs.getBoolean("best_offer", false)
        set(v) = prefs.edit().putBoolean("best_offer", v).apply()
    /** Offres acceptées d'office à partir de ce pourcentage du prix. */
    var bestOfferPct: Int
        get() = prefs.getInt("best_offer_pct", 90)
        set(v) = prefs.edit().putInt("best_offer_pct", v.coerceIn(70, 98)).apply()

    /**
     * Livraison offerte sur eBay : coût d'un envoi payé par le vendeur, inclus dans les prix (0 : port facturé à
     * l'acheteur). Sert aux prix planchers (coût + envoi + 1 €) et aux prix proposés à la publication.
     */
    var freeShippingCents: Long
        get() = prefs.getLong("free_ship", 0L)
        set(v) = prefs.edit().putLong("free_ship", v.coerceAtLeast(0)).apply()
    /** Livraison gratuite effectivement réglée dans la politique d'expédition eBay. */
    var freeShippingPolicyOn: Boolean
        get() = prefs.getBoolean("free_ship_policy", false)
        set(v) = prefs.edit().putBoolean("free_ship_policy", v).apply()
    /** Port facturé avant la livraison offerte (« code du service|montant »), pour revenir en arrière. */
    var shippingBackup: String
        get() = prefs.getString("ship_backup", "").orEmpty()
        set(v) = prefs.edit().putString("ship_backup", v).apply()
    /** Prix eBay d'avant la livraison offerte (« SKU=centimes » séparés par « ; »), pour revenir en arrière. */
    var priceBackup: String
        get() = prefs.getString("price_backup", "").orEmpty()
        set(v) = prefs.edit().putString("price_backup", v).apply()

    // Sans déchiffrer : ces tests sont faits à chaque affichage.
    val hasKeys: Boolean get() = clientId.isNotBlank() && prefs.contains("client_secret") && ruName.isNotBlank()
    val connected: Boolean get() = prefs.contains("refresh") && refreshExpiry > System.currentTimeMillis()
    val policiesReady: Boolean get() = fulfillmentPolicy.isNotBlank() && paymentPolicy.isNotBlank() && returnPolicy.isNotBlank()
    val ready: Boolean get() = connected && policiesReady && locationReady

    fun disconnect() {
        putSecret("access", ""); putSecret("refresh", "")
        locationReady = false
        prefs.edit().putLong("access_exp", 0).putLong("refresh_exp", 0).putBoolean("stats", false).apply()
    }

    private companion object {
        const val ALIAS = "etal_ebay"
    }
}
