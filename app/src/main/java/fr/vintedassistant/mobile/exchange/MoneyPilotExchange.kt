package fr.vintedassistant.mobile.exchange

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.Article
import fr.vintedassistant.mobile.domain.ArticleStatus
import fr.vintedassistant.mobile.domain.PurchaseOrder
import fr.vintedassistant.mobile.domain.Sale
import fr.vintedassistant.mobile.domain.Supply
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Échange avec MoneyPilot (les comptes du foyer), sur ce téléphone seulement, sans internet.
 * Contrat : docs/echange-moneypilot.md (identique dans les deux dépôts).
 *
 * - Étal publie « activite » : ventes non annulées, commandes fournisseurs, fournitures, stock. MoneyPilot s'en sert
 *   pour sortir les achats de stock des budgets du foyer et montrer la vraie marge.
 * - Étal lit « banque » chez MoneyPilot : virements des plateformes arrivés sur les comptes, paiements classés en
 *   achats pour la revente. Étal en tire l'argent pas encore viré et les achats à enregistrer.
 *
 * Chaque côté vérifie le nom de paquet et le certificat de l'autre ; MoneyPilot ne répond que si l'utilisateur a
 * activé l'échange.
 */
object MoneyPilotExchange {
    const val VERSION = 1
    const val AUTHORITY = "fr.vintedassistant.mobile.echange"
    const val MONEYPILOT_PACKAGE = "app.moneypilot"
    const val MONEYPILOT_AUTHORITY = "app.moneypilot.echange"
    /** Certificat de la version publiée de MoneyPilot (clé privée, hors dépôt). */
    const val MONEYPILOT_CERT_SHA256 = "C83F229DDEF599144FF4DB1AE285BA8E0115216FDC8463EDDB970EB021AD0CC0"

