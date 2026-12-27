package com.amine.sante

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

object Scheduler {
    const val ACTION_WATER = "com.amine.sante.WATER"
    const val ACTION_STOP = "com.amine.sante.STOP_EATING"
    const val ACTION_STOP_PRE = "com.amine.sante.STOP_EATING_PRE"
    const val ACTION_MIDNIGHT = "com.amine.sante.MIDNIGHT_STEPS"
    const val ACTION_WEIGH = "com.amine.sante.WEIGH_IN"
    const val ACTION_WEEKLY = "com.amine.sante.WEEKLY_SUMMARY"
    const val ACTION_WATER_DRANK = "com.amine.sante.WATER_DRANK"
    const val ACTION_WALK = "com.amine.sante.WALK_REMINDER"
    const val ACTION_DRIVE_SYNC = "com.amine.sante.DRIVE_SYNC"
    const val ACTION_MED = "com.amine.sante.MED_REMINDER"
    const val ACTION_MORNING_ADVICE = "com.amine.sante.MORNING_ADVICE"
    const val ACTION_LOCAL_BACKUP = "com.amine.sante.LOCAL_BACKUP"
    const val ACTION_FAST_PRE = "com.amine.sante.FAST_PRE_CLOSE"
    const val ACTION_FAST_CLOSE = "com.amine.sante.FAST_CLOSE"
    const val ACTION_FAST_OPEN = "com.amine.sante.FAST_OPEN"
    const val ACTION_FAST_DRINK = "com.amine.sante.FAST_DRINK"
    private const val CHANNEL_ID = "amine_sante_rappels"

