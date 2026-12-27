package fr.vintedassistant.mobile.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Cadencement des actions automatiques et assistées d'Étal (dossier 1.3, section 3) : plages horaires actives, délais
 * avec gigue, pauses longues occasionnelles, plafonds par jour, reprise exponentielle après une erreur ou une limite
 * de débit (429, en-tête Retry-After respecté).
 *
 * Ce module règle le rythme d'Étal pour rester dans un usage raisonnable et respecter les limites que les plateformes
 * annoncent. Il ne sert pas à faire passer pour humain un envoi qu'une plateforme refuse : un refus (403 d'Opla sur un
 * envoi automatique, défi anti-robot) arrête l'action et bascule en mode assisté (dossier, 3.2).
 *
 * Logique pure, sans Android : testée sur la JVM avec un hasard à graine fixe.
 */
object HumanScheduler {
    enum class Action(val label: String) {
        REPUBLISH("Republication"),
        OFFER("Offres"),
        MESSAGE("Messages"),
        PRICE_WATCH("Prix"),
        REFRESH("Rafraîchissement"),
    }

    /** Plage horaire [start, end) ; si end ≤ start, la plage passe minuit (22:00–02:00). */
    data class Window(val start: LocalTime, val end: LocalTime) {
        fun contains(t: LocalTime): Boolean =
            if (end > start) !t.isBefore(start) && t.isBefore(end) else !t.isBefore(start) || t.isBefore(end)

        override fun toString() = "%02d:%02d–%02d:%02d".format(start.hour, start.minute, end.hour, end.minute)

        companion object {
            /** « 08:00-13:30 » ou « 8h-13h30 » ; null si illisible. */
            fun parse(text: String): Window? {
                val parts = text.trim().split(Regex("\\s*[-–]\\s*"))
                if (parts.size != 2) return null
                fun time(s: String): LocalTime? {
                    val m = Regex("^(\\d{1,2})(?:[:h](\\d{2})?)?$").find(s.trim().lowercase()) ?: return null
                    val h = m.groupValues[1].toInt(); val mi = m.groupValues[2].ifBlank { "0" }.toInt()
                    return if (h in 0..24 && mi in 0..59) (if (h == 24) LocalTime.MIDNIGHT else LocalTime.of(h, mi)) else null
                }
                val a = time(parts[0]) ?: return null
                val b = time(parts[1]) ?: return null
                return if (a == b) null else Window(a, b)
            }

            fun parseList(text: String): List<Window>? {
                val list = text.split(',', ';').filter { it.isNotBlank() }.map { parse(it) ?: return null }
                return list.ifEmpty { null }
            }
        }
    }

    data class Config(
        val windows: List<Window> = listOf(Window(LocalTime.of(8, 0), LocalTime.of(13, 30)), Window(LocalTime.of(15, 0), LocalTime.of(22, 30))),
        val zone: ZoneId = ZoneId.of("Europe/Paris"),
        /** Délai de base entre deux actions du même type, en secondes. */
        val baseDelaySec: Map<Action, Int> = mapOf(
            Action.REPUBLISH to 90, Action.OFFER to 60, Action.MESSAGE to 45, Action.PRICE_WATCH to 30, Action.REFRESH to 20,
        ),
        /** Gigue : ± ce pourcentage autour du délai de base (30 à 40 conseillé). */
        val jitterPct: Int = 35,
        /** Probabilité d'une pause longue, en pour cent (5 à 10 conseillé). */
        val longPausePct: Int = 7,
        val longPauseMinSec: Int = 45,
        val longPauseMaxSec: Int = 360,
        /** Plafond par jour civil et par type d'action. */
        val dailyCap: Map<Action, Int> = mapOf(
            Action.REPUBLISH to 20, Action.OFFER to 30, Action.MESSAGE to 40, Action.PRICE_WATCH to 60, Action.REFRESH to 200,
        ),
        val backoffMinSec: Int = 15,
        val backoffMaxSec: Int = 900,
        val backoffJitterPct: Int = 25,
    ) {
        fun base(a: Action) = baseDelaySec[a] ?: 60
        fun cap(a: Action) = dailyCap[a] ?: 50
    }

    /** État d'un type d'action (persisté : table `scheduler_state`). */
    data class State(
        val action: Action,
        val dayKey: String,
        val executedCount: Int = 0,
        val consecutiveFailures: Int = 0,
        val backoffUntil: Long = 0,
        val lastExecution: Long = 0,
    )

    sealed class Decision {
        /** Action permise après [delayMs] (délai avec gigue, compté depuis la dernière exécution). */
        data class Go(val delayMs: Long, val longPause: Boolean) : Decision()
        data class Wait(val untilMs: Long, val reason: Reason) : Decision()
    }

    enum class Reason(val label: String) {
        OUTSIDE_WINDOW("hors des plages horaires"),
        CAP_REACHED("plafond du jour atteint"),
        BACKOFF("pause après erreur"),
    }

    /** Tirage dans [-j, j) ; 0 si la gigue est nulle (un intervalle vide ferait planter le tirage). */
    private fun spread(random: Random, j: Double): Double = if (j <= 0.0) 0.0 else random.nextDouble(-j, j)

