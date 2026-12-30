package com.amine.sante

import kotlin.math.roundToInt

/**
 * v3.1.0 : logique pure du « Défi doux 14 jours » approuvé le
 * 2026-12-29 (plan workspace/your_files/plan-doux-14-jours-sante.md).
 * Aucune dépendance Android : testée unitairement.
 */
object Defi310Logic {

    data class Targets(
        val squats: Int,
        val pushups: Int,
        val lungesPerSide: Int,
        val plankSec: Int,
        val wallSec: Int
    )

    enum class DayType { SESSION, WALK, REST }

    data class DayPlan(
        val day: Int,
        val type: DayType,
        val walkMinMin: Int = 0,
        val walkMinMax: Int = 0,
        val targets: Targets? = null
    )

    /** Programme exact du plan validé, jours 1..14. */
    fun planForDay(day: Int): DayPlan = when (day) {
        1, 3 -> DayPlan(day, DayType.SESSION,
            targets = Targets(10, 10, 6, 20, 20))
        2, 4 -> DayPlan(day, DayType.WALK, walkMinMin = 15, walkMinMax = 25)
        5, 8 -> DayPlan(day, DayType.SESSION,
            targets = Targets(12, 12, 7, 25, 25))
        6, 9, 11, 13 -> DayPlan(day, DayType.WALK,
            walkMinMin = 20, walkMinMax = 30)
        7 -> DayPlan(day, DayType.REST)
        10, 12 -> DayPlan(day, DayType.SESSION,
            targets = Targets(14, 14, 8, 30, 30))
        14 -> DayPlan(day, DayType.SESSION,
            targets = Targets(15, 15, 8, 35, 35))
        else -> throw IllegalArgumentException("jour hors 1..14 : $day")
    }

    val SESSION_DAYS = listOf(1, 3, 5, 8, 10, 12, 14)

    /** Cibles de la séance suivante dans le programme, ou null. */
    fun nextSessionTargets(afterDay: Int): Targets? =
        SESSION_DAYS.firstOrNull { it > afterDay }
            ?.let { planForDay(it).targets }

    /** Cibles de la séance d'après la suivante (progression rapide). */
    fun sessionAfterNextTargets(afterDay: Int): Targets? =
        SESSION_DAYS.filter { it > afterDay }.getOrNull(1)
            ?.let { planForDay(it).targets }

    /** Réduction d'environ 20 %, jamais sous 1. */
    fun reduced(t: Targets): Targets {
        fun r(v: Int) = (v * 0.8).roundToInt().coerceAtLeast(1)
        return Targets(
            r(t.squats), r(t.pushups), r(t.lungesPerSide),
            r(t.plankSec), r(t.wallSec)
        )
    }

    /** Petit pas après le jour 14 : +2 répétitions, +5 secondes. */
    fun steppedUp(t: Targets): Targets = Targets(
        t.squats + 2, t.pushups + 2, t.lungesPerSide + 1,
        t.plankSec + 5, t.wallSec + 5
    )

    enum class Adaptation { PROGRESS, PROGRESS_FAST, REPEAT, REDUCE }

    /**
     * Règles du plan : douleur ou effort >= 9 -> réduire ;
     * séance incomplète ou effort >= 8 -> répéter ;
     * effort <= 5 deux séances de suite -> étape suivante ;
     * sinon progression normale du programme.
     * [easyStreakBefore] = séances faciles (effort <= 5) juste avant.
     */
    fun adaptation(
        effort: Int, pain: Boolean, completed: Boolean,
        easyStreakBefore: Int
    ): Adaptation = when {
        pain || effort >= 9 -> Adaptation.REDUCE
        !completed || effort >= 8 -> Adaptation.REPEAT
        effort <= 5 && easyStreakBefore >= 1 -> Adaptation.PROGRESS_FAST
        else -> Adaptation.PROGRESS
    }

    /**
     * Cibles proposées pour la prochaine séance selon l'adaptation.
     * null = programme normal (aucun remplacement).
     */
    fun proposedNextTargets(
        day: Int, todayTargets: Targets, adaptation: Adaptation
    ): Targets? = when (adaptation) {
        Adaptation.REDUCE -> reduced(todayTargets)
        Adaptation.REPEAT -> todayTargets
        Adaptation.PROGRESS_FAST ->
            sessionAfterNextTargets(day)
                ?: nextSessionTargets(day)?.let { steppedUp(it) }
        Adaptation.PROGRESS -> null
    }

    fun progressPercent(resolvedDays: Int): Int =
        (resolvedDays.coerceIn(0, 14) * 100) / 14

    /** Moyenne d'effort des séances notées, null si aucune. */
    fun averageEffort(efforts: List<Int>): Double? =
        if (efforts.isEmpty()) null else efforts.average()
}

