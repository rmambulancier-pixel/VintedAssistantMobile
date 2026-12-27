package fr.vintedassistant.mobile.scheduler

import android.content.Context
import fr.vintedassistant.mobile.data.local.SchedulerStateDao
import fr.vintedassistant.mobile.data.local.SchedulerStateEntity
import fr.vintedassistant.mobile.domain.HumanScheduler
import fr.vintedassistant.mobile.domain.HumanScheduler.Action
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalTime
import kotlin.random.Random

/**
 * Cadencement réel des tâches d'Étal ([HumanScheduler] + table `scheduler_state`) : réglages (fichier privé), décisions,
 * succès et échecs, journal des décisions (300 dernières) pour mesurer taux d'exécution, attentes et dispersion.
 */
class Pacer(context: Context, private val dao: SchedulerStateDao) {
    private val dir = context.filesDir
    private val configFile = File(dir, "scheduler-config.json")
    private val logFile = File(dir, "scheduler-log.jsonl")
    private val lock = Mutex()
    private val random = Random.Default

    var config: HumanScheduler.Config = load()
        private set

    private fun load(): HumanScheduler.Config = runCatching {
        if (!configFile.exists()) return HumanScheduler.Config()
        val o = JSONObject(configFile.readText())
        val d = HumanScheduler.Config()
        fun map(key: String, def: Map<Action, Int>) = o.optJSONObject(key)?.let { m ->
            Action.entries.associateWith { m.optInt(it.name, def[it] ?: 0) }
        } ?: def
        d.copy(
            windows = HumanScheduler.Window.parseList(o.optString("windows")) ?: d.windows,
            jitterPct = o.optInt("jitterPct", d.jitterPct),
            longPausePct = o.optInt("longPausePct", d.longPausePct),
            longPauseMinSec = o.optInt("longPauseMinSec", d.longPauseMinSec),
            longPauseMaxSec = o.optInt("longPauseMaxSec", d.longPauseMaxSec),
            baseDelaySec = map("baseDelaySec", d.baseDelaySec),
            dailyCap = map("dailyCap", d.dailyCap),
            backoffMinSec = o.optInt("backoffMinSec", d.backoffMinSec),
            backoffMaxSec = o.optInt("backoffMaxSec", d.backoffMaxSec),
        )
    }.getOrDefault(HumanScheduler.Config())

    fun save(c: HumanScheduler.Config) {
        config = c
        runCatching { configFile.writeText(toJson(c).toString(2)) }
    }

    fun toJson(c: HumanScheduler.Config): JSONObject = JSONObject()
        .put("windows", c.windows.joinToString(", "))
        .put("jitterPct", c.jitterPct).put("longPausePct", c.longPausePct)
        .put("longPauseMinSec", c.longPauseMinSec).put("longPauseMaxSec", c.longPauseMaxSec)
        .put("baseDelaySec", JSONObject().apply { c.baseDelaySec.forEach { (k, v) -> put(k.name, v) } })
        .put("dailyCap", JSONObject().apply { c.dailyCap.forEach { (k, v) -> put(k.name, v) } })
        .put("backoffMinSec", c.backoffMinSec).put("backoffMaxSec", c.backoffMaxSec).put("backoffJitterPct", c.backoffJitterPct)

    private suspend fun state(a: Action, now: Long): HumanScheduler.State {
        val e = dao.get(a.name)
        val s = e?.let { HumanScheduler.State(a, it.dayKey, it.executedCount, it.consecutiveFailures, it.backoffUntilEpochMs, it.lastExecutionEpochMs) }
            ?: HumanScheduler.State(a, HumanScheduler.dayKey(now, config.zone))
        return HumanScheduler.roll(s, now, config.zone)
    }

    private suspend fun store(s: HumanScheduler.State) =
        dao.put(SchedulerStateEntity(s.action.name, s.dayKey, s.executedCount, s.consecutiveFailures, s.backoffUntil, s.lastExecution))

    private fun log(o: JSONObject) {
        runCatching {
            logFile.appendText(o.toString() + "\n")
            if (logFile.length() > 120_000) logFile.writeText(logFile.readLines().takeLast(300).joinToString("\n", postfix = "\n"))
        }
    }

    /** Décision pour une action maintenant ; notée dans le journal. */
    suspend fun decide(a: Action, now: Long = System.currentTimeMillis()): HumanScheduler.Decision = lock.withLock {
        val d = HumanScheduler.decide(config, state(a, now), now, random)
        log(JSONObject().put("t", now).put("action", a.name).put("decision", when (d) {
            is HumanScheduler.Decision.Go -> JSONObject().put("go", d.delayMs).put("long", d.longPause)
            is HumanScheduler.Decision.Wait -> JSONObject().put("wait", d.untilMs - now).put("reason", d.reason.name)
        }))
        d
    }

    /** Moment du prochain passage d'une file d'actions, après ceux déjà [planned]. */
    suspend fun nextSlot(a: Action, planned: List<Long>, now: Long = System.currentTimeMillis()): Long =
        lock.withLock { HumanScheduler.nextSlot(config, state(a, now), planned, now, random) }

    /** Attente en cours (plage, plafond, pause après erreur) sans rien noter au journal ; null : action permise. */
    suspend fun peek(a: Action, now: Long = System.currentTimeMillis()): HumanScheduler.Decision.Wait? =
        lock.withLock { HumanScheduler.decide(config, state(a, now), now, random) as? HumanScheduler.Decision.Wait }

