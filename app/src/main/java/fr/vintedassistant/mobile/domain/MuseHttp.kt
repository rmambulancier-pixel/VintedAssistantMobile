package fr.vintedassistant.mobile.domain

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * HTTP minimal du serveur de Muse (réseau Tailscale seulement) : lecture d'une requête, contrôle du jeton,
 * réponse. Volontairement réduit : une requête par connexion, corps limité, pas de redirection ni de cookie.
 */
object MuseHttp {
    const val MAX_HEADER = 16 * 1024
    const val MAX_BODY = 2 * 1024 * 1024

    data class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: String)
    data class Response(val code: Int, val body: String, val type: String = "application/json; charset=utf-8")

    class BadRequest(message: String, val code: Int = 400) : Exception(message)

    fun read(input: InputStream): Request {
        val head = StringBuilder()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw BadRequest("Connexion fermée")
            head.append(b.toChar())
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (head.length > MAX_HEADER) throw BadRequest("En-têtes trop longs", 431)
        }
        val lines = head.toString().split("\r\n").filter { it.isNotEmpty() }
        val first = lines.firstOrNull()?.split(' ') ?: throw BadRequest("Requête vide")
        if (first.size < 3) throw BadRequest("Ligne de requête illisible")
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':'); if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }.toMap()
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MAX_BODY) throw BadRequest("Corps trop long", 413)
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) throw BadRequest("Corps incomplet")
            read += n
        }
        val target = first[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.contains('=') }.associate {
            java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        return Request(first[0].uppercase(), path, query, headers, String(body, Charsets.UTF_8))
    }

    /**
     * Jeton reçu : `Authorization: Bearer …` (ou `Token …`, ou la valeur seule), en-têtes `X-Jeton`, `X-Token`,
     * `X-Api-Key`, ou paramètre `?jeton=` / `?token=`. Espaces et guillemets autour sont ignorés.
     */
    fun tokenOf(req: Request): String? {
        req.headers["authorization"]?.trim()?.takeIf { it.isNotEmpty() }?.let { v ->
            val i = v.indexOf(' ')
            val scheme = if (i > 0) v.substring(0, i) else ""
            return clean(if (scheme.equals("bearer", true) || scheme.equals("token", true)) v.substring(i + 1) else v)
        }
        (req.headers["x-jeton"] ?: req.headers["x-token"] ?: req.headers["x-api-key"])?.let { return clean(it) }
        (req.query["jeton"] ?: req.query["token"])?.let { return clean(it) }
        return null
    }

    private fun clean(s: String) = s.trim().trim('"', '\'', '<', '>').trim()

    /** Jeton comparé en temps constant. */
    fun authorized(req: Request, token: String): Boolean {
        val given = tokenOf(req) ?: return false
        if (token.isEmpty()) return false
        return MessageDigest.isEqual(given.toByteArray(), token.toByteArray())
    }

    /** Raison d'un refus, sans rien révéler du jeton attendu. */
    fun refusal(req: Request, token: String): String {
        val given = tokenOf(req) ?: return "aucun jeton reçu (en-tête attendu : Authorization: Bearer <jeton>)"
        return if (given.length != token.length) "jeton différent (${given.length} caractères reçus, ${token.length} attendus)"
        else "jeton différent (même longueur : ancien jeton ?)"
    }

    fun write(out: OutputStream, r: Response) {
        val bytes = r.body.toByteArray(Charsets.UTF_8)
        val reason = when (r.code) {
            200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 413 -> "Payload Too Large"; 422 -> "Unprocessable Entity"; 429 -> "Too Many Requests"
            else -> "Error"
        }
        out.write(("HTTP/1.1 ${r.code} $reason\r\nContent-Type: ${r.type}\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    fun error(code: Int, message: String) = Response(code, org.json.JSONObject().put("erreur", message).toString())

    /** Adresse Tailscale (100.64.0.0/10) parmi les adresses de l'appareil, null si Tailscale n'est pas connecté. */
    fun tailscaleAddress(addresses: List<ByteArray>): ByteArray? =
        addresses.firstOrNull { it.size == 4 && (it[0].toInt() and 0xFF) == 100 && (it[1].toInt() and 0xC0) == 64 }

    /** Limite les essais de jeton faux : au plus [max] par fenêtre de [windowMs] et par adresse. */
    class Throttle(private val max: Int = 5, private val windowMs: Long = 60_000) {
        private val failures = HashMap<String, MutableList<Long>>()
        @Synchronized fun blocked(ip: String, now: Long): Boolean = failures[ip]?.also { l -> l.removeAll { now - it > windowMs } }?.size ?: 0 >= max
        @Synchronized fun fail(ip: String, now: Long) { failures.getOrPut(ip) { mutableListOf() } += now }
    }
}
