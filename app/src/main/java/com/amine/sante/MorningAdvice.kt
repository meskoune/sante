package com.amine.sante

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Conseil du matin du Coach IA (v2.4), condition précisée  :
 * il ne fonctionne QUE si la clé API est enregistrée ET si l'option
 * « Conseil du Coach IA chaque matin » est activée dans les paramètres.
 * Si l'une des deux conditions manque, aucune requête n'est envoyée et
 * aucune notification de conseil n'est affichée.
 *
 * Un seul conseil par jour : la date du dernier conseil est conservée,
 * l'alarme quotidienne et le rattrapage à l'ouverture de l'app ne
 * peuvent pas produire de doublon. Erreurs silencieuses côté
 * notification, mais visibles dans la carte Coach IA.
 */
object MorningAdvice {

    @Volatile
    private var running = false

    /** Les deux conditions strictes de l'utilisateur, réunies. */
    fun conditionsMet(c: Context): Boolean =
        Prefs.morningAdviceEnabled(c) && AiCoach.hasApiKey(c)

    /**
     * Minute effective du conseil : l'heure choisie, décalée après le
     * s'hour pendant le Ramadan si elle tombe avant, et après le réveil
     * si elle tombe dans la fenêtre du mode nuit.
     */
    fun effectiveMinute(c: Context): Int {
        var minute = Prefs.morningAdviceHour(c) * 60 +
            Prefs.morningAdviceMinute(c)
        repeat(4) {
            var changed = false
            if (Data23.ramadan(c) && minute < Data23.suhurMin(c)) {
                minute = Data23.suhurMin(c)
                changed = true
            }
            if (Prefs.nightEnabled(c)) {
                val nightStart = Prefs.nightStartHour(c) * 60 +
                    Prefs.nightStartMinute(c)
                val nightEnd = Prefs.nightEndHour(c) * 60 +
                    Prefs.nightEndMinute(c)
                if (Logic.isNight(minute, nightStart, nightEnd)) {
                    minute = nightEnd
                    changed = true
                }
            }
            if (!changed) return minute
        }
        return minute
    }

