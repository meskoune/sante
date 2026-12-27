package com.amine.sante

import android.content.Context
import java.util.Calendar

/** Nouveautés v1.7 : IMC, calories, badges, objectif semaine, messages du matin. */
object Extras17 {

    fun bmi(weightKg: Double, heightCm: Int): Double {
        val m = heightCm / 100.0
        return if (m > 0) weightKg / (m * m) else 0.0
    }

    /** Zone IMC, formulée simplement et sans jugement. */
    fun bmiZone(c: Context, bmi: Double): String = when {
        bmi < 18.5 -> I18n.t(c, "zone basse", "منطقة منخفضة")
        bmi < 25.0 -> I18n.t(c, "zone d'équilibre", "منطقة التوازن")
        bmi < 30.0 -> I18n.t(c, "zone de surpoids", "منطقة الوزن الزائد")
        else -> I18n.t(c, "zone d'obésité", "منطقة السمنة")
    }

    /** Estimation honnête : ~0,4 kcal par kg et par 1 000 pas. */
    fun caloriesEstimate(steps: Int, weightKg: Double): Int =
        if (steps <= 0) 0 else (steps * weightKg * 0.0004).toInt()

    /** Pas de la semaine en cours, du lundi à aujourd'hui. */
    fun weekSteps(c: Context): Int {
        val cal = Calendar.getInstance()
        val dow = cal.get(Calendar.DAY_OF_WEEK) // 1 dim.. 7 sam
        val sinceMonday = (dow + 5) % 7
        var total = 0
        for (ago in 0..sinceMonday) {
            val v = Prefs.bestStepsForDay(c, Prefs.dayKey(ago))
            if (v > 0) total += v
        }
        return total
    }

    data class Badge(
        val id: String, val emoji: String,
        val fr: String, val ar: String,
        val earned: (Context) -> Boolean
    )

    private fun anyDaySteps(c: Context, threshold: Int): Boolean =
        (0..60).any { Prefs.bestStepsForDay(c, Prefs.dayKey(it)) >= threshold }

    private fun streakNow(c: Context): Int {
        val days = (0..30).map { Prefs.bestStepsForDay(c, Prefs.dayKey(it)) }
        return Logic.streak(days, Prefs.effectiveStepGoal(c))
    }

    private fun kgLost(c: Context): Double {
        val entries = Prefs.weightEntries(c)
        val last = entries.lastOrNull()?.second ?: return 0.0
        val start = Prefs.startWeightKg(c) ?: entries.first().second
        return start - last
    }

