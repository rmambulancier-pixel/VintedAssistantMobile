package fr.vintedassistant.mobile.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import fr.vintedassistant.mobile.domain.ErrorLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Suivi des erreurs, dans un fichier privé (une ligne JSON par entrée, 500 au plus), hors de la base Room et hors du
 * conteneur de l'appli : une erreur doit pouvoir être notée même si la base ou le démarrage pose problème.
 * Une seule instance pour toute l'appli ([get]).
 */
class ErrorStore private constructor(private val context: Context) {
    private val file = File(context.filesDir, "errors.jsonl")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _entries = MutableStateFlow(readAll())
    val entries: StateFlow<List<ErrorLog.Entry>> = _entries

    val version: String = try {
        @Suppress("DEPRECATION")
        val p = context.packageManager.getPackageInfo(context.packageName, 0)
        "${p.versionName} (${if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()})"
    } catch (e: Exception) { "?" }

    private fun readAll(): List<ErrorLog.Entry> = try {
        if (!file.exists()) emptyList()
        else file.readLines().mapNotNull { runCatching { ErrorLog.Entry.fromJson(JSONObject(it)) }.getOrNull() }
    } catch (e: Exception) { emptyList() }

    /** Note une entrée, sans jamais lever d'erreur. */
    fun record(source: ErrorLog.Source, message: String, error: Throwable? = null, where: String = "", detail: String = "") {
        val entry = ErrorLog.Entry(
            at = System.currentTimeMillis(), source = source, version = version + deviceState(),
            message = (error?.let { message + " · " + ErrorLog.headline(it) } ?: message).take(500),
            detail = (listOfNotNull(detail.takeIf { it.isNotBlank() }, error?.let { ErrorLog.stack(it) }).joinToString("\n\n")).take(60_000),
            where = where.take(120),
        )
        scope.launch { write(entry) }
    }

    /** Batterie et veille au moment de l'erreur (dossier : `batteryPercent`, `isDeviceIdle`). */
    private fun deviceState(): String = runCatching {
        val bm = context.getSystemService(android.os.BatteryManager::class.java)
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        " · batterie ${bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)} %" +
            (if (pm.isDeviceIdleMode) " · veille" else "") + (if (pm.isPowerSaveMode) " · économie d'énergie" else "")
    }.getOrDefault("")

    /** Pendant un plantage : écrit tout de suite, sur le fil qui plante. */
    fun recordNow(entry: ErrorLog.Entry) {
        try { write(entry) } catch (e: Throwable) { /* rien à faire */ }
    }

    @Synchronized
    private fun write(entry: ErrorLog.Entry) {
        try {
            val list = (_entries.value + entry).takeLast(MAX)
            if (list.size <= _entries.value.size) file.writeText(list.joinToString("\n", postfix = "\n") { it.toJson().toString() })
            else file.appendText(entry.toJson().toString() + "\n")
            _entries.value = list
        } catch (e: Exception) { /* suivi indisponible : on continue sans lui */ }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        synchronized(this@ErrorStore) { file.delete(); _entries.value = emptyList() }
    }

    /**
     * Arrêts de l'appli connus d'Android depuis le dernier passage (Android 11 et plus) : gel (ANR, avec la trace du
     * fil principal), plantage natif, échec au démarrage, ressources excessives, arrêt par le système faute de mémoire
     * pendant l'utilisation. Les plantages Java sont déjà notés par le gestionnaire de plantage.
     */
    fun importExitReasons() {
        if (Build.VERSION.SDK_INT < 30) return
        scope.launch {
            try {
                val prefs = context.getSharedPreferences("error_store", Context.MODE_PRIVATE)
                val since = prefs.getLong("exit_seen", 0L)
                val am = context.getSystemService(ActivityManager::class.java) ?: return@launch
                val infos = am.getHistoricalProcessExitReasons(context.packageName, 0, 15)
                var newest = since
                infos.filter { it.timestamp > since }.sortedBy { it.timestamp }.forEach { info ->
                    newest = maxOf(newest, info.timestamp)
                    val label = when (info.reason) {
                        ApplicationExitInfo.REASON_ANR -> "Gel de l'appli (ANR)"
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Plantage natif"
                        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Échec au démarrage"
                        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Arrêtée pour usage excessif"
                        ApplicationExitInfo.REASON_LOW_MEMORY ->
                            if (info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "Arrêtée faute de mémoire pendant l'utilisation" else null
                        else -> null
                    } ?: return@forEach
                    val trace = if (info.reason == ApplicationExitInfo.REASON_ANR) {
                        runCatching { info.traceInputStream?.bufferedReader()?.useLines { it.take(120).joinToString("\n") } }.getOrNull().orEmpty()
                    } else ""
                    write(
                        ErrorLog.Entry(
                            at = info.timestamp, source = ErrorLog.Source.EXIT, version = version,
                            message = label + (info.description?.let { " · ${it.take(200)}" } ?: ""),
                            detail = "état : ${info.status}, importance : ${info.importance}, mémoire : ${info.pss / 1024} Mo\n$trace".take(60_000),
                        ),
                    )
                }
                prefs.edit().putLong("exit_seen", newest).apply()
            } catch (e: Exception) { /* pas d'historique disponible */ }
        }
    }

    fun json(): String = JSONObject()
        .put("format", "etal-erreurs").put("version", 1)
        .put("entries", JSONArray().apply { _entries.value.forEach { put(it.toJson()) } })
        .toString(2)

    /**
     * Rapport à envoyer : `resume.txt` lisible, `erreurs.json` complet, `appareil.txt`, et le journal de Vinted
     * intégré s'il existe.
     */
    suspend fun export(device: String, incidentsJson: String?, extras: Map<String, String> = emptyMap(), now: Long = System.currentTimeMillis()): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.FRANCE).format(Date(now))
        val out = File(dir, "etal-suivi-erreurs-$stamp.zip")
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, text: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            put("resume.txt", ErrorLog.summary(_entries.value, now, version, device))
            put("erreurs.json", json())
            put("appareil.txt", device)
            incidentsJson?.let { put("journal-vinted-integre.json", it) }
            extras.forEach { (name, text) -> put(name, text) }
        }
        out
    }

    companion object {
        const val MAX = 500

        @Volatile private var instance: ErrorStore? = null

        fun get(context: Context): ErrorStore =
            instance ?: synchronized(this) { instance ?: ErrorStore(context.applicationContext).also { instance = it } }

        /** Raccourci pour noter une erreur depuis n'importe où. */
        fun record(context: Context, source: ErrorLog.Source, message: String, error: Throwable? = null, where: String = "") =
            runCatching { get(context).record(source, message, error, where) }
    }
}