/**
 * Machine à états du compteur caméra de pompes.
 *
 * Entrée : un signal de position verticale normalisé 0 (haut) ..
 * 1 (bas), typiquement le centroïde vertical du mouvement dans
 * l'image. Un cycle complet = haut -> bas -> haut. Hystérésis sur
 * l'amplitude observée, durée minimale en bas et anti-rebond :
 * les demi-mouvements et le bruit de faible amplitude ne comptent
 * pas. La précision réelle dépend du placement et de la lumière :
 * calibration sur le téléphone de l'utilisateur requise.
 */
class PushupCounter(
    /** Amplitude minimale du signal pour valider un cycle. */
    var requiredRange: Float = 0.14f,
    private val minDownMs: Long = 150L,
    private val refractoryMs: Long = 700L
) {
    enum class Phase { UNKNOWN, UP, DOWN }

    var count: Int = 0
        private set
    var phase: Phase = Phase.UNKNOWN
        private set

    private var observedMin = Float.MAX_VALUE
    private var observedMax = -Float.MAX_VALUE
    private var smoothed: Float? = null
    private var downSinceMs = 0L
    private var lastCountMs = -refractoryMs

    fun reset() {
        count = 0
        phase = Phase.UNKNOWN
        observedMin = Float.MAX_VALUE
        observedMax = -Float.MAX_VALUE
        smoothed = null
        downSinceMs = 0L
        lastCountMs = -refractoryMs
    }

    /** Amplitude observée récemment (0 tant que rien n'est vu). */
    fun observedRange(): Float =
        if (observedMax < observedMin) 0f
        else observedMax - observedMin

    /**
     * Alimente un échantillon. Retourne true si une répétition
     * vient d'être comptée. [signal] null = pas de mouvement
     * exploitable dans cette image (ignoré).
     */
    fun feed(signal: Float?, timeMs: Long): Boolean {
        if (signal == null || signal.isNaN()) return false
        val s = signal.coerceIn(0f, 1f)
        val prev = smoothed
        val value = if (prev == null) s else prev + (s - prev) * 0.45f
        smoothed = value
        // Oubli lent des extrêmes pour suivre un changement de
        // placement sans garder une amplitude fantôme.
        if (observedMin != Float.MAX_VALUE) {
            observedMin += (value - observedMin) * 0.004f
            observedMax += (value - observedMax) * 0.004f
        }
        if (value < observedMin) observedMin = value
        if (value > observedMax) observedMax = value
        val range = observedRange()
        if (range < requiredRange) return false
        val lo = observedMin + range * 0.35f
        val hi = observedMin + range * 0.65f
        return when {
            value >= hi -> {
                if (phase != Phase.DOWN) {
                    phase = Phase.DOWN
                    downSinceMs = timeMs
                }
                false
            }
            value <= lo -> {
                val wasDown = phase == Phase.DOWN
                phase = Phase.UP
                if (wasDown &&
                    timeMs - downSinceMs >= minDownMs &&
                    timeMs - lastCountMs >= refractoryMs
                ) {
                    count++
                    lastCountMs = timeMs
                    true
                } else false
            }
            else -> false
        }
    }
}

/** Analyse d'image pure, testable sans caméra. */
object Motion310 {

    /**
     * Centroïde du mouvement entre deux images en niveaux de gris
     * (valeurs 0..255, ligne par ligne). Retourne (cx, cy)
     * normalisés 0..1, ou null si le mouvement est trop faible
     * (rien ne bouge) ou trop global (téléphone qui bouge).
     */
    fun motionCentroid(
        prev: IntArray, curr: IntArray,
        width: Int, height: Int,
        diffThreshold: Int = 18
    ): Pair<Float, Float>? {
        if (width <= 0 || height <= 0) return null
        if (prev.size < width * height || curr.size < width * height) {
            return null
        }
        var moved = 0
        var sumX = 0.0
        var sumY = 0.0
        // Zone centrale : ignorer les bords (mains qui tiennent, etc.)
        val x0 = (width * 0.08f).toInt()
        val x1 = (width * 0.92f).toInt()
        val y0 = (height * 0.05f).toInt()
        val y1 = (height * 0.95f).toInt()
        for (y in y0 until y1) {
            val row = y * width
            for (x in x0 until x1) {
                val d = curr[row + x] - prev[row + x]
                if (d > diffThreshold || d < -diffThreshold) {
                    moved++
                    sumX += x
                    sumY += y
                }
            }
        }
        val total = (x1 - x0) * (y1 - y0)
        if (total <= 0) return null
        val fraction = moved.toFloat() / total
        if (fraction < 0.004f || fraction > 0.60f) return null
        return Pair(
            (sumX / moved / width).toFloat(),
            (sumY / moved / height).toFloat()
        )
    }

    /**
     * Coordonnée « verticale » du centroïde selon la rotation de
     * l'image capteur par rapport à l'écran (0, 90, 180, 270).
     * 0 = haut de la scène, 1 = bas de la scène.
     */
    fun verticalCoordinate(
        cx: Float, cy: Float, rotationDegrees: Int
    ): Float = when (((rotationDegrees % 360) + 360) % 360) {
        90 -> 1f - cx
        180 -> 1f - cy
        270 -> cx
        else -> cy
    }
}
