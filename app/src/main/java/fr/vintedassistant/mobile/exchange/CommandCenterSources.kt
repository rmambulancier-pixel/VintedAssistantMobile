package fr.vintedassistant.mobile.exchange

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import fr.vintedassistant.mobile.domain.CommandCenter
import fr.vintedassistant.mobile.domain.CommandCenter.App

/**
 * Centre de commandement (Coffre#26) : lecture locale des lignes publiées par MesHeures, MoneyPilot et Coffre.
 * URI : content://<paquet>.resume/ligne (contrat dans docs/centre-commandement.md). Rien ne passe par internet.
 *
 * Avant de lire, Étal vérifie que le fournisseur appartient bien au paquet attendu, et, quand l'empreinte de son
 * certificat est connue (Coffre, MoneyPilot), que l'application est signée par elle. La clé de MesHeures est privée et
 * son empreinte n'est pas dans le dépôt : seul le paquet propriétaire est vérifié. Dans l'autre sens, chaque source
 * vérifie qu'Étal est l'appelant.
 */
object CommandCenterSources {
    /** Empreintes SHA-256 des certificats de signature connus. */
    private val CERTS = mapOf(
        App.MONEYPILOT to MoneyPilotExchange.MONEYPILOT_CERT_SHA256,
        App.COFFRE to "2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F",
    )

    fun authority(app: App) = "${app.pkg}.resume"

    private fun trusted(ctx: Context, app: App): Boolean {
        val owner = runCatching { ctx.packageManager.resolveContentProvider(authority(app), 0)?.packageName }.getOrNull()
        if (owner != app.pkg) return false
        val cert = CERTS[app] ?: return true
        if (Build.VERSION.SDK_INT < 28) return false
        val digest = cert.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        return runCatching { ctx.packageManager.hasSigningCertificate(app.pkg, digest, PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
    }

    private const val PREFS = "centre_lignes"

    /** Dernière lecture ratée, par application : « HH:mm · raison », vide si la dernière lecture a réussi. */
    fun lastFailure(ctx: Context, app: App): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("${app.name}.echec", "").orEmpty()

    /**
     * Ligne publiée par [app], ou null (pas de fournisseur, signature inattendue, refus, document illisible).
     * Une lecture ratée ne fait plus disparaître une ligne : la dernière ligne lue avec succès le même jour est
     * reprise (constaté le 18 déc. : la ligne Coffre « J-4 » a disparu une minute après s'être affichée). La raison de
     * l'échec est notée et visible dans Réglages › Diagnostic. Une ligne vide publiée (« rien à signaler ») n'est pas un
     * échec : elle remplace la précédente.
     */
    fun read(ctx: Context, app: App): CommandCenter.Reading? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val (doc, why) = fetch(ctx, app)
        val now = System.currentTimeMillis()
        val parsed = doc?.let { CommandCenter.parse(it) }
        if (parsed != null) {
            prefs.edit().putString("${app.name}.doc", doc).putLong("${app.name}.le", now).putString("${app.name}.echec", "").apply()
            return parsed
        }
        val reason = why ?: "document illisible"
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE).format(java.util.Date(now))
        prefs.edit().putString("${app.name}.echec", "$time · $reason").apply()
        val at = prefs.getLong("${app.name}.le", 0L)
        val sameDay = at > 0 && java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() ==
            java.time.LocalDate.now()
        return if (sameDay) prefs.getString("${app.name}.doc", null)?.let { CommandCenter.parse(it) } else null
    }

    /** Document brut publié par [app] et, s'il manque, la raison. */
    private fun fetch(ctx: Context, app: App): Pair<String?, String?> {
        val owner = runCatching { ctx.packageManager.resolveContentProvider(authority(app), 0)?.packageName }.getOrNull()
        if (owner == null) return null to "fournisseur introuvable"
        if (!trusted(ctx, app)) return null to "signature ou paquet inattendu"
        return try {
            val c = ctx.contentResolver.query(Uri.parse("content://${authority(app)}/ligne"), null, null, null, null)
                ?: return null to "aucune réponse"
            c.use { if (it.moveToFirst()) it.getString(0) to null else null to "réponse vide" }
        } catch (e: SecurityException) {
            null to "accès refusé"
        } catch (e: Exception) {
            null to (e.javaClass.simpleName + (e.message?.let { " : ${it.take(80)}" } ?: ""))
        }
    }
}
