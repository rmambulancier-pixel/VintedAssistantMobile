package fr.vintedassistant.mobile.data.muse

import android.content.Context
import fr.vintedassistant.mobile.VintedBoostApp
import fr.vintedassistant.mobile.domain.MuseHttp
import fr.vintedassistant.mobile.domain.StockLedger
import fr.vintedassistant.mobile.ui.screens.appVersion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Executors

/**
 * Accès direct de Muse par Tailscale : petit serveur HTTP qui n'écoute que sur l'adresse Tailscale du téléphone
 * (100.x.y.z), jamais sur le Wi-Fi ou le réseau mobile. Jeton obligatoire, journal de chaque accès.
 *
 * Lecture : fiches, stock, ventes, achats fournisseur, annonces, fournitures, événements.
 * Écriture : une seule porte, `POST /modifications` (CSV au format de modifications-muse.csv). Les règles de l'import
 * s'appliquent (rien de supprimé, pas de prix changé sur un article vendu, tout ou rien) et rien n'est appliqué sans
 * confirmation sur le téléphone : la proposition attend dans Réglages, avec une notification.
 *
 * Ne tourne que pendant que l'application tourne : Android peut l'arrêter en arrière-plan. Si Tailscale se coupe,
 * le serveur attend l'adresse et se relance seul.
 */
class MuseServer(private val app: VintedBoostApp) {
    private val link get() = app.container.muse
    private val importer get() = app.container.museImporter
    private val log = File(MuseLink.dir(app), "acces.jsonl")
    private val throttle = MuseHttp.Throttle()
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var running = false
    @Volatile private var generation = 0
    private var loop: Thread? = null
    private val pool = Executors.newFixedThreadPool(2)

    @Synchronized fun start() {
        if (running) return
        running = true
        val gen = ++generation
        loop = Thread({ run(gen) }, "muse-serveur").apply { isDaemon = true; start() }
    }

    @Synchronized fun stop() {
        running = false
        generation++   // l'ancienne boucle s'arrête même si start() suit aussitôt
        runCatching { socket?.close() }
        loop?.interrupt()
        link.setServer(false, "Arrêté.")
    }

    /** Relance après un changement de port ou de jeton. */
    fun restart() { stop(); if (link.serverEnabled) start() }

    private fun run(gen: Int) {
        var waitingLogged = false
        fun mine() = running && gen == generation
        while (mine()) {
            val address = tailscale()
            if (address == null) {
                if (!waitingLogged) link.setServer(false, "En attente de Tailscale (pas d'adresse 100.x sur ce téléphone).")
                waitingLogged = true
                sleep(15_000); continue
            }
            waitingLogged = false
            try {
                ServerSocket().use { server ->
                    server.reuseAddress = true
                    server.bind(java.net.InetSocketAddress(address, link.port), 8)
                    socket = server
                    link.setServer(true, "À l'écoute sur http://${address.hostAddress}:${link.port}")
                    server.soTimeout = 30_000
                    while (mine()) {
                        val client = try { server.accept() } catch (e: java.net.SocketTimeoutException) {
                            if (tailscale() != address) break else continue
                        }
                        pool.execute { serve(client) }
                    }
                }
            } catch (e: SocketException) {
                if (mine()) { link.setServer(false, "Coupure (${e.message}) ; nouvel essai dans 15 s."); sleep(15_000) }
            } catch (e: Exception) {
                if (mine()) { link.setServer(false, "Erreur (${e.javaClass.simpleName}) ; nouvel essai dans 15 s."); sleep(15_000) }
            }
        }
    }

    private fun sleep(ms: Long) = try { Thread.sleep(ms) } catch (e: InterruptedException) { }