    private const val REQ_WATER = 1001
    private const val REQ_STOP = 1002
    private const val REQ_STOP_PRE = 1003
    private const val REQ_MIDNIGHT = 1004
    private const val REQ_WEIGH = 1005
    private const val REQ_WEEKLY = 1006
    private const val REQ_WATER_DRANK = 1007
    private const val REQ_WALK = 1008
    private const val REQ_DRIVE_SYNC = 1009
    private const val REQ_MORNING_ADVICE = 1010
    private const val REQ_LOCAL_BACKUP = 1011
    private const val REQ_FAST_PRE = 1012
    private const val REQ_FAST_CLOSE = 1013
    private const val REQ_FAST_OPEN = 1014
    private const val REQ_FAST_DRINK = 1015

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                I18n.t(context, "Rappels Santé", "تنبيهات صحة"),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = I18n.t(context, "Rappels pour boire de l'eau et arrêter de manger", "تنبيهات شرب الماء والتوقف عن الأكل")
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(AlarmManager::class.java)?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    private fun pendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun schedule(context: Context, triggerAtMillis: Long, action: String, requestCode: Int) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)?: return
        val pi = pendingIntent(context, action, requestCode)
        try {
            if (canScheduleExact(context)) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, triggerAtMillis, pi
                )
            } else {
                // Repli propre : rappel approximatif, Android peut le retarder un peu.
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, triggerAtMillis, pi
                )
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    private fun cancel(context: Context, action: String, requestCode: Int) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)?: return
        alarmManager.cancel(pendingIntent(context, action, requestCode))
    }

    /** (Re)programme tous les rappels selon les réglages actuels. */
    fun scheduleAll(context: Context) {
        ensureChannel(context)
        val now = System.currentTimeMillis()

        // Eau : prochain rappel dans la fenêtre choisie.
        cancel(context, ACTION_WATER, REQ_WATER)
        if (Prefs.waterEnabled(context)) {
            val next = nextWaterTime(context, now)
            if (next!= null) schedule(context, next, ACTION_WATER, REQ_WATER)
        }

        // Arrêter de manger + pré-rappel éventuel.
        cancel(context, ACTION_STOP, REQ_STOP)
        cancel(context, ACTION_STOP_PRE, REQ_STOP_PRE)
        // v2.9.8 : si le jeûne intermittent ferme la fenêtre à la
        // même heure que l'arrêt des repas, son rappel (avec bilan)
        // remplace celui-ci pour éviter le doublon.
        val fastReplacesStop = Data298.active(context) &&
            Data298.reminders(context) &&!Data23.ramadan(context) &&
            Data298.currentDay(context) in 1..30 &&
            Data298.endMin(context) ==
                Prefs.stopHour(context) * 60 + Prefs.stopMinute(context)
        if (Prefs.stopEnabled(context) &&!fastReplacesStop) {
            // v2.3 Ramadan : arrêt de manger au s'hour.
            val stopAt = if (Data23.ramadan(context)) {
                val suhur = Data23.suhurMin(context)
                Logic.nextDaily(now, suhur / 60, suhur % 60)
            } else {
                Logic.nextDaily(now, Prefs.stopHour(context), Prefs.stopMinute(context))
            }
            schedule(context, stopAt, ACTION_STOP, REQ_STOP)
            if (Prefs.stopPreEnabled(context)) {
                var preAt = stopAt - 15 * 60_000L
                if (preAt <= now) preAt += 24 * 60 * 60_000L
                schedule(context, preAt, ACTION_STOP_PRE, REQ_STOP_PRE)
            }
        }

        // Pesée hebdomadaire : jour et heure choisis par l'utilisateur.
        cancel(context, ACTION_WEIGH, REQ_WEIGH)
        if (Prefs.weighEnabled(context)) {
            val weighAt = nextWeekly(
                now, Prefs.weighDay(context),
                Prefs.weighHour(context), Prefs.weighMinute(context)
            )
            schedule(context, weighAt, ACTION_WEIGH, REQ_WEIGH)
        }

        // Résumé de la semaine : dimanche à l'heure choisie.
        cancel(context, ACTION_WEEKLY, REQ_WEEKLY)
        if (Prefs.weeklySummaryEnabled(context)) {
            val weeklyAt = nextWeekly(
                now, java.util.Calendar.SUNDAY,
                Prefs.weeklySummaryHour(context), Prefs.weeklySummaryMinute(context)
            )
            schedule(context, weeklyAt, ACTION_WEEKLY, REQ_WEEKLY)
        }

        // Rappel de marche : fenêtre choisie, mode nuit respecté.
        // v2.5 mode voyage : rappel de marche suspendu pendant le voyage.
        cancel(context, ACTION_WALK, REQ_WALK)
        if (Prefs.walkEnabled(context) &&!Prefs.travelActive(context)) {
            val next = Logic.nextWaterWithNight(
                now,
                Prefs.walkStartHour(context), Prefs.walkStartMinute(context),
                Prefs.walkEndHour(context), Prefs.walkEndMinute(context),
                Prefs.walkInterval(context),
                Prefs.nightEnabled(context),
                Prefs.nightStartHour(context), Prefs.nightStartMinute(context),
                Prefs.nightEndHour(context), Prefs.nightEndMinute(context)
            )
            if (next!= null) schedule(context, next, ACTION_WALK, REQ_WALK)
        }

        // v2.0 : synchronisation Drive automatique quotidienne (03:00),
        // seulement si un compte est choisi et fréquence non manuelle.
        cancel(context, ACTION_DRIVE_SYNC, REQ_DRIVE_SYNC)
        if (Prefs.driveAccount(context).isNotEmpty() &&
            Prefs.driveSyncFreq(context)!= "manual"
        ) {
            schedule(context, Logic.nextDaily(now, 3, 0), ACTION_DRIVE_SYNC, REQ_DRIVE_SYNC)
        }

        // v2.4 : conseil du matin du Coach IA, seulement si l'option est
        // activée ET la clé API enregistrée (condition de l'utilisateur).
        cancel(context, ACTION_MORNING_ADVICE, REQ_MORNING_ADVICE)
        if (MorningAdvice.conditionsMet(context)) {
            schedule(
                context, MorningAdvice.nextTrigger(context, now),
                ACTION_MORNING_ADVICE, REQ_MORNING_ADVICE
            )
        }

        // v2.6 : sauvegarde locale automatique chaque nuit (03:30).
        cancel(context, ACTION_LOCAL_BACKUP, REQ_LOCAL_BACKUP)
        if (Data26.localBackupEnabled(context)) {
            schedule(context, Logic.nextDaily(now, 3, 30),
                ACTION_LOCAL_BACKUP, REQ_LOCAL_BACKUP)
        }

        // v2.9.8 : rappels jeûne intermittent (pause en Ramadan,
        // ftour/s'hour priment ; notifications génériques si
        // verrouillage actif, via notify()).
        cancel(context, ACTION_FAST_PRE, REQ_FAST_PRE)
        cancel(context, ACTION_FAST_CLOSE, REQ_FAST_CLOSE)
        cancel(context, ACTION_FAST_OPEN, REQ_FAST_OPEN)
        cancel(context, ACTION_FAST_DRINK, REQ_FAST_DRINK)
        if (Data298.active(context) && Data298.reminders(context) &&
           !Data23.ramadan(context)
        ) {
            scheduleFasting(context, now)
        }

        // v2.3 : rappels médicaments et vitamines, un par heure choisie.
        scheduleMeds(context, now)

        // Relevé de pas à minuit passé de 2 minutes, pour la référence du nouveau jour.
        val midnight = Logic.nextDaily(now, 0, 2)
        schedule(context, midnight, ACTION_MIDNIGHT, REQ_MIDNIGHT)
    }

    /**
     * v2.9.8 : prochain rappel de chaque type du jeûne
     * intermittent, calculé sur les fenêtres des jours du
     * programme (phase du jour concerné) : 30 min avant
     * fermeture, fermeture = début du jeûne, ouverture = fin du
     * jeûne/premier repas, et 2 h avant l'ouverture pour l'eau et
     * le café/thé sans sucre autorisés pendant le jeûne.
     */
    private fun scheduleFasting(context: Context, now: Long) {
        val cur = Data298.currentDay(context)
        fun nextOf(times: List<Long>): Long? =
            times.filter { it > now }.minOrNull()
        val days = (maxOf(1, cur - 1)..minOf(30, cur + 2)).toList()
        val closes = days.map { Data298.closeAt(context, it) }
        val opens = days.map { Data298.openAt(context, it) }
        nextOf(closes.map { it - 30 * 60_000L })?.let {
            schedule(context, it, ACTION_FAST_PRE, REQ_FAST_PRE)
        }
        nextOf(closes)?.let {
            schedule(context, it, ACTION_FAST_CLOSE, REQ_FAST_CLOSE)
        }
        nextOf(opens)?.let {
            schedule(context, it, ACTION_FAST_OPEN, REQ_FAST_OPEN)
        }
        nextOf(opens.map { it - 2 * 3_600_000L })?.let {
            schedule(context, it, ACTION_FAST_DRINK, REQ_FAST_DRINK)
        }
    }

    /** Prochaine occurrence du jour de semaine choisi, à l'heure choisie. */
    fun nextWeekly(nowMillis: Long, dayOfWeek: Int, hour: Int, minute: Int): Long {
        val cal = java.util.Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(java.util.Calendar.HOUR_OF_DAY, hour)
            set(java.util.Calendar.MINUTE, minute)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        while (cal.get(java.util.Calendar.DAY_OF_WEEK)!= dayOfWeek ||
            cal.timeInMillis <= nowMillis
        ) {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun nextWaterTime(context: Context, now: Long): Long? {
        // v2.3 Ramadan : eau uniquement entre ftour et s'hour.
        if (Data23.ramadan(context)) return nextRamadanWater(context, now)
        return Logic.nextWaterWithNight(
            now,
            Prefs.waterStartHour(context), Prefs.waterStartMinute(context),
            Prefs.waterEndHour(context), Prefs.waterEndMinute(context),
            Prefs.waterInterval(context),
            Prefs.nightEnabled(context),
            Prefs.nightStartHour(context), Prefs.nightStartMinute(context),
            Prefs.nightEndHour(context), Prefs.nightEndMinute(context)
        )
    }

    /** Prochain rappel d'eau pendant le Ramadan : entre ftour et s'hour. */
    private fun nextRamadanWater(context: Context, now: Long): Long? {
        val interval = Prefs.waterInterval(context).coerceAtLeast(5)
        val ftour = Data23.ftourMin(context)
        var suhur = Data23.suhurMin(context)
        if (suhur <= ftour) suhur += 24 * 60
        for (dayOffset in -1..1) {
            val base = java.util.Calendar.getInstance().apply {
                timeInMillis = now
                add(java.util.Calendar.DAY_OF_YEAR, dayOffset)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            var slot = ftour
            while (slot <= suhur) {
                val at = base + slot * 60_000L
                if (at > now) return at
                slot += interval
            }
        }
        return null
    }

    /** Programme le prochain rappel de chaque médicament/vitamine. */
    private fun scheduleMeds(context: Context, now: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
           ?: return
        var index = 0
        for (med in Data23.listOf(context, "v23_meds")) {
            val name = med.optString("name")
            for (time in med.optString("times").split(",")) {
                val min = Data23.minutesOf(time)
                val at = Logic.nextDaily(now, min / 60, min % 60)
                val intent = Intent(context, ReminderReceiver::class.java)
                   .setAction(ACTION_MED)
                   .putExtra("med_name", name)
                   .putExtra("med_time", time)
                val pi = PendingIntent.getBroadcast(
                    context, 1100 + index, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE
                )
                try {
                    if (canScheduleExact(context)) {
                        alarmManager.setExactAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP, at, pi
                        )
                    } else {
                        alarmManager.setAndAllowWhileIdle(
                            AlarmManager.RTC_WAKEUP, at, pi
                        )
                    }
                } catch (e: SecurityException) {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, at, pi
                    )
                }
                index++
                if (index >= 60) return
            }
        }
    }

    fun nextWaterText(context: Context): String {
        if (!Prefs.waterEnabled(context)) return I18n.t(
            context, "Rappels d'eau désactivés.", "تنبيهات الماء معطلة."
        )
        val next = nextWaterTime(context, System.currentTimeMillis())
           ?: return I18n.t(
                context,
                "Fenêtre d'heures invalide : l'heure de fin doit être après l'heure de début.",
                "فترة غير صالحة: يجب أن يكون وقت النهاية بعد وقت البداية."
            )
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = next }
        return I18n.t(context, "Prochain rappel d'eau à %02d:%02d.", "تنبيه الماء القادم على الساعة %02d:%02d.")
           .format(
                cal.get(java.util.Calendar.HOUR_OF_DAY),
                cal.get(java.util.Calendar.MINUTE)
            )
    }

    /**
     * Objectif progressif : +500 pas si les 3 derniers jours terminés ont
     * atteint l'objectif, plafond respecté, une fois par semaine maximum.
     * Retourne le nouvel objectif si augmentation, sinon null. Jamais silencieux :
     * notification + trace (ancien objectif conservé pour revenir en arrière).
     */
    fun checkProgressiveGoal(context: Context): Int? {
        if (!Prefs.progressiveEnabled(context)) return null
        // v2.5 : pas d'augmentation d'objectif pendant un voyage.
        if (Prefs.travelActive(context)) return null
        val goal = Prefs.stepGoal(context)
        val cap = Prefs.progressiveCap(context)
        val days = (0..6).map { Prefs.bestStepsForDay(context, Prefs.dayKey(it)) }
        if (!Logic.shouldIncreaseGoal(days, goal, cap)) return null
        val last = Prefs.lastGoalIncreaseDate(context)
        if (last!= null) {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val lastMillis = runCatching { fmt.parse(last)?.time }.getOrNull()
            if (lastMillis!= null &&
                System.currentTimeMillis() - lastMillis < 7L * 24 * 3600 * 1000
            ) return null
        }
        val newGoal = minOf(goal + 500, cap)
        Prefs.recordGoalIncrease(context, goal)
        Prefs.setStepGoal(context, newGoal)
        notify(
            context, 2006,
            I18n.t(context, "👣 Nouvel objectif de pas", "👣 هدف خطوات جديد"),
            I18n.t(
                context,
                "Bravo, objectif atteint 3 jours de suite! Ton objectif passe de %,d à %,d pas. Tu peux revenir en arrière dans l'application.",
                "أحسنت، حققت الهدف 3 أيام متتالية! يرتفع هدفك من %,d إلى %,d خطوة. يمكنك التراجع في التطبيق."
            ).format(goal, newGoal).replace(',', ' ')
        )
        return newGoal
    }

    /** Notification d'eau avec bouton « J'ai bu » sans ouvrir l'app. */
    fun notifyWater(context: Context) {
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context, 2001, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val drankIntent = Intent(context, ReminderReceiver::class.java)
           .setAction(ACTION_WATER_DRANK)
        val drankPi = PendingIntent.getBroadcast(
            context, REQ_WATER_DRANK, drankIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // v2.5 : verrouillage par empreinte actif = notification simple,
        // sans détail, masquée sur l'écran verrouillé du téléphone.
        val locked = Prefs.biometricLockEnabled(context)
        // v2.9.5 : premier verre du jour (ou de la nuit en Ramadan) =
        // rappel du matin enrichi, motivation + premier verre d'eau,
        // toujours avec le bouton « J'ai bu » ci-dessous.
        val firstGlass = Prefs.waterCountToday(context) == 0
        val ramadan = Data23.ramadan(context)
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 +
            cal.get(java.util.Calendar.MINUTE)
        val title = when {
            locked -> "Santé"
            firstGlass && ramadan -> I18n.t(
                context,
                if (nowMin >= Data23.ftourMin(context))
                    "🌙 Ftour : ton premier verre d'eau"
                else "🌙 S'hour : ton verre d'eau",
                if (nowMin >= Data23.ftourMin(context))
                    "🌙 الفطور: أول كأس ماء"
                else "🌙 السحور: كأس الماء"
            )
            firstGlass -> I18n.t(
                context, "🌅 Bonjour, premier verre d'eau",
                "🌅 صباح الخير، أول كأس ماء"
            )
            else -> I18n.t(context, "💧 Bois un verre d'eau",
                "💧 اشرب كأس ماء")
        }
        val text = when {
            locked -> I18n.t(
                context,
                "Tu as un rappel. Ouvre Santé pour le voir.",
                "لديك تنبيه. افتح صحة لرؤيته."
            )
            firstGlass && ramadan -> I18n.t(
                context,
                "Bois ton verre d'eau doucement, puis touche " +
                    "« J'ai bu ». " + Extras17.morningMessage(context),
                "اشرب كأس الماء بهدوء، ثم اضغط «شربت». " +
                    Extras17.morningMessage(context)
            )
            firstGlass -> I18n.t(
                context,
                "Dès le réveil, un verre d'eau pour bien commencer. " +
                    "Touche « J'ai bu » quand c'est fait. " +
                    Extras17.morningMessage(context),
                "عند الاستيقاظ، كأس ماء لبداية جيدة. اضغط «شربت» " +
                    "عند الانتهاء. " + Extras17.morningMessage(context)
            )
            else -> I18n.t(
                context,
                "C'est le moment de boire un verre d'eau.",
                "حان وقت شرب كأس ماء."
            )
        }
        val notification: Notification = Notification.Builder(context, CHANNEL_ID)
           .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
           .setContentTitle(title)
           .setContentText(text)
           .setVisibility(
                if (locked) Notification.VISIBILITY_SECRET
                else Notification.VISIBILITY_PRIVATE
            )
           .setStyle(Notification.BigTextStyle().bigText(text))
           .setContentIntent(contentPi)
           .setAutoCancel(true)
           .addAction(
                android.R.drawable.ic_input_add,
                I18n.t(context, "J'ai bu", "شربت"),
                drankPi
            )
           .build()
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            manager?.notify(2001, notification)
        } catch (e: SecurityException) {
            // Permission notifications refusée : on ne plante pas.
        }
    }

    /**
     * v2.9.5 : conseil du matin enrichi du premier verre d'eau, avec
     * bouton « J'ai bu » direct. En Ramadan, le verre est proposé
     * pour le ftour/s'hour (le conseil est déjà décalé hors jeûne).
     * Verrouillage actif : notification générique comme notify().
     */
    fun notifyMorningAdvice(context: Context, title: String, text: String) {
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 2012, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val drankIntent = Intent(context, ReminderReceiver::class.java)
           .setAction(ACTION_WATER_DRANK)
        val drankPi = PendingIntent.getBroadcast(
            context, REQ_WATER_DRANK, drankIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val locked = Prefs.biometricLockEnabled(context)
        val firstGlass = Prefs.waterCountToday(context) == 0 &&
           !Data295.fastingNow(context)
        val fullText = if (firstGlass) text + "\n" + I18n.t(
            context,
            if (Data23.ramadan(context))
                "💧 Pense à ton verre d'eau du ftour/s'hour, puis " +
                    "touche « J'ai bu »."
            else
                "💧 Et ton premier verre d'eau? Touche « J'ai bu » " +
                    "quand c'est fait.",
            if (Data23.ramadan(context))
                "💧 فكر في كأس ماء الفطور/السحور، ثم اضغط «شربت»."
            else
                "💧 وأول كأس ماء؟ اضغط «شربت» عند الانتهاء."
        ) else text
        val safeTitle = if (locked) "Santé" else title
        val safeText = if (locked) I18n.t(
            context,
            "Tu as un rappel. Ouvre Santé pour le voir.",
            "لديك تنبيه. افتح صحة لرؤيته."
        ) else fullText
        val builder = Notification.Builder(context, CHANNEL_ID)
           .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
           .setContentTitle(safeTitle)
           .setContentText(safeText)
           .setStyle(Notification.BigTextStyle().bigText(safeText))
           .setVisibility(
                if (locked) Notification.VISIBILITY_SECRET
                else Notification.VISIBILITY_PRIVATE
            )
           .setContentIntent(pi)
           .setAutoCancel(true)
        if (firstGlass) {
            builder.addAction(
                android.R.drawable.ic_input_add,
                I18n.t(context, "J'ai bu", "شربت"),
                drankPi
            )
        }
        val manager =
            context.getSystemService(NotificationManager::class.java)
        try {
            manager?.notify(2012, builder.build())
        } catch (e: SecurityException) {
            // Permission notifications refusée : on ne plante pas.
        }
    }

    fun notify(context: Context, id: Int, title: String, text: String) {
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, id, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // v2.5 : verrouillage par empreinte actif = aucun chiffre ni
        // détail sensible dans la notification (pas, poids, médicament,
        // conseil du coach…), masquée sur l'écran verrouillé.
        val locked = Prefs.biometricLockEnabled(context)
        val safeTitle = if (locked) "Santé" else title
        val safeText = if (locked) I18n.t(
            context,
            "Tu as un rappel. Ouvre Santé pour le voir.",
            "لديك تنبيه. افتح صحة لرؤيته."
        ) else text
        val notification: Notification = Notification.Builder(context, CHANNEL_ID)
           .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
           .setContentTitle(safeTitle)
           .setContentText(safeText)
           .setStyle(Notification.BigTextStyle().bigText(safeText))
           .setVisibility(
                if (locked) Notification.VISIBILITY_SECRET
                else Notification.VISIBILITY_PRIVATE
            )
           .setContentIntent(pi)
           .setAutoCancel(true)
           .build()
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            manager?.notify(id, notification)
        } catch (e: SecurityException) {
            // Permission notifications refusée : on ne plante pas.
        }
    }
}