    /** Déclenchement d'aujourd'hui à la minute effective. */
    fun triggerToday(c: Context, now: Long = System.currentTimeMillis()): Long {
        val minute = effectiveMinute(c)
        return Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, minute / 60)
            set(Calendar.MINUTE, minute % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** Prochain déclenchement (aujourd'hui si à venir, sinon demain). */
    fun nextTrigger(c: Context, now: Long = System.currentTimeMillis()): Long {
        val today = triggerToday(c, now)
        return if (today > now) today else today + 24L * 60 * 60 * 1000
    }

    /**
     * Rattrapage à l'ouverture de l'app : si l'heure du conseil est
     * passée depuis moins de 4 heures et qu'aucun conseil n'a été reçu
     * aujourd'hui, on le demande maintenant (affiché dans la carte,
     * sans notification puisque l'utilisateur est déjà dans l'application).
     */
    fun maybeCatchUp(c: Context, onDone: (String) -> Unit) {
        if (!conditionsMet(c)) return
        val now = System.currentTimeMillis()
        val trigger = triggerToday(c, now)
        if (now < trigger || now > trigger + 4L * 60 * 60 * 1000) return
        if (Prefs.morningAdviceLastDate(c) == Prefs.todayKey()) return
        CoroutineScope(Dispatchers.Main).launch {
            val result = run(c, notify = false, catchUp = true)
            if (result!= "skipped") onDone(result)
        }
    }

    /**
     * Génère le conseil du jour si les conditions sont réunies.
     * Retourne "ok", "error" ou "skipped" (condition manquante, déjà
     * fait aujourd'hui, ou tentative trop récente).
     */
    suspend fun run(c: Context, notify: Boolean, catchUp: Boolean): String {
        // Condition stricte de l'utilisateur : option activée ET clé enregistrée.
        if (!conditionsMet(c)) return "skipped"
        val today = Prefs.todayKey()
        if (Prefs.morningAdviceLastDate(c) == today) return "skipped"
        val now = System.currentTimeMillis()
        if (Prefs.morningAdviceAttemptDate(c) == today) {
            val throttle = if (catchUp) 60L * 60 * 1000 else 10L * 60 * 1000
            if (now - Prefs.morningAdviceAttemptMillis(c) < throttle) {
                return "skipped"
            }
        }
        synchronized(this) {
            if (running) return "skipped"
            running = true
        }
        try {
            // Tentative marquée avant l'envoi : pas de doublon possible
            // entre l'alarme et l'ouverture de l'app.
            Prefs.recordMorningAdviceAttempt(c, now)
            val arabic = I18n.isArabic(c)
            val question = if (arabic) {
                "أعطني نصيحة الصباح لليوم في جملتين أو ثلاث جمل قصيرة " +
                    "وعملية، بناء على أرقام الأمس وهدف اليوم. شجّعني " +
                    "واقترح عملا واحدا واضحا لليوم. دون أي تشخيص طبي."
            } else {
                "Donne-moi mon conseil du matin pour aujourd'hui, en " +
                    "2 ou 3 phrases courtes et concrètes, à partir de " +
                    "mes chiffres d'hier et de mon objectif du jour. " +
                    "Encourage-moi et propose une seule action claire " +
                    "pour aujourd'hui. Aucun diagnostic médical."
            }
            val result = AiCoach.ask(
                c, question, summary(c, arabic), arabic,
                maxTokens = 350, includeHistory = false
            )
            return when (result) {
                is AiCoach.Result.Ok -> {
                    Prefs.saveMorningAdvice(c, result.text)
                    // v2.6 : lecture vocale du résumé + conseil, seulement
                    // si l'utilisateur a activé l'option (les conditions du conseil
                    // sont déjà vérifiées ci-dessus).
                    if (Data26.ttsWithAdvice(c)) {
                        MorningVoice.speak(
                            c,
                            Data26.morningSummaryText(c) + " " + result.text
                        )
                    }
                    if (notify) {
                        // v2.9.5 : + premier verre d'eau, « J'ai bu ».
                        Scheduler.notifyMorningAdvice(
                            c,
                            I18n.t(
                                c, "☀️ Ton conseil du matin",
                                "☀️ نصيحة الصباح الخاصة بك"
                            ),
                            result.text
                        )
                    }
                    "ok"
                }
                is AiCoach.Result.Error -> {
                    // Silencieux côté notification, visible dans la carte.
                    Prefs.saveMorningAdviceError(c, errorText(c, result))
                    "error"
                }
            }
        } finally {
            synchronized(this) { running = false }
        }
    }

    /** Résumé de la veille + objectif du jour, envoyé avec la demande. */
    private fun summary(c: Context, arabic: Boolean): String {
        val goal = Prefs.effectiveStepGoal(c)
        val yesterdaySteps = Prefs.bestStepsForDay(c, Prefs.dayKey(1))
        val yesterdayWater = Prefs.waterForDay(c, Prefs.dayKey(1))
        val sleepMinutes = Prefs.watchSleepMinutesForDay(c, Prefs.todayKey())
           .takeIf { it > 0 }
           ?: Prefs.watchSleepMinutesForDay(c, Prefs.dayKey(1))
               .takeIf { it > 0 }
           ?: Prefs.manualSleepMinutes(c, Prefs.todayKey()).takeIf { it > 0 }
           ?: Prefs.manualSleepMinutes(c, Prefs.dayKey(1)).takeIf { it > 0 }
        val lastWeight = Prefs.weightEntries(c).lastOrNull()
        val days = (0..13).map { Prefs.bestStepsForDay(c, Prefs.dayKey(it)) }
        val streak = Logic.streak(days, goal)
        val stop = if (Data23.ramadan(c)) {
            Data23.fmtMinutes(Data23.suhurMin(c))
        } else {
            "%02d:%02d".format(Prefs.stopHour(c), Prefs.stopMinute(c))
        }
        return if (arabic) {
            buildString {
                append("خطوات الأمس: ${yesterdaySteps.coerceAtLeast(0)} / هدف $goal.\n")
                append("ماء الأمس: $yesterdayWater كوب.\n")
                if (sleepMinutes!= null) {
                    append(
                        "نوم الليلة الماضية: ${sleepMinutes / 60} س " +
                            "${sleepMinutes % 60} د.\n"
                    )
                }
                if (lastWeight != null) {
                    val target = Prefs.targetWeightKg(c)
                    if (target != null) append(
                        "آخر وزن: ${lastWeight.second} كلغ، الهدف " +
                            "${ProfileLogic.formatKg(target)} كلغ، المتبقي " +
                            "${(lastWeight.second - target).coerceAtLeast(0.0)} كلغ.\n"
                    ) else append("آخر وزن: ${lastWeight.second} كلغ.\n")
                }
                append("سلسلة الأيام الناجحة: $streak يوم.\n")
                append("هدف خطوات اليوم: $goal. وقت التوقف عن الأكل: $stop.")
                if (Data23.ramadan(c)) {
                    append(
                        "\nنحن في رمضان: الفطور " +
                            "${Data23.fmtMinutes(Data23.ftourMin(c))}، " +
                            "السحور ${Data23.fmtMinutes(Data23.suhurMin(c))}."
                    )
                }
            }
        } else {
            buildString {
                append(
                    "Pas d'hier : ${yesterdaySteps.coerceAtLeast(0)} / " +
                        "objectif $goal.\n"
                )
                append("Eau d'hier : $yesterdayWater verre(s).\n")
                if (sleepMinutes!= null) {
                    append(
                        "Sommeil nuit dernière : ${sleepMinutes / 60} h " +
                            "${sleepMinutes % 60} min.\n"
                    )
                }
                if (lastWeight != null) {
                    val target = Prefs.targetWeightKg(c)
                    if (target != null) append(
                        "Dernier poids : ${lastWeight.second} kg, objectif " +
                            "${ProfileLogic.formatKg(target)} kg, reste " +
                            "${(lastWeight.second - target).coerceAtLeast(0.0)} kg.\n"
                    ) else append("Dernier poids : ${lastWeight.second} kg.\n")
                }
                append("Série de jours réussis : $streak jour(s).\n")
                append(
                    "Objectif de pas du jour : $goal. " +
                        "Heure d'arrêt de manger : $stop."
                )
                if (Data23.ramadan(c)) {
                    append(
                        "\nNous sommes en Ramadan : ftour à " +
                            "${Data23.fmtMinutes(Data23.ftourMin(c))}, " +
                            "s'hour à ${Data23.fmtMinutes(Data23.suhurMin(c))}."
                    )
                }
            }
        }
    }

    /** Erreur du matin, formulée simplement pour la carte Coach IA. */
    private fun errorText(c: Context, error: AiCoach.Result.Error): String {
        val label = AiCoach.providerLabel(AiCoach.provider(c))
        val detail = if (error.detail.isNotBlank()) " (${error.detail})" else ""
        return when {
            error.kind == "no_key" -> I18n.t(
                c,
                "Aucune clé $label enregistrée.",
                "لا يوجد مفتاح $label محفوظ."
            )
            error.kind == "network" -> I18n.t(
                c,
                "Pas de connexion internet, ou $label ne répond pas.$detail",
                "لا يوجد اتصال بالإنترنت، أو $label لا يرد.$detail"
            )
            error.httpCode == 401 || error.httpCode == 403 -> I18n.t(
                c,
                "Clé $label refusée : invalide, expirée ou sans " +
                    "autorisation.$detail",
                "تم رفض مفتاح $label: غير صالح أو منتهٍ أو بدون إذن.$detail"
            )
            error.httpCode == 429 -> I18n.t(
                c,
                "Quota $label atteint ou trop de demandes.$detail",
                "تم بلوغ حصة $label أو كثرة الطلبات.$detail"
            )
            error.httpCode == 400 || error.httpCode == 404 ||
                error.httpCode == 410 -> I18n.t(
                c,
                "$label refuse la demande : modèle « ${AiCoach.model(c)} » " +
                    "peut-être inconnu, ou clé mal copiée.$detail",
                "يرفض $label الطلب: ربما النموذج «${AiCoach.model(c)}» " +
                    "غير معروف، أو المفتاح منسوخ بشكل خاطئ.$detail"
            )
            else -> I18n.t(
                c,
                "Erreur $label (code ${error.httpCode}).$detail",
                "خطأ $label (الرمز ${error.httpCode}).$detail"
            )
        }
    }
}