    private fun tailscale(): InetAddress? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp }.flatMap { it.inetAddresses.toList() }
            .firstOrNull { MuseHttp.tailscaleAddress(listOf(it.address)) != null }
    }.getOrNull()

    private fun serve(client: Socket) {
        val ip = client.inetAddress?.hostAddress.orEmpty()
        val now = System.currentTimeMillis()
        client.use { s ->
            s.soTimeout = 15_000
            val resp = try {
                val req = MuseHttp.read(s.getInputStream())
                when {
                    throttle.blocked(ip, now) -> MuseHttp.error(429, "Trop d'essais de jeton ; réessaie dans une minute.")
                    !MuseHttp.authorized(req, link.token()) -> {
                        throttle.fail(ip, now)
                        link.setClient(false, "${MuseHttp.refusal(req, link.token())}, depuis $ip", now)
                        MuseHttp.error(401, "Jeton manquant ou faux.")
                    }
                    else -> route(req, ip).also { link.setClient(it.code < 400, "${req.method} ${req.path} → ${it.code} depuis $ip", now) }
                }.also { record(now, ip, req.method, req.path, it.code) }
            } catch (e: MuseHttp.BadRequest) {
                record(now, ip, "?", "?", e.code)
                MuseHttp.error(e.code, e.message ?: "Requête illisible")
            } catch (e: Exception) {
                record(now, ip, "?", "?", 500)
                MuseHttp.error(500, e.javaClass.simpleName)
            }
            runCatching { MuseHttp.write(s.getOutputStream(), resp) }
        }
    }

    private fun route(req: MuseHttp.Request, ip: String): MuseHttp.Response = runBlocking {
        val c = app.container
        fun ok(v: Any) = MuseHttp.Response(200, if (v is JSONArray) v.toString() else v.toString())
        when (req.method to req.path.trimEnd('/')) {
            "GET" to "", "GET" to "/etat" -> ok(JSONObject().put("app", "Étal").put("version", appVersion(app)).put("format", 3)
                .put("lecture", JSONArray(listOf("/fiches", "/stock", "/ventes", "/achats", "/annonces", "/fournitures", "/evenements", "/modifications")))
                .put("ecriture", JSONArray(listOf("POST /modifications (CSV modifications-muse.csv, confirmation sur le téléphone)"))))
            "GET" to "/fiches" -> ok(payload().getJSONArray("articles"))
            "GET" to "/ventes" -> ok(payload().getJSONArray("sales"))
            "GET" to "/achats" -> ok(payload().getJSONArray("purchaseOrders"))
            "GET" to "/annonces" -> ok(payload().getJSONArray("listings"))
            "GET" to "/fournitures" -> ok(payload().getJSONArray("supplies"))
            "GET" to "/evenements" -> MuseHttp.Response(200, File(MuseLink.dir(app), "evenements.json").takeIf { it.exists() }?.readText() ?: "{\"events\":[]}")
            "GET" to "/stock" -> ok(stock())
            "GET" to "/modifications" -> ok(JSONObject()
                .put("enAttente", JSONArray().apply { importer.proposals.value.forEach { put(JSONObject().put("id", it.id).put("recueLe", it.receivedAt)) } })
                .put("appliquees", JSONArray().apply {
                    importer.journal.value.take(20).forEach { i ->
                        put(JSONObject().put("id", i.id).put("le", i.at).put("source", i.source).put("fiches", i.entries.size)
                            .put("annulees", i.entries.count { it.undoneAt != null }))
                    }
                }))
            "POST" to "/modifications" -> {
                val plan = importer.plan(req.body)
                if (!plan.accepted) {
                    MuseHttp.Response(422, JSONObject().put("erreur", "Rien n'est gardé : corrige ces lignes et renvoie le fichier entier.")
                        .put("problemes", JSONArray().apply { plan.problems.forEach { put(JSONObject().put("ligne", it.line).put("message", it.message)) } })
                        .put("modifications", plan.lines.size).toString())
                } else {
                    val p = importer.propose(req.body, "Muse ($ip)")
                    MuseNotice.proposal(app, plan.lines.size)
                    MuseHttp.Response(202, JSONObject().put("id", p.id).put("fiches", plan.lines.size)
                        .put("etat", "En attente de confirmation sur le téléphone.").toString())
                }
            }
            else -> if (req.path.trimEnd('/') in PATHS) MuseHttp.error(405, "Méthode non permise.") else MuseHttp.error(404, "Adresse inconnue.")
        }
    }

    private suspend fun payload(): JSONObject = app.container.dataExport.payload(appVersion(app)).first

    private suspend fun stock(): JSONArray {
        val c = app.container
        val articles = c.articleRepository.articles.first()
        val overview = StockLedger.build(c.purchaseRepository.orders.first(), articles)
        return JSONArray().apply {
            overview.products.forEach { p ->
                put(JSONObject().put("produit", p.name).put("achetes", p.bought).put("nonMisEnVente", p.notListed).put("enLivraison", p.inTransit)
                    .put("brouillons", p.drafts).put("enVente", p.forSale).put("vendus", p.sold).put("retires", p.withdrawn)
                    .put("sku", p.lots.firstOrNull { it.sku.isNotBlank() }?.sku.orEmpty())
                    .put("coutUnitaireCents", p.lots.lastOrNull()?.landedUnitCents ?: JSONObject.NULL)
                    .put("fiches", JSONArray().apply {
                        p.articles.filter { it.status.inStock }.forEach { a -> put(JSONObject().put("id", a.id).put("prixCents", a.priceCents).put("statut", a.status.name)) }
                    }))
            }
            overview.unlinked.filter { it.status.inStock }.forEach { a ->
                put(JSONObject().put("produit", a.title).put("achetes", JSONObject.NULL).put("enVente", 1)
                    .put("fiches", JSONArray().put(JSONObject().put("id", a.id).put("prixCents", a.priceCents).put("statut", a.status.name))))
            }
        }
    }

    private fun record(at: Long, ip: String, method: String, path: String, code: Int) = synchronized(log) {
        runCatching {
            log.appendText(JSONObject().put("at", at).put("ip", ip).put("method", method).put("path", path).put("code", code).toString() + "\n")
            if (log.length() > 256 * 1024) log.writeText(log.readLines().takeLast(1000).joinToString("\n", postfix = "\n"))
        }
    }

    /** Dernières lignes du journal d'accès, la plus récente d'abord. */
    fun accessLog(limit: Int = 50): List<JSONObject> = synchronized(log) {
        if (!log.exists()) emptyList() else log.readLines().takeLast(limit).reversed().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
    }

    fun address(): String? = tailscale()?.hostAddress

    companion object {
        private val PATHS = setOf("", "/etat", "/fiches", "/ventes", "/achats", "/annonces", "/fournitures", "/evenements", "/stock", "/modifications")
    }
}

/** Notification « Muse propose des modifications ». */
object MuseNotice {
    fun proposal(context: Context, count: Int) {
        fr.vintedassistant.mobile.reminders.ShippingReminder.notifyLines(
            context, "Muse propose des modifications",
            listOf("$count fiche(s) à vérifier. Ouvre Réglages › Mes données › Muse pour voir et confirmer."), 1450,
        )
    }
}