    /**
     * Pause après erreur en cours, pour une action qui ignore volontairement les plages et le délai (synchronisation
     * eBay par l'API officielle). Rien n'est noté quand la voie est libre : pas de fausse « attente » au journal.
     */
    suspend fun backoffOnly(a: Action, now: Long = System.currentTimeMillis()): HumanScheduler.Decision.Wait? = lock.withLock {
        val s = state(a, now)
        if (s.backoffUntil <= now) return@withLock null
        log(JSONObject().put("t", now).put("action", a.name)
            .put("decision", JSONObject().put("wait", s.backoffUntil - now).put("reason", HumanScheduler.Reason.BACKOFF.name)))
        HumanScheduler.Decision.Wait(s.backoffUntil, HumanScheduler.Reason.BACKOFF)
    }

    suspend fun succeeded(a: Action, now: Long = System.currentTimeMillis()) = lock.withLock {
        store(HumanScheduler.onSuccess(state(a, now), now, config.zone))
        log(JSONObject().put("t", now).put("action", a.name).put("result", "ok"))
    }

    suspend fun failed(a: Action, retryAfterSec: Long? = null, why: String = "", now: Long = System.currentTimeMillis()) = lock.withLock {
        val s = HumanScheduler.onFailure(config, state(a, now), now, retryAfterSec, random)
        store(s)
        log(JSONObject().put("t", now).put("action", a.name).put("result", "échec").put("why", why.take(120))
            .put("backoffSec", (s.backoffUntil - now) / 1000).put("retryAfter", retryAfterSec ?: JSONObject.NULL))
    }

    /** Attend le délai d'une décision Go (borné : une tâche de fond ne doit pas dormir trop longtemps). */
    suspend fun pace(d: HumanScheduler.Decision.Go, maxMs: Long = 6 * 60_000L) = kotlinx.coroutines.delay(d.delayMs.coerceAtMost(maxMs))

    /** Rapport : réglages, état du jour, métriques sur le journal (taux d'exécution, attentes, échecs), dispersion simulée. */
    suspend fun report(now: Long = System.currentTimeMillis()): JSONObject = lock.withLock {
        val lines = runCatching { logFile.readLines() }.getOrDefault(emptyList()).mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
        val perAction = JSONObject()
        Action.entries.forEach { a ->
            val s = state(a, now)
            val mine = lines.filter { it.optString("action") == a.name }
            // Synchronisation eBay : plages ignorées volontairement ; les anciennes « attentes hors plage » notées avant
            // la 1.75.2 étaient suivies d'une exécution et faussaient le taux. Elles ne comptent plus.
            val decisions = mine.mapNotNull { it.optJSONObject("decision") }
                .filterNot { a in IGNORES_WINDOW && it.optString("reason") == HumanScheduler.Reason.OUTSIDE_WINDOW.name }
            val gos = decisions.filter { it.has("go") }
            val results = mine.filter { it.has("result") }
            perAction.put(a.name, JSONObject()
                .put("aujourdhui", s.executedCount).put("plafond", config.cap(a))
                .put("echecsDAffilee", s.consecutiveFailures)
                .put("pauseJusqua", if (s.backoffUntil > now) (s.backoffUntil - now) / 1000 else 0)
                .put("decisions", decisions.size).put("permises", gos.size)
                .put("tauxExecution", if (decisions.isEmpty()) JSONObject.NULL else gos.size * 100 / decisions.size)
                .put("attentes", JSONObject().apply {
                    HumanScheduler.Reason.entries.forEach { r -> put(r.name, decisions.count { it.optString("reason") == r.name }) }
                })
                .put("reussites", results.count { it.optString("result") == "ok" })
                .put("echecs", results.count { it.optString("result") != "ok" })
                .put("delaiMoyenSec", gos.map { it.optLong("go") }.takeIf { it.isNotEmpty() }?.average()?.div(1000) ?: JSONObject.NULL)
                .put("plages", if (a in IGNORES_WINDOW) "ignorées (synchronisation eBay, API officielle)" else "respectées")
                .put("dispersionSimuleeSec", JSONObject(HumanScheduler.dispersion(config, a).mapValues { (_, v) -> Math.round(v * 10) / 10.0 })))
        }
        JSONObject().put("reglages", toJson(config)).put("dansUnePlage", HumanScheduler.inWindow(config, now))
            .put("actions", perAction).put("journal", JSONArray(lines.takeLast(40).map { it }))
    }

    companion object {
        /** Actions qui n'attendent que la fin d'une pause après erreur (jamais les plages ni le délai). */
        val IGNORES_WINDOW = setOf(Action.REFRESH)

        /** Réglage « 08:00-13:30, 15:00-22:30 » → plages ; null si illisible. */
        fun windowsOf(text: String) = HumanScheduler.Window.parseList(text)
        val DEFAULT_WINDOWS: List<HumanScheduler.Window> = listOf(
            HumanScheduler.Window(LocalTime.of(8, 0), LocalTime.of(13, 30)), HumanScheduler.Window(LocalTime.of(15, 0), LocalTime.of(22, 30)),
        )
    }
}

/**
 * Tâche de fond reportée par le cadencement : hors plage horaire ou en pause après erreur, elle est relancée une fois
 * au moment permis (travail unique « [name]-report ») ; plafond du jour atteint, elle attend son prochain passage.
 */
inline fun <reified W : androidx.work.ListenableWorker> deferWork(context: Context, name: String, wait: HumanScheduler.Decision.Wait, now: Long = System.currentTimeMillis()) {
    if (wait.reason == HumanScheduler.Reason.CAP_REACHED) return
    runCatching {
        val delay = (wait.untilMs - now).coerceAtLeast(60_000L)
        androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
            "$name-report", androidx.work.ExistingWorkPolicy.REPLACE,
            androidx.work.OneTimeWorkRequestBuilder<W>().setInitialDelay(delay, java.util.concurrent.TimeUnit.MILLISECONDS).build(),
        )
    }
}
