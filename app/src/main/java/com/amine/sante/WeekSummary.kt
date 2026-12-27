package com.amine.sante

import android.content.Context
import java.util.Locale

/** Résumé des 7 derniers jours : pas, eau, poids. Texte partageable. */
object WeekSummary {

    private fun fmt(n: Int): String = "%,d".format(n).replace(',', ' ')

    /** includeWeight=false : partage v2.9.5 sans le poids (défaut là-bas). */
    fun build(context: Context, includeWeight: Boolean = true): String {
        val ar = I18n.isArabic(context)
        val lines = StringBuilder()
        lines.append(
            if (ar) "📅 أسبوعي في صحة\n" else "📅 Ma semaine Santé\n"
        )
        var totalSteps = 0
        var daysWithSteps = 0
        var totalWater = 0
        for (daysAgo in 6 downTo 0) {
            val key = Prefs.dayKey(daysAgo)
            val steps = Prefs.bestStepsForDay(context, key)
            val water = Prefs.waterForDay(context, key)
            totalWater += water
            if (steps >= 0) {
                totalSteps += steps
                daysWithSteps++
            }
            val label = if (daysAgo == 0) {
                if (ar) "اليوم" else "Aujourd'hui"
            } else Prefs.dayLabel(context, daysAgo)
            val stepsText = if (steps < 0) "—"
            else fmt(steps) + if (ar) " خطوة" else " pas"
            val waterText = if (ar) "$water كأس" else "$water verre(s)"
            lines.append("• ").append(label).append(" : ")
               .append(stepsText).append(" · ").append(waterText).append("\n")
        }
        val average = if (daysWithSteps > 0) totalSteps / daysWithSteps else 0
        lines.append(
            if (ar) {
                "المجموع: ${fmt(totalSteps)} خطوة، المعدل ${fmt(average)} في اليوم. الماء: $totalWater كأس.\n"
            } else {
                "Total : ${fmt(totalSteps)} pas, moyenne ${fmt(average)} par jour. Eau : $totalWater verre(s).\n"
            }
        )
        val goal = Prefs.effectiveStepGoal(context)
        val days = (0..6).map { Prefs.bestStepsForDay(context, Prefs.dayKey(it)) }
        val streak = Logic.streak(days, goal)
        lines.append(
            if (ar) "🔥 سلسلة الأيام الناجحة: $streak يوم (الهدف ${fmt(goal)} خطوة).\n"
            else "🔥 Série de jours réussis : $streak jour(s) (objectif ${fmt(goal)} pas).\n"
        )
        if (!includeWeight) return lines.toString().trim()
        // Poids : première et dernière pesée des 7 derniers jours, sinon dernières connues.
        val entries = Prefs.weightEntries(context)
        val weekStart = Prefs.dayKey(6)
        val weekEntries = entries.filter { it.first >= weekStart }
        fun kg(v: Double) = "%.1f".format(Locale.FRANCE, v)
        val startW = Prefs.startWeightKg(context)
        val targetW = Prefs.targetWeightKg(context)
        val goalFr = if (targetW != null)
            " Objectif : ${ProfileLogic.formatKg(targetW)} kg." else ""
        val goalAr = if (targetW != null)
            " الهدف: ${ProfileLogic.formatKg(targetW)} كلغ." else ""
        when {
            weekEntries.size >= 2 -> {
                val first = weekEntries.first().second
                val last = weekEntries.last().second
                val diff = last - first
                val diffText = (if (diff > 0) "+" else "") + kg(diff)
                lines.append(
                    if (ar) "⚖️ الوزن: من ${kg(first)} إلى ${kg(last)} كلغ ($diffText كلغ هذا الأسبوع).$goalAr"
                    else "⚖️ Poids : de ${kg(first)} à ${kg(last)} kg ($diffText kg cette semaine).$goalFr"
                )
            }
            entries.isNotEmpty() -> {
                val last = entries.last().second
                lines.append(
                    if (ar) "⚖️ آخر وزن: ${kg(last)} كلغ.$goalAr"
                    else "⚖️ Dernier poids : ${kg(last)} kg.$goalFr"
                )
            }
            else -> lines.append(
                if (ar) {
                    if (startW != null && targetW != null)
                        "⚖️ لا توجد قياسات وزن بعد. الهدف: من " +
                            "${ProfileLogic.formatKg(startW)} إلى " +
                            "${ProfileLogic.formatKg(targetW)} كلغ."
                    else "⚖️ لا توجد قياسات وزن بعد."
                } else {
                    if (startW != null && targetW != null)
                        "⚖️ Pas encore de pesée. Objectif : de " +
                            "${ProfileLogic.formatKg(startW)} à " +
                            "${ProfileLogic.formatKg(targetW)} kg."
                    else "⚖️ Pas encore de pesée."
                }
            )
        }
        return lines.toString().trim()
    }
}
