package fr.vintedassistant.mobile.data.ebay

import fr.vintedassistant.mobile.domain.Ebay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Erreur renvoyée par eBay, avec son message (souvent en français grâce à Content-Language / Accept-Language). */
class EbayException(message: String, val code: Int = 0, /** Délai demandé par eBay (en-tête Retry-After), en secondes. */ val retryAfterSec: Long? = null) : Exception(message)

/**
 * Appels à l'API officielle d'eBay (vendeur) : connexion OAuth de l'utilisateur, conditions de vente, emplacement,
 * images, catégories, inventaire et offres, commandes. Aucune bibliothèque externe : HttpURLConnection et JSON.
 */
class EbayClient(private val vault: EbayVault, private val clock: () -> Long = System::currentTimeMillis) {
    private data class Reply(val code: Int, val body: String, val location: String?, val retryAfter: Long? = null)

    private var appToken: String = ""
    private var appTokenExpiry: Long = 0
    private var treeId: String = ""

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun call(
        method: String, url: String, token: String?, body: String? = null,
        contentType: String = "application/json", basic: String? = null, raw: ByteArray? = null,
    ): Reply = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 20_000
        c.readTimeout = 60_000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Accept-Language", Ebay.LANGUAGE)
        c.setRequestProperty("Content-Language", Ebay.LANGUAGE)
        c.setRequestProperty("X-EBAY-C-MARKETPLACE-ID", Ebay.MARKETPLACE)
        when {
            basic != null -> c.setRequestProperty("Authorization", "Basic $basic")
            token != null -> c.setRequestProperty("Authorization", "Bearer $token")
        }
        if (body != null || raw != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", contentType)
            c.outputStream.use { it.write(raw ?: body!!.toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code in 200..299) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
        Reply(code, text, c.getHeaderField("Location"), c.getHeaderField("Retry-After")?.trim()?.toLongOrNull())
    }

    private fun fail(r: Reply, what: String): Nothing {
        val msg = runCatching {
            val errs = JSONObject(r.body).optJSONArray("errors")
            (0 until (errs?.length() ?: 0)).joinToString(" ; ") { i ->
                val e = errs!!.getJSONObject(i)
                e.optString("longMessage").ifBlank { e.optString("message") } + " (" + e.optInt("errorId") + ")"
            }
        }.getOrNull().orEmpty().ifBlank {
            runCatching { JSONObject(r.body).optString("error_description") }.getOrNull().orEmpty().ifBlank { r.body.take(200) }
        }
        throw EbayException("$what : eBay a répondu ${r.code}. $msg".trim(), r.code, r.retryAfter)
    }

    private fun basic() = android.util.Base64.encodeToString("${vault.clientId}:${vault.clientSecret}".toByteArray(), android.util.Base64.NO_WRAP)

    // ---------- Connexion ----------

    /** Autorisations demandées : celles de base, plus la lecture des statistiques si [stats]. */
    private fun scopes(stats: Boolean) = (if (stats) Ebay.SCOPES + Ebay.STATS_SCOPE else Ebay.SCOPES).joinToString(" ")

    /**
     * Page de consentement eBay : l'utilisateur s'y connecte lui-même et autorise Étal. [stats] ajoute la lecture
     * des statistiques ; si eBay la refuse, la connexion en place reste intacte (rien n'est remplacé sans code).
     */
    fun authorizeUrl(stats: Boolean = false): String = Ebay.AUTH + "?client_id=" + enc(vault.clientId) + "&response_type=code&redirect_uri=" +
        enc(vault.ruName) + "&scope=" + enc(scopes(stats)) + "&locale=fr-FR&prompt=login"

    private fun storeTokens(json: JSONObject) {
        val now = clock()
        vault.accessToken = json.getString("access_token")
        vault.accessExpiry = now + json.optLong("expires_in", 7200) * 1000
        json.optString("refresh_token").takeIf { it.isNotBlank() }?.let {
            vault.refreshToken = it
            vault.refreshExpiry = now + json.optLong("refresh_token_expires_in", 47_304_000) * 1000
        }
    }

    /** Code reçu après l'accord de l'utilisateur, échangé contre ses jetons. */
    suspend fun exchangeCode(code: String, stats: Boolean = false) {
        val r = call("POST", "${Ebay.API}/identity/v1/oauth2/token", null,
            "grant_type=authorization_code&code=${enc(code)}&redirect_uri=${enc(vault.ruName)}",
            "application/x-www-form-urlencoded", basic())
        if (r.code != 200) fail(r, "Connexion")
        storeTokens(JSONObject(r.body))
        vault.statsGranted = stats
    }

    private suspend fun userToken(): String {
        if (vault.accessToken.isNotBlank() && vault.accessExpiry > clock() + 60_000) return vault.accessToken
        if (!vault.connected) throw EbayException("Compte eBay non connecté (ou connexion expirée) : Réglages › eBay › Se connecter.")
        val r = call("POST", "${Ebay.API}/identity/v1/oauth2/token", null,
            "grant_type=refresh_token&refresh_token=${enc(vault.refreshToken)}&scope=${enc(scopes(vault.statsGranted))}",
            "application/x-www-form-urlencoded", basic())
        if (r.code != 200) fail(r, "Renouvellement de la connexion")
        storeTokens(JSONObject(r.body))
        return vault.accessToken
    }

    private suspend fun app(): String {
        if (appToken.isNotBlank() && appTokenExpiry > clock() + 60_000) return appToken
        val r = call("POST", "${Ebay.API}/identity/v1/oauth2/token", null,
            "grant_type=client_credentials&scope=${enc("https://api.ebay.com/oauth/api_scope")}",
            "application/x-www-form-urlencoded", basic())
        if (r.code != 200) fail(r, "Jeton d'application")
        val j = JSONObject(r.body)
        appToken = j.getString("access_token")
        appTokenExpiry = clock() + j.optLong("expires_in", 7200) * 1000
        return appToken
    }

    // ---------- Préparation du compte ----------

    data class Policy(val id: String, val name: String)
    data class Policies(val fulfillment: List<Policy>, val payment: List<Policy>, val returns: List<Policy>)

    /** Règles de vente activées (obligatoires pour publier par l'API), puis listées. */
    suspend fun policies(): Policies {
        val t = userToken()
        val programs = call("GET", "${Ebay.API}/sell/account/v1/program/get_opted_in_programs", t)
        if (programs.code == 200 && !programs.body.contains("SELLING_POLICY_MANAGEMENT")) {
            val r = call("POST", "${Ebay.API}/sell/account/v1/program/opt_in", t, """{"programType":"SELLING_POLICY_MANAGEMENT"}""")
            if (r.code !in 200..299) fail(r, "Activation des conditions de vente")
        }
        suspend fun list(kind: String, key: String): List<Policy> {
            val r = call("GET", "${Ebay.API}/sell/account/v1/${kind}_policy?marketplace_id=${Ebay.MARKETPLACE}", t)
            if (r.code == 404) return emptyList()
            if (r.code != 200) fail(r, "Lecture des conditions de vente")
            val arr = JSONObject(r.body).optJSONArray(key) ?: JSONArray()
            return (0 until arr.length()).map { i -> arr.getJSONObject(i).let { Policy(it.optString("${kind}PolicyId"), it.optString("name")) } }
        }
        return Policies(list("fulfillment", "fulfillmentPolicies"), list("payment", "paymentPolicies"), list("return", "returnPolicies"))
    }

    /** Lieu d'expédition des objets (code postal et ville), créé une fois. */
    suspend fun ensureLocation(postalCode: String, city: String) {
        val t = userToken()
        val r = call("GET", "${Ebay.API}/sell/inventory/v1/location/$LOCATION", t)
        if (r.code == 200) return
        val body = JSONObject()
            .put("location", JSONObject().put("address", JSONObject().put("postalCode", postalCode).put("city", city).put("country", "FR")))
            .put("locationTypes", JSONArray().put("WAREHOUSE"))
            .put("name", "Étal")
            .put("merchantLocationStatus", "ENABLED")
        val c = call("POST", "${Ebay.API}/sell/inventory/v1/location/$LOCATION", t, body.toString())
        if (c.code !in 200..299) fail(c, "Création du lieu d'expédition")
    }

    // ---------- Catégories ----------

    private suspend fun tree(): String {
        if (treeId.isNotBlank()) return treeId
        val r = call("GET", "${Ebay.API}/commerce/taxonomy/v1/get_default_category_tree_id?marketplace_id=${Ebay.MARKETPLACE}", app())
        if (r.code != 200) fail(r, "Arbre des catégories")
        treeId = JSONObject(r.body).getString("categoryTreeId")
        return treeId
    }

    suspend fun categories(query: String): List<Ebay.Category> {
        val r = call("GET", "${Ebay.API}/commerce/taxonomy/v1/category_tree/${tree()}/get_category_suggestions?q=${enc(query)}", app())
        if (r.code == 204) return emptyList()
        if (r.code != 200) fail(r, "Suggestions de catégorie")
        return Ebay.parseSuggestions(r.body)
    }

    suspend fun aspects(categoryId: String): List<Ebay.Aspect> {
        val r = call("GET", "${Ebay.API}/commerce/taxonomy/v1/category_tree/${tree()}/get_item_aspects_for_category?category_id=${enc(categoryId)}", app())
        if (r.code != 200) fail(r, "Caractéristiques de la catégorie")
        return Ebay.parseAspects(r.body)
    }

    // ---------- Images ----------

    /** Photo envoyée au service d'images d'eBay ; renvoie son adresse à utiliser dans l'annonce. */
    suspend fun uploadImage(jpeg: ByteArray, name: String): String {
        val boundary = "----etal" + clock()
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"image\"; filename=\"$name\"\r\nContent-Type: image/jpeg\r\n\r\n"
        val payload = head.toByteArray() + jpeg + "\r\n--$boundary--\r\n".toByteArray()
        val t = userToken()
        val r = call("POST", "${Ebay.MEDIA}/image/create_image_from_file", t, contentType = "multipart/form-data; boundary=$boundary", raw = payload)
        if (r.code !in 200..299) fail(r, "Envoi d'une photo")
        runCatching { JSONObject(r.body).optString("imageUrl") }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        val loc = r.location ?: throw EbayException("Envoi d'une photo : adresse de l'image non renvoyée par eBay.")
        val g = call("GET", loc, t)
        if (g.code != 200) fail(g, "Lecture d'une photo envoyée")
        return JSONObject(g.body).getString("imageUrl")
    }

    // ---------- Inventaire et offres ----------

    suspend fun putItem(sku: String, item: JSONObject) {
        val r = call("PUT", "${Ebay.API}/sell/inventory/v1/inventory_item/${enc(sku)}", userToken(), item.toString())
        if (r.code !in 200..299) fail(r, "Fiche produit eBay")
    }

    /** Crée l'offre (ou met à jour celle qui existe déjà pour ce SKU) ; renvoie son identifiant. */
    suspend fun upsertOffer(sku: String, offer: JSONObject): String {
        val t = userToken()
        val existing = call("GET", "${Ebay.API}/sell/inventory/v1/offer?sku=${enc(sku)}&marketplace_id=${Ebay.MARKETPLACE}", t)
        val id = if (existing.code == 200) JSONObject(existing.body).optJSONArray("offers")?.optJSONObject(0)?.optString("offerId").orEmpty() else ""
        if (id.isNotBlank()) {
            val u = call("PUT", "${Ebay.API}/sell/inventory/v1/offer/$id", t, offer.toString())
            if (u.code !in 200..299) fail(u, "Mise à jour de l'offre")
            return id
        }
        val c = call("POST", "${Ebay.API}/sell/inventory/v1/offer", t, offer.toString())
        if (c.code !in 200..299) fail(c, "Création de l'offre")
        return JSONObject(c.body).getString("offerId")
    }

    /** Met l'offre en ligne ; renvoie le numéro de l'annonce eBay. */
    suspend fun publish(offerId: String): String {
        val r = call("POST", "${Ebay.API}/sell/inventory/v1/offer/$offerId/publish", userToken(), "{}")
        if (r.code !in 200..299) fail(r, "Publication")
        return JSONObject(r.body).getString("listingId")
    }

    /** Termine l'annonce (l'offre reste, pour republier plus tard). */
    suspend fun withdraw(offerId: String) {
        val r = call("POST", "${Ebay.API}/sell/inventory/v1/offer/$offerId/withdraw", userToken(), "{}")
        if (r.code !in 200..299 && r.code != 404) fail(r, "Retrait de l'annonce")
    }

    suspend fun setQuantity(sku: String, offerId: String, quantity: Int) {
        val body = JSONObject().put("requests", JSONArray().put(JSONObject()
            .put("sku", sku)
            .put("shipToLocationAvailability", JSONObject().put("quantity", quantity))
            .put("offers", JSONArray().put(JSONObject().put("offerId", offerId).put("availableQuantity", quantity)))))
        val r = call("POST", "${Ebay.API}/sell/inventory/v1/bulk_update_price_quantity", userToken(), body.toString())
        if (r.code !in 200..299) fail(r, "Mise à jour de la quantité")
    }

    suspend fun setPrice(sku: String, offerId: String, quantity: Int, priceCents: Long) {
        val body = JSONObject().put("requests", JSONArray().put(JSONObject()
            .put("sku", sku)
            .put("shipToLocationAvailability", JSONObject().put("quantity", quantity))
            .put("offers", JSONArray().put(JSONObject().put("offerId", offerId).put("availableQuantity", quantity)
                .put("price", JSONObject().put("value", Ebay.price(priceCents)).put("currency", "EUR"))))))
        val r = call("POST", "${Ebay.API}/sell/inventory/v1/bulk_update_price_quantity", userToken(), body.toString())
        if (r.code !in 200..299) fail(r, "Changement de prix")
    }

    /** Offre telle qu'eBay la connaît (prix, quantité, conditions, offre directe…). */
    suspend fun offer(offerId: String): JSONObject {
        val r = call("GET", "${Ebay.API}/sell/inventory/v1/offer/$offerId", userToken())
        if (r.code != 200) fail(r, "Lecture de l'offre")
        return JSONObject(r.body)
    }

    /**
     * Modifie une offre et, si elle est en ligne, son annonce (sans la terminer) : l'offre est relue, changée par
     * [edit], puis renvoyée entière, comme l'exige eBay.
     */
    suspend fun reviseOffer(offerId: String, edit: (JSONObject) -> Unit) {
        val t = userToken()
        val g = call("GET", "${Ebay.API}/sell/inventory/v1/offer/$offerId", t)
        if (g.code != 200) fail(g, "Lecture de l'offre")
        val o = Ebay.offerForUpdate(g.body)
        edit(o)
        val r = call("PUT", "${Ebay.API}/sell/inventory/v1/offer/$offerId", t, o.toString())
        if (r.code !in 200..299) fail(r, "Modification de l'offre")
    }

    // ---------- Politique d'expédition (livraison offerte) ----------

    /** Politique d'expédition telle qu'eBay la garde (services, coûts, délais…). */
    suspend fun fulfillmentPolicy(id: String): JSONObject {
        val r = call("GET", "${Ebay.API}/sell/account/v1/fulfillment_policy/$id", userToken())
        if (r.code != 200) fail(r, "Lecture des conditions d'expédition")
        return JSONObject(r.body)
    }

    /** Remplace la politique d'expédition [id] par [policy] (eBay demande la politique entière). */
    suspend fun updateFulfillmentPolicy(id: String, policy: JSONObject) {
        val r = call("PUT", "${Ebay.API}/sell/account/v1/fulfillment_policy/$id", userToken(), policy.toString())
        if (r.code !in 200..299) fail(r, "Modification des conditions d'expédition")
    }

    // ---------- Limites et statistiques ----------

    /** Limite de vente mensuelle du compte (objets et montant). */
    suspend fun sellingLimit(): fr.vintedassistant.mobile.domain.EbayBoost.Limits {
        val r = call("GET", "${Ebay.API}/sell/account/v1/privilege", userToken())
        if (r.code != 200) fail(r, "Limite de vente")
        return Ebay.parseLimits(r.body)
    }

    /**
     * Affichages, visites et ventes de ces annonces (200 au plus) entre [from] et [to] (90 jours au plus), par
     * numéro d'annonce. Demande la lecture des statistiques (reconnexion).
     */
    suspend fun traffic(listingIds: List<String>, from: java.time.LocalDate, to: java.time.LocalDate): Map<String, fr.vintedassistant.mobile.domain.EbayBoost.Stats> {
        if (listingIds.isEmpty()) return emptyMap()
        val day = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
        // Accolades et crochets encodés, comme dans la documentation d'eBay ; « | » sépare les annonces.
        val filter = "marketplace_ids:%7B${Ebay.MARKETPLACE}%7D,date_range:%5B${from.format(day)}..${to.format(day)}%5D," +
            "listing_ids:%7B${listingIds.take(200).joinToString("%7C")}%7D"
        val url = "${Ebay.API}/sell/analytics/v1/traffic_report?dimension=LISTING&filter=$filter" +
            "&metric=LISTING_IMPRESSION_TOTAL,LISTING_VIEWS_TOTAL,TRANSACTION"
        val r = call("GET", url, userToken())
        if (r.code == 204) return emptyMap()
        if (r.code != 200) fail(r, "Statistiques eBay")
        return Ebay.parseTraffic(r.body)
    }

    // ---------- Offres aux acheteurs intéressés (Negotiation API) ----------

    /** Annonces qui ont des acheteurs intéressés (favoris, panier abandonné) : identifiants d'annonce eBay. */
    suspend fun eligibleListings(): List<String> {
        val out = mutableListOf<String>()
        var offset = 0
        while (offset < 2_000) {
            val r = call("GET", "${Ebay.API}/sell/negotiation/v1/find_eligible_items?limit=200&offset=$offset", userToken())
            if (r.code == 204 || r.body.isBlank()) break
            if (r.code !in 200..299) fail(r, "Acheteurs intéressés")
            val o = JSONObject(r.body)
            val arr = o.optJSONArray("eligibleItems") ?: break
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.optString("listingId")?.takeIf { it.isNotBlank() }?.let(out::add)
            offset += 200
            if (arr.length() == 0 || offset >= o.optInt("total", 0)) break
        }
        return out
    }

    /** Offre à prix réduit envoyée aux acheteurs intéressés par l'annonce ; renvoie le nombre d'offres créées. */
    suspend fun sendOffer(listingId: String, priceCents: Long, message: String): Int {
        val body = JSONObject().put("allowCounterOffer", false).put("message", message.take(2_000))
            .put("offeredItems", JSONArray().put(JSONObject().put("listingId", listingId).put("quantity", 1)
                .put("price", JSONObject().put("value", Ebay.priceComma(priceCents)).put("currency", "EUR"))))
        val r = call("POST", "${Ebay.API}/sell/negotiation/v1/send_offer_to_interested_buyers", userToken(), body.toString())
        if (r.code !in 200..299) fail(r, "Offre aux acheteurs intéressés")
        return runCatching { JSONObject(r.body).optJSONArray("offers")?.length() ?: 0 }.getOrDefault(0)
    }

    // ---------- Commandes ----------

    suspend fun orders(sinceMs: Long): List<Ebay.OrderLine> {
        val since = java.time.Instant.ofEpochMilli(sinceMs).toString()
        val filter = enc("creationdate:[$since..]")
        val r = call("GET", "${Ebay.API}/sell/fulfillment/v1/order?filter=$filter&limit=100", userToken())
        if (r.code != 200) fail(r, "Lecture des commandes")
        return Ebay.parseOrders(r.body)
    }

    companion object {
        const val LOCATION = "etal-domicile"
    }
}