    fun dayKey(now: Long, zone: ZoneId): String = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone).toLocalDate().toString()

    /** Vrai si l'heure pleine [hour] est dans une des plages. */
    fun covers(windows: List<Window>, hour: Int): Boolean = LocalTime.of(hour.coerceIn(0, 23), 0).let { t -> windows.any { it.contains(t) } }

    fun inWindow(config: Config, now: Long): Boolean {
        val t = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), config.zone).toLocalTime()
        return config.windows.any { it.contains(t) }
    }

    /** Prochain début de plage après [now] (now lui-même s'il est dans une plage). */
    fun nextWindowStart(config: Config, now: Long): Long {
        if (inWindow(config, now)) return now
        val z = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), config.zone)
        return (0..1).flatMap { d ->
            val day: LocalDate = z.toLocalDate().plusDays(d.toLong())
            config.windows.map { day.atTime(it.start).atZone(config.zone).toInstant().toEpochMilli() }
        }.filter { it > now }.minOrNull() ?: (now + 3_600_000)
    }

    /** Remise à zéro du compteur au changement de jour. */
    fun roll(state: State, now: Long, zone: ZoneId): State {
        val key = dayKey(now, zone)
        return if (state.dayKey == key) state else state.copy(dayKey = key, executedCount = 0)
    }

    /** Délai avant la prochaine action du type : base ± gigue, parfois une pause longue en plus. */
    fun delay(config: Config, action: Action, random: Random): Pair<Long, Boolean> {
        val base = config.base(action) * 1000.0
        val j = config.jitterPct.coerceIn(0, 90) / 100.0
        var ms = base * (1 + spread(random, j))
        val long = random.nextInt(100) < config.longPausePct.coerceIn(0, 100)
        if (long) ms += random.nextLong(config.longPauseMinSec * 1000L, maxOf(config.longPauseMinSec, config.longPauseMaxSec) * 1000L + 1)
        return ms.toLong().coerceAtLeast(0) to long
    }

    fun decide(config: Config, state: State, now: Long, random: Random): Decision {
        val s = roll(state, now, config.zone)
        if (s.backoffUntil > now) return Decision.Wait(s.backoffUntil, Reason.BACKOFF)
        if (s.executedCount >= config.cap(s.action)) {
            val tomorrow = LocalDate.parse(s.dayKey).plusDays(1).atStartOfDay(config.zone).toInstant().toEpochMilli()
            return Decision.Wait(nextWindowStart(config, tomorrow), Reason.CAP_REACHED)
        }
        if (!inWindow(config, now)) return Decision.Wait(nextWindowStart(config, now), Reason.OUTSIDE_WINDOW)
        val (d, long) = delay(config, s.action, random)
        val wait = if (s.lastExecution == 0L) 0L else (s.lastExecution + d - now).coerceAtLeast(0)
        return Decision.Go(wait, long)
    }

    /**
     * Moment de la prochaine action après [now] et après les moments déjà [planned] : plages, délai avec gigue, pauses
     * longues et plafond du jour (les actions prévues ce jour-là comptent).
     */
    fun nextSlot(config: Config, state: State, planned: List<Long>, now: Long, random: Random): Long {
        var s = roll(state, now, config.zone)
        var cursor = now
        planned.sorted().forEach { p -> cursor = maxOf(cursor, p); s = onSuccess(s, cursor, config.zone) }
        // Borne de sécurité : un plafond réglé à zéro ne doit pas boucler.
        repeat(60) {
            when (val d = decide(config, s, cursor, random)) {
                is Decision.Wait -> cursor = maxOf(d.untilMs, cursor + 1_000)
                is Decision.Go -> {
                    val at = cursor + d.delayMs
                    if (inWindow(config, at)) return at
                    cursor = nextWindowStart(config, at)
                }
            }
        }
        return cursor
    }

    fun onSuccess(state: State, now: Long, zone: ZoneId): State =
        roll(state, now, zone).let { it.copy(executedCount = it.executedCount + 1, consecutiveFailures = 0, backoffUntil = 0, lastExecution = now) }

    /** Durée de pause après [failures] échecs d'affilée : min × 2^(n−1), plafonnée, ± gigue. */
    fun backoffMs(config: Config, failures: Int, random: Random): Long {
        val raw = min(config.backoffMinSec * 2.0.pow((failures - 1).coerceAtLeast(0)), config.backoffMaxSec.toDouble()) * 1000
        val j = config.backoffJitterPct.coerceIn(0, 90) / 100.0
        return (raw * (1 + spread(random, j))).toLong()
    }

    /** Échec : pause exponentielle, ou le délai demandé par la plateforme (Retry-After) s'il est plus long. */
    fun onFailure(config: Config, state: State, now: Long, retryAfterSec: Long?, random: Random): State {
        val s = roll(state, now, config.zone)
        val n = s.consecutiveFailures + 1
        val wait = maxOf(backoffMs(config, n, random), (retryAfterSec ?: 0) * 1000)
        return s.copy(consecutiveFailures = n, backoffUntil = now + wait, lastExecution = now)
    }

    /** Dispersion des délais (en secondes) sur [n] tirages : min, médiane, p90, max, part de pauses longues. */
    fun dispersion(config: Config, action: Action, n: Int = 1000, random: Random = Random(42)): Map<String, Double> {
        val draws = (1..n).map { delay(config, action, random) }
        val secs = draws.map { it.first / 1000.0 }.sorted()
        fun q(p: Double) = secs[((secs.size - 1) * p).toInt()]
        return mapOf("min" to secs.first(), "mediane" to q(0.5), "p90" to q(0.9), "max" to secs.last(),
            "pausesLonguesPct" to draws.count { it.second } * 100.0 / n)
    }
}