    /**
     * Badges dynamiques : les paliers suivent la route départ -> cible
     * de l'utilisateur (identifiants "palier<valeur>" conservés pour
     * les anciens paliers). Sans profil configuré, pas de badge de
     * palier ni d'objectif.
     */
    fun badges(c: Context): List<Badge> {
        val startW = Prefs.startWeightKg(c)
        val targetW = Prefs.targetWeightKg(c)
        val list = mutableListOf(
            Badge("steps10k", "🥇", "Médaille 10 000 pas en une journée",
                "ميدالية 10,000 خطوة في يوم واحد") { anyDaySteps(it, 10_000) },
            Badge("steps15k", "🏅", "Médaille 15 000 pas en une journée",
                "ميدالية 15,000 خطوة في يوم واحد") { anyDaySteps(it, 15_000) },
            Badge("streak3", "🔥", "Série de 3 jours réussis",
                "سلسلة 3 أيام ناجحة") { streakNow(it) >= 3 },
            Badge("streak7", "🏆", "Trophée série de 7 jours",
                "كأس سلسلة 7 أيام") { streakNow(it) >= 7 },
            Badge("kg1", "⭐", "Premier kilo perdu", "أول كيلوغرام مفقود") { kgLost(it) >= 1.0 },
            Badge("kg5", "🌟", "5 kilos perdus", "5 كيلوغرامات مفقودة") { kgLost(it) >= 5.0 },
            Badge("kg10", "💫", "10 kilos perdus", "10 كيلوغرامات مفقودة") { kgLost(it) >= 10.0 }
        )
        if (targetW != null) {
            val t = ProfileLogic.formatKg(targetW)
            list.add(
                Badge("kg25", "👑", "Objectif $t kg atteint",
                    "تحقق هدف $t كلغ") { lastWeight(it) <= targetW }
            )
        }
        list.addAll(listOf(
            Badge("water8", "💧", "8 verres d'eau en une journée",
                "8 أكواب ماء في يوم واحد") {
                (0..30).any { d -> Prefs.waterForDay(it, Prefs.dayKey(d)) >= 8 }
            },
            Badge("first_weigh", "⚖️", "Première pesée enregistrée",
                "أول قياس وزن مسجل") { Prefs.weightEntries(it).isNotEmpty() },
            Badge("first_waist", "📏", "Premier tour de taille mesuré",
                "أول قياس لمحيط الخصر") { Prefs.waistEntries(it).isNotEmpty() },
            Badge("week_goal", "🎯", "Objectif de pas de la semaine atteint",
                "تحقق هدف خطوات الأسبوع") { weekSteps(it) >= Prefs.weeklyStepGoal(it) }
        ))
        // Récompense à chaque palier de la route de l'utilisateur.
        for (palier in ProfileLogic.paliers(startW, targetW).drop(1)) {
            val label = ProfileLogic.formatKg(palier)
            val isGoal = palier == targetW
            list.add(
                Badge(
                    "palier$label", if (isGoal) "👑" else "🏁",
                    if (isGoal) "Palier $label kg atteint : objectif!"
                    else "Palier $label kg atteint",
                    if (isGoal) "تم بلوغ $label كلغ: الهدف!"
                    else "تم بلوغ $label كلغ"
                ) { lastWeight(it) <= palier }
            )
        }
        return list
    }

    private fun lastWeight(c: Context): Double =
        Prefs.weightEntries(c).lastOrNull()?.second?: Double.MAX_VALUE

    private fun routeTextFr(c: Context): String {
        val startW = Prefs.startWeightKg(c)
        val targetW = Prefs.targetWeightKg(c)
        return if (startW != null && targetW != null)
            "De ${ProfileLogic.formatKg(startW)} kg vers " +
                "${ProfileLogic.formatKg(targetW)} kg, "
        else ""
    }

    private fun routeTextAr(c: Context): String {
        val startW = Prefs.startWeightKg(c)
        val targetW = Prefs.targetWeightKg(c)
        return if (startW != null && targetW != null)
            "من ${ProfileLogic.formatKg(startW)} إلى " +
                "${ProfileLogic.formatKg(targetW)} كلغ، "
        else ""
    }

    /**
     * Vérifie les badges ; notifie pour chaque nouveau badge gagné.
     * Au tout premier contrôle (mise à jour v1.7), les badges déjà mérités
     * sont enregistrés en silence pour éviter une rafale de notifications.
     */
    fun checkBadges(c: Context) {
        val earned = Prefs.earnedBadges(c).toMutableMap()
        val firstRun =!Prefs.badgesInitialized(c)
        var changed = false
        for (badge in badges(c)) {
            if (badge.id!in earned && runCatching { badge.earned(c) }.getOrDefault(false)) {
                earned[badge.id] = Prefs.todayKey()
                changed = true
                if (!firstRun) {
                    // v2.5 : message spécial pour les paliers de poids.
                    val milestone = badge.id.startsWith("palier")
                    Scheduler.notify(
                        c, 2100 + badge.id.hashCode().mod(90),
                        if (milestone) I18n.t(
                            c, "🏁 Palier franchi!",
                            "🏁 تم تجاوز مرحلة!"
                        ) else I18n.t(
                            c, "${badge.emoji} Nouveau badge!",
                            "${badge.emoji} شارة جديدة!"
                        ),
                        if (milestone) I18n.t(
                            c,
                            "${badge.fr}. " +
                                routeTextFr(c) +
                                "Tu avances pour de vrai. Fier de toi!",
                            "${badge.ar}. " +
                                routeTextAr(c) +
                                "أنت تتقدم فعلا. فخور بك!"
                        ) else I18n.t(
                            c,
                            "Bravo, tu as gagné : ${badge.fr}.",
                            "أحسنت، ربحت: ${badge.ar}."
                        )
                    )
                }
            }
        }
        if (changed) Prefs.saveEarnedBadges(c, earned)
        if (firstRun) Prefs.setBadgesInitialized(c)
    }

