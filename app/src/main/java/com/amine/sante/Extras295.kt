package com.amine.sante

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.min

/**
 * v2.9.5 : les 5 idées d'une vidéo partagée (« dès que tu ressens
 * ça, fais ça »), approuvées le 2026-12-22 :
 * 1. carte « Comment je me sens? » avec action directe par état ;
 * 2. « Conseil du moment » calculé localement depuis ses données ;
 * 3. journal d'humeur privé « Écris pourquoi » ;
 * 4. rappel du matin enrichi (voir Scheduler.notifyWater et
 *    Scheduler.notifyMorningAdvice : premier verre + « J'ai bu ») ;
 * 5. partage de la réussite (résumé semaine, poids exclu par défaut).
 * Données JSON dans les préférences principales : incluses dans les
 * sauvegardes locale et Drive. Le journal d'humeur n'est jamais
 * envoyé au Coach IA automatiquement.
 */
object Data295 {
    fun feelings(c: Context) = Data23.listOf(c, "v295_feelings")
    fun moodNotes(c: Context) = Data23.listOf(c, "v295_mood_notes")
    fun readings(c: Context) = Data23.listOf(c, "v295_readings")

    fun recordFeeling(c: Context, state: String) {
        val list = feelings(c)
        list.add(
            JSONObject()
               .put("ts", System.currentTimeMillis())
               .put("d", Prefs.todayKey())
               .put("t", Data23.nowTime())
               .put("state", state)
        )
        Data23.saveList(c, "v295_feelings", list)
    }

    fun addMoodNote(c: Context, text: String, state: String) {
        val list = moodNotes(c)
        list.add(
            JSONObject()
               .put("ts", System.currentTimeMillis())
               .put("d", Prefs.todayKey())
               .put("t", Data23.nowTime())
               .put("state", state)
               .put("text", text)
        )
        Data23.saveList(c, "v295_mood_notes", list)
    }

    fun deleteMoodNote(c: Context, ts: Long) {
        val list = moodNotes(c)
        list.removeAll { it.optLong("ts") == ts }
        Data23.saveList(c, "v295_mood_notes", list)
    }

    fun addReading(c: Context, book: String, minutes: Int) {
        val list = readings(c)
        list.add(
            JSONObject()
               .put("ts", System.currentTimeMillis())
               .put("d", Prefs.todayKey())
               .put("t", Data23.nowTime())
               .put("book", book)
               .put("min", minutes)
        )
        Data23.saveList(c, "v295_readings", list)
    }

    /** Poids dans le texte partagé : seulement si l'utilisateur l'active. */
    fun shareWeight(c: Context) = Data23.getBool(c, "v295_share_weight", false)
    fun setShareWeight(c: Context, v: Boolean) =
        Data23.putBool(c, "v295_share_weight", v)

    /** Même calcul que le score v2.5 : pas 40 + eau 25 + sommeil 20 + repas 15. */
    fun dayScore(c: Context): Int {
        val day = Prefs.todayKey()
        val steps = Prefs.bestStepsForDay(c, day).coerceAtLeast(0)
        val goal = Prefs.effectiveStepGoal(c).coerceAtLeast(1)
        val stepsPts = min(40, steps * 40 / goal)
        val waterPts = min(25, Prefs.waterCountToday(c) * 25 / 8)
        val sleepMin = Data25.sleepMinutes(c, day)
        val sleepPts = when {
            sleepMin <= 0 -> 0
            sleepMin in 420..540 -> 20
            sleepMin < 420 -> (sleepMin * 20 / 420).toInt()
            else -> maxOf(10, 20 - ((sleepMin - 540) / 30).toInt())
        }
        val mealPts = min(15, Data23.mealsForDay(c, day).size * 5)
        return stepsPts + waterPts + sleepPts + mealPts
    }

    /** Journée réussie : score élevé, ou objectifs pas + eau atteints. */
    fun successToday(c: Context): Boolean {
        val steps = Prefs.bestStepsForDay(c, Prefs.todayKey())
        val goal = Prefs.effectiveStepGoal(c).coerceAtLeast(1)
        val waterOk = Prefs.waterCountToday(c) >= Data26.waterGoal(c)
        return dayScore(c) >= 80 || (steps >= goal && waterOk)
    }

