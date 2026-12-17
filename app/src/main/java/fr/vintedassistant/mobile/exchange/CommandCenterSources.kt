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

    /** Ligne publiée par [app], ou null (pas de fournisseur, signature inattendue, refus, document illisible). */
    fun read(ctx: Context, app: App): CommandCenter.Reading? {
        if (!trusted(ctx, app)) return null
        return runCatching {
            ctx.contentResolver.query(Uri.parse("content://${authority(app)}/ligne"), null, null, null, null)?.use { c ->
                if (c.moveToFirst()) CommandCenter.parse(c.getString(0)) else null
            }
        }.getOrNull()
    }
}
