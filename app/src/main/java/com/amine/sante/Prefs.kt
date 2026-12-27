package com.amine.sante

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Tous les réglages et données locales. Aucun compte, aucun serveur. */
object Prefs {
    // Nom de fichier historique : le changer perdrait toutes les
    // données des utilisateurs déjà installés. Il reste donc tel quel,
    // invisible dans l'interface.
    private const val NAME = "amine_sante"

    @Volatile private var migrationChecked = false

    fun prefs(context: Context): SharedPreferences {
        val sp = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        if (!migrationChecked) {
            synchronized(this) {
                if (!migrationChecked) {
                    ensureProfileMigration(sp)
                    migrationChecked = true
                }
            }
        }
        return sp
    }

    /**
     * v3.0.0, une seule fois (marqueur "v300_migrated") : installation
     * neuve = profil vide à configurer ; installation existante sans
     * les nouvelles clés = anciennes valeurs effectives figées, pour
     * que rien ne change pour l'utilisateur déjà installé. Aucune
     * donnée existante n'est effacée ni écrasée.
     */
    fun ensureProfileMigration(sp: SharedPreferences) {
        if (sp.getBoolean("v300_migrated", false)) return
        val m = ProfileLogic.migration(
            hasExistingData = sp.all.isNotEmpty(),
            hasStart = sp.contains("profile_start_kg"),
            hasTarget = sp.contains("profile_target_kg") ||
                sp.contains("v296_target_kg"),
            hasHeight = sp.contains("height_cm"),
            hasAge = sp.contains("v296_age"),
            hasWeatherCity = sp.contains("v26_weather_city"),
            hasProteinGoal = sp.contains("v23_protein_goal")
        )
        val e = sp.edit()
        m.startKg?.let { e.putFloat("profile_start_kg", it.toFloat()) }
        m.targetKg?.let {
            e.putFloat("profile_target_kg", it.toFloat())
            e.putInt("v296_target_kg", it.toInt())
        }
        m.heightCm?.let { e.putInt("height_cm", it) }
        m.ageYears?.let { e.putInt("v296_age", it) }
        m.weatherCity?.let { e.putString("v26_weather_city", it) }
        m.weatherLat?.let { e.putFloat("v26_weather_lat", it.toFloat()) }
        m.weatherLon?.let { e.putFloat("v26_weather_lon", it.toFloat()) }
        m.proteinGoal?.let { e.putInt("v23_protein_goal", it) }
        e.putBoolean("v300_migrated", true).apply()
    }

    // --- v3.0.0 : profil générique (départ / cible / taille) ---
    /** Poids de départ choisi par l'utilisateur, null si non configuré. */
    fun startWeightKg(c: Context): Double? =
        prefs(c).getFloat("profile_start_kg", 0f).toDouble()
           .takeIf { it > 0.0 }

    /** Poids cible choisi par l'utilisateur, null si non configuré. */
    fun targetWeightKg(c: Context): Double? {
        val v = prefs(c).getFloat("profile_target_kg", 0f).toDouble()
        if (v > 0.0) return v
        // Ancienne clé du calculateur v2.9.6, si elle seule existe.
        val legacy = prefs(c).getInt("v296_target_kg", 0)
        return legacy.toDouble().takeIf { it > 0.0 }
    }

    fun profileComplete(c: Context): Boolean = ProfileLogic.isValid(
        startWeightKg(c), targetWeightKg(c), heightCm(c)
    )

    /** Enregistre départ + cible + taille (première configuration / Profil). */
    fun saveProfile(c: Context, startKg: Double, targetKg: Double, height: Int) {
        prefs(c).edit()
           .putFloat("profile_start_kg", startKg.toFloat())
           .putFloat("profile_target_kg", targetKg.toFloat())
           .putInt("v296_target_kg", kotlin.math.round(targetKg).toInt())
           .putInt("height_cm", height)
           .apply()
    }

    /** Met à jour la cible seule (calculateur calories/macros). */
    fun setTargetWeightKg(c: Context, targetKg: Double) {
        prefs(c).edit()
           .putFloat("profile_target_kg", targetKg.toFloat())
           .putInt("v296_target_kg", kotlin.math.round(targetKg).toInt())
           .apply()
    }

    fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).format(Calendar.getInstance().time)

    fun dayKey(daysAgo: Int): String {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
        return SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).format(cal.time)
    }

    fun dayLabel(daysAgo: Int): String {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
        return SimpleDateFormat("EEE d MMM", Locale.FRANCE).format(cal.time)
    }

    fun dayLabel(c: Context, daysAgo: Int): String {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
        return SimpleDateFormat("EEE d MMM", I18n.locale(c)).format(cal.time)
    }

    // --- Langue FR / AR ---
    fun language(c: Context) = prefs(c).getString("language", "fr")?: "fr"
    fun setLanguage(c: Context, v: String) =
        prefs(c).edit().putString("language", v).apply()

    // --- Thème visuel (vert / nuit / bleu / orange) ---
    fun theme(c: Context) = prefs(c).getString("theme", "vert")?: "vert"
    fun setTheme(c: Context, v: String) =
        prefs(c).edit().putString("theme", v).apply()

    // Interface d'accueil v2.1 : grille / anneaux / journal / minimal
    // (+ dashboards v2.7/v2.8, + essentiel v2.9.9)
    fun interfaceLayout(c: Context) =
        prefs(c).getString("interface_layout", "grille")?: "grille"
    fun setInterfaceLayout(c: Context, v: String) =
        prefs(c).edit().putString("interface_layout", v).apply()

    // v2.9.9 : palette Essentiel choisie (ess_nuit par défaut quand
    // Essentiel est choisi la première fois). Nouvelle clé seulement :
    // aucune donnée existante n'est touchée à la mise à jour.
    fun essentielTheme(c: Context) =
        prefs(c).getString("essentiel_theme", "ess_nuit")?: "ess_nuit"
    fun setEssentielTheme(c: Context, v: String) =
        prefs(c).edit().putString("essentiel_theme", v).apply()

    // --- Mode nuit des rappels d'eau ---
    fun nightEnabled(c: Context) = prefs(c).getBoolean("night_enabled", true)
    fun setNightEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("night_enabled", v).apply()
    fun nightStartHour(c: Context) = prefs(c).getInt("night_start_h", 23)
    fun nightStartMinute(c: Context) = prefs(c).getInt("night_start_m", 0)
    fun nightEndHour(c: Context) = prefs(c).getInt("night_end_h", 7)
    fun nightEndMinute(c: Context) = prefs(c).getInt("night_end_m", 0)
    fun setNightWindow(c: Context, sh: Int, sm: Int, eh: Int, em: Int) =
        prefs(c).edit().putInt("night_start_h", sh).putInt("night_start_m", sm)
           .putInt("night_end_h", eh).putInt("night_end_m", em).apply()

    // --- Objectif progressif ---
    fun progressiveEnabled(c: Context) = prefs(c).getBoolean("prog_enabled", false)
    fun setProgressiveEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("prog_enabled", v).apply()
    fun progressiveCap(c: Context) = prefs(c).getInt("prog_cap", 15000)
    fun setProgressiveCap(c: Context, v: Int) =
        prefs(c).edit().putInt("prog_cap", v).apply()
    fun previousGoal(c: Context) = prefs(c).getInt("prog_prev_goal", -1)
    fun lastGoalIncreaseDate(c: Context) =
        prefs(c).getString("prog_last_increase", null)
    fun recordGoalIncrease(c: Context, previous: Int) =
        prefs(c).edit().putInt("prog_prev_goal", previous)
           .putString("prog_last_increase", todayKey()).apply()
    fun clearGoalIncrease(c: Context) =
        prefs(c).edit().remove("prog_prev_goal").apply()

    // --- Résumé hebdomadaire (dimanche) ---
    fun weeklySummaryEnabled(c: Context) = prefs(c).getBoolean("weekly_enabled", true)
    fun setWeeklySummaryEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("weekly_enabled", v).apply()
    fun weeklySummaryHour(c: Context) = prefs(c).getInt("weekly_h", 19)
    fun weeklySummaryMinute(c: Context) = prefs(c).getInt("weekly_m", 0)
    fun setWeeklySummaryTime(c: Context, h: Int, m: Int) =
        prefs(c).edit().putInt("weekly_h", h).putInt("weekly_m", m).apply()

    // --- v2.4 : conseil du matin du Coach IA (désactivé par défaut) ---
    // Ne fonctionne que si l'option est activée ET la clé API enregistrée
    // (condition vérifiée dans MorningAdvice.conditionsMet).
    fun morningAdviceEnabled(c: Context) =
        prefs(c).getBoolean("coach_morning_enabled", false)
    fun setMorningAdviceEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("coach_morning_enabled", v).apply()
    fun morningAdviceHour(c: Context) = prefs(c).getInt("coach_morning_h", 7)
    fun morningAdviceMinute(c: Context) = prefs(c).getInt("coach_morning_m", 30)
    fun setMorningAdviceTime(c: Context, h: Int, m: Int) =
        prefs(c).edit().putInt("coach_morning_h", h)
           .putInt("coach_morning_m", m).apply()
    fun morningAdviceLastDate(c: Context) =
        prefs(c).getString("coach_morning_last_date", null)
    fun morningAdviceLastText(c: Context) =
        prefs(c).getString("coach_morning_last_text", null)
    fun saveMorningAdvice(c: Context, text: String) =
        prefs(c).edit().putString("coach_morning_last_date", todayKey())
           .putString("coach_morning_last_text", text)
           .remove("coach_morning_error_date")
           .remove("coach_morning_error_text").apply()
    fun morningAdviceErrorDate(c: Context) =
        prefs(c).getString("coach_morning_error_date", null)
    fun morningAdviceErrorText(c: Context) =
        prefs(c).getString("coach_morning_error_text", null)
    fun saveMorningAdviceError(c: Context, text: String) =
        prefs(c).edit().putString("coach_morning_error_date", todayKey())
           .putString("coach_morning_error_text", text).apply()
    fun morningAdviceAttemptDate(c: Context) =
        prefs(c).getString("coach_morning_attempt_date", null)
    fun morningAdviceAttemptMillis(c: Context) =
        prefs(c).getLong("coach_morning_attempt_millis", 0L)
    fun recordMorningAdviceAttempt(c: Context, now: Long) =
        prefs(c).edit().putString("coach_morning_attempt_date", todayKey())
           .putLong("coach_morning_attempt_millis", now).apply()

    // --- v2.5 : verrouillage par empreinte digitale (désactivé par défaut) ---
    // Réglage propre à CE téléphone : jamais inclus dans les sauvegardes,
    // pour ne pas verrouiller un autre téléphone à la restauration.
    fun biometricLockEnabled(c: Context) =
        prefs(c).getBoolean("security_biometric_lock", false)
    fun setBiometricLockEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("security_biometric_lock", v).apply()
    // v2.9.4 : empreinte automatique à l'ouverture, désactivée par
    // défaut : l'utilisateur choisit entre son code et l'icône empreinte
    // (main mouillée, téléphone tenu par quelqu'un d'autre).
    fun autoFingerprintEnabled(c: Context) =
        prefs(c).getBoolean("security_auto_fingerprint", false)
    fun setAutoFingerprintEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("security_auto_fingerprint", v).apply()


    // --- Historique pas Google Fit + eau par jour ---
    fun setHealthStepsForDay(c: Context, dayKey: String, steps: Long) =
        prefs(c).edit().putLong("health_steps_$dayKey", steps).apply()
    fun healthStepsForDay(c: Context, dayKey: String): Long =
        prefs(c).getLong("health_steps_$dayKey", -1L)
    /** Meilleure valeur connue pour un jour : Google Fit si présent, sinon capteur. */
    fun bestStepsForDay(c: Context, dayKey: String): Int {
        val health = healthStepsForDay(c, dayKey)
        if (health >= 0) return health.toInt()
        if (dayKey == todayKey() &&
            prefs(c).getString("health_steps_date", null) == dayKey
        ) return prefs(c).getLong("health_steps_value", -1L).toInt()
        return stepsForDay(c, dayKey)
    }
    fun waterForDay(c: Context, dayKey: String) =
        prefs(c).getInt("water_$dayKey", 0)

    // --- Réglages eau ---
    fun waterEnabled(c: Context) = prefs(c).getBoolean("water_enabled", true)
    fun setWaterEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("water_enabled", v).apply()
    fun waterStartHour(c: Context) = prefs(c).getInt("water_start_h", 8)
    fun waterStartMinute(c: Context) = prefs(c).getInt("water_start_m", 0)
    fun waterEndHour(c: Context) = prefs(c).getInt("water_end_h", 22)
    fun waterEndMinute(c: Context) = prefs(c).getInt("water_end_m", 0)
    fun setWaterWindow(c: Context, sh: Int, sm: Int, eh: Int, em: Int) =
        prefs(c).edit().putInt("water_start_h", sh).putInt("water_start_m", sm)
           .putInt("water_end_h", eh).putInt("water_end_m", em).apply()
    fun waterInterval(c: Context) = prefs(c).getInt("water_interval", 60)
    fun setWaterInterval(c: Context, v: Int) = prefs(c).edit().putInt("water_interval", v).apply()

    // --- Réglages arrêter de manger ---
    fun stopEnabled(c: Context) = prefs(c).getBoolean("stop_enabled", true)
    fun setStopEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("stop_enabled", v).apply()
    fun stopHour(c: Context) = prefs(c).getInt("stop_h", 20)
    fun stopMinute(c: Context) = prefs(c).getInt("stop_m", 0)
    fun setStopTime(c: Context, h: Int, m: Int) =
        prefs(c).edit().putInt("stop_h", h).putInt("stop_m", m).apply()
    fun stopPreEnabled(c: Context) = prefs(c).getBoolean("stop_pre", true)
    fun setStopPreEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("stop_pre", v).apply()

    // --- Objectif de pas ---
    fun stepGoal(c: Context) = prefs(c).getInt("step_goal", 6000)
    fun setStepGoal(c: Context, v: Int) = prefs(c).edit().putInt("step_goal", v).apply()

    // --- v2.5 : mode voyage (objectif temporaire réduit, série préservée) ---
    fun travelEnabled(c: Context) = prefs(c).getBoolean("v25_travel_enabled", false)
    fun setTravelEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("v25_travel_enabled", v).apply()
    fun travelGoal(c: Context) = prefs(c).getInt("v25_travel_goal", 4000)
    fun setTravelGoal(c: Context, v: Int) =
        prefs(c).edit().putInt("v25_travel_goal", v).apply()
    fun travelStart(c: Context) = prefs(c).getString("v25_travel_start", "")?: ""
    fun travelEnd(c: Context) = prefs(c).getString("v25_travel_end", "")?: ""
    fun setTravelDates(c: Context, start: String, end: String) =
        prefs(c).edit().putString("v25_travel_start", start)
           .putString("v25_travel_end", end).apply()
    /** Voyage actif aujourd'hui (dates optionnelles, format yyyy-MM-dd). */
    fun travelActive(c: Context): Boolean {
        if (!travelEnabled(c)) return false
        val today = todayKey()
        val start = travelStart(c); val end = travelEnd(c)
        if (start.isNotEmpty() && today < start) return false
        if (end.isNotEmpty() && today > end) return false
        return true
    }
    /** Objectif du jour : réduit en mode voyage, normal sinon. */
    fun effectiveStepGoal(c: Context): Int =
        if (travelActive(c)) minOf(travelGoal(c), stepGoal(c)).coerceAtLeast(500)
        else stepGoal(c)

    // --- Verres d'eau du jour ---
    fun waterCountToday(c: Context) = prefs(c).getInt("water_${todayKey()}", 0)
    fun addWater(c: Context, delta: Int): Int {
        val key = "water_${todayKey()}"
        val newValue = (prefs(c).getInt(key, 0) + delta).coerceAtLeast(0)
        prefs(c).edit().putInt(key, newValue).apply()
        return newValue
    }

    // --- Pas : référence du début du jour + historique ---
    fun stepsForDay(c: Context, dayKey: String) = prefs(c).getInt("steps_$dayKey", -1)

    /**
     * Reçoit le total brut du capteur (pas depuis le dernier redémarrage du téléphone)
     * et retourne les pas du jour.
     */
    fun onSensorTotal(c: Context, sensorTotal: Long): Int {
        val p = prefs(c)
        val today = todayKey()
        val baselineDate = p.getString("baseline_date", null)
        val lastValue = p.getLong("last_sensor", -1L)
        val storedToday = p.getInt("steps_$today", 0)
        var baseline = p.getLong("baseline_value", -1L)

        when {
            baselineDate!= today || baseline < 0 -> {
                // Premier relevé du jour (le relevé de minuit n'a pas eu lieu) :
                // on part de maintenant, sans inventer les pas du matin.
                baseline = sensorTotal
                p.edit().putString("baseline_date", today)
                   .putLong("baseline_value", baseline).apply()
            }
            lastValue >= 0 && sensorTotal < lastValue -> {
                // Le téléphone a redémarré : le capteur est reparti de zéro.
                // On garde les pas déjà comptés aujourd'hui.
                baseline = sensorTotal - storedToday
                p.edit().putLong("baseline_value", baseline).apply()
            }
        }
        val steps = Logic.stepsToday(sensorTotal, baseline)
        p.edit().putLong("last_sensor", sensorTotal)
           .putInt("steps_$today", steps).apply()
        return steps
    }

    /** Relevé de minuit : fixe la référence du nouveau jour. */
    fun setMidnightBaseline(c: Context, sensorTotal: Long) {
        val today = todayKey()
        prefs(c).edit()
           .putString("baseline_date", today)
           .putLong("baseline_value", sensorTotal)
           .putLong("last_sensor", sensorTotal)
           .putInt("steps_$today", 0)
           .apply()
    }

    // --- Suivi du poids (100 % local) ---
    /** Pesées triées par date croissante : (yyyy-MM-dd, kg). */
    fun weightEntries(c: Context): List<Pair<String, Double>> {
        val raw = prefs(c).getString("weights", "")?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { part ->
            val kv = part.split("=")
            if (kv.size!= 2) null
            else kv[1].toDoubleOrNull()?.let { kv[0] to it }
        }.sortedBy { it.first }
    }

    /** Enregistre la pesée du jour (remplace celle du même jour si elle existe). */
    fun addWeight(c: Context, kg: Double) {
        val today = todayKey()
        val entries = weightEntries(c).filter { it.first!= today } + (today to kg)
        saveWeights(c, entries)
        setWeightSource(c, today, SOURCE_MANUAL)
    }

    // Source de chaque pesée : saisie manuelle ou balance Xiaomi importée.
    const val SOURCE_MANUAL = "manual"
    const val SOURCE_XIAOMI = "xiaomi"

    private fun saveWeights(c: Context, entries: List<Pair<String, Double>>) {
        val raw = entries.sortedBy { it.first }
           .joinToString(";") { "${it.first}=${it.second}" }
        prefs(c).edit().putString("weights", raw).apply()
    }

    /** Sources par date (yyyy-MM-dd -> manual/xiaomi). Absent = manuel. */
    fun weightSources(c: Context): Map<String, String> {
        val raw = prefs(c).getString("weight_sources", "")?: ""
        if (raw.isBlank()) return emptyMap()
        return raw.split(";").mapNotNull { part ->
            val kv = part.split("=")
            if (kv.size!= 2) null else kv[0] to kv[1]
        }.toMap()
    }

    fun weightSource(c: Context, dayKey: String): String =
        weightSources(c)[dayKey]?: SOURCE_MANUAL

    private fun setWeightSource(c: Context, dayKey: String, source: String) {
        val map = weightSources(c).toMutableMap()
        map[dayKey] = source
        val raw = map.entries.sortedBy { it.key }
           .joinToString(";") { "${it.key}=${it.value}" }
        prefs(c).edit().putString("weight_sources", raw).apply()
    }

    /**
     * Importe des pesées venues de la balance Xiaomi via Santé Connect.
     * Sans doublons ; une saisie manuelle du même jour n'est jamais écrasée.
     * Retourne le nombre de pesées nouvelles ou mises à jour.
     */
    fun importWeights(c: Context, incoming: List<Pair<String, Double>>): Int {
        val entries = weightEntries(c).toMap().toMutableMap()
        val sources = weightSources(c).toMutableMap()
        var imported = 0
        for ((day, kg) in incoming) {
            val existing = entries[day]
            val source = sources[day]?: SOURCE_MANUAL
            when {
                existing == null -> {
                    entries[day] = kg; sources[day] = SOURCE_XIAOMI; imported++
                }
                source == SOURCE_XIAOMI && kotlin.math.abs(existing - kg) > 0.01 -> {
                    entries[day] = kg; imported++
                }
                // Saisie manuelle ou même valeur : on ne touche à rien.
            }
        }
        if (imported > 0) {
            saveWeights(c, entries.entries.map { it.key to it.value })
            val raw = sources.entries.sortedBy { it.key }
               .joinToString(";") { "${it.key}=${it.value}" }
            prefs(c).edit().putString("weight_sources", raw).apply()
        }
        return imported
    }

    // --- Rappel de pesée hebdomadaire ---
    fun weighEnabled(c: Context) = prefs(c).getBoolean("weigh_enabled", true)
    fun setWeighEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("weigh_enabled", v).apply()
    /** Jour Calendar (1 = dimanche... 7 = samedi), lundi par défaut. */
    fun weighDay(c: Context) = prefs(c).getInt("weigh_day", Calendar.MONDAY)
    fun setWeighDay(c: Context, day: Int) =
        prefs(c).edit().putInt("weigh_day", day).apply()
    fun weighHour(c: Context) = prefs(c).getInt("weigh_h", 8)
    fun weighMinute(c: Context) = prefs(c).getInt("weigh_m", 0)
    fun setWeighTime(c: Context, h: Int, m: Int) =
        prefs(c).edit().putInt("weigh_h", h).putInt("weigh_m", m).apply()

    // --- Pas Google Fit du jour, pour le bilan du soir ---
    fun setHealthStepsToday(c: Context, steps: Long) {
        prefs(c).edit()
           .putString("health_steps_date", todayKey())
           .putLong("health_steps_value", steps)
           .apply()
    }

    /** Pas du jour : Google Fit si synchronisé aujourd'hui, sinon compteur du téléphone. */
    fun stepsTodayBest(c: Context): Int {
        val p = prefs(c)
        if (p.getString("health_steps_date", null) == todayKey()) {
            return p.getLong("health_steps_value", -1L).toInt()
        }
        return stepsForDay(c, todayKey())
    }

    // --- Montre Kieslect : dernières valeurs + historique 7 jours (local) ---
    fun saveWatchSnapshot(c: Context, snap: HealthSteps.WatchSnapshot) {
        val e = prefs(c).edit()
        snap.heartRateBpm?.let { e.putLong("watch_hr_bpm", it) }
        snap.heartRateTime?.let { e.putLong("watch_hr_time", it.toEpochMilli()) }
        snap.spo2Percent?.let { e.putFloat("watch_spo2", it.toFloat()) }
        snap.spo2Time?.let { e.putLong("watch_spo2_time", it.toEpochMilli()) }
        snap.lastSleep?.let {
            e.putLong("watch_sleep_start", it.start.toEpochMilli())
            e.putLong("watch_sleep_end", it.end.toEpochMilli())
        }
        for ((day, avg) in snap.heartRateAvgByDay) {
            e.putLong("watch_hr_avg_$day", avg)
        }
        for ((day, minutes) in snap.sleepMinutesByDay) {
            e.putLong("watch_sleep_min_$day", minutes)
        }
        e.apply()
    }

    fun watchHeartRate(c: Context): Pair<Long, Long>? {
        val bpm = prefs(c).getLong("watch_hr_bpm", -1L)
        val time = prefs(c).getLong("watch_hr_time", -1L)
        return if (bpm > 0 && time > 0) bpm to time else null
    }

    fun watchSpo2(c: Context): Pair<Double, Long>? {
        val value = prefs(c).getFloat("watch_spo2", -1f)
        val time = prefs(c).getLong("watch_spo2_time", -1L)
        return if (value > 0f && time > 0) value.toDouble() to time else null
    }

    /** (début, fin) en millisecondes de la dernière nuit connue. */
    fun watchLastSleep(c: Context): Pair<Long, Long>? {
        val start = prefs(c).getLong("watch_sleep_start", -1L)
        val end = prefs(c).getLong("watch_sleep_end", -1L)
        return if (start > 0 && end > start) start to end else null
    }

    fun watchHeartRateAvgForDay(c: Context, dayKey: String): Long =
        prefs(c).getLong("watch_hr_avg_$dayKey", -1L)

    fun watchSleepMinutesForDay(c: Context, dayKey: String): Long =
        prefs(c).getLong("watch_sleep_min_$dayKey", -1L)

    // --- v1.7 : tour de taille (cm, local) ---
    fun waistEntries(c: Context): List<Pair<String, Double>> {
        val raw = prefs(c).getString("waists", "")?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { part ->
            val kv = part.split("=")
            if (kv.size!= 2) null else kv[1].toDoubleOrNull()?.let { kv[0] to it }
        }.sortedBy { it.first }
    }
    fun addWaist(c: Context, cm: Double) {
        val today = todayKey()
        val entries = waistEntries(c).filter { it.first!= today } + (today to cm)
        val raw = entries.sortedBy { it.first }.joinToString(";") { "${it.first}=${it.second}" }
        prefs(c).edit().putString("waists", raw).apply()
    }
    fun waistReminderEnabled(c: Context) = prefs(c).getBoolean("waist_reminder", true)
    fun setWaistReminderEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("waist_reminder", v).apply()

    // --- v1.7 : sommeil manuel (minutes par jour de réveil) ---
    fun manualSleepMinutes(c: Context, dayKey: String): Long =
        prefs(c).getLong("sleep_manual_$dayKey", -1L)
    fun setManualSleep(c: Context, bedMin: Int, wakeMin: Int): Long {
        var minutes = (wakeMin - bedMin).toLong()
        if (minutes <= 0) minutes += 24 * 60
        prefs(c).edit()
           .putLong("sleep_manual_${todayKey()}", minutes)
           .putInt("sleep_manual_bed", bedMin)
           .putInt("sleep_manual_wake", wakeMin)
           .apply()
        return minutes
    }
    fun manualSleepBed(c: Context) = prefs(c).getInt("sleep_manual_bed", 23 * 60)
    fun manualSleepWake(c: Context) = prefs(c).getInt("sleep_manual_wake", 7 * 60)

    // --- Taille (IMC) : 0 = non configurée (installation neuve) ---
    fun heightCm(c: Context) = prefs(c).getInt("height_cm", 0)
    fun setHeightCm(c: Context, v: Int) = prefs(c).edit().putInt("height_cm", v).apply()
    fun weeklyStepGoal(c: Context) = prefs(c).getInt("weekly_step_goal", 70000)
    fun setWeeklyStepGoal(c: Context, v: Int) =
        prefs(c).edit().putInt("weekly_step_goal", v).apply()

    // --- v1.7 : badges ---
    fun earnedBadges(c: Context): Map<String, String> {
        val raw = prefs(c).getString("badges_earned", "")?: ""
        if (raw.isBlank()) return emptyMap()
        return raw.split(";").mapNotNull { part ->
            val kv = part.split("=")
            if (kv.size!= 2) null else kv[0] to kv[1]
        }.toMap()
    }
    fun saveEarnedBadges(c: Context, map: Map<String, String>) {
        val raw = map.entries.sortedBy { it.key }
           .joinToString(";") { "${it.key}=${it.value}" }
        prefs(c).edit().putString("badges_earned", raw).apply()
    }
    fun badgesInitialized(c: Context) = prefs(c).getBoolean("badges_init", false)
    fun setBadgesInitialized(c: Context) =
        prefs(c).edit().putBoolean("badges_init", true).apply()

    // --- v1.7 : rappel de marche ---
    fun walkEnabled(c: Context) = prefs(c).getBoolean("walk_enabled", false)
    fun setWalkEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("walk_enabled", v).apply()
    fun walkInterval(c: Context) = prefs(c).getInt("walk_interval", 60)
    fun setWalkInterval(c: Context, v: Int) =
        prefs(c).edit().putInt("walk_interval", v).apply()
    fun walkStartHour(c: Context) = prefs(c).getInt("walk_start_h", 9)
    fun walkStartMinute(c: Context) = prefs(c).getInt("walk_start_m", 0)
    fun walkEndHour(c: Context) = prefs(c).getInt("walk_end_h", 18)
    fun walkEndMinute(c: Context) = prefs(c).getInt("walk_end_m", 0)
    fun setWalkWindow(c: Context, sh: Int, sm: Int, eh: Int, em: Int) =
        prefs(c).edit().putInt("walk_start_h", sh).putInt("walk_start_m", sm)
           .putInt("walk_end_h", eh).putInt("walk_end_m", em).apply()

    // --- v1.8 : sauvegarde Google Drive via le sélecteur Android ---
    fun driveBackupLastAt(c: Context) =
        prefs(c).getLong("drive_backup_last_at", 0L)
    fun setDriveBackupLastAt(c: Context, value: Long) =
        prefs(c).edit().putLong("drive_backup_last_at", value).apply()
    fun driveReminderEnabled(c: Context) =
        prefs(c).getBoolean("drive_reminder_enabled", true)
    fun setDriveReminderEnabled(c: Context, v: Boolean) =
        prefs(c).edit().putBoolean("drive_reminder_enabled", v).apply()

    // --- v2.0 : synchronisation automatique Google Drive (appDataFolder) ---
    fun driveAccount(c: Context) = prefs(c).getString("drive_account", "")?: ""
    fun setDriveAccount(c: Context, v: String) =
        prefs(c).edit().putString("drive_account", v).apply()
    fun driveSyncFreq(c: Context) = prefs(c).getString("drive_sync_freq", "daily")?: "daily"
    fun setDriveSyncFreq(c: Context, v: String) =
        prefs(c).edit().putString("drive_sync_freq", v).apply()
    fun driveSyncLastAt(c: Context) = prefs(c).getLong("drive_sync_last_at", 0L)
    fun setDriveSyncLastAt(c: Context, v: Long) =
        prefs(c).edit().putLong("drive_sync_last_at", v).apply()
    fun driveSyncHash(c: Context) = prefs(c).getString("drive_sync_hash", "")?: ""
    fun setDriveSyncHash(c: Context, v: String) =
        prefs(c).edit().putString("drive_sync_hash", v).apply()

    // --- v1.7 : sauvegarde / restauration JSON de toutes les données locales ---
    fun exportJson(c: Context): String {
        val root = org.json.JSONObject()
        root.put("app", "Sante")
        root.put("format", 1)
        root.put("exportedAt", todayKey())
        val data = org.json.JSONObject()
        for ((key, value) in prefs(c).all) {
            if (key.startsWith("drive_sync_") || key == "drive_backup_last_at") continue
            // v2.2 : la clé API du coach IA ne part JAMAIS dans une sauvegarde.
            // (Elle vit dans un fichier de préférences séparé, ceci est une
            // double sécurité.)
            if (key.startsWith("ai_") || key.startsWith("key_") ||
                key.contains("api_key", ignoreCase = true)
            ) continue
            // v2.5 : le verrouillage par empreinte est propre à ce téléphone.
            if (key == "security_biometric_lock") continue
            if (key == "security_auto_fingerprint") continue
            // v2.6 : l'affichage urgence sur écran verrouillé aussi.
            if (key == "v26_emerg_lock") continue
            val entry = org.json.JSONObject()
            when (value) {
                is Boolean -> { entry.put("t", "b"); entry.put("v", value) }
                is Int -> { entry.put("t", "i"); entry.put("v", value) }
                is Long -> { entry.put("t", "l"); entry.put("v", value) }
                is Float -> { entry.put("t", "f"); entry.put("v", value.toDouble()) }
                is String -> { entry.put("t", "s"); entry.put("v", value) }
                else -> continue
            }
            data.put(key, entry)
        }
        root.put("data", data)
        // v1.9 : photo de profil incluse dans la sauvegarde (base64, ~512px).
        val photo = ProfilePhotoView.photoFile(c)
        if (photo.exists()) {
            try {
                root.put(
                    "profilePhotoBase64",
                    android.util.Base64.encodeToString(
                        photo.readBytes(), android.util.Base64.NO_WRAP
                    )
                )
            } catch (e: Exception) {
                // Photo illisible : la sauvegarde part sans elle.
            }
        }
        return root.toString(2)
    }

    /** Remplace toutes les données locales par celles du fichier. Lève une exception si invalide. */
    fun importJson(c: Context, text: String): Int {
        val root = org.json.JSONObject(text)
        require(ProfileLogic.isBackupAppId(root.optString("app"))) { "fichier non reconnu" }
        val data = root.getJSONObject("data")
        // v2.5 : le verrouillage de CE téléphone survit à la restauration.
        val keepLock = biometricLockEnabled(c)
        val keepAutoFp = autoFingerprintEnabled(c)
        val keepEmergLock = Data26.emergencyOnLock(c)
        val editor = prefs(c).edit().clear()
        editor.putBoolean("security_biometric_lock", keepLock)
        editor.putBoolean("security_auto_fingerprint", keepAutoFp)
        editor.putBoolean("v26_emerg_lock", keepEmergLock)
        var count = 0
        val keys = data.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            // v2.2 : une sauvegarde ne peut jamais injecter de clé API.
            if (key.startsWith("ai_") || key.startsWith("key_") ||
                key.contains("api_key", ignoreCase = true)
            ) continue
            // v2.5 : une sauvegarde ne peut pas activer le verrouillage.
            if (key == "security_biometric_lock") continue
            if (key == "security_auto_fingerprint") continue
            // v2.6 : ni l'affichage urgence sur l'écran verrouillé.
            if (key == "v26_emerg_lock") continue
            val entry = data.getJSONObject(key)
            when (entry.optString("t")) {
                "b" -> editor.putBoolean(key, entry.getBoolean("v"))
                "i" -> editor.putInt(key, entry.getInt("v"))
                "l" -> editor.putLong(key, entry.getLong("v"))
                "f" -> editor.putFloat(key, entry.getDouble("v").toFloat())
                "s" -> editor.putString(key, entry.getString("v"))
                else -> continue
            }
            count++
        }
        editor.apply()
        // Ancienne sauvegarde sans profil v3.0.0 : mêmes valeurs
        // effectives que l'ancienne version, comme à la mise à jour.
        ensureProfileMigration(prefs(c))
        // v1.9 : restaurer (ou retirer) la photo de profil de la sauvegarde.
        try {
            val photo = ProfilePhotoView.photoFile(c)
            val b64 = root.optString("profilePhotoBase64", "")
            if (b64.isNotEmpty()) {
                photo.writeBytes(
                    android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
                )
            } else if (photo.exists()) {
                photo.delete()
            }
        } catch (e: Exception) {
            // Photo de sauvegarde illisible : les données restent restaurées.
        }
        return count
    }
}
