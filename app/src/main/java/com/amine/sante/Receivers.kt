package com.amine.sante

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            Scheduler.ACTION_WATER -> Scheduler.notifyWater(context)
            Scheduler.ACTION_WATER_DRANK -> {
                // Bouton « J'ai bu » dans la notification, sans ouvrir l'app.
                val total = Prefs.addWater(context, 1)
                StepsWidgetProvider.updateAll(context)
                Scheduler.notify(
                    context, 2001,
                    I18n.t(context, "💧 Verre enregistré, bravo!", "💧 تم تسجيل الكأس، أحسنت!"),
                    I18n.t(
                        context,
                        "Total aujourd'hui : $total verre(s) d'eau.",
                        "المجموع اليوم: $total كأس ماء."
                    )
                )
            }
            Scheduler.ACTION_WALK -> Scheduler.notify(
                context, 2008,
                I18n.t(context, "🚶 Lève-toi et marche 2 minutes", "🚶 قم وامشِ دقيقتين"),
                I18n.t(
                    context,
                    "Petite pause active : lève-toi et marche 2 minutes.",
                    "استراحة نشيطة قصيرة : قم وامشِ دقيقتين."
                )
            )
            Scheduler.ACTION_MED -> {
                val name = intent.getStringExtra("med_name")?: ""
                val time = intent.getStringExtra("med_time")?: ""
                Scheduler.notify(
                    context, 2010 + (name.hashCode() and 0x3F),
                    I18n.t(context, "💊 C'est l'heure : $name",
                        "💊 حان الوقت: $name"),
                    I18n.t(
                        context,
                        "Prends « $name » ($time), puis touche « Tout pris " +
                            "aujourd'hui » dans Santé, onglet Activité.",
                        "خذ «$name» ($time)، ثم اضغط «أخذت الكل اليوم» في التطبيق."
                    )
                )
            }
            Scheduler.ACTION_WEEKLY -> Scheduler.notify(
                context, 2007,
                I18n.t(context, "📅 Ton résumé de la semaine", "📅 ملخص أسبوعك"),
                WeekSummary.build(context)
            )
            Scheduler.ACTION_STOP -> {
                // Rappel d'arrêt + bilan du jour dans UNE seule notification,
                // pour éviter le doublon à la même heure.
                val steps = Prefs.stepsTodayBest(context)
                val goal = Prefs.effectiveStepGoal(context)
                val water = Prefs.waterCountToday(context)
                val stepsText = if (steps < 0) {
                    I18n.t(context, "Pas du jour : pas encore comptés.", "خطوات اليوم: لم تُحسب بعد.")
                } else {
                    val goalText = if (steps >= goal) I18n.t(
                        context, "objectif atteint, bravo!", "الهدف تحقق، أحسنت!"
                    ) else I18n.t(
                        context,
                        "objectif de %,d pas pas encore atteint.",
                        "هدف %,d خطوة لم يتحقق بعد."
                    ).format(goal).replace(',', ' ')
                    I18n.t(context, "Pas du jour : %,d, %s", "خطوات اليوم: %,d، %s")
                       .format(steps, goalText).replace(',', ' ')
                }
                val waterText = if (I18n.isArabic(context)) "$water كأس ماء"
                else if (water <= 1) "$water verre d'eau" else "$water verres d'eau"
                Scheduler.notify(
                    context, 2002,
                    if (Data23.ramadan(context)) I18n.t(
                        context,
                        "🌙 S'hour terminé, bon jeûne",
                        "🌙 انتهى السحور، صيام مقبول"
                    ) else I18n.t(
                        context,
                        "🍽️ C'est l'heure d'arrêter de manger",
                        "🍽️ حان وقت التوقف عن الأكل"
                    ),
                    if (Data23.ramadan(context)) I18n.t(
                        context,
                        "Le s'hour est terminé, le jeûne commence. " +
                            "Bilan de la nuit : $stepsText Eau : $waterText.",
                        "انتهى السحور وبدأ الصيام. حصيلة الليل: $stepsText الماء: $waterText."
                    ) else I18n.t(
                        context,
                        "Ton heure choisie est arrivée. On ferme la cuisine pour " +
                            "aujourd'hui.\nBilan du jour : $stepsText Eau : $waterText.",
                        "وصل الوقت الذي اخترته. نغلق المطبخ لهذا اليوم.\n" +
                            "حصيلة اليوم: $stepsText الماء: $waterText."
                    )
                )
            }
            Scheduler.ACTION_STOP_PRE -> Scheduler.notify(
                context, 2003,
                I18n.t(context, "🍽️ Plus que 15 minutes", "🍽️ بقيت 15 دقيقة"),
                I18n.t(
                    context,
                    "Dans 15 minutes, c'est l'heure d'arrêter de manger.",
                    "بعد 15 دقيقة يحين وقت التوقف عن الأكل."
                )
            )
            Scheduler.ACTION_FAST_PRE -> {
                if (!Data23.ramadan(context)) Scheduler.notify(
                    context, 2013,
                    I18n.t(context, "⏰ Fenêtre : plus que 30 minutes",
                        "⏰ النافذة: بقيت 30 دقيقة"),
                    I18n.t(
                        context,
                        "Ta fenêtre de repas ferme dans 30 minutes. " +
                            "Dîner léger maintenant si tu as faim, puis " +
                            "le jeûne commence.",
                        "تُغلق نافذة أكلك بعد 30 دقيقة. عشاء خفيف الآن " +
                            "إذا كنت جائعا، ثم يبدأ الصيام."
                    )
                )
            }
            Scheduler.ACTION_FAST_CLOSE -> {
                if (!Data23.ramadan(context)) {
                    val steps = Prefs.stepsTodayBest(context)
                    val water = Prefs.waterCountToday(context)
                    val bilan = I18n.t(
                        context,
                        "Bilan du jour : " +
                            (if (steps < 0) "pas pas encore comptés"
                             else "%,d pas".format(steps)
                                .replace(',', ' ')) +
                            ", $water verre(s) d'eau.",
                        "حصيلة اليوم: " +
                            (if (steps < 0) "الخطوات لم تُحسب بعد"
                             else "%,d خطوة".format(steps)
                                .replace(',', ' ')) +
                            "، $water كأس ماء."
                    )
                    Scheduler.notify(
                        context, 2014,
                        I18n.t(
                            context,
                            "🌙 Début du jeûne (${Data298.fastHoursToday(context)} h)",
                            "🌙 بداية الصيام (${Data298.fastHoursToday(context)} ساعة)"
                        ),
                        I18n.t(
                            context,
                            "Fenêtre fermée, on ferme la cuisine. Eau, " +
                                "café et thé sans sucre restent " +
                                "autorisés pendant le jeûne.\n$bilan",
                            "أُغلقت النافذة، نغلق المطبخ. الماء والقهوة " +
                                "والشاي دون سكر تبقى مسموحة أثناء " +
                                "الصيام.\n$bilan"
                        )
                    )
                }
            }
            Scheduler.ACTION_FAST_OPEN -> {
                if (!Data23.ramadan(context)) {
                    Data298.touch(context)
                    Scheduler.notify(
                        context, 2015,
                        I18n.t(context, "🍽️ Fin du jeûne, premier repas",
                            "🍽️ نهاية الصيام، الوجبة الأولى"),
                        I18n.t(
                            context,
                            "Bravo, jeûne terminé. Premier repas " +
                                "riche en protéines, en douceur : œufs, " +
                                "yaourt, sardines ou poulet, depuis tes " +
                                "aliments marocains dans l'application.",
                            "أحسنت، انتهى الصيام. وجبة أولى غنية " +
                                "بالبروتين، بهدوء: بيض، ياغورت، سردين أو " +
                                "دجاج، من أطعمتك المغربية في التطبيق."
                        )
                    )
                }
            }
            Scheduler.ACTION_FAST_DRINK -> {
                if (!Data23.ramadan(context)) Scheduler.notify(
                    context, 2016,
                    I18n.t(context, "💧 Pendant le jeûne : eau autorisée",
                        "💧 أثناء الصيام: الماء مسموح"),
                    I18n.t(
                        context,
                        "Plus que 2 heures avant ton premier repas. " +
                            "Bois de l'eau, café ou thé sans sucre si " +
                            "tu veux. Malaise? Romps le jeûne, santé " +
                            "d'abord, sans culpabiliser.",
                        "بقيت ساعتان قبل وجبتك الأولى. اشرب الماء أو " +
                            "القهوة أو الشاي دون سكر إذا شئت. توعك؟ " +
                            "اكسر الصيام، الصحة أولا، دون لوم."
                    )
                )
            }
            Scheduler.ACTION_WEIGH -> Scheduler.notify(
                context, 2005,
                I18n.t(context, "⚖️ C'est le jour de la pesée", "⚖️ اليوم يوم الوزن"),
                run {
                    val start = Prefs.startWeightKg(context)
                    val target = Prefs.targetWeightKg(context)
                    val routeFr = if (start != null && target != null)
                        "ta progression de ${ProfileLogic.formatKg(start)} kg " +
                            "vers ${ProfileLogic.formatKg(target)} kg."
                    else "ta progression vers ton objectif."
                    val routeAr = if (start != null && target != null)
                        "تقدمك من ${ProfileLogic.formatKg(start)} إلى " +
                            "${ProfileLogic.formatKg(target)} كلغ."
                    else "تقدمك نحو هدفك."
                    I18n.t(
                        context,
                        "Pèse-toi et note ton poids dans Santé pour suivre " +
                            routeFr +
                            if (Prefs.waistReminderEnabled(context))
                                " Mesure aussi ton tour de taille."
                            else "",
                        "زِن نفسك وسجّل وزنك في صحة لمتابعة " + routeAr +
                            if (Prefs.waistReminderEnabled(context))
                                " وقِس أيضا محيط خصرك."
                            else ""
                    )
                }
            )
            Scheduler.ACTION_DRIVE_SYNC -> {
                // Synchro Drive silencieuse : réussit si déjà autorisée.
                val pending = goAsync()
                DriveSync.backupNow(context, null) { _, _ -> pending.finish() }
                Handler(Looper.getMainLooper()).postDelayed(
                    { try { pending.finish() } catch (e: Exception) {} }, 60_000L
                )
            }
            Scheduler.ACTION_MORNING_ADVICE -> {
                // Conseil du matin : vérifie les deux conditions avant
                // tout envoi ; erreur silencieuse, visible dans la carte.
                val pending = goAsync()
                var finished = false
                fun finishOnce() {
                    if (!finished) {
                        finished = true
                        try { pending.finish() } catch (e: Exception) {}
                    }
                }
                CoroutineScope(Dispatchers.Main).launch {
                    try {
                        MorningAdvice.run(context, notify = true, catchUp = false)
                    } finally {
                        Scheduler.scheduleAll(context)
                        finishOnce()
                    }
                }
                Handler(Looper.getMainLooper()).postDelayed(
                    { finishOnce() }, 90_000L
                )
            }
            Scheduler.ACTION_LOCAL_BACKUP -> {
                // v2.6 : copie de sécurité nocturne dans le téléphone.
                Data26.writeLocalBackup(context)
            }
            Scheduler.ACTION_MIDNIGHT -> {
                readMidnightBaseline(context)
                Scheduler.checkProgressiveGoal(context)
                Extras17.checkBadges(context)
                StepsWidgetProvider.updateAll(context)
            }
        }
        // Chaque rappel reprogramme le suivant.
        Scheduler.scheduleAll(context)
    }

    /** Lit une fois le capteur de pas pour fixer la référence du nouveau jour. */
    private fun readMidnightBaseline(context: Context) {
        val sensorManager =
            context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager?: return
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?: return
        val pending = goAsync()
        var finished = false
        val handler = Handler(Looper.getMainLooper())
        lateinit var listener: SensorEventListener
        fun finish() {
            if (finished) return
            finished = true
            try {
                sensorManager.unregisterListener(listener)
            } catch (e: Exception) {
                // Rien à faire.
            }
            pending.finish()
        }
        listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent?) {
                val total = event?.values?.firstOrNull()?.toLong()
                if (total!= null) Prefs.setMidnightBaseline(context, total)
                finish()
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        try {
            sensorManager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            handler.postDelayed({ finish() }, 8_000L)
        } catch (e: Exception) {
            finish()
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        // Après redémarrage ou mise à jour de l'app, on reprogramme tout.
        Scheduler.scheduleAll(context)
    }
}