    fun trusted(ctx: Context, pkg: String?): Boolean {
        if (pkg != MONEYPILOT_PACKAGE || Build.VERSION.SDK_INT < 28) return false
        val digest = MONEYPILOT_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return runCatching { ctx.packageManager.hasSigningCertificate(pkg, digest, PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
    }

    private fun day(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    /** Plateformes qui encaissent pour le vendeur puis virent sur son compte (pas la vente directe en espèces). */
    private val ONLINE = setOf("Vinted", "eBay", "Leboncoin")

    // ---------- Étal → MoneyPilot ----------

    fun activite(sales: List<Sale>, orders: List<PurchaseOrder>, supplies: List<Supply>, articles: List<Article>, now: String,
                 zone: ZoneId = ZoneId.systemDefault()): JSONObject {
        val ventes = JSONArray()
        sales.filter { it.counted }.forEach { s ->
            ventes.put(JSONObject().apply {
                put("id", s.id)
                if (s.dateKnown) put("date", day(s.soldAt, zone).toString())
                put("prix", s.salePriceCents); put("frais", s.feesCents); put("cout", s.costCents)
                put("emballage", s.packagingCents); put("plateforme", s.platform)
            })
        }
        val commandes = JSONArray()
        orders.forEach { o ->
            commandes.put(JSONObject().put("id", o.id).put("date", day(o.orderedAt, zone).toString())
                .put("fournisseur", o.supplier).put("montant", o.totalCents).put("recue", o.received))
        }
        val fournitures = JSONArray()
        supplies.forEach { s ->
            fournitures.put(JSONObject().put("id", s.id).put("date", day(s.boughtAt, zone).toString())
                .put("fournisseur", s.supplier).put("montant", s.amountCents))
        }
        val inStock = articles.filter { it.status.inStock }
        val stock = JSONObject().put("pieces", inStock.size).put("valeurCout", inStock.sumOf { it.costCents })
            .put("enLigne", inStock.count { it.status == ArticleStatus.ONLINE })
            // Réassort payé mais pas encore livré : des pièces qui arrivent.
            .put("enCommande", orders.filter { !it.received }.sumOf { o -> o.items.sumOf { it.quantity } })
            .put("valeurEnCommande", orders.filter { !it.received }.sumOf { it.totalCents })
        return JSONObject().put("version", VERSION).put("app", "Étal").put("genere", now)
            .put("ventes", ventes).put("commandes", commandes).put("fournitures", fournitures).put("stock", stock)
    }

    // ---------- MoneyPilot → Étal ----------

    data class Versement(val date: LocalDate, val montant: Long, val plateforme: String)
    data class Achat(val date: LocalDate, val montant: Long, val libelle: String) {
        val key: String get() = "$date|$montant|$libelle"
    }
    data class Banque(val depuis: LocalDate, val versements: List<Versement>, val achats: List<Achat>)

    fun parseBanque(json: String): Banque? = runCatching {
        val o = JSONObject(json)
        if (o.optInt("version", 0) < 1) return null
        val v = o.optJSONArray("versements") ?: JSONArray()
        val a = o.optJSONArray("achats") ?: JSONArray()
        Banque(
            LocalDate.parse(o.getString("depuis")),
            (0 until v.length()).map { i -> v.getJSONObject(i).let { Versement(LocalDate.parse(it.getString("date")), it.getLong("montant"), it.optString("plateforme", "Autre")) } },
            (0 until a.length()).map { i -> a.getJSONObject(i).let { Achat(LocalDate.parse(it.getString("date")), it.getLong("montant"), it.optString("libelle")) } },
        )
    }.getOrNull()

    /** etat : « ok », « desactive » (échange coupé dans MoneyPilot), « absent » (MoneyPilot absent ou pas à jour). */
    data class Lecture(val banque: Banque?, val etat: String)

    fun read(ctx: Context): Lecture {
        if (!trusted(ctx, MONEYPILOT_PACKAGE)) return Lecture(null, "absent")
        val depuis = LocalDate.now().minusMonths(13).withDayOfMonth(1)
        return runCatching {
            ctx.contentResolver.query(Uri.parse("content://$MONEYPILOT_AUTHORITY/banque?depuis=$depuis"), null, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use Lecture(null, "absent")
                val etat = c.getColumnIndex("etat").takeIf { it >= 0 }?.let { c.getString(it) } ?: "ok"
                Lecture(c.getString(0)?.let(::parseBanque), etat)
            } ?: Lecture(null, "absent")
        }.getOrDefault(Lecture(null, "absent"))
    }

    // ---------- Ce qu'Étal en tire ----------

    data class Bilan(
        /** Virements arrivés en banque ce mois-ci, par plateforme. */
        val encaisseMois: Map<String, Long>,
        /** Ventes (net de frais) pas encore virées sur un compte, par plateforme : porte-monnaie, ou dépensé sur la plateforme. */
        val pasEncoreVire: Map<String, Long>,
        /** Paiements bancaires classés en achats pour la revente sans commande ni fourniture correspondante dans Étal. */
        val sansCommande: List<Achat>,
        /** Commandes dont le montant débité diffère (change, frais) : commande, montant débité. */
        val ecarts: List<Pair<PurchaseOrder, Long>>,
    ) {
        /**
         * Écarts qui méritent une action : au moins 1 € et 3 % de la commande. Le change et les frais bancaires d'une
         * commande en dollars font quelques dizaines de centimes (relevé du 6 décembre : 34,03 € dans Étal, 33,49 €
         * débités) : montrés dans le détail, pas dans « À faire ».
         */
        val notables: List<Pair<PurchaseOrder, Long>>
            get() = ecarts.filter { (o, debit) -> kotlin.math.abs(debit - o.totalCents).let { it >= 100 && it * 100 >= 3 * o.totalCents } }

        /** Retire les paiements que l'utilisateur a désignés comme n'étant pas du stock : un choix, un paiement. */
        fun without(notStock: List<String>): Bilan {
            val left = notStock.toMutableList()
            return copy(sansCommande = sansCommande.filterNot { left.remove(it.key) })
        }
    }

    fun bilan(b: Banque, sales: List<Sale>, orders: List<PurchaseOrder>, supplies: List<Supply>, today: LocalDate,
              zone: ZoneId = ZoneId.systemDefault()): Bilan {
        val mois = b.versements.filter { it.date.year == today.year && it.date.monthValue == today.monthValue }
            .groupBy { it.plateforme }.mapValues { (_, l) -> l.sumOf { it.montant } }
        // Sur la période couverte par MoneyPilot : ventes nettes de chaque plateforme moins ses virements reçus.
        val paid = b.versements.groupBy { it.plateforme }.mapValues { (_, l) -> l.sumOf { it.montant } }
        val pending = sales.filter { it.counted && it.dateKnown && !day(it.soldAt, zone).isBefore(b.depuis) &&
            (it.platform in paid.keys || it.platform in ONLINE) }
            .groupBy { it.platform }
            .mapValues { (p, l) -> l.sumOf { it.salePriceCents - it.feesCents } - (paid[p] ?: 0) }
            .filterValues { it > 0 }
        // Rapprochement : du jour de la commande à 7 jours après, montant à 25 % près.
        data class Rec(val date: LocalDate, val amount: Long, val order: PurchaseOrder?)
        val recs = orders.map { Rec(day(it.orderedAt, zone), it.totalCents, it) } + supplies.map { Rec(day(it.boughtAt, zone), it.amountCents, null) }
        val left = b.achats.toMutableList()
        val ecarts = ArrayList<Pair<PurchaseOrder, Long>>()
        recs.sortedBy { it.date }.forEach { r ->
            val m = left.filter { a -> ChronoUnit.DAYS.between(r.date, a.date) in -1..7 && kotlin.math.abs(a.montant - r.amount) * 4 <= r.amount }
                .minByOrNull { kotlin.math.abs(it.montant - r.amount) } ?: return@forEach
            left.remove(m)
            if (r.order != null && kotlin.math.abs(m.montant - r.amount) >= 25) ecarts += r.order to m.montant
        }
        return Bilan(mois, pending, left.sortedByDescending { it.date }, ecarts)
    }
}

/**
 * Document « activite » pour MoneyPilot, en lecture seule, réservé à MoneyPilot (paquet et certificat vérifiés).
 * URI : content://fr.vintedassistant.mobile.echange/activite
 */
class EchangeProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val ctx = context ?: return null
        if (!MoneyPilotExchange.trusted(ctx, callingPackage)) throw SecurityException("Réservé à MoneyPilot")
        if (uri.lastPathSegment != "activite") return null
        val c = (ctx.applicationContext as VintedBoostApp).container
        val json = runBlocking {
            MoneyPilotExchange.activite(
                c.articleRepository.sales.first(), c.purchaseRepository.orders.first(), c.supplies.items.first(),
                c.articleRepository.articles.first(), OffsetDateTime.now().withNano(0).toString(),
            ).toString()
        }
        return MatrixCursor(arrayOf("json")).apply { addRow(arrayOf(json)) }
    }

    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Lecture seule")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Lecture seule")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Lecture seule")
}