    private val messages: List<Pair<String, String>> = listOf(
        "Un jour à la fois. Aujourd'hui compte." to "يوما بعد يوم. اليوم مهم.",
        "Tes pas d'hier prouvent que tu peux le refaire aujourd'hui." to "خطوات الأمس تثبت أنك تستطيع تكرارها اليوم.",
        "Bois, marche, respire : le trio gagnant." to "اشرب، امشِ، تنفس: الثلاثي الرابح.",
        "La régularité bat la perfection." to "الاستمرارية تتفوق على الكمال.",
        "Chaque verre d'eau est une petite victoire." to "كل كأس ماء انتصار صغير.",
        "Ton futur toi te remercie déjà." to "نفسك في المستقبل تشكرك من الآن.",
        "Petit pas, grand changement." to "خطوة صغيرة، تغيير كبير.",
        "Aujourd'hui, vise juste un peu mieux qu'hier." to "اليوم، اهدف إلى أفضل قليلا من الأمس.",
        "La balance suit ceux qui persévèrent." to "الميزان يتبع من يثابر.",
        "Marche comme si ton objectif t'attendait au bout de la rue." to "امشِ كأن هدفك ينتظرك في نهاية الشارع.",
        "Le sommeil de cette nuit prépare la journée de demain." to "نوم هذه الليلة يجهز يوم الغد.",
        "Tu n'as pas à être parfait, juste présent chaque jour." to "لا تحتاج إلى الكمال، فقط الحضور كل يوم.",
        "10 minutes de marche valent mieux que 0." to "10 دقائق مشي أفضل من لا شيء.",
        "Ton corps te parle : écoute-le et bouge." to "جسمك يكلمك: اسمعه وتحرّك.",
        "La discipline, c'est choisir ton objectif plutôt que l'envie du moment." to "الانضباط هو اختيار هدفك بدل رغبة اللحظة.",
        "Un kilo à la fois vers ton objectif." to "كيلوغرام بعد كيلوغرام نحو هدفك.",
        "Commence la journée par un verre d'eau." to "ابدأ اليوم بكأس ماء.",
        "Les grandes transformations sont faites de journées ordinaires." to "التحولات الكبيرة تصنعها أيام عادية.",
        "Fier de toi pour chaque jour où tu continues." to "فخور بك في كل يوم تواصل فيه.",
        "Le meilleur moment pour marcher, c'est maintenant." to "أفضل وقت للمشي هو الآن.",
        "Garde le cap vers ton objectif, tu es en route." to "حافظ على الاتجاه نحو هدفك، أنت في الطريق.",
        "Ton énergie grandit avec chaque pas." to "طاقتك تكبر مع كل خطوة.",
        "Ce soir, ferme la cuisine à ton heure : tu tiens ta parole." to "هذا المساء، أغلق المطبخ في وقتك: أنت تفي بكلمتك.",
        "Mesurer, c'est déjà avancer." to "القياس هو في حد ذاته تقدم.",
        "Souris, tu construis ta santé." to "ابتسم، أنت تبني صحتك.",
        "Aucun jour n'est perdu si tu as marché un peu." to "لا يوم ضائع إذا مشيت قليلا.",
        "La constance d'aujourd'hui fait le résultat de demain." to "ثبات اليوم يصنع نتيجة الغد.",
        "Tu es plus fort que tes excuses." to "أنت أقوى من أعذارك."
    )

    fun morningMessage(c: Context): String {
        val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        val pair = messages[day % messages.size]
        return "🌅 " + I18n.t(c, pair.first, pair.second)
    }
}
