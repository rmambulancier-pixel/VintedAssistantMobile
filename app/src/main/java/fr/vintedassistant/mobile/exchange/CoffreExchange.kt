package fr.vintedassistant.mobile.exchange

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONObject

/**
 * Coffre dit si un justificatif existe pour une commande fournisseur, sur ce téléphone seulement. Étal n'envoie que la
 * référence de la commande et ne reçoit que oui ou non : aucun document, aucun titre. Rien n'est enregistré.
 * Contrat côté Étal : docs/echange-coffre.md. Lecture à faire hors du fil principal (Coffre fermé met plusieurs
 * secondes à répondre).
 */
object CoffreExchange {
    const val COFFRE_PACKAGE = "fr.coffre.app"
    const val COFFRE_AUTHORITY = "fr.coffre.app.echange"
    const val COFFRE_CERT_SHA256 = "2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F"
    private const val MIN_REF = 6

    /** [found] : références qui ont un justificatif. [cut] : Coffre refuse, le lien Étal y est coupé. */
    data class Answer(val found: Set<String> = emptySet(), val cut: Boolean = false)

    /** Référence du fournisseur, au moins six caractères dont un chiffre ; jamais celles qu'Étal invente (MANUEL-…). */
    fun askable(ref: String): Boolean =
        ref.trim().let { it.length >= MIN_REF && it.any(Char::isDigit) && !it.startsWith("MANUEL", ignoreCase = true) }

    /** Vrai seulement pour une réponse bien formée, sur la référence demandée. */
    fun parse(json: String?, ref: String): Boolean = runCatching {
        val o = JSONObject(json.orEmpty())
        o.optInt("version") == 1 && o.optString("ref") == ref && o.optBoolean("trouve") && o.optInt("nombre", 1) > 0
    }.getOrDefault(false)

    private fun trusted(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        val digest = COFFRE_CERT_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val pm = ctx.packageManager
        return runCatching {
            pm.hasSigningCertificate(COFFRE_PACKAGE, digest, PackageManager.CERT_INPUT_SHA256) &&
                pm.resolveContentProvider(COFFRE_AUTHORITY, 0)?.packageName == COFFRE_PACKAGE
        }.getOrDefault(false)
    }

    /** Coffre absent, trop ancien ou signé par une autre clé : aucune question posée, rien à afficher. */
    fun ask(ctx: Context, refs: Collection<String>): Answer {
        val list = refs.filter(::askable)
        return if (list.isEmpty() || !trusted(ctx)) Answer() else query(ctx.contentResolver, list)
    }

    internal fun query(resolver: ContentResolver, refs: Collection<String>): Answer {
        val found = mutableSetOf<String>()
        for (ref in refs.filter(::askable).distinct()) {
            val asked = ref.trim()
            val uri = Uri.Builder().scheme("content").authority(COFFRE_AUTHORITY).appendPath("justificatif").appendQueryParameter("ref", asked).build()
            val json = try {
                // Pas de curseur : Coffre ne répond pas, inutile d'insister pour les autres commandes.
                val cursor = resolver.query(uri, null, null, null, null) ?: break
                cursor.use { c -> c.getColumnIndex("json").takeIf { it >= 0 && c.moveToFirst() }?.let(c::getString) }
            } catch (e: SecurityException) {
                return Answer(cut = true)
            } catch (e: Exception) {
                null
            }
            if (parse(json, asked)) found += ref
        }
        return Answer(found)
    }
}