    /** Ramadan : vrai pendant le jeûne de jour (entre s'hour et ftour). */
    fun fastingNow(c: Context): Boolean {
        if (!Data23.ramadan(c)) return false
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 +
            cal.get(Calendar.MINUTE)
        return nowMin > Data23.suhurMin(c) && nowMin < Data23.ftourMin(c)
    }
}

class Extras295(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private var actionBox: LinearLayout? = null
    private var historyNote: TextView? = null
    private var conseilNote: TextView? = null
    private var conseilActionBox: LinearLayout? = null
    private var journalBox: LinearLayout? = null
    private var journalListBox: LinearLayout? = null
    private var journalEdit: EditText? = null
    private var shareWeightCheck: CheckBox? = null
    private var currentState = ""

    // Lecture 10 minutes (état « perdu »)
    private val handler = Handler(Looper.getMainLooper())
    private var readingEndAt = 0L
    private var readingStartAt = 0L
    private var readingBook = ""
    private var readingStatus: TextView? = null
    private val readingTicker = object : Runnable {
        override fun run() {
            if (readingEndAt == 0L) return
            val leftMs = readingEndAt - System.currentTimeMillis()
            if (leftMs <= 0) {
                finishReading(completed = true)
                return
            }
            val leftSec = (leftMs / 1000).toInt()
            readingStatus?.text = t(
                "📖 Lecture en cours : encore ${leftSec / 60} min " +
                    "%02d s. Garde le téléphone loin.".format(leftSec % 60),
                "📖 القراءة جارية: بقيت ${leftSec / 60} دقيقة " +
                    "%02d ثانية. أبعد الهاتف.".format(leftSec % 60)
            )
            handler.postDelayed(this, 1000L)
        }
    }

    private data class FeelingState(
        val key: String, val fr: String, val ar: String,
        val actionFr: String, val actionAr: String
    )

    private val states = listOf(
        FeelingState(
            "reveil", "🌅 Je me réveille", "🌅 استيقظت",
            "Dès que tu te réveilles, bois ton premier verre d'eau.",
            "عند الاستيقاظ، اشرب أول كأس ماء."
        ),
        FeelingState(
            "stresse", "😖 Stressé", "😖 متوتر",
            "Dès que tu es stressé, bouge : marche ou respire lentement.",
            "عند التوتر، تحرك: امشِ أو تنفس ببطء."
        ),
        FeelingState(
            "fatigue", "🥱 Fatigué", "🥱 متعب",
            "Dès que tu es fatigué, marche doucement quelques minutes.",
            "عند التعب، امشِ بهدوء بضع دقائق."
        ),
        FeelingState(
            "faible", "🔋 Faible", "🔋 ضعيف",
            "Dès que tu te sens faible, cherche le soleil et marche " +
                "un peu dehors.",
            "عند الشعور بالضعف، ابحث عن الشمس وامشِ قليلا في الخارج."
        ),
        FeelingState(
            "confus", "🤔 Confus", "🤔 مشوش",
            "Dès que tu es confus, respire et médite quelques minutes.",
            "عند التشوش، تنفس وتأمل بضع دقائق."
        ),
        FeelingState(
            "colere", "😠 En colère", "😠 غاضب",
            "Dès que tu es en colère, entraîne-toi : sport ou étirements.",
            "عند الغضب، تمرن: رياضة أو إطالة."
        ),
        FeelingState(
            "triste", "😢 Triste", "😢 حزين",
            "Dès que tu es triste, écris pourquoi. Ça reste privé, " +
                "dans ton téléphone.",
            "عند الحزن، اكتب السبب. يبقى خاصا في هاتفك."
        ),
        FeelingState(
            "perdu", "🧭 Perdu", "🧭 تائه",
            "Dès que tu te sens perdu, lis un livre 10 minutes.",
            "عند الشعور بالتيه، اقرأ كتابا 10 دقائق."
        ),
        FeelingState(
            "heureux", "😊 Heureux", "😊 سعيد",
            "Dès que tu es heureux, partage ta réussite avec tes proches.",
            "عند السعادة، شارك نجاحك مع أحبابك."
        )
    )

    private fun stateLabel(key: String): String =
        states.firstOrNull { it.key == key }
           ?.let { t(it.fr, it.ar) }?: key

    private fun card(parent: LinearLayout, title: String): LinearLayout {
        val p = AppTheme.current(act)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            tag = "card:home"
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        box.addView(TextView(act).apply {
            text = title; textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(p.text)
        })
        parent.addView(box)
        return box
    }

    private fun note(parent: LinearLayout, initial: String = ""): TextView {
        val tv = TextView(act).apply {
            text = initial; textSize = 15f
            setTextColor(AppTheme.current(act).soft)
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(tv); return tv
    }

    private fun styleButton(b: Button) {
        val p = AppTheme.current(act)
        b.background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(p.accent, p.accent2)
        ).apply { cornerRadius = dp(24).toFloat() }
        b.setTextColor(p.onAccent)
        b.elevation = 2f * act.resources.displayMetrics.density
    }

    private fun styleEdit(e: EditText) {
        val p = AppTheme.current(act)
        e.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(p.field)
            setStroke(dp(1), p.cardStroke)
            cornerRadius = dp(16).toFloat()
        }
        e.setTextColor(p.text)
        e.setHintTextColor(p.soft)
        val pad = dp(14)
        e.setPadding(pad, pad / 2, pad, pad / 2)
    }

    private fun button(parent: LinearLayout, label: String, action: () -> Unit): Button {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { action() }
        }
        styleButton(b)
        parent.addView(b); return b
    }

    private fun row(parent: LinearLayout): LinearLayout {
        val r = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        parent.addView(r); return r
    }

    private fun rowButton(parent: LinearLayout, label: String, action: () -> Unit): Button {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 14f
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
            setOnClickListener { action() }
        }
        styleButton(b)
        parent.addView(b); return b
    }

    fun build() {
        val homeBox = act.findViewById<LinearLayout>(R.id.extras295Home)
           ?: return
        buildFeeling(homeBox)
        buildConseil(homeBox)
        buildJournal(homeBox)
        refresh()
    }

    // ---------- 1. Comment je me sens? ----------
    private fun buildFeeling(parent: LinearLayout) {
        val box = card(parent, t("💬 Comment je me sens?", "💬 كيف أشعر؟"))
        note(box, t(
            "Choisis ton état du moment, l'application te propose " +
                "l'action simple de la vidéo, reliée à tes fonctions.",
            "اختر حالتك الآن، ويقترح التطبيق العمل البسيط من الفيديو، " +
                "مرتبطا بوظائفك."
        ))
        states.chunked(3).forEach { group ->
            val r = row(box)
            group.forEach { state ->
                rowButton(r, t(state.fr, state.ar)) { onStateChosen(state) }
            }
        }
        actionBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        box.addView(actionBox)
        historyNote = note(box)
    }

    private fun onStateChosen(state: FeelingState) {
        currentState = state.key
        Data295.recordFeeling(act, state.key)
        val box = actionBox?: return
        box.removeAllViews()
        note(box, t(state.actionFr, state.actionAr))
        when (state.key) {
            "reveil" -> {
                if (Data295.fastingNow(act)) {
                    note(box, t(
                        "🌙 Mode Ramadan : tu jeûnes, prépare ton verre " +
                            "d'eau pour le ftour, et un autre au s'hour.",
                        "🌙 وضع رمضان: أنت صائم، حضّر كأس الماء للفطور، " +
                            "وآخر في السحور."
                    ))
                } else {
                    if (Data23.ramadan(act)) note(box, t(
                        "🌙 Mode Ramadan : ce verre compte pour ton " +
                            "ftour ou ton s'hour.",
                        "🌙 وضع رمضان: هذا الكأس يحسب لفطورك أو سحورك."
                    ))
                    button(box, t("💧 J'ai bu mon premier verre",
                        "💧 شربت أول كأس")) {
                        act.addWaterGlassPublic()
                        refresh()
                    }
                }
            }
            "stresse" -> {
                val r = row(box)
                rowButton(r, t("🗺️ Marche GPS", "🗺️ مشي GPS")) {
                    act.extras23.focusGpsCard()
                }
                rowButton(r, t("🫁 Respiration", "🫁 التنفس")) {
                    act.extras26.focusBreathingCard()
                }
            }
            "fatigue" -> button(box, t("🚶 Marche douce (GPS)",
                "🚶 مشي هادئ (GPS)")) {
                act.extras23.focusGpsCard()
            }
            "faible" -> {
                note(box, t(
                    "☀️ Sors à la lumière du jour quelques minutes, " +
                        "même sur le balcon ou devant la porte.",
                    "☀️ اخرج إلى ضوء النهار بضع دقائق، حتى في الشرفة " +
                        "أو أمام الباب."
                ))
                button(box, t("🚶 Marche courte au soleil (GPS)",
                    "🚶 مشي قصير في الشمس (GPS)")) {
                    act.extras23.focusGpsCard()
                }
            }
            "confus" -> button(box, t("🫁 Respiration guidée",
                "🫁 تنفس موجه")) {
                act.extras26.focusBreathingCard()
            }
            "colere" -> {
                val r = row(box)
                rowButton(r, t("🏋️ Séance de sport", "🏋️ حصة رياضة")) {
                    act.extras23.focusSportCard()
                }
                rowButton(r, t("🤸 Étirements", "🤸 إطالة")) {
                    act.extras26.focusStretchCard()
                }
            }
            "triste" -> {
                val edit = EditText(act).apply {
                    hint = t("Écris pourquoi tu es triste…",
                        "اكتب لماذا أنت حزين…")
                    textSize = 16f
                    minLines = 2
                    inputType = InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
                styleEdit(edit)
                box.addView(edit)
                button(box, t("📓 Enregistrer dans mon journal privé",
                    "📓 حفظ في يومياتي الخاصة")) {
                    val text = edit.text.toString().trim()
                    if (text.isEmpty()) {
                        toast(t("Écris quelques mots d'abord.",
                            "اكتب بعض الكلمات أولا."))
                        return@button
                    }
                    Data295.addMoodNote(act, text, "triste")
                    edit.setText("")
                    toast(t(
                        "📓 Enregistré dans ton journal privé.",
                        "📓 تم الحفظ في يومياتك الخاصة."
                    ))
                    refresh()
                }
                button(box, t("😊 Noter mon humeur du soir",
                    "😊 تسجيل مزاج المساء")) {
                    act.extras25.focusMoodCard()
                }
            }
            "perdu" -> buildReading(box)
            "heureux" -> {
                button(box, t("🎉 Partager ma réussite",
                    "🎉 مشاركة نجاحي")) { shareSuccess() }
                note(box, t(
                    "Le texte partagé est ton résumé de semaine, sans " +
                        "ton poids sauf si tu l'actives ci-dessous.",
                    "النص المشترك هو ملخص أسبوعك، دون وزنك إلا إذا " +
                        "فعّلته أسفله."
                ))
            }
        }
        refreshHistory()
    }

    private fun buildReading(box: LinearLayout) {
        val bookEdit = EditText(act).apply {
            hint = t("Nom du livre (facultatif)", "اسم الكتاب (اختياري)")
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        styleEdit(bookEdit)
        box.addView(bookEdit)
        readingStatus = note(box, t(
            "Minuteur de lecture : 10 minutes, téléphone loin des yeux.",
            "مؤقت القراءة: 10 دقائق، الهاتف بعيد عن العينين."
        ))
        val r = row(box)
        rowButton(r, t("▶️ Lire 10 minutes", "▶️ اقرأ 10 دقائق")) {
            if (readingEndAt!= 0L) {
                toast(t("Une lecture est déjà en cours.",
                    "هناك قراءة جارية."))
                return@rowButton
            }
            readingBook = bookEdit.text.toString().trim()
            readingStartAt = System.currentTimeMillis()
            readingEndAt = readingStartAt + 10L * 60 * 1000
            handler.removeCallbacks(readingTicker)
            handler.post(readingTicker)
        }
        rowButton(r, t("⏹️ Terminer", "⏹️ إنهاء")) {
            if (readingEndAt == 0L) {
                toast(t("Aucune lecture en cours.", "لا قراءة جارية."))
                return@rowButton
            }
            finishReading(completed = false)
        }
        val last = Data295.readings(act).lastOrNull()
        if (last!= null) {
            note(box, t(
                "Dernière lecture : ${last.optString("d")} " +
                    "${last.optString("t")} — ${last.optInt("min")} min" +
                    if (last.optString("book").isNotBlank())
                        " (${last.optString("book")})" else "",
                "آخر قراءة: ${last.optString("d")} " +
                    "${last.optString("t")} — ${last.optInt("min")} دقيقة" +
                    if (last.optString("book").isNotBlank())
                        " (${last.optString("book")})" else ""
            ))
        }
    }

    private fun finishReading(completed: Boolean) {
        val elapsedMin = ((System.currentTimeMillis() - readingStartAt) /
            60_000L).toInt()
        val minutes = if (completed) 10 else elapsedMin
        readingEndAt = 0L
        handler.removeCallbacks(readingTicker)
        if (minutes >= 1) {
            Data295.addReading(act, readingBook, minutes)
            readingStatus?.text = t(
                "✅ Lecture enregistrée : $minutes min" +
                    if (readingBook.isNotBlank()) " de « $readingBook »." else ".",
                "✅ تم تسجيل القراءة: $minutes دقيقة" +
                    if (readingBook.isNotBlank()) " من «$readingBook»." else "."
            )
            toast(t("📖 Bravo, $minutes minutes de lecture.",
                "📖 أحسنت، $minutes دقيقة قراءة."))
        } else {
            readingStatus?.text = t(
                "Lecture trop courte pour être enregistrée (moins d'1 minute).",
                "القراءة قصيرة جدا للتسجيل (أقل من دقيقة)."
            )
        }
        readingBook = ""
    }

    private fun refreshHistory() {
        val list = Data295.feelings(act)
        historyNote?.text = if (list.isEmpty()) t(
            "Aucun état noté pour le moment.",
            "لا حالة مسجلة بعد."
        ) else {
            val lines = list.takeLast(5).reversed().joinToString("\n") {
                "${it.optString("d")} ${it.optString("t")} : " +
                    stateLabel(it.optString("state"))
            }
            t("Derniers états notés :\n$lines",
                "آخر الحالات المسجلة:\n$lines")
        }
    }

    // ---------- 2. Conseil du moment + 5. Partage ----------
    private fun buildConseil(parent: LinearLayout) {
        val box = card(parent, t("💡 Conseil du moment", "💡 نصيحة اللحظة"))
        conseilNote = note(box)
        conseilActionBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        box.addView(conseilActionBox)
        shareWeightCheck = CheckBox(act).apply {
            text = t(
                "Inclure mon poids dans le texte partagé",
                "تضمين وزني في النص المشترك"
            )
            textSize = 15f
            setTextColor(AppTheme.current(act).text)
            isChecked = Data295.shareWeight(act)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnCheckedChangeListener { _, checked ->
                Data295.setShareWeight(act, checked)
            }
        }
        box.addView(shareWeightCheck)
    }

    private fun shareSuccess() {
        val prefix = t(
            "🎉 Journée réussie, je partage mon bonheur!\n",
            "🎉 يوم ناجح، أشارك سعادتي!\n"
        )
        act.shareTextPublic(
            prefix + WeekSummary.build(act, Data295.shareWeight(act))
        )
    }

    private fun refreshConseil() {
        val noteView = conseilNote?: return
        val box = conseilActionBox?: return
        box.removeAllViews()
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val nowMin = hour * 60 + cal.get(Calendar.MINUTE)
        val steps = Prefs.bestStepsForDay(act, Prefs.todayKey())
        val goal = Prefs.effectiveStepGoal(act).coerceAtLeast(1)
        val water = Prefs.waterCountToday(act)
        val waterGoal = Data26.waterGoal(act)
        val sleepMin = Data25.sleepMinutes(act, Prefs.todayKey())
        val score = Data295.dayScore(act)
        val ramadan = Data23.ramadan(act)
        val fasting = Data295.fastingNow(act)

        fun waterButton() {
            button(box, t("💧 J'ai bu un verre", "💧 شربت كأسا")) {
                act.addWaterGlassPublic()
                refresh()
            }
        }
        fun walkButton(labelFr: String, labelAr: String) {
            button(box, t(labelFr, labelAr)) {
                act.extras23.focusGpsCard()
            }
        }

        when {
            Data295.successToday(act) -> {
                noteView.text = t(
                    "🎉 Journée réussie (score $score/100, $steps pas, " +
                        "$water verre(s) d'eau). Partage ton bonheur " +
                        "avec tes proches!",
                    "🎉 يوم ناجح (النتيجة $score/100، $steps خطوة، " +
                        "$water كأس ماء). شارك سعادتك مع أحبابك!"
                )
                button(box, t("🎉 Partager ma réussite",
                    "🎉 مشاركة نجاحي")) { shareSuccess() }
            }
            sleepMin in 1 until 360 -> {
                noteView.text = t(
                    "😴 Nuit courte : ${Data23.fmtDuration(sleepMin.toInt())} " +
                        "de sommeil connu. Cherche le soleil et marche " +
                        "doucement pour relancer l'énergie.",
                    "😴 ليلة قصيرة: ${Data23.fmtDuration(sleepMin.toInt())} " +
                        "نوم معروف. ابحث عن الشمس وامشِ بهدوء لاستعادة الطاقة."
                )
                walkButton("☀️ Marche au soleil (GPS)",
                    "☀️ مشي في الشمس (GPS)")
            }
            hour >= 12 && steps in 0 until goal / 3 -> {
                noteView.text = t(
                    "👣 À cette heure, tu es à $steps pas sur un " +
                        "objectif de $goal. Une marche de 10 minutes " +
                        "relance la journée.",
                    "👣 في هذا الوقت، أنت عند $steps خطوة من هدف $goal. " +
                        "مشي 10 دقائق يعيد إطلاق اليوم."
                )
                walkButton("🚶 Marcher 10 minutes (GPS)",
                    "🚶 امشِ 10 دقائق (GPS)")
            }
            ramadan &&!fasting && water == 0 -> {
                noteView.text = t(
                    "🌙 Aucun verre noté pour ce ftour/s'hour. Bois un " +
                        "verre d'eau maintenant, doucement.",
                    "🌙 لم يسجل أي كأس لهذا الفطور/السحور. اشرب كأس ماء " +
                        "الآن بهدوء."
                )
                waterButton()
            }
           !ramadan && waterBehind(nowMin, water, waterGoal) -> {
                noteView.text = t(
                    "💧 Eau en retard : $water verre(s) sur un objectif " +
                        "de $waterGoal. Bois un verre maintenant.",
                    "💧 الماء متأخر: $water كأس من هدف $waterGoal. " +
                        "اشرب كأسا الآن."
                )
                waterButton()
            }
            hour >= 17 && score < 40 -> {
                noteView.text = t(
                    "💯 Score du jour encore bas : $score/100. L'action " +
                        "la plus simple pour remonter : " +
                        if (water < waterGoal &&!fasting)
                            "un verre d'eau."
                        else "une courte marche.",
                    "💯 نتيجة اليوم ما زالت منخفضة: $score/100. أبسط عمل " +
                        "للصعود: " +
                        if (water < waterGoal &&!fasting)
                            "كأس ماء."
                        else "مشي قصير."
                )
                if (water < waterGoal &&!fasting) waterButton()
                else walkButton("🚶 Courte marche (GPS)", "🚶 مشي قصير (GPS)")
            }
            else -> {
                noteView.text = if (steps >= 0) t(
                    "✅ Tout semble en ordre pour le moment : $steps pas " +
                        "sur $goal, $water verre(s) d'eau, score " +
                        "$score/100. Continue comme ça.",
                    "✅ كل شيء يبدو على ما يرام الآن: $steps خطوة من " +
                        "$goal، $water كأس ماء، النتيجة $score/100. " +
                        "واصل هكذا."
                ) else t(
                    "✅ Pas d'alerte dans tes données connues. Choisis " +
                        "ton état ci-dessus si tu veux une action simple.",
                    "✅ لا تنبيه في بياناتك المعروفة. اختر حالتك أعلاه " +
                        "إذا أردت عملا بسيطا."
                )
            }
        }
    }

    /** Eau en retard par rapport à la fenêtre de rappels choisie. */
    private fun waterBehind(nowMin: Int, water: Int, waterGoal: Int): Boolean {
        val startMin = Prefs.waterStartHour(act) * 60 +
            Prefs.waterStartMinute(act)
        val endMin = Prefs.waterEndHour(act) * 60 + Prefs.waterEndMinute(act)
        if (endMin <= startMin || nowMin < startMin || nowMin > endMin) {
            return false
        }
        val expected = waterGoal.toDouble() * (nowMin - startMin) /
            (endMin - startMin)
        return water + 1 < expected
    }

    // ---------- 3. Journal d'humeur privé ----------
    private fun buildJournal(parent: LinearLayout) {
        val box = card(parent, t("📓 Mon journal d'humeur privé",
            "📓 يوميات مزاجي الخاصة"))
        journalBox = box
        note(box, t(
            "Écris pourquoi tu te sens comme ça. Privé : conservé dans " +
                "ton téléphone, inclus dans tes sauvegardes locale et " +
                "Drive, jamais envoyé au Coach IA automatiquement.",
            "اكتب لماذا تشعر هكذا. خاص: محفوظ في هاتفك، مضمن في " +
                "نسخك الاحتياطية المحلية وDrive، ولا يرسل أبدا إلى " +
                "المدرب الذكي تلقائيا."
        ))
        journalEdit = EditText(act).apply {
            hint = t("Écris pourquoi…", "اكتب السبب…")
            textSize = 16f
            minLines = 2
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        journalEdit?.let { styleEdit(it) }
        box.addView(journalEdit)
        button(box, t("📓 Enregistrer dans mon journal",
            "📓 حفظ في يومياتي")) {
            val text = journalEdit?.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) {
                toast(t("Écris quelques mots d'abord.",
                    "اكتب بعض الكلمات أولا."))
                return@button
            }
            Data295.addMoodNote(act, text, currentState)
            journalEdit?.setText("")
            toast(t("📓 Enregistré dans ton journal privé.",
                "📓 تم الحفظ في يومياتك الخاصة."))
            refresh()
        }
        journalListBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        box.addView(journalListBox)
    }

    private fun refreshJournal() {
        val box = journalListBox?: return
        box.removeAllViews()
        val list = Data295.moodNotes(act)
        if (list.isEmpty()) {
            note(box, t(
                "Aucune note dans ton journal pour le moment.",
                "لا ملاحظة في يومياتك بعد."
            ))
        } else {
            note(box, t(
                "Tes dernières notes (historique de ton humeur) :",
                "آخر ملاحظاتك (سجل مزاجك):"
            ))
            list.takeLast(7).reversed().forEach { entry ->
                val state = entry.optString("state")
                val label = "${entry.optString("d")} ${entry.optString("t")}" +
                    (if (state.isNotBlank()) " — ${stateLabel(state)}" else "") +
                    "\n${entry.optString("text")}"
                note(box, label)
                val ts = entry.optLong("ts")
                button(box, t("🗑️ Supprimer cette note",
                    "🗑️ حذف هذه الملاحظة")) {
                    AlertDialog.Builder(act)
                       .setTitle(t("Supprimer cette note?",
                            "حذف هذه الملاحظة؟"))
                       .setMessage(entry.optString("text"))
                       .setPositiveButton(t("Supprimer", "حذف")) { _, _ ->
                            Data295.deleteMoodNote(act, ts)
                            toast(t("Note supprimée.", "تم حذف الملاحظة."))
                            refresh()
                        }
                       .setNegativeButton(t("Annuler", "إلغاء"), null)
                       .show()
                }
            }
        }
    }

    /** Depuis la carte humeur du soir (onglet Activité). */
    fun focusJournalCard() {
        act.showHomeCard(journalBox)
        journalEdit?.requestFocus()
    }

    fun refresh() {
        shareWeightCheck?.isChecked = Data295.shareWeight(act)
        refreshHistory()
        refreshConseil()
        refreshJournal()
    }
}
