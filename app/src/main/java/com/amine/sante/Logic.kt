package com.amine.sante

import java.util.Calendar

/** Logique pure, testable sans Android. */
object Logic {

    /** Prochaine occurrence quotidienne de [hour]:[minute] strictement après [nowMillis]. */
    fun nextDaily(nowMillis: Long, hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /**
     * Prochain rappel d'eau : aux heures début, début+intervalle,... jusqu'à fin incluse,
     * chaque jour. Retourne null si la fenêtre est invalide.
     */
    fun nextWater(
        nowMillis: Long,
        startHour: Int, startMinute: Int,
        endHour: Int, endMinute: Int,
        intervalMinutes: Int
    ): Long? {
        if (intervalMinutes < 1) return null
        val startOfDay = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        for (dayOffset in 0..1) {
            val dayStart = (startOfDay.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
            }.timeInMillis
            val windowStart = dayStart + (startHour * 60L + startMinute) * 60_000L
            val windowEnd = dayStart + (endHour * 60L + endMinute) * 60_000L
            if (windowEnd < windowStart) return null
            var t = windowStart
            while (t <= windowEnd) {
                if (t > nowMillis) return t
                t += intervalMinutes * 60_000L
            }
        }
        return null
    }

    /** Pas du jour à partir du total capteur et de la référence du début du jour. */
    fun stepsToday(sensorTotal: Long, baseline: Long): Int =
        (sensorTotal - baseline).coerceAtLeast(0L).toInt()

    /** Vrai si [minuteOfDay] est dans la fenêtre de nuit (peut traverser minuit). */
    fun isNight(minuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean =
        if (startMinute <= endMinute) minuteOfDay in startMinute until endMinute
        else minuteOfDay >= startMinute || minuteOfDay < endMinute

    /**
     * Prochain rappel d'eau en sautant les heures de sommeil.
     * Cherche sur 3 jours pour couvrir les fenêtres qui traversent minuit.
     */
    fun nextWaterWithNight(
        nowMillis: Long,
        startHour: Int, startMinute: Int,
        endHour: Int, endMinute: Int,
        intervalMinutes: Int,
        nightEnabled: Boolean,
        nightStartHour: Int, nightStartMinute: Int,
        nightEndHour: Int, nightEndMinute: Int
    ): Long? {
        if (intervalMinutes < 1) return null
        var cursor = nowMillis
        repeat(200) {
            val next = nextWater(
                cursor, startHour, startMinute, endHour, endMinute, intervalMinutes
            )?: return null
            if (!nightEnabled) return next
            val cal = Calendar.getInstance().apply { timeInMillis = next }
            val minuteOfDay =
                cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            val nightStart = nightStartHour * 60 + nightStartMinute
            val nightEnd = nightEndHour * 60 + nightEndMinute
            if (!isNight(minuteOfDay, nightStart, nightEnd)) return next
            cursor = next
        }
        return null
    }

    /**
     * Série de jours réussis. [daysRecentFirst] : pas par jour, aujourd'hui
     * en premier (-1 = inconnu). Si aujourd'hui n'est pas encore atteint,
     * la série compte jusqu'à hier sans être cassée.
     */
    fun streak(daysRecentFirst: List<Int>, goal: Int): Int {
        var index = if (daysRecentFirst.firstOrNull()?.let { it >= goal } == true) 0 else 1
        var count = 0
        while (index < daysRecentFirst.size && daysRecentFirst[index] >= goal) {
            count++
            index++
        }
        return count
    }

    /**
     * Objectif progressif : vrai si les [requiredDays] derniers jours
     * terminés (hier et avant) ont tous atteint l'objectif.
     */
    fun shouldIncreaseGoal(
        daysRecentFirst: List<Int>, goal: Int, cap: Int, requiredDays: Int = 3
    ): Boolean {
        if (goal >= cap) return false
        val completed = daysRecentFirst.drop(1).take(requiredDays)
        return completed.size == requiredDays && completed.all { it >= goal }
    }
}

/**
 * v3.0.0 : profil générique de l'utilisateur (poids de départ, poids
 * cible, taille) et route dynamique départ -> cible. Logique pure,
 * testable sans Android. Aucune valeur personnelle par défaut : une
 * installation neuve démarre vide et demande ces valeurs.
 */
object ProfileLogic {

    /** Valeurs à écrire lors de la migration v3.0.0 (null = ne pas toucher). */
    data class Migration(
        val startKg: Double?,
        val targetKg: Double?,
        val heightCm: Int?,
        val ageYears: Int?,
        val weatherCity: String?,
        val weatherLat: Double?,
        val weatherLon: Double?,
        val proteinGoal: Int?
    )

    /**
     * Décision de migration, une seule fois :
     * - installation neuve (aucune donnée existante) : rien n'est
     *   pré-rempli, l'écran de première configuration demande les valeurs ;
     * - installation existante sans les nouvelles clés : on fige les
     *   valeurs effectives de l'ancienne version (départ, cible, taille,
     *   âge du calculateur, ville météo) pour ne rien changer à
     *   l'expérience de l'utilisateur déjà installé ;
     * - une clé déjà présente n'est jamais écrasée.
     */
    fun migration(
        hasExistingData: Boolean,
        hasStart: Boolean,
        hasTarget: Boolean,
        hasHeight: Boolean,
        hasAge: Boolean,
        hasWeatherCity: Boolean,
        hasProteinGoal: Boolean = true
    ): Migration {
        if (!hasExistingData) {
            return Migration(null, null, null, null, null, null, null, null)
        }
        return Migration(
            startKg = if (hasStart) null else 125.0,
            targetKg = if (hasTarget) null else 100.0,
            heightCm = if (hasHeight) null else 194,
            ageYears = if (hasAge) null else 46,
            weatherCity = if (hasWeatherCity) null else "Marrakech",
            weatherLat = if (hasWeatherCity) null else 31.63,
            weatherLon = if (hasWeatherCity) null else -8.01,
            proteinGoal = if (hasProteinGoal) null else 120
        )
    }

    /** Profil complet et cohérent (perte de poids : cible < départ). */
    fun isValid(startKg: Double?, targetKg: Double?, heightCm: Int): Boolean =
        startKg!= null && targetKg!= null &&
            startKg in 30.0..400.0 && targetKg in 30.0..400.0 &&
            targetKg < startKg && heightCm in 100..250

    /**
     * Arrêts de la route départ -> cible, du départ à la cible incluse.
     * Pas de 5 kg, élargi si la route est longue pour garder au plus
     * 6 arrêts lisibles sur un téléphone. Ex. 90 -> 70 :
     * [90, 85, 80, 75, 70]. Liste vide si le profil est absent/incohérent.
     */
    fun paliers(startKg: Double?, targetKg: Double?): List<Double> {
        if (startKg == null || targetKg == null || startKg <= targetKg) {
            return emptyList()
        }
        val range = startKg - targetKg
        var step = 5.0
        while (range / step > 5.0) step += 5.0
        val stops = mutableListOf(startKg)
        var v = startKg - step
        while (v > targetKg + 0.001) {
            stops.add(v)
            v -= step
        }
        stops.add(targetKg)
        return stops
    }

    /**
     * Palier actuel : le plus petit arrêt encore >= au poids actuel
     * (départ tant que le premier palier n'est pas atteint, cible une
     * fois l'objectif atteint ou dépassé). Null sans poids/profil.
     */
    fun palier(
        currentKg: Double?, startKg: Double?, targetKg: Double?
    ): Double? {
        if (currentKg == null) return null
        val stops = paliers(startKg, targetKg)
        if (stops.isEmpty()) return null
        return stops.lastOrNull { it >= currentKg }?: stops.first()
    }

    /** Prochain palier à atteindre (strictement sous le poids actuel). */
    fun nextPalier(
        currentKg: Double?, startKg: Double?, targetKg: Double?
    ): Double? {
        if (currentKg == null) return null
        return paliers(startKg, targetKg).drop(1)
           .firstOrNull { currentKg > it }
    }

    /** Fraction 0..1 de la route départ -> cible déjà parcourue. */
    fun routeFraction(
        currentKg: Double?, startKg: Double?, targetKg: Double?
    ): Float {
        if (currentKg == null || startKg == null || targetKg == null ||
            startKg <= targetKg
        ) return 0f
        return ((startKg - currentKg) / (startKg - targetKg)).toFloat()
           .coerceIn(0f, 1f)
    }

    /** Identifiants de sauvegarde acceptés : ancien nom et nouveau nom. */
    fun isBackupAppId(id: String?): Boolean =
        id == "AmineSante" || id == "Sante" || id == "Santé"

    /** Affichage kg sans décimale inutile : 90 -> "90", 90.5 -> "90,5". */
    fun formatKg(v: Double): String {
        val s = "%.1f".format(java.util.Locale.FRANCE, v)
        return if (s.endsWith(",0")) s.dropLast(2) else s
    }
}
