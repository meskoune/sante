package com.amine.sante

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Widget écran d'accueil : pas du jour, verres d'eau, objectif. Toucher ouvre l'app. */
class StepsWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context, manager: AppWidgetManager, ids: IntArray
    ) {
        for (id in ids) updateOne(context, manager, id)
    }

    companion object {
        fun updateAll(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, StepsWidgetProvider::class.java)
                )
                for (id in ids) updateOne(context, manager, id)
            } catch (e: Exception) {
                // Aucun widget placé ou service indisponible : rien à faire.
            }
        }

        private fun updateOne(context: Context, manager: AppWidgetManager, id: Int) {
            val steps = Prefs.stepsTodayBest(context)
            val goal = Prefs.effectiveStepGoal(context)
            val water = Prefs.waterCountToday(context)
            val views = RemoteViews(context.packageName, R.layout.widget_steps)
            views.setTextViewText(
                R.id.widgetSteps,
                if (steps < 0) "👣 —" else "👣 %,d".format(steps).replace(',', ' ')
            )
            views.setTextViewText(
                R.id.widgetGoal,
                I18n.t(
                    context,
                    "Objectif %,d pas".format(goal).replace(',', ' '),
                    "الهدف %,d خطوة".format(goal).replace(',', ' ')
                )
            )
            views.setTextViewText(
                R.id.widgetWater,
                I18n.t(context, "💧 $water verre(s) d'eau", "💧 $water كأس ماء")
            )
            val open = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                context, 3000, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widgetRoot, pi)
            manager.updateAppWidget(id, views)
        }
    }
}
