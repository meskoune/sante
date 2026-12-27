package com.amine.sante

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v2.9.8 : les 5 idées retenues d'une vidéo partagée
 * (jeûne intermittent 30 jours en 3 phases), approuvées 
 * le 2026-12-23, SANS aucun avis médical personnalisé : diabète,
 * thyroïde et médicaments renvoient uniquement au médecin.
 * 1. programme 30 jours, 3 phases de 10 jours (14 h, 15 h, 16 h),
 *    possibilité de rester à 14 h, heure de fermeture réglable ;
 * 2. compte à rebours en direct, anneau, boutons manuels
 *    « Je commence mon jeûne » / « Je romps mon jeûne » ;
 * 3. rappels début/30 min avant/fin de jeûne et boissons autorisées,
 *    pause complète en mode Ramadan (ftour/s'hour priment) ;
 * 4. repas de la fenêtre depuis les aliments marocains, dans les
 *    calories/macros v2.9.6, échanges comme le défi 32 jours ;
 * 5. avertissement médical renforcé, arrêt facile sans culpabiliser.
 * Données dans les préférences principales : incluses sauvegardes
 * locale et Drive.
 */
object Data298 {
    fun active(c: Context) = Data23.getBool(c, "v298_active", false)
    fun startDate(c: Context): String =
        Prefs.prefs(c).getString("v298_start", "")?: ""

    /** Plafond choisi par l'utilisateur : 14 = rester à 14 h, 15 ou 16. */
    fun capHours(c: Context) =
        Data23.getInt(c, "v298_cap_hours", 16).coerceIn(14, 16)
    fun setCapHours(c: Context, h: Int) =
        Data23.putInt(c, "v298_cap_hours", h.coerceIn(14, 16))

    /** Heure de fermeture de la fenêtre (minutes), -1 = heure
     * d'arrêt des repas existante. */
    fun endMin(c: Context): Int {
        val stored = Data23.getInt(c, "v298_end_min", -1)
        return if (stored in 0..1439) stored
        else Prefs.stopHour(c) * 60 + Prefs.stopMinute(c)
    }
    fun setEndMin(c: Context, min: Int) =
        Data23.putInt(c, "v298_end_min", min.coerceIn(0, 1439))

    fun reminders(c: Context) = Data23.getBool(c, "v298_reminders", true)
    fun setReminders(c: Context, v: Boolean) =
        Data23.putBool(c, "v298_reminders", v)

    fun setStart(c: Context, date: String) {
        Prefs.prefs(c).edit()
           .putBoolean("v298_active", true)
           .putString("v298_start", date).apply()
    }
    fun stop(c: Context) {
        Prefs.prefs(c).edit()
           .putBoolean("v298_active", false)
           .remove("v298_manual_start")
           .remove("v298_manual_break").apply()
    }
    fun resetProgress(c: Context) {
        Prefs.prefs(c).edit()
           .remove("v298_history").remove("v298_swaps")
           .remove("v298_manual_start")
           .remove("v298_manual_break").apply()
    }

    /** Jour du programme pour une date : <=0 pas commencé,
     * 1..30 en cours, >30 terminé. */
    fun dayForDate(c: Context, date: String): Int {
        if (!active(c) || startDate(c).isEmpty()) return 0
        return Data297.daysBetween(startDate(c), date) + 1
    }
    fun currentDay(c: Context): Int = dayForDate(c, Prefs.todayKey())
    fun dateOfDay(c: Context, day: Int): String =
        Data297.addDays(startDate(c).ifEmpty { Prefs.todayKey() }, day - 1)

    /** Phase 1/2/3 selon le jour, plafonnée par le choix de l'utilisateur. */
    fun phaseForDay(day: Int): Int = when {
        day <= 10 -> 1
        day <= 20 -> 2
        else -> 3
    }
    fun fastHoursForDay(c: Context, day: Int): Int =
        min(13 + phaseForDay(day.coerceIn(1, 30)), capHours(c))
    fun fastHoursToday(c: Context): Int =
        fastHoursForDay(c, currentDay(c).coerceIn(1, 30))
    fun windowHours(fastHours: Int) = 24 - fastHours

    /** Minute d'ouverture de la fenêtre pour un jour donné. */
    fun openMin(c: Context, day: Int): Int {
        val open = endMin(c) - windowHours(fastHoursForDay(c, day)) * 60
        return ((open % 1440) + 1440) % 1440
    }

    private fun atMinute(date: String, minute: Int): Long {
        val cal = Data297.parse(date)?: Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, minute / 60)
        cal.set(Calendar.MINUTE, minute % 60)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Fermeture de la fenêtre du jour [day] (epoch ms). */
    fun closeAt(c: Context, day: Int): Long =
        atMinute(dateOfDay(c, day), endMin(c))

    /** Ouverture de la fenêtre du jour [day] (epoch ms). Si
     * l'ouverture calculée tombe après la fermeture (fermeture
     * tôt le matin), elle appartient à la veille. */
    fun openAt(c: Context, day: Int): Long {
        var open = atMinute(dateOfDay(c, day), openMin(c, day))
        if (open >= closeAt(c, day)) open -= 86_400_000L
        return open
    }

    // --- État manuel : début/rupture touchés par l'utilisateur ---
    fun manualStart(c: Context): Long =
        Prefs.prefs(c).getLong("v298_manual_start", 0L)
    fun manualBreak(c: Context): Long =
        Prefs.prefs(c).getLong("v298_manual_break", 0L)

    fun beginFastNow(c: Context) {
        Prefs.prefs(c).edit()
           .putLong("v298_manual_start", System.currentTimeMillis())
           .remove("v298_manual_break").apply()
    }

    /** Rompt le jeûne maintenant, enregistre l'historique du jour
     * de début du jeûne, retourne la durée jeûnée en minutes. */
    fun breakFastNow(c: Context): Int {
        val now = System.currentTimeMillis()
        val state = state(c, now)
        val minutes = max(0, ((now - state.since) / 60_000L).toInt())
        val target = fastHoursToday(c) * 60
        val startDay = dayForDate(
            c, Data297.key(Calendar.getInstance().apply {
                timeInMillis = state.since
            })
        ).coerceIn(1, 30)
        record(c, startDay, target, minutes, minutes >= target - 30)
        Prefs.prefs(c).edit()
           .remove("v298_manual_start")
           .putLong("v298_manual_break", now).apply()
        return minutes
    }

    data class FastState(
        val fasting: Boolean,
        val since: Long,      // début du jeûne ou de la fenêtre
        val until: Long,      // fin prévue (premier repas / fermeture)
        val manual: Boolean
    )

    /** État courant : manuel si l'utilisateur a touché un bouton récent,
     * sinon calculé depuis la fenêtre du programme. */
    fun state(c: Context, now: Long = System.currentTimeMillis()):
        FastState {
        val fastH = fastHoursToday(c)
        val mStart = manualStart(c)
        val mBreak = manualBreak(c)
        if (mStart > 0 && mStart > mBreak &&
            now - mStart < 36 * 3_600_000L
        ) {
            return FastState(
                true, mStart, mStart + fastH * 3_600_000L, true
            )
        }
        val day = currentDay(c).coerceIn(1, 30)
        val open = openAt(c, day)
        val close = closeAt(c, day)
        if (mBreak > 0 && now - mBreak < 36 * 3_600_000L &&
            mBreak >= open - 12 * 3_600_000L
        ) {
            // Fenêtre ouverte manuellement : jusqu'à la fermeture
            // programmée si elle est encore devant, sinon durée de
            // fenêtre à partir de la rupture.
            val until = if (close > now && mBreak < close) close
                else mBreak + windowHours(fastH) * 3_600_000L
            if (now < until) return FastState(false, mBreak, until, true)
        }
        return when {
            now < open -> FastState(
                true, closeAt(c, max(1, day - 1)).let {
                    if (day <= 1) open - fastH * 3_600_000L else it
                }, open, false
            )
            now < close -> FastState(false, open, close, false)
            else -> {
                val nextDay = min(30, day + 1)
                FastState(true, close, openAt(c, nextDay).let {
                    if (it <= close) it + 86_400_000L else it
                }, false)
            }
        }
    }

    // --- Historique : {jour: {target, actual, done}} ---
    fun history(c: Context): JSONObject = Data23.obj(c, "v298_history")
    fun record(
        c: Context, day: Int, targetMin: Int,
        actualMin: Int, done: Boolean
    ) {
        val all = history(c)
        all.put(day.toString(), JSONObject()
           .put("target", targetMin)
           .put("actual", actualMin)
           .put("done", done))
        Data23.saveObj(c, "v298_history", all)
    }
    fun dayDone(c: Context, day: Int): Boolean =
        history(c).optJSONObject(day.toString())
           ?.optBoolean("done", false)?: false
    fun doneCount(c: Context): Int =
        (1..30).count { dayDone(c, it) }

    /**
     * Enregistre automatiquement les jeûnes programmés terminés
     * (fenêtre ouverte = jeûne de la nuit accompli), sans écraser
     * un enregistrement manuel. Appelé à l'affichage et par les
     * rappels.
     */
    fun touch(c: Context) {
        if (!active(c) || Data23.ramadan(c)) return
        val now = System.currentTimeMillis()
        val day = currentDay(c)
        for (d in 1..min(day, 30)) {
            if (history(c).has(d.toString())) continue
            val open = openAt(c, d)
            if (now >= open) {
                val target = fastHoursForDay(c, d) * 60
                record(c, d, target, target, true)
            }
        }
    }

    /** Série de jours réussis consécutifs (aujourd'hui en cours
     * ne casse pas la série). */
    fun streak(c: Context): Int {
        var day = currentDay(c).coerceIn(0, 30)
        if (day <= 0) return 0
        if (!dayDone(c, day)) day--
        var n = 0
        while (day >= 1 && dayDone(c, day)) {
            n++; day--
        }
        return n
    }

    // --- Échanges repas : {jour: {"slot_index": nom FR}} ---
    fun swaps(c: Context): JSONObject = Data23.obj(c, "v298_swaps")
    fun swapFor(c: Context, day: Int, slot: String): String =
        swaps(c).optJSONObject(day.toString())?.optString(slot, "")?: ""
    fun setSwap(c: Context, day: Int, slot: String, foodFr: String) {
        val all = swaps(c)
        val dayObj = all.optJSONObject(day.toString())?: JSONObject()
        dayObj.put(slot, foodFr)
        all.put(day.toString(), dayObj)
        Data23.saveObj(c, "v298_swaps", all)
    }

    /** Repas de la fenêtre : premier repas riche en protéines,
     * repas principal, dîner léger (rotation des modèles 32 jours). */
    fun mealsFor(day: Int): List<Pair<String, List<String>>> {
        val d = day.coerceIn(1, 30) - 1
        val week = d / 7
        fun pick(list: List<List<String>>, offset: Int) =
            list[(d + week * 2 + offset) % list.size]
        return listOf(
            "petit-dejeuner" to pick(ChallengePlan.BREAKFASTS, 0),
            "dejeuner" to pick(ChallengePlan.LUNCHES, 3),
            "diner" to pick(ChallengePlan.DINNERS, 5)
        )
    }
}

class Extras298(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private var statusNote: TextView? = null
    private var countdownNote: TextView? = null
    private var ring: MacroRingView? = null
    private var mealsBox: LinearLayout? = null
    private var historyNote: TextView? = null
    private var progress: ProgressBar? = null
    private var remindersCheck: CheckBox? = null
    private var built = false

    private fun styleButton(b: Button) {
        val p = AppTheme.current(act)
        b.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(p.accent, p.accent2)
        ).apply { cornerRadius = dp(24).toFloat() }
        b.setTextColor(p.onAccent)
        b.elevation = 2f * act.resources.displayMetrics.density
    }

    private fun button(parent: LinearLayout, label: String, action: () -> Unit) {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { action() }
        }
        styleButton(b)
        parent.addView(b)
    }

    private fun row(parent: LinearLayout): LinearLayout {
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        parent.addView(r); return r
    }

    private fun rowButton(parent: LinearLayout, label: String, action: () -> Unit) {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 13f
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
            setOnClickListener { action() }
        }
        styleButton(b)
        parent.addView(b)
    }

    private fun note(parent: LinearLayout, initial: String = ""): TextView {
        val tv = TextView(act).apply {
            text = initial; textSize = 15f
            setTextColor(AppTheme.current(act).soft)
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(tv); return tv
    }

    private fun warningText(): String = t(
        "⚠️ Avis de ton médecin obligatoire avant de commencer, " +
            "surtout en cas de diabète, de thyroïde, de traitement " +
            "en cours, de grossesse ou d'allaitement. Cette " +
            "application ne donne aucun conseil sur les médicaments. " +
            "Si tu te sens mal pendant un jeûne (malaise, vertiges, " +
            "faiblesse), romps le jeûne tout de suite : ta santé " +
            "d'abord, sans culpabiliser.",
        "⚠️ رأي طبيبك إجباري قبل البدء، خاصة في حالة السكري أو " +
            "الغدة الدرقية أو علاج جار أو الحمل أو الرضاعة. هذا " +
            "التطبيق لا يعطي أي نصيحة حول الأدوية. إذا شعرت بتوعك " +
            "أثناء الصيام (دوار، ضعف)، اكسر الصيام فورا: صحتك أولا، " +
            "دون لوم."
    )

    fun build() {
        val activityBox = act.findViewById<LinearLayout>(R.id.extras23)
           ?: return
        val p = AppTheme.current(act)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            tag = "card:activity"
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        box.addView(TextView(act).apply {
            text = t(
                "⏰ Jeûne intermittent progressif",
                "⏰ الصيام المتقطع التدريجي"
            )
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(p.text)
        })
        // Juste après le défi 32 jours (indice 4), près de lui.
        activityBox.addView(box, min(5, activityBox.childCount))

        note(box, t(
            "Le programme de la vidéo, en douceur : 30 jours en " +
                "3 phases de 10 jours. Phase 1 : jeûne 14 h, fenêtre " +
                "de repas 10 h. Phase 2 : 15 h / 9 h. Phase 3 : " +
                "16 h / 8 h. Tu peux aussi rester à 14 h, rien ne " +
                "t'oblige à aller jusqu'à 16 h.",
            "برنامج الفيديو، بهدوء: 30 يوما في 3 مراحل من 10 أيام. " +
                "المرحلة 1: صيام 14 ساعة، نافذة أكل 10 ساعات. " +
                "المرحلة 2: 15/9. المرحلة 3: 16/8. يمكنك أيضا البقاء " +
                "عند 14 ساعة، لا شيء يجبرك على الوصول إلى 16."
        ))
        note(box, warningText())
        statusNote = note(box)
        progress = ProgressBar(
            act, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 30
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        box.addView(progress)

        // Compte à rebours + anneau.
        val cdRow = row(box)
        ring = MacroRingView(act).apply {
            ringColor = p.accent
            trackColor = p.field
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84))
               .apply { marginEnd = dp(12); topMargin = dp(8) }
        }
        cdRow.addView(ring)
        countdownNote = TextView(act).apply {
            textSize = 16f
            setTextColor(p.text)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        cdRow.addView(countdownNote)

        val manualRow = row(box)
        rowButton(manualRow, t("🌙 Je commence mon jeûne",
            "🌙 أبدأ صيامي")) {
            Data298.beginFastNow(act)
            Scheduler.scheduleAll(act)
            toast(t(
                "Jeûne commencé maintenant. Eau, café et thé sans " +
                    "sucre restent autorisés.",
                "بدأ الصيام الآن. الماء والقهوة والشاي دون سكر تبقى مسموحة."
            ))
            refresh()
        }
        rowButton(manualRow, t("🍽️ Je romps mon jeûne",
            "🍽️ أكسر صيامي")) {
            val minutes = Data298.breakFastNow(act)
            Scheduler.scheduleAll(act)
            toast(t(
                "Jeûne rompu après ${Data23.fmtDuration(minutes)}. " +
                    "Premier repas riche en protéines, en douceur. " +
                    "Si c'était un malaise, tu as bien fait de " +
                    "rompre : santé d'abord.",
                "كُسر الصيام بعد ${Data23.fmtDuration(minutes)}. " +
                    "وجبة أولى غنية بالبروتين، بهدوء. إذا كان توعكا، " +
                    "أحسنت بكسره: الصحة أولا."
            ))
            refresh()
        }

        val r1 = row(box)
        rowButton(r1, t("▶️ Commencer aujourd'hui", "▶️ البدء اليوم")) {
            confirmStart()
        }
        rowButton(r1, t("⏹️ Arrêter le programme", "⏹️ إيقاف البرنامج")) {
            Data298.stop(act)
            Scheduler.scheduleAll(act)
            toast(t(
                "Programme arrêté, sans culpabiliser. Tu peux le " +
                    "reprendre quand tu veux.",
                "توقف البرنامج، دون لوم. يمكنك استئنافه متى شئت."
            ))
            refresh()
        }
        button(box, t("🔄 Recommencer à zéro (aujourd'hui)",
            "🔄 إعادة البدء من الصفر (اليوم)")) {
            AlertDialog.Builder(act)
               .setTitle(t("Recommencer le programme?",
                    "إعادة بدء البرنامج؟"))
               .setMessage(t(
                    "L'historique des 30 jours sera effacé et le " +
                        "programme repartira aujourd'hui en phase 1 " +
                        "(14 h).\n\n" + warningText(),
                    "سيُمحى سجل الأيام الـ30 وسيبدأ البرنامج من جديد " +
                        "اليوم في المرحلة 1 (14 ساعة).\n\n" +
                        warningText()
                ))
               .setPositiveButton(t("J'ai compris, recommencer",
                    "فهمت، إعادة البدء")) { _, _ ->
                    Data298.resetProgress(act)
                    Data298.setStart(act, Prefs.todayKey())
                    Scheduler.scheduleAll(act)
                    refresh()
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        }

        val r2 = row(box)
        rowButton(r2, t("🕗 Heure de fermeture", "🕗 وقت الإغلاق")) {
            pickEndTime()
        }
        rowButton(r2, t("🎚️ Plafond : 14 / 15 / 16 h",
            "🎚️ السقف: 14 / 15 / 16 ساعة")) {
            pickCap()
        }

        remindersCheck = CheckBox(act).apply {
            text = t(
                "Rappels : 30 min avant fermeture, début du jeûne, " +
                    "fin du jeûne, eau/café sans sucre pendant le jeûne",
                "التنبيهات: 30 دقيقة قبل الإغلاق، بداية الصيام، نهاية " +
                    "الصيام، الماء/القهوة دون سكر أثناء الصيام"
            )
            textSize = 15f
            setTextColor(p.soft)
            isChecked = Data298.reminders(act)
            setOnCheckedChangeListener { _, checked ->
                Data298.setReminders(act, checked)
                Scheduler.scheduleAll(act)
            }
        }
        box.addView(remindersCheck)

        mealsBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        box.addView(mealsBox)
        historyNote = note(box)
        built = true
        refresh()
    }

    private fun confirmStart() {
        val end = Data23.fmtMinutes(Data298.endMin(act))
        val open = Data23.fmtMinutes(Data298.openMin(act, 1))
        AlertDialog.Builder(act)
           .setTitle(t("Commencer le jeûne intermittent?",
                "بدء الصيام المتقطع؟"))
           .setMessage(t(
                "Début aujourd'hui, phase 1 : jeûne 14 h, fenêtre " +
                    "de repas $open → $end. La fenêtre se resserrera " +
                    "doucement aux phases 2 et 3, sauf si tu choisis " +
                    "de rester à 14 h.\n\n" + warningText(),
                "البداية اليوم، المرحلة 1: صيام 14 ساعة، نافذة الأكل " +
                    "$open ← $end. ستضيق النافذة بهدوء في المرحلتين 2 " +
                    "و3، إلا إذا اخترت البقاء عند 14 ساعة.\n\n" +
                    warningText()
            ))
           .setPositiveButton(t("J'ai compris, commencer",
                "فهمت، البدء")) { _, _ ->
                Data298.setStart(act, Prefs.todayKey())
                Scheduler.scheduleAll(act)
                toast(t(
                    "Programme commencé. Bon courage, en douceur!",
                    "بدأ البرنامج. بالتوفيق، بهدوء!"
                ))
                refresh()
            }
           .setNegativeButton(t("Annuler", "إلغاء"), null)
           .show()
    }

    private fun pickEndTime() {
        val cur = Data298.endMin(act)
        TimePickerDialog(act, { _, h, m ->
            Data298.setEndMin(act, h * 60 + m)
            Scheduler.scheduleAll(act)
            toast(t(
                "Fermeture de la fenêtre à " +
                    "${Data23.fmtMinutes(h * 60 + m)}. La fenêtre de " +
                    "repas est recalculée selon ta phase.",
                "إغلاق النافذة على الساعة " +
                    "${Data23.fmtMinutes(h * 60 + m)}. أعيد حساب نافذة " +
                    "الأكل حسب مرحلتك."
            ))
            refresh()
        }, cur / 60, cur % 60, true).show()
    }

    private fun pickCap() {
        val labels = arrayOf(
            t("Rester à 14 h (doux, recommandé pour commencer)",
                "البقاء عند 14 ساعة (لطيف، موصى به للبدء)"),
            t("Aller jusqu'à 15 h (phases 1 puis 2)",
                "الوصول إلى 15 ساعة (المرحلتان 1 ثم 2)"),
            t("Aller jusqu'à 16 h (les 3 phases de la vidéo)",
                "الوصول إلى 16 ساعة (مراحل الفيديو الثلاث)")
        )
        AlertDialog.Builder(act)
           .setTitle(t("Ton plafond de jeûne", "سقف صيامك"))
           .setItems(labels) { _, which ->
                Data298.setCapHours(act, 14 + which)
                Scheduler.scheduleAll(act)
                toast(t(
                    "Plafond réglé à ${14 + which} h. " +
                        if (which == 0)
                            "Tu resteras à 14 h les 30 jours, c'est " +
                                "très bien aussi."
                        else "La progression reste douce, phase par phase.",
                    "ضُبط السقف عند ${14 + which} ساعة. " +
                        if (which == 0)
                            "ستبقى عند 14 ساعة طوال الأيام الـ30، " +
                                "وهذا جيد أيضا."
                        else "يبقى التقدم لطيفا، مرحلة بمرحلة."
                ))
                refresh()
            }
           .setNegativeButton(t("Annuler", "إلغاء"), null)
           .show()
    }

    private fun mealLabel(type: String): String = when (type) {
        "petit-dejeuner" -> t(
            "🌅 Premier repas (riche en protéines)",
            "🌅 الوجبة الأولى (غنية بالبروتين)")
        "dejeuner" -> t("☀️ Repas principal", "☀️ الوجبة الرئيسية")
        else -> t("🌆 Dîner léger (avant fermeture)",
            "🌆 عشاء خفيف (قبل الإغلاق)")
    }

    private fun refreshMeals(day: Int) {
        val parent = mealsBox?: return
        parent.removeAllViews()
        val p = AppTheme.current(act)
        val plan = Data298.mealsFor(day).map { (type, names) ->
            type to names.mapIndexed { idx, name ->
                val swapped = Data298.swapFor(act, day, "${type}_$idx")
                ChallengePlan.food(swapped.ifEmpty { name })
            }
        }
        val baseKcal = plan.sumOf { (_, f) -> f.sumOf { it.kcal } }
        val goalKcal = Data296.kcalGoal(act)
        val factor = if (baseKcal > 0)
            (goalKcal.toDouble() / baseKcal).coerceIn(0.7, 1.5) else 1.0
        fun scaled(v: Int) = (v * factor).roundToInt()
        val totals = intArrayOf(
            plan.sumOf { (_, f) -> f.sumOf { scaled(it.kcal) } },
            plan.sumOf { (_, f) -> f.sumOf { scaled(it.protein) } },
            plan.sumOf { (_, f) -> f.sumOf { scaled(it.carbs) } },
            plan.sumOf { (_, f) -> f.sumOf { scaled(it.fat) } }
        )
        note(parent, t(
            "🍽️ Repas de ta fenêtre (jour $day/30) — portions " +
                "×${"%.2f".format(factor).replace('.', ',')} pour " +
                "approcher ton objectif de $goalKcal kcal (macros " +
                "v2.9.6). Total estimé : ~${totals[0]} kcal, " +
                "${totals[1]} g protéines, ${totals[2]} g glucides, " +
                "${totals[3]} g graisses. Estimations approximatives.",
            "🍽️ وجبات نافذتك (اليوم $day/30) — الحصص " +
                "×${"%.2f".format(factor)} للاقتراب من هدفك " +
                "$goalKcal سعرة (ماكروز v2.9.6). المجموع التقديري: " +
                "~${totals[0]} سعرة، ${totals[1]} غ بروتين، " +
                "${totals[2]} غ كربوهيدرات، ${totals[3]} غ دهون. " +
                "تقديرات تقريبية."
        ))
        for ((type, foods) in plan) {
            parent.addView(TextView(act).apply {
                text = mealLabel(type)
                textSize = 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(p.text)
                setPadding(0, dp(10), 0, dp(2))
            })
            foods.forEachIndexed { idx, food ->
                val name = if (I18n.isArabic(act)) food.ar else food.fr
                val portion = if (I18n.isArabic(act))
                    food.portionAr else food.portionFr
                val r = row(parent)
                r.addView(TextView(act).apply {
                    text = t(
                        "• $name ($portion) — ~${scaled(food.kcal)} " +
                            "kcal, ${scaled(food.protein)} g protéines",
                        "• $name ($portion) — ~${scaled(food.kcal)} " +
                            "سعرة، ${scaled(food.protein)} غ بروتين"
                    )
                    textSize = 15f; setTextColor(p.soft)
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 2.2f
                    ).apply { topMargin = dp(8) }
                })
                val alts = ChallengePlan.alternatives(food.fr)
                if (alts.isNotEmpty()) {
                    rowButton(r, t("⇄ Échanger", "⇄ تبديل")) {
                        val labels = alts.map { alt ->
                            val f = ChallengePlan.food(alt)
                            val n = if (I18n.isArabic(act)) f.ar else f.fr
                            t("$n (~${scaled(f.kcal)} kcal, " +
                                "${scaled(f.protein)} g protéines)",
                                "$n (~${scaled(f.kcal)} سعرة، " +
                                    "${scaled(f.protein)} غ بروتين)")
                        }.toTypedArray()
                        AlertDialog.Builder(act)
                           .setTitle(t("Échanger « $name » contre :",
                                "تبديل «$name» بـ:"))
                           .setItems(labels) { _, which ->
                                Data298.setSwap(
                                    act, day, "${type}_$idx", alts[which]
                                )
                                toast(t(
                                    "Échange enregistré, macros " +
                                        "recalculées.",
                                    "تم حفظ التبديل، وأعيد حساب الماكروز."
                                ))
                                refresh()
                            }
                           .setNegativeButton(t("Annuler", "إلغاء"), null)
                           .show()
                    }
                }
            }
            val mealKcal = foods.sumOf { scaled(it.kcal) }
            val mealProtein = foods.sumOf { scaled(it.protein) }
            val mealCarbs = foods.sumOf { scaled(it.carbs) }
            val mealFat = foods.sumOf { scaled(it.fat) }
            button(parent, t(
                "+ Journal : ${mealLabel(type)} (~$mealKcal kcal)",
                "+ اليوميات: ${mealLabel(type)} (~$mealKcal سعرة)"
            )) {
                val desc = foods.joinToString(" + ") { f ->
                    if (I18n.isArabic(act)) f.ar else f.fr
                } + t(" (jeûne intermittent, jour $day)",
                    " (صيام متقطع، اليوم $day)")
                val list = Data23.meals(act)
                list.add(JSONObject()
                   .put("d", Prefs.todayKey())
                   .put("t", Data23.nowTime())
                   .put("type", type)
                   .put("desc", desc)
                   .put("protein", mealProtein)
                   .put("kcal", mealKcal)
                   .put("carbs", mealCarbs)
                   .put("fat", mealFat)
                   .put("photo", ""))
                Data23.saveMeals(act, list)
                toast(t(
                    "Repas ajouté à ton journal d'aujourd'hui. Il " +
                        "compte aussi pour ton jeûne de la nuit.",
                    "أضيفت الوجبة إلى يومياتك اليوم. تُحتسب أيضا " +
                        "لصيام ليلك."
                ))
                act.refreshAllPublic()
            }
        }
    }

    /** Compte à rebours en direct, rafraîchi par le minuteur de
     * l'activité (30 s) et à chaque refresh complet. */
    fun refreshCountdown() {
        if (!built) return
        val note = countdownNote?: return
        val r = ring?: return
        if (Data23.ramadan(act)) {
            note.text = t(
                "🌙 Mode Ramadan actif : le jeûne intermittent est " +
                    "en pause, le ftour et le s'hour priment. Il " +
                    "reprendra tout seul après le Ramadan.",
                "🌙 وضع رمضان مفعّل: الصيام المتقطع متوقف مؤقتا، " +
                    "الفطور والسحور أولا. سيستأنف وحده بعد رمضان."
            )
            r.fraction = 0f; r.centerText = "🌙"; r.invalidate()
            return
        }
        if (!Data298.active(act)) {
            note.text = t(
                "Programme pas encore commencé. Phase 1 : fenêtre " +
                    "${Data23.fmtMinutes(Data298.openMin(act, 1))} → " +
                    "${Data23.fmtMinutes(Data298.endMin(act))} " +
                    "(fermeture réglable ci-dessous).",
                "البرنامج لم يبدأ بعد. المرحلة 1: النافذة " +
                    "${Data23.fmtMinutes(Data298.openMin(act, 1))} ← " +
                    "${Data23.fmtMinutes(Data298.endMin(act))} " +
                    "(الإغلاق قابل للضبط أدناه)."
            )
            r.fraction = 0f; r.centerText = "14h"; r.invalidate()
            return
        }
        val now = System.currentTimeMillis()
        val st = Data298.state(act, now)
        val total = max(1L, st.until - st.since)
        val done = (now - st.since).coerceIn(0L, total)
        val leftMin = max(0, ((st.until - now) / 60_000L).toInt())
        val doneMin = (done / 60_000L).toInt()
        r.fraction = done.toFloat() / total.toFloat()
        r.centerText = "${(r.fraction * 100).roundToInt()}%"
        r.invalidate()
        val untilText = Data23.fmtMinutes(
            Calendar.getInstance().apply { timeInMillis = st.until }
               .let { it.get(Calendar.HOUR_OF_DAY) * 60 +
                    it.get(Calendar.MINUTE) }
        )
        note.text = if (st.fasting) t(
            "🌙 Tu jeûnes depuis ${Data23.fmtDuration(doneMin)}. " +
                "Premier repas dans ${Data23.fmtDuration(leftMin)} " +
                "(à $untilText). Eau, café et thé sans sucre " +
                "autorisés. Malaise? Romps le jeûne, santé d'abord.",
            "🌙 تصوم منذ ${Data23.fmtDuration(doneMin)}. الوجبة " +
                "الأولى بعد ${Data23.fmtDuration(leftMin)} (على " +
                "الساعة $untilText). الماء والقهوة والشاي دون سكر " +
                "مسموحة. توعك؟ اكسر الصيام، الصحة أولا."
        ) else t(
            "🍽️ Fenêtre de repas ouverte depuis " +
                "${Data23.fmtDuration(doneMin)}. Elle ferme dans " +
                "${Data23.fmtDuration(leftMin)} (à $untilText). " +
                "Premier repas riche en protéines, dîner léger " +
                "avant la fermeture.",
            "🍽️ نافذة الأكل مفتوحة منذ ${Data23.fmtDuration(doneMin)}. " +
                "تُغلق بعد ${Data23.fmtDuration(leftMin)} (على " +
                "الساعة $untilText). وجبة أولى غنية بالبروتين، " +
                "وعشاء خفيف قبل الإغلاق."
        )
    }

    fun refresh() {
        if (!built) return
        Data298.touch(act)
        val cur = Data298.currentDay(act)
        val day = cur.coerceIn(1, 30)
        val fastH = Data298.fastHoursForDay(act, day)
        val open = Data23.fmtMinutes(Data298.openMin(act, day))
        val end = Data23.fmtMinutes(Data298.endMin(act))
        statusNote?.text = when {
            Data23.ramadan(act) -> t(
                "🌙 En pause pendant le Ramadan : ftour à " +
                    "${Data23.fmtMinutes(Data23.ftourMin(act))}, " +
                    "s'hour à ${Data23.fmtMinutes(Data23.suhurMin(act))}. " +
                    "Le programme reprendra après, sans perdre ton " +
                    "historique.",
                "🌙 متوقف أثناء رمضان: الفطور على " +
                    "${Data23.fmtMinutes(Data23.ftourMin(act))}، " +
                    "السحور على ${Data23.fmtMinutes(Data23.suhurMin(act))}. " +
                    "سيستأنف البرنامج بعده، دون فقدان سجلك."
            )
           !Data298.active(act) -> t(
                "Pas encore commencé. Plafond choisi : " +
                    "${Data298.capHours(act)} h. Fermeture de la " +
                    "fenêtre : $end (par défaut ton heure d'arrêt " +
                    "des repas).",
                "لم يبدأ بعد. السقف المختار: ${Data298.capHours(act)} " +
                    "ساعة. إغلاق النافذة: $end (افتراضيا وقت توقفك " +
                    "عن الأكل)."
            )
            cur <= 0 -> t(
                "Programmé : début le ${Data298.startDate(act)} " +
                    "(dans ${1 - cur} jour(s)).",
                "مبرمج: البداية في ${Data298.startDate(act)} " +
                    "(بعد ${1 - cur} يوم/أيام)."
            )
            cur in 1..30 -> t(
                "Jour $cur/30 — phase ${Data298.phaseForDay(cur)} : " +
                    "jeûne $fastH h, fenêtre ${24 - fastH} h, manger " +
                    "$open → $end. Plafond : ${Data298.capHours(act)} h. " +
                    "Jours réussis : ${Data298.doneCount(act)}. " +
                    "Série : ${Data298.streak(act)} jour(s).",
                "اليوم $cur/30 — المرحلة ${Data298.phaseForDay(cur)}: " +
                    "صيام $fastH ساعة، نافذة ${24 - fastH} ساعة، الأكل " +
                    "$open ← $end. السقف: ${Data298.capHours(act)} ساعة. " +
                    "الأيام الناجحة: ${Data298.doneCount(act)}. " +
                    "السلسلة: ${Data298.streak(act)} يوم/أيام."
            )
            else -> t(
                "🎉 Programme terminé : 30 jours, " +
                    "${Data298.doneCount(act)} jour(s) réussi(s). Tu " +
                    "peux recommencer, ou garder simplement ton " +
                    "heure d'arrêt des repas et ton jeûne de la nuit.",
                "🎉 انتهى البرنامج: 30 يوما، " +
                    "${Data298.doneCount(act)} يوم/أيام ناجحة. يمكنك " +
                    "إعادة البدء، أو الاحتفاظ ببساطة بوقت توقفك عن " +
                    "الأكل وصيام ليلك."
            )
        }
        progress?.progress = cur.coerceIn(0, 30)
        remindersCheck?.isChecked = Data298.reminders(act)
        refreshCountdown()
        if (Data298.active(act) && cur in 1..30 &&
           !Data23.ramadan(act)
        ) refreshMeals(day) else mealsBox?.removeAllViews()
        historyNote?.text = historyText()
    }

    private fun historyText(): String {
        if (!Data298.active(act)) return ""
        val cur = Data298.currentDay(act)
        val symbols = (1..30).map { day ->
            val rec = Data298.history(act)
               .optJSONObject(day.toString())
            when {
                day > cur -> "·"
                rec?.optBoolean("done", false) == true -> "✅"
                rec!= null -> "◐"
                else -> "○"
            }
        }
        val rows = symbols.chunked(10).mapIndexed { i, chunk ->
            "${i * 10 + 1}-${i * 10 + chunk.size} : " +
                chunk.joinToString(" ")
        }
        return t(
            "📅 Historique des 30 jours (✅ jeûne réussi, ◐ rompu " +
                "avant l'heure — sans culpabiliser, ○ rien, · à " +
                "venir) :\n" + rows.joinToString("\n"),
            "📅 سجل الأيام الـ30 (✅ صيام ناجح، ◐ كُسر قبل الوقت — " +
                "دون لوم، ○ لا شيء، · قادم):\n" +
                rows.joinToString("\n")
        )
    }
}
