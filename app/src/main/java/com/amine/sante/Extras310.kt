package com.amine.sante

import android.Manifest
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.media.ToneGenerator
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

/**
 * v3.1.0 : « Défi doux 14 jours » approuvé le 2026-12-29
 * (« Compteur caméra, vasi »), d'après le plan validé
 * (7 séances douces, marche et récupération entre les séances).
 * - GIF originaux en boucle, hors ligne, pour chaque exercice et
 *   variante (assets/defi310, générés par generate-gifs-310.py) ;
 * - compteur caméra de pompes : analyse du mouvement en mémoire
 *   seulement, aucune image enregistrée ni envoyée, permission
 *   caméra demandée uniquement au lancement du mode, compteur
 *   manuel toujours disponible ;
 * - données dans les préférences principales (clé v310_defi),
 *   donc incluses dans les sauvegardes locales et Drive.
 * Rien n'est pré-démarré : installation neuve = défi vide.
 */
object Data310 {
    const val KEY = "v310_defi"

    fun load(c: Context): JSONObject = Data23.obj(c, KEY)
    fun save(c: Context, o: JSONObject) = Data23.saveObj(c, KEY, o)

    fun status(o: JSONObject): String = o.optString("status", "none")
    fun days(o: JSONObject): JSONObject =
        o.optJSONObject("days") ?: JSONObject().also { o.put("days", it) }
    fun history(o: JSONObject): JSONArray =
        o.optJSONArray("history") ?: JSONArray().also { o.put("history", it) }

    fun dayRecord(o: JSONObject, day: Int): JSONObject? =
        days(o).optJSONObject(day.toString())

    fun isResolved(o: JSONObject, day: Int): Boolean {
        val s = dayRecord(o, day)?.optString("status", "") ?: ""
        return s in setOf("done", "adapted", "missed", "walk", "rest")
    }

    fun resolvedCount(o: JSONObject): Int =
        (1..14).count { isResolved(o, it) }

    /** Premier jour non résolu, 15 = défi terminé. */
    fun nextDay(o: JSONObject): Int =
        (1..14).firstOrNull { !isResolved(o, it) } ?: 15

    fun targetsToJson(t: Defi310Logic.Targets): JSONObject = JSONObject()
        .put("squats", t.squats).put("pushups", t.pushups)
        .put("lunges", t.lungesPerSide).put("plank", t.plankSec)
        .put("wall", t.wallSec)

    fun targetsFromJson(o: JSONObject?): Defi310Logic.Targets? {
        if (o == null) return null
        return Defi310Logic.Targets(
            o.optInt("squats"), o.optInt("pushups"), o.optInt("lunges"),
            o.optInt("plank"), o.optInt("wall")
        )
    }

    /** Cibles effectives d'un jour (remplacement d'adaptation inclus). */
    fun effectiveTargets(
        o: JSONObject, day: Int
    ): Defi310Logic.Targets? {
        val base = Defi310Logic.planForDay(day).targets ?: return null
        if (o.optInt("overrideDay", -1) == day) {
            targetsFromJson(o.optJSONObject("overrideTargets"))
                ?.let { return it }
        }
        return base
    }

    /** Date prévue d'un jour, décalage (report/pause) inclus. */
    fun dueDate(o: JSONObject, day: Int): String {
        val start = o.optString("start", "")
        if (start.isEmpty()) return ""
        return Data297.addDays(start, (day - 1) + o.optInt("shift", 0))
    }

    /** Séances faciles (effort <= 5) juste avant [day], en remontant. */
    fun easyStreakBefore(o: JSONObject, day: Int): Int {
        var streak = 0
        var d = day - 1
        while (d >= 1) {
            val rec = dayRecord(o, d)
            if (rec != null && rec.has("effort")) {
                if (rec.optInt("effort", 10) <= 5) streak++ else break
            }
            d--
        }
        return streak
    }

    /** Résumé d'archivage (fin, arrêt ou recommencement). */
    fun archiveSummary(o: JSONObject, reason: String): JSONObject {
        val efforts = mutableListOf<Int>()
        var sessions = 0
        var walks = 0
        for (d in 1..14) {
            val rec = dayRecord(o, d) ?: continue
            when (rec.optString("status")) {
                "done", "adapted" -> {
                    sessions++
                    if (rec.has("effort")) efforts.add(rec.optInt("effort"))
                }
                "walk" -> walks++
            }
        }
        return JSONObject()
            .put("reason", reason)
            .put("start", o.optString("start", ""))
            .put("end", Prefs.todayKey())
            .put("resolved", resolvedCount(o))
            .put("sessions", sessions)
            .put("walks", walks)
            .put("avgEffort", Defi310Logic.averageEffort(efforts) ?: -1.0)
    }
}

/**
 * Lecteur GIF en boucle compatible dès l'API 26 (android.graphics
 * .Movie, intégré à Android, aucune dépendance). Lecture/pause,
 * arrêt propre quand la vue quitte l'écran.
 */
class Gif310View(context: Context) : View(context) {
    private var movie: Movie? = null
    private var startedAt = 0L
    private var pausedAt = 0L
    var playing: Boolean = true
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun setAsset(name: String) {
        movie = try {
            context.assets.open("defi310/$name").use { Movie.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        startedAt = 0L
        pausedAt = 0L
        playing = true
        invalidate()
    }

    fun toggle(): Boolean {
        val now = System.currentTimeMillis()
        if (playing) {
            pausedAt = now
            playing = false
        } else {
            if (startedAt > 0 && pausedAt > 0) startedAt += now - pausedAt
            pausedAt = 0L
            playing = true
        }
        invalidate()
        return playing
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        playing = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val m = movie ?: return
        val now = System.currentTimeMillis()
        if (startedAt == 0L) startedAt = now
        val duration = max(1, m.duration())
        val elapsed = if (playing) now - startedAt
            else (if (pausedAt > 0) pausedAt else now) - startedAt
        m.setTime((elapsed % duration).toInt())
        val scale = min(
            width.toFloat() / max(1, m.width()),
            height.toFloat() / max(1, m.height())
        )
        canvas.save()
        canvas.translate(
            (width - m.width() * scale) / 2f,
            (height - m.height() * scale) / 2f
        )
        canvas.scale(scale, scale)
        m.draw(canvas, 0f, 0f, paint)
        canvas.restore()
        if (playing && isAttachedToWindow) postInvalidateDelayed(50)
    }
}

class Extras310(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private var dynamic: LinearLayout? = null
    private var built = false

    /** Séance ou compteur caméra ouverts : refresh ne reconstruit pas. */
    private var sessionOpen = false
    private var cameraOpen = false
    private var sessionDay = 0

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnables = mutableListOf<Runnable>()
    private var tone: ToneGenerator? = null

    private fun beep() {
        try {
            if (tone == null) {
                tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            }
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 160)
        } catch (e: Exception) {
            // Son indisponible : le compteur visuel reste la référence.
        }
    }

    private fun stopTimers() {
        timerRunnables.forEach { handler.removeCallbacks(it) }
        timerRunnables.clear()
    }

    // ---------- Petits constructeurs d'interface (patterns existants) ----------

    private fun styleButton(b: Button) {
        val p = AppTheme.current(act)
        b.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(p.accent, p.accent2)
        ).apply { cornerRadius = dp(24).toFloat() }
        b.setTextColor(p.onAccent)
        b.isAllCaps = false
        b.elevation = 2f * act.resources.displayMetrics.density
    }

    private fun button(
        parent: LinearLayout, label: String, action: () -> Unit
    ): Button {
        val b = Button(act).apply {
            text = label; textSize = 15f
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener { action() }
        }
        styleButton(b)
        parent.addView(b)
        return b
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
        parent.addView(r)
        return r
    }

    private fun rowButton(
        parent: LinearLayout, label: String, action: () -> Unit
    ): Button {
        val b = Button(act).apply {
            text = label; textSize = 14f
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
            setOnClickListener { action() }
        }
        styleButton(b)
        parent.addView(b)
        return b
    }

    private fun note(
        parent: LinearLayout, initial: String = "", size: Float = 15f,
        bold: Boolean = false
    ): TextView {
        val tv = TextView(act).apply {
            text = initial; textSize = size
            setTextColor(AppTheme.current(act).soft)
            if (bold) {
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(AppTheme.current(act).text)
            }
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(tv)
        return tv
    }

    /** Champs créés dynamiquement : couleurs du thème explicites,
     *  sinon texte sombre illisible sur carte sombre. */
    private fun styleField(e: EditText): EditText {
        val p = AppTheme.current(act)
        e.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(p.field)
            setStroke(dp(1).coerceAtLeast(1), p.cardStroke)
        }
        e.setTextColor(p.text)
        e.setHintTextColor(p.soft)
        e.setPadding(dp(14), dp(10), dp(14), dp(10))
        e.minimumHeight = dp(48)
        return e
    }

    private fun styleCheck(c: CheckBox): CheckBox {
        c.setTextColor(AppTheme.current(act).text)
        return c
    }

    private fun styleSeek(bar: SeekBar): SeekBar {
        val p = AppTheme.current(act)
        bar.progressTintList =
            android.content.res.ColorStateList.valueOf(p.accent)
        bar.thumbTintList =
            android.content.res.ColorStateList.valueOf(p.accent)
        return bar
    }

    private fun warningText(): String = t(
        "⚠️ Guide d'activité douce, pas un programme médical. " +
            "Arrête l'exercice en cas de douleur articulaire. " +
            "En cas de traitement, de douleur connue, de tension " +
            "ou de problème cardiaque, l'avis de ton médecin passe avant.",
        "⚠️ دليل نشاط لطيف، وليس برنامجا طبيا. أوقف التمرين عند " +
            "أي ألم في المفاصل. في حالة علاج أو ألم معروف أو ضغط " +
            "أو مشكلة في القلب، رأي طبيبك يأتي أولا."
    )

    // ---------- Construction de la carte ----------

    fun build() {
        if (built) return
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
            text = t("🏃 Défi doux 14 jours", "🏃 تحدي لطيف لمدة 14 يومًا")
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(p.text)
        })
        note(box, warningText(), 13f)
        val dyn = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        box.addView(dyn)
        dynamic = dyn
        // Après les cartes d'activité existantes (Bouger en Essentiel).
        activityBox.addView(box)
        built = true
        refresh()
    }

    fun refresh() {
        if (!built || sessionOpen || cameraOpen) return
        renderCard()
    }

    /** Fermeture caméra/timers quand l'app passe en arrière-plan. */
    fun onAppPause() {
        if (cameraOpen) closeCamera()
        stopTimers()
    }

    /** Retour au premier plan / onglet Activité : rouvrir la caméra
     *  du compteur si son écran est toujours ouvert (compte gardé). */
    fun onAppResume() {
        if (!cameraOpen) return
        val texture = camTexture ?: return
        if (cameraDevice == null && texture.isAvailable) {
            startCamera(texture)
        }
    }

    private fun renderCard() {
        val dyn = dynamic ?: return
        stopTimers()
        dyn.removeAllViews()
        val state = Data310.load(act)
        when (Data310.status(state)) {
            "active", "paused" -> renderActive(dyn, state)
            "done" -> renderBilan(dyn, state)
            else -> renderStart(dyn, state)
        }
    }

    private fun programmeSummary(): String = t(
        "7 séances douces en 14 jours, marche et récupération " +
            "entre les séances. Squats chaise, pompes inclinées, " +
            "fentes assistées, planche genoux, chaise au mur, " +
            "avec animation pour chaque exercice et compteur " +
            "caméra pour les pompes. Départ : 10/10/6+6/20 s/20 s, " +
            "arrivée jour 14 : 15/15/8+8/35 s/35 s.",
        "7 حصص لطيفة في 14 يوما، مع مشي واستشفاء بين الحصص. " +
            "قرفصاء الكرسي، ضغط مائل، اندفاع مدعوم، لوح على " +
            "الركبتين، كرسي الحائط، مع رسوم متحركة لكل تمرين " +
            "وعداد كاميرا للضغط. البداية: 10/10/6+6/20 ث/20 ث، " +
            "واليوم 14: 15/15/8+8/35 ث/35 ث."
    )

    private fun renderStart(parent: LinearLayout, state: JSONObject) {
        note(parent, programmeSummary())
        val history = Data310.history(state)
        if (history.length() > 0) {
            val last = history.optJSONObject(history.length() - 1)
            if (last != null) {
                val avg = last.optDouble("avgEffort", -1.0)
                note(parent, t(
                    "Dernier défi : ${last.optInt("resolved")}/14 jours, " +
                        "${last.optInt("sessions")} séances, " +
                        "${last.optInt("walks")} marches" +
                        if (avg >= 0) ", effort moyen " +
                            "%.1f/10.".format(avg) else ".",
                    "آخر تحد: ${last.optInt("resolved")}/14 يوما، " +
                        "${last.optInt("sessions")} حصص، " +
                        "${last.optInt("walks")} مشيات" +
                        if (avg >= 0) "، متوسط الجهد " +
                            "%.1f/10.".format(avg) else "."
                ))
            }
        }
        var chosenDate = Prefs.todayKey()
        val dateNote = note(parent, t(
            "Date de début : aujourd'hui", "تاريخ البدء: اليوم"
        ))
        button(parent, t(
            "📅 Choisir la date de début", "📅 اختيار تاريخ البدء"
        )) {
            val cal = Data297.parse(chosenDate) ?: Calendar.getInstance()
            DatePickerDialog(
                act,
                { _, y, m, d ->
                    chosenDate = "%04d-%02d-%02d".format(y, m + 1, d)
                    dateNote.text = t(
                        "Date de début : $chosenDate",
                        "تاريخ البدء: $chosenDate"
                    )
                },
                cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        button(parent, t(
            "▶️ Commencer le défi", "▶️ بدء التحدي"
        )) {
            val fresh = JSONObject()
                .put("status", "active")
                .put("start", chosenDate)
                .put("shift", 0)
                .put("days", JSONObject())
                .put("history", history)
                .put("sensitivity", state.optInt("sensitivity", 50))
                .put("pushVariant", state.optString("pushVariant", "wall"))
                .put("lungeVariant",
                    state.optString("lungeVariant", "assist"))
            Data310.save(act, fresh)
            toast(t(
                "Défi doux commencé. Jour 1 quand tu es prêt.",
                "بدأ التحدي اللطيف. اليوم الأول عندما تكون مستعدا."
            ))
            renderCard()
        }
    }

    private fun dayTypeLabel(plan: Defi310Logic.DayPlan): String =
        when (plan.type) {
            Defi310Logic.DayType.SESSION -> t("Séance", "حصة")
            Defi310Logic.DayType.WALK -> t(
                "Marche ${plan.walkMinMin}-${plan.walkMinMax} min",
                "مشي ${plan.walkMinMin}-${plan.walkMinMax} دقيقة"
            )
            Defi310Logic.DayType.REST -> t(
                "Repos / marche libre", "راحة / مشي حر"
            )
        }

    private fun targetsLabel(tg: Defi310Logic.Targets): String = t(
        "${tg.squats} squats chaise · ${tg.pushups} pompes · " +
            "${tg.lungesPerSide}+${tg.lungesPerSide} fentes · " +
            "${tg.plankSec} s planche · ${tg.wallSec} s chaise au mur",
        "${tg.squats} قرفصاء كرسي · ${tg.pushups} ضغط · " +
            "${tg.lungesPerSide}+${tg.lungesPerSide} اندفاع · " +
            "${tg.plankSec} ث لوح · ${tg.wallSec} ث كرسي حائط"
    )

    private fun renderActive(parent: LinearLayout, state: JSONObject) {
        val p = AppTheme.current(act)
        val paused = Data310.status(state) == "paused"
        val resolved = Data310.resolvedCount(state)
        val next = Data310.nextDay(state)
        if (next > 14) {
            renderBilan(parent, state)
            return
        }
        val plan = Defi310Logic.planForDay(next)
        val due = Data310.dueDate(state, next)
        val today = Prefs.todayKey()
        val late = due.isNotEmpty() && due < today
        note(parent, t(
            "Jour $next / 14 — ${dayTypeLabel(plan)}" +
                if (paused) " (en pause)" else "",
            "اليوم $next / 14 — ${dayTypeLabel(plan)}" +
                if (paused) " (متوقف مؤقتا)" else ""
        ), 17f, bold = true)
        note(parent, when {
            paused -> t(
                "Défi en pause. Reprends quand tu veux, " +
                    "le programme décalera tout seul.",
                "التحدي متوقف مؤقتا. استأنف متى شئت، " +
                    "وسيتأجل البرنامج تلقائيا."
            )
            due == today -> t(
                "C'est le programme d'aujourd'hui.",
                "هذا هو برنامج اليوم."
            )
            late -> t(
                "Prévu le $due : fais-le aujourd'hui, " +
                    "la suite décalera. Jamais deux séances le même jour.",
                "كان مقررا في $due: قم به اليوم، وسيتأجل الباقي. " +
                    "أبدا حصتين في نفس اليوم."
            )
            else -> t(
                "Prochain jour prévu le $due. Tu peux aussi le " +
                    "faire en avance si tu te sens prêt.",
                "اليوم التالي مقرر في $due. يمكنك أيضا القيام به " +
                    "مبكرا إذا شعرت أنك مستعد."
            )
        })
        Data310.effectiveTargets(state, next)?.let { tg ->
            note(parent, targetsLabel(tg))
        }
        val bar = ProgressBar(
            act, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progress = Defi310Logic.progressPercent(resolved)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        parent.addView(bar)
        note(parent, t(
            "Progression : $resolved/14 jours " +
                "(${Defi310Logic.progressPercent(resolved)} %)",
            "التقدم: $resolved/14 يوما " +
                "(${Defi310Logic.progressPercent(resolved)}٪)"
        ), 13f)

        renderCalendar(parent, state, next)

        if (!paused) {
            when (plan.type) {
                Defi310Logic.DayType.SESSION ->
                    button(parent, t(
                        "▶️ Commencer la séance du jour $next",
                        "▶️ بدء حصة اليوم $next"
                    )) { openSession(next) }
                Defi310Logic.DayType.WALK ->
                    renderWalk(parent, state, plan)
                Defi310Logic.DayType.REST ->
                    renderRest(parent, state, plan)
            }
            val r1 = row(parent)
            rowButton(r1, t("⏸️ Pause", "⏸️ إيقاف مؤقت")) {
                val s = Data310.load(act)
                s.put("status", "paused")
                s.put("pauseStart", Prefs.todayKey())
                Data310.save(act, s)
                renderCard()
            }
            rowButton(r1, t("⏭️ Reporter", "⏭️ تأجيل")) {
                val s = Data310.load(act)
                s.put("shift", s.optInt("shift", 0) + 1)
                Data310.save(act, s)
                toast(t(
                    "Reporté. Le programme décale d'un jour.",
                    "تم التأجيل. تأجل البرنامج بيوم واحد."
                ))
                renderCard()
            }
            button(parent, t(
                "Passer ce jour (marqué manqué)",
                "تخطي هذا اليوم (يُسجل كفائت)"
            )) {
                confirm(
                    t("Passer le jour $next ?", "تخطي اليوم $next؟"),
                    t(
                        "Il sera marqué « manqué » dans le calendrier. " +
                            "Sans culpabilité : la suite continue.",
                        "سيُسجل «فائتا» في التقويم. دون لوم: " +
                            "الباقي يستمر."
                    )
                ) {
                    val s = Data310.load(act)
                    Data310.days(s).put(next.toString(), JSONObject()
                        .put("status", "missed")
                        .put("date", Prefs.todayKey()))
                    s.remove("draft")
                    Data310.save(act, s)
                    afterResolve(s)
                }
            }
        } else {
            button(parent, t("▶️ Reprendre le défi", "▶️ استئناف التحدي")) {
                val s = Data310.load(act)
                val pauseStart = s.optString("pauseStart", "")
                if (pauseStart.isNotEmpty()) {
                    val extra = Data297.daysBetween(
                        pauseStart, Prefs.todayKey()
                    ).coerceAtLeast(0)
                    s.put("shift", s.optInt("shift", 0) + extra)
                }
                s.put("status", "active")
                s.remove("pauseStart")
                Data310.save(act, s)
                renderCard()
            }
        }
        val r2 = row(parent)
        rowButton(r2, t("🔄 Recommencer", "🔄 إعادة البدء")) {
            confirm(
                t("Recommencer le défi ?", "إعادة بدء التحدي؟"),
                t(
                    "Le défi actuel sera archivé dans l'historique " +
                        "et un nouveau départ te sera proposé.",
                    "سيُحفظ التحدي الحالي في السجل وسيُقترح عليك " +
                        "بدء جديد."
                )
            ) { archiveAndReset("restart") }
        }
        rowButton(r2, t("⏹️ Arrêter", "⏹️ إيقاف")) {
            confirm(
                t("Arrêter le défi ?", "إيقاف التحدي؟"),
                t(
                    "Il sera archivé dans l'historique. " +
                        "Tu pourras recommencer quand tu veux, " +
                        "sans culpabilité.",
                    "سيُحفظ في السجل. يمكنك إعادة البدء متى شئت، " +
                        "دون لوم."
                )
            ) { archiveAndReset("stopped") }
        }
        // Référence palette pour éviter un avertissement inutile.
        if (p.dark) { /* thèmes sombres gérés par AppTheme */ }
    }

    private fun renderCalendar(
        parent: LinearLayout, state: JSONObject, next: Int
    ) {
        val p = AppTheme.current(act)
        note(parent, t("Calendrier des 14 jours", "تقويم الأيام الأربعة عشر"),
            14f, bold = true)
        for (rowStart in listOf(1, 8)) {
            val r = row(parent)
            for (day in rowStart until rowStart + 7) {
                val rec = Data310.dayRecord(state, day)
                val status = rec?.optString("status", "") ?: ""
                val symbol = when (status) {
                    "done", "walk", "rest" -> "✓"
                    "adapted" -> "◐"
                    "missed" -> "✕"
                    else -> if (day == next) "●" else "·"
                }
                val cell = TextView(act).apply {
                    text = "$day\n$symbol"
                    gravity = Gravity.CENTER
                    textSize = 13f
                    setTextColor(
                        if (day == next && status.isEmpty()) p.onAccent
                        else p.text
                    )
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(10).toFloat()
                        setColor(when {
                            status in setOf("done", "walk", "rest") ->
                                p.field
                            status == "adapted" -> p.field
                            status == "missed" -> p.card
                            day == next -> p.accent
                            else -> p.card
                        })
                        setStroke(dp(1).coerceAtLeast(1), p.cardStroke)
                    }
                    setPadding(dp(2), dp(6), dp(2), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { marginEnd = dp(4); topMargin = dp(4) }
                    contentDescription = t(
                        "Jour $day : ${status.ifEmpty { "à venir" }}",
                        "اليوم $day"
                    )
                }
                r.addView(cell)
            }
        }
        note(parent, t(
            "✓ fait · ◐ adapté · ✕ manqué · ● jour actuel · · à venir",
            "✓ تم · ◐ مكيف · ✕ فائت · ● اليوم الحالي · · قادم"
        ), 12f)
    }

    private fun renderWalk(
        parent: LinearLayout, state: JSONObject,
        plan: Defi310Logic.DayPlan
    ) {
        note(parent, t(
            "Marche douce ${plan.walkMinMin} à ${plan.walkMinMax} " +
                "minutes, à ton rythme. Tes pas sont comptés par " +
                "Google Fit comme d'habitude.",
            "مشي لطيف من ${plan.walkMinMin} إلى ${plan.walkMinMax} " +
                "دقيقة، على إيقاعك. خطواتك يحسبها Google Fit كالعادة."
        ))
        val minutes = EditText(act).apply {
            hint = t("Minutes marchées (facultatif)",
                "دقائق المشي (اختياري)")
            inputType = InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        parent.addView(styleField(minutes))
        val doneCheck = CheckBox(act).apply {
            text = t("Marche faite", "تم المشي")
            textSize = 15f
            minimumHeight = dp(48)
        }
        parent.addView(styleCheck(doneCheck))
        button(parent, t(
            "🤸 Voir les étirements guidés", "🤸 عرض الإطالة الموجهة"
        )) { openStretching() }
        button(parent, t(
            "✓ Valider le jour ${plan.day}", "✓ تأكيد اليوم ${plan.day}"
        )) {
            if (!doneCheck.isChecked) {
                toast(t(
                    "Coche « Marche faite » quand c'est fait, " +
                        "ou reporte le jour.",
                    "ضع علامة «تم المشي» عندما تنتهي، أو أجل اليوم."
                ))
                return@button
            }
            val s = Data310.load(act)
            val due = Data310.dueDate(s, plan.day)
            val lateDays = if (due.isEmpty()) 0 else
                Data297.daysBetween(due, Prefs.todayKey())
            Data310.days(s).put(plan.day.toString(), JSONObject()
                .put("status", if (lateDays > 0) "adapted" else "walk")
                .put("date", Prefs.todayKey())
                .put("walkMinutes",
                    minutes.text.toString().toIntOrNull() ?: 0))
            if (lateDays > 0) {
                s.put("shift", s.optInt("shift", 0) + lateDays)
            }
            Data310.save(act, s)
            afterResolve(s)
        }
    }

    private fun renderRest(
        parent: LinearLayout, state: JSONObject,
        plan: Defi310Logic.DayPlan
    ) {
        note(parent, t(
            "Jour de repos : marche libre si tu en as envie, " +
                "étirements doux, rien d'obligatoire.",
            "يوم راحة: مشي حر إن رغبت، إطالة لطيفة، لا شيء إجباري."
        ))
        val doneCheck = CheckBox(act).apply {
            text = t("Jour de repos pris", "تم أخذ يوم الراحة")
            textSize = 15f
            minimumHeight = dp(48)
        }
        parent.addView(styleCheck(doneCheck))
        button(parent, t(
            "🤸 Voir les étirements guidés", "🤸 عرض الإطالة الموجهة"
        )) { openStretching() }
        button(parent, t(
            "✓ Valider le jour ${plan.day}", "✓ تأكيد اليوم ${plan.day}"
        )) {
            if (!doneCheck.isChecked) {
                toast(t(
                    "Coche la case quand la journée est prise, " +
                        "ou reporte le jour.",
                    "ضع العلامة عندما ينتهي اليوم، أو أجل اليوم."
                ))
                return@button
            }
            val s = Data310.load(act)
            val due = Data310.dueDate(s, plan.day)
            val lateDays = if (due.isEmpty()) 0 else
                Data297.daysBetween(due, Prefs.todayKey())
            Data310.days(s).put(plan.day.toString(), JSONObject()
                .put("status", if (lateDays > 0) "adapted" else "rest")
                .put("date", Prefs.todayKey()))
            if (lateDays > 0) {
                s.put("shift", s.optInt("shift", 0) + lateDays)
            }
            Data310.save(act, s)
            afterResolve(s)
        }
    }

    /** Lien vers la carte Étirements existante (section Bouger). */
    private fun openStretching() {
        val box = act.findViewById<LinearLayout>(R.id.extras23) ?: return
        var target: View? = null
        for (i in 0 until box.childCount) {
            val child = box.getChildAt(i)
            val title = firstText(child).lowercase()
            if (title.contains("étirements") || title.contains("إطالة")) {
                target = child
                break
            }
        }
        if (target != null) {
            act.showActivityCard(target)
        } else {
            toast(t(
                "Les étirements guidés sont dans Activité > Bouger.",
                "الإطالة الموجهة موجودة في النشاط > الحركة."
            ))
        }
    }

    private fun firstText(view: View): String {
        if (view is TextView && view.text.isNotBlank()) {
            return view.text.toString()
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = firstText(view.getChildAt(i))
                if (found.isNotBlank()) return found
            }
        }
        return ""
    }

    private fun renderBilan(parent: LinearLayout, state: JSONObject) {
        val summary = Data310.archiveSummary(state, "done")
        val avg = summary.optDouble("avgEffort", -1.0)
        note(parent, t(
            "🎉 Défi doux terminé : 14/14 jours",
            "🎉 انتهى التحدي اللطيف: 14/14 يوما"
        ), 17f, bold = true)
        note(parent, t(
            "${summary.optInt("sessions")} séances, " +
                "${summary.optInt("walks")} marches" +
                if (avg >= 0) ", effort moyen %.1f/10.".format(avg)
                else "." +
                "\nSuite possible : 3 séances par semaine, " +
                "+2 répétitions ou +5 secondes seulement quand " +
                "la séance précédente a été facile et sans douleur.",
            "${summary.optInt("sessions")} حصص، " +
                "${summary.optInt("walks")} مشيات" +
                if (avg >= 0) "، متوسط الجهد %.1f/10.".format(avg)
                else "." +
                "\nالمتابعة الممكنة: 3 حصص في الأسبوع، " +
                "+2 تكرار أو +5 ثوان فقط عندما تكون الحصة " +
                "السابقة سهلة وبدون ألم."
        ))
        renderCalendar(parent, state, 15)
        button(parent, t(
            "🔄 Recommencer un nouveau défi", "🔄 بدء تحد جديد"
        )) { archiveAndReset("done") }
    }

    /** Après résolution d'un jour : fin de défi ou retour carte. */
    private fun afterResolve(state: JSONObject) {
        if (Data310.nextDay(state) > 14) {
            state.put("status", "done")
            Data310.save(act, state)
        }
        sessionOpen = false
        cameraOpen = false
        renderCard()
    }

    private fun archiveAndReset(reason: String) {
        val s = Data310.load(act)
        val history = Data310.history(s)
        if (Data310.resolvedCount(s) > 0 ||
            Data310.status(s) in setOf("active", "paused", "done")
        ) {
            history.put(Data310.archiveSummary(s, reason))
        }
        val fresh = JSONObject()
            .put("status", "none")
            .put("history", history)
            .put("sensitivity", s.optInt("sensitivity", 50))
            .put("pushVariant", s.optString("pushVariant", "wall"))
            .put("lungeVariant", s.optString("lungeVariant", "assist"))
        Data310.save(act, fresh)
        sessionOpen = false
        cameraOpen = false
        renderCard()
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        AlertDialog.Builder(act)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(t("Oui", "نعم")) { _, _ -> action() }
            .setNegativeButton(t("Non", "لا"), null)
            .show()
    }

    // ---------- Séance ----------

    private data class Exo(
        val key: String,
        val titleFr: String, val titleAr: String,
        val gif: String,
        val consigneFr: String, val consigneAr: String
    )

    private var draftChecks = BooleanArray(5)
    private var draftActual = IntArray(5)
    private var pushVariant = "wall"
    private var lungeVariant = "assist"
    private var pushCountView: TextView? = null
    private var pushActualInput: EditText? = null

    private fun exercises(): List<Exo> = listOf(
        Exo("squats", "Squats vers une chaise", "قرفصاء نحو كرسي",
            "squats_chaise.gif",
            "Descends jusqu'à toucher légèrement la chaise, " +
                "remonte sans t'asseoir complètement. " +
                "Genoux dans l'axe des pieds.",
            "انزل حتى تلمس الكرسي بخفة، ثم اصعد دون الجلوس " +
                "تماما. الركبتان في محور القدمين."),
        Exo("pushups",
            if (pushVariant == "table") "Pompes sur table"
            else "Pompes contre le mur",
            if (pushVariant == "table") "ضغط على الطاولة"
            else "ضغط على الحائط",
            if (pushVariant == "table") "pompes_table.gif"
            else "pompes_mur.gif",
            "Corps droit, amplitude complète de la variante " +
                "choisie. Souffle en poussant.",
            "الجسم مستقيم، مدى كامل للنسخة المختارة. " +
                "ازفر أثناء الدفع."),
        Exo("lunges",
            if (lungeVariant == "step") "Montées sur marche basse"
            else "Fentes assistées",
            if (lungeVariant == "step") "صعود درجة منخفضة"
            else "اندفاع مدعوم",
            if (lungeVariant == "step") "marche_basse.gif"
            else "fentes_assistees.gif",
            if (lungeVariant == "step")
                "Monte sur la marche basse, redescends lentement. " +
                    "Alterne les jambes."
            else
                "Tiens un support stable, petite amplitude. " +
                    "Douleur au genou : passe aux montées " +
                    "sur marche basse.",
            if (lungeVariant == "step")
                "اصعد الدرجة المنخفضة، وانزل ببطء. بدل الساقين."
            else
                "امسك دعامة ثابتة، مدى صغير. ألم في الركبة: " +
                    "انتقل إلى صعود درجة منخفضة."),
        Exo("plank", "Planche sur les genoux", "لوح على الركبتين",
            "planche_genoux.gif",
            "Dos droit, ventre serré, respire normalement. " +
                "Arrête si le bas du dos creuse.",
            "الظهر مستقيم، البطن مشدود، تنفس عاديا. " +
                "توقف إذا تقوس أسفل الظهر."),
        Exo("wall", "Chaise contre le mur", "كرسي الحائط",
            "chaise_mur.gif",
            "Dos au mur, descends peu au début. " +
                "Angle plus fort seulement si les genoux le tolèrent.",
            "الظهر على الحائط، انزل قليلا في البداية. " +
                "زاوية أكبر فقط إذا تحملتها الركبتان.")
    )

    private fun targetOf(tg: Defi310Logic.Targets, index: Int): Int =
        when (index) {
            0 -> tg.squats
            1 -> tg.pushups
            2 -> tg.lungesPerSide
            3 -> tg.plankSec
            else -> tg.wallSec
        }

    private fun targetLabel(index: Int, tg: Defi310Logic.Targets): String =
        when (index) {
            2 -> t(
                "Cible : ${tg.lungesPerSide} de chaque côté",
                "الهدف: ${tg.lungesPerSide} لكل جهة"
            )
            3, 4 -> t(
                "Cible : ${targetOf(tg, index)} secondes",
                "الهدف: ${targetOf(tg, index)} ثانية"
            )
            else -> t(
                "Cible : ${targetOf(tg, index)} répétitions",
                "الهدف: ${targetOf(tg, index)} تكرار"
            )
        }

    private fun openSession(day: Int) {
        sessionOpen = true
        sessionDay = day
        val state = Data310.load(act)
        val tg = Data310.effectiveTargets(state, day) ?: return
        pushVariant = state.optString("pushVariant", "wall")
        lungeVariant = state.optString("lungeVariant", "assist")
        val draft = state.optJSONObject("draft")
        if (draft != null && draft.optInt("day", -1) == day) {
            val checks = draft.optJSONArray("checks")
            val actual = draft.optJSONArray("actual")
            for (i in 0..4) {
                draftChecks[i] = checks?.optBoolean(i, false) ?: false
                draftActual[i] = actual?.optInt(i, targetOf(tg, i))
                    ?: targetOf(tg, i)
            }
            pushVariant = draft.optString("pushVariant", pushVariant)
            lungeVariant = draft.optString("lungeVariant", lungeVariant)
        } else {
            draftChecks = BooleanArray(5)
            draftActual = IntArray(5) { targetOf(tg, it) }
        }
        renderSession()
    }

    private fun saveDraft() {
        val state = Data310.load(act)
        val checks = JSONArray()
        val actual = JSONArray()
        for (i in 0..4) {
            checks.put(draftChecks[i])
            actual.put(draftActual[i])
        }
        state.put("draft", JSONObject()
            .put("day", sessionDay)
            .put("checks", checks)
            .put("actual", actual)
            .put("pushVariant", pushVariant)
            .put("lungeVariant", lungeVariant))
        state.put("pushVariant", pushVariant)
        state.put("lungeVariant", lungeVariant)
        Data310.save(act, state)
    }

    /** Minuteur compte à rebours avec bip de fin. */
    private inner class Countdown(
        private val label: TextView,
        private var totalSec: Int,
        private val onElapsed: ((Int) -> Unit)? = null
    ) {
        private var endAt = 0L
        private var remainingMs = totalSec * 1000L
        private var running = false
        private val tick = object : Runnable {
            override fun run() {
                if (!running) return
                remainingMs = max(0L, endAt - System.currentTimeMillis())
                show()
                if (remainingMs <= 0L) {
                    running = false
                    beep()
                    onElapsed?.invoke(totalSec)
                    return
                }
                handler.postDelayed(this, 200)
            }
        }

        init {
            timerRunnables.add(tick)
            show()
        }

        private fun show() {
            val sec = ((remainingMs + 999) / 1000).toInt()
            label.text = "%d:%02d".format(sec / 60, sec % 60)
        }

        fun toggle(): Boolean {
            if (running) {
                remainingMs = max(0L, endAt - System.currentTimeMillis())
                running = false
                handler.removeCallbacks(tick)
                onElapsed?.invoke(
                    totalSec - ((remainingMs + 999) / 1000).toInt()
                )
            } else {
                if (remainingMs <= 0L) remainingMs = totalSec * 1000L
                endAt = System.currentTimeMillis() + remainingMs
                running = true
                handler.post(tick)
            }
            show()
            return running
        }

        fun reset(newTotalSec: Int = totalSec) {
            totalSec = newTotalSec
            running = false
            handler.removeCallbacks(tick)
            remainingMs = totalSec * 1000L
            show()
        }
    }

    private fun timerRow(
        parent: LinearLayout, choicesSec: List<Int>,
        onElapsed: ((Int) -> Unit)? = null
    ) {
        val r = row(parent)
        val label = TextView(act).apply {
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(AppTheme.current(act).text)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                dp(76), LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        r.addView(label)
        val countdown = Countdown(label, choicesSec.first(), onElapsed)
        for (sec in choicesSec) {
            rowButton(r, "${sec}s") { countdown.reset(sec) }
        }
        val startBtn = rowButton(r, t("▶️", "▶️")) {
            // Texte mis à jour ci-dessous via le retour de toggle.
        }
        startBtn.setOnClickListener {
            val running = countdown.toggle()
            startBtn.text = if (running) "⏸️" else "▶️"
        }
    }

    private fun gifBlock(parent: LinearLayout, exo: Exo) {
        val gif = Gif310View(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(190)
            ).apply { topMargin = dp(6) }
            contentDescription = t(exo.titleFr, exo.titleAr)
        }
        gif.setAsset(exo.gif)
        parent.addView(gif)
        val r = row(parent)
        val pauseBtn = rowButton(r, t("⏸️ Pause", "⏸️ إيقاف")) { }
        pauseBtn.setOnClickListener {
            val playing = gif.toggle()
            pauseBtn.text = if (playing) t("⏸️ Pause", "⏸️ إيقاف")
                else t("▶️ Lecture", "▶️ تشغيل")
        }
        rowButton(r, t("⛶ Plein écran", "⛶ ملء الشاشة")) {
            showGifFullscreen(exo)
        }
        note(parent, t(exo.consigneFr, exo.consigneAr), 14f)
    }

    private fun showGifFullscreen(exo: Exo) {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val gif = Gif310View(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(330)
            )
            contentDescription = t(exo.titleFr, exo.titleAr)
        }
        gif.setAsset(exo.gif)
        box.addView(gif)
        val consigne = TextView(act).apply {
            text = t(exo.consigneFr, exo.consigneAr)
            textSize = 15f
            setPadding(0, dp(8), 0, dp(8))
        }
        box.addView(consigne)
        val dialog = AlertDialog.Builder(act)
            .setTitle(t(exo.titleFr, exo.titleAr))
            .setView(box)
            .setPositiveButton(t("Fermer", "إغلاق"), null)
            .setNeutralButton(t("⏸️ Pause / ▶️ Lecture",
                "⏸️ إيقاف / ▶️ تشغيل"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                .setOnClickListener { gif.toggle() }
        }
        dialog.setOnDismissListener { gif.toggle() }
        dialog.show()
    }

    private fun renderSession() {
        val dyn = dynamic ?: return
        stopTimers()
        dyn.removeAllViews()
        val state = Data310.load(act)
        val tg = Data310.effectiveTargets(state, sessionDay) ?: return
        note(dyn, t(
            "Séance du jour $sessionDay / 14",
            "حصة اليوم $sessionDay / 14"
        ), 17f, bold = true)
        note(dyn, t(
            "Échauffement 3 à 5 minutes : marche sur place + " +
                "mobilité douce des épaules, hanches et genoux. " +
                "Repos 60 à 90 secondes entre les exercices.",
            "إحماء 3 إلى 5 دقائق: مشي في المكان + حركة لطيفة " +
                "للكتفين والوركين والركبتين. راحة 60 إلى 90 " +
                "ثانية بين التمارين."
        ))
        timerRow(dyn, listOf(180, 300))

        val exos = exercises()
        exos.forEachIndexed { index, exo ->
            note(dyn, "${index + 1}. ${t(exo.titleFr, exo.titleAr)} — " +
                targetLabel(index, tg), 16f, bold = true)
            if (index == 1) {
                val r = row(dyn)
                rowButton(r, t(
                    if (pushVariant == "wall") "✓ Mur" else "Mur",
                    if (pushVariant == "wall") "✓ حائط" else "حائط"
                )) {
                    pushVariant = "wall"; saveDraft(); renderSession()
                }
                rowButton(r, t(
                    if (pushVariant == "table") "✓ Table" else "Table",
                    if (pushVariant == "table") "✓ طاولة" else "طاولة"
                )) {
                    pushVariant = "table"; saveDraft(); renderSession()
                }
            }
            if (index == 2) {
                val r = row(dyn)
                rowButton(r, t(
                    if (lungeVariant == "assist") "✓ Assistées"
                    else "Assistées",
                    if (lungeVariant == "assist") "✓ مدعومة" else "مدعومة"
                )) {
                    lungeVariant = "assist"; saveDraft(); renderSession()
                }
                rowButton(r, t(
                    if (lungeVariant == "step") "✓ Marche basse"
                    else "Marche basse",
                    if (lungeVariant == "step") "✓ درجة منخفضة"
                    else "درجة منخفضة"
                )) {
                    lungeVariant = "step"; saveDraft(); renderSession()
                }
            }
            gifBlock(dyn, exo)

            if (index == 1) {
                // Compteur manuel des pompes + compteur caméra.
                val r = row(dyn)
                rowButton(r, "−1") {
                    draftActual[1] = max(0, draftActual[1] - 1)
                    syncPushViews(); saveDraft()
                }
                val countView = TextView(act).apply {
                    textSize = 30f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(AppTheme.current(act).text)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    )
                }
                pushCountView = countView
                r.addView(countView)
                rowButton(r, "+1") {
                    draftActual[1]++
                    syncPushViews(); saveDraft()
                }
                syncPushViews()
                button(dyn, t(
                    "📷 Compteur caméra de pompes",
                    "📷 عداد الضغط بالكاميرا"
                )) { openCameraCounter(tg.pushups) }
                note(dyn, t(
                    "Le compteur manuel reste toujours disponible.",
                    "العداد اليدوي يبقى متاحا دائما."
                ), 12f)
            }

            if (index == 3 || index == 4) {
                timerRow(dyn, listOf(targetOf(tg, index))) { elapsed ->
                    if (elapsed > 0) {
                        draftActual[index] = elapsed
                        saveDraft()
                    }
                }
            }

            val actualRow = row(dyn)
            val actualInput = EditText(act).apply {
                setText(draftActual[index].toString())
                inputType = InputType.TYPE_CLASS_NUMBER
                hint = when (index) {
                    2 -> t("Fait, par côté", "المنجز، لكل جهة")
                    3, 4 -> t("Secondes tenues", "الثواني المنجزة")
                    else -> t("Répétitions faites", "التكرارات المنجزة")
                }
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = dp(8) }
                setOnFocusChangeListener { _, hasFocus ->
                    if (!hasFocus) {
                        draftActual[index] =
                            text.toString().toIntOrNull()
                                ?: draftActual[index]
                        if (index == 1) syncPushViews()
                        saveDraft()
                    }
                }
            }
            if (index == 1) pushActualInput = actualInput
            actualRow.addView(styleField(actualInput))
            val check = CheckBox(act).apply {
                text = t("Fait", "تم")
                textSize = 15f
                minimumHeight = dp(48)
                isChecked = draftChecks[index]
                setOnCheckedChangeListener { _, checked ->
                    draftChecks[index] = checked
                    draftActual[index] =
                        actualInput.text.toString().toIntOrNull()
                            ?: draftActual[index]
                    saveDraft()
                }
            }
            actualRow.addView(styleCheck(check))

            if (index < 4) {
                note(dyn, t("Repos avant l'exercice suivant :",
                    "راحة قبل التمرين التالي:"), 13f)
                timerRow(dyn, listOf(60, 90))
            }
        }

        note(dyn, t(
            "Retour au calme : étirements doux dans " +
                "Activité > Bouger > Étirements guidés.",
            "تهدئة: إطالة لطيفة في النشاط > الحركة > " +
                "الإطالة الموجهة."
        ))
        button(dyn, t(
            "✓ Terminer la séance", "✓ إنهاء الحصة"
        )) { renderEndSession(tg) }
        button(dyn, t(
            "← Retour au défi (brouillon gardé)",
            "← العودة إلى التحدي (المسودة محفوظة)"
        )) {
            saveDraft()
            sessionOpen = false
            renderCard()
        }
    }

    private fun syncPushViews() {
        pushCountView?.text = draftActual[1].toString()
        val input = pushActualInput
        if (input != null &&
            input.text.toString() != draftActual[1].toString()
        ) {
            input.setText(draftActual[1].toString())
        }
    }

    private fun renderEndSession(tg: Defi310Logic.Targets) {
        val dyn = dynamic ?: return
        stopTimers()
        dyn.removeAllViews()
        val completed = draftChecks.all { it }
        note(dyn, t(
            "Fin de la séance du jour $sessionDay",
            "نهاية حصة اليوم $sessionDay"
        ), 17f, bold = true)
        note(dyn, if (completed) t(
            "Les 5 exercices sont cochés. Bravo.",
            "التمارين الخمسة مؤكدة. أحسنت."
        ) else t(
            "Séance incomplète : ce n'est pas un échec, " +
                "la proposition ci-dessous en tient compte.",
            "حصة غير مكتملة: هذا ليس فشلا، والاقتراح " +
                "التالي يأخذ ذلك بعين الاعتبار."
        ))

        var effort = 7
        val effortLabel = note(dyn, "", 15f, bold = true)
        fun showEffort() {
            effortLabel.text = t(
                "Effort ressenti : $effort / 10",
                "الجهد المحسوس: $effort / 10"
            )
        }
        showEffort()
        val seek = SeekBar(act).apply {
            max = 9
            progress = effort - 1
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        dyn.addView(styleSeek(seek))

        val painSwitch = Switch(act).apply {
            text = t(
                "Douleur articulaire pendant la séance",
                "ألم في المفاصل أثناء الحصة"
            )
            textSize = 15f
            minimumHeight = dp(48)
        }
        painSwitch.setTextColor(AppTheme.current(act).text)
        dyn.addView(painSwitch)
        val painZone = EditText(act).apply {
            hint = t("Zone de douleur (facultatif, ex. genou droit)",
                "منطقة الألم (اختياري، مثال: الركبة اليمنى)")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        dyn.addView(styleField(painZone))
        val noteInput = EditText(act).apply {
            hint = t("Note (facultative)", "ملاحظة (اختيارية)")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        dyn.addView(styleField(noteInput))

        val proposal = note(dyn, "", 15f)
        fun currentAdaptation(): Defi310Logic.Adaptation {
            val state = Data310.load(act)
            return Defi310Logic.adaptation(
                effort, painSwitch.isChecked, completed,
                Data310.easyStreakBefore(state, sessionDay)
            )
        }
        fun showProposal() {
            val adapt = currentAdaptation()
            val nextTargets = Defi310Logic.proposedNextTargets(
                sessionDay, tg, adapt
            )
            proposal.text = t(
                "Proposition pour la prochaine séance : " +
                    when (adapt) {
                        Defi310Logic.Adaptation.REDUCE ->
                            "réduire d'environ 20 % " +
                                "(${nextTargets?.let { targetsLabel(it) }})" +
                                if (painSwitch.isChecked)
                                    ". Douleur qui persiste : " +
                                        "avis médical avant de continuer."
                                else "."
                        Defi310Logic.Adaptation.REPEAT ->
                            "répéter les mêmes cibles " +
                                "(${targetsLabel(tg)})."
                        Defi310Logic.Adaptation.PROGRESS_FAST ->
                            "séance facile deux fois de suite : " +
                                "passer à l'étape suivante " +
                                "(${nextTargets?.let { targetsLabel(it) }})."
                        Defi310Logic.Adaptation.PROGRESS ->
                            "progression normale du programme."
                    } +
                    "\nRien n'est imposé : choisis ci-dessous.",
                "اقتراح للحصة التالية: " +
                    when (adapt) {
                        Defi310Logic.Adaptation.REDUCE ->
                            "التخفيض بحوالي 20٪ " +
                                "(${nextTargets?.let { targetsLabel(it) }})" +
                                if (painSwitch.isChecked)
                                    ". ألم مستمر: رأي طبي قبل المتابعة."
                                else "."
                        Defi310Logic.Adaptation.REPEAT ->
                            "تكرار نفس الأهداف (${targetsLabel(tg)})."
                        Defi310Logic.Adaptation.PROGRESS_FAST ->
                            "حصة سهلة مرتين متتاليتين: الانتقال " +
                                "إلى الخطوة التالية " +
                                "(${nextTargets?.let { targetsLabel(it) }})."
                        Defi310Logic.Adaptation.PROGRESS ->
                            "التقدم العادي للبرنامج."
                    } +
                    "\nلا شيء مفروض: اختر أدناه."
            )
        }
        showProposal()
        seek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    effort = progress + 1
                    showEffort()
                    showProposal()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            }
        )
        painSwitch.setOnCheckedChangeListener { _, _ -> showProposal() }

        fun validate(applyProposal: Boolean) {
            val state = Data310.load(act)
            val adapt = currentAdaptation()
            val due = Data310.dueDate(state, sessionDay)
            val lateDays = if (due.isEmpty()) 0 else
                Data297.daysBetween(due, Prefs.todayKey())
            val checks = JSONArray()
            val actual = JSONArray()
            for (i in 0..4) {
                checks.put(draftChecks[i])
                actual.put(draftActual[i])
            }
            Data310.days(state).put(sessionDay.toString(), JSONObject()
                .put("status",
                    if (completed && lateDays <= 0) "done" else "adapted")
                .put("date", Prefs.todayKey())
                .put("effort", effort)
                .put("pain", painSwitch.isChecked)
                .put("painZone", painZone.text.toString().trim())
                .put("note", noteInput.text.toString().trim())
                .put("checks", checks)
                .put("actual", actual)
                .put("targets", Data310.targetsToJson(tg))
                .put("pushVariant", pushVariant)
                .put("lungeVariant", lungeVariant)
                .put("adaptation", adapt.name)
                .put("adaptationApplied", applyProposal))
            if (lateDays > 0) {
                state.put("shift", state.optInt("shift", 0) + lateDays)
            }
            // Proposition appliquée seulement si l'utilisateur choisit.
            val nextSessionDay = Defi310Logic.SESSION_DAYS
                .firstOrNull { it > sessionDay }
            val proposed = Defi310Logic.proposedNextTargets(
                sessionDay, tg, adapt
            )
            if (applyProposal && proposed != null &&
                nextSessionDay != null
            ) {
                state.put("overrideDay", nextSessionDay)
                state.put("overrideTargets",
                    Data310.targetsToJson(proposed))
            } else {
                state.remove("overrideDay")
                state.remove("overrideTargets")
            }
            state.remove("draft")
            Data310.save(act, state)
            toast(t(
                "Séance du jour $sessionDay enregistrée.",
                "تم تسجيل حصة اليوم $sessionDay."
            ))
            afterResolve(state)
        }

        button(dyn, t(
            "✓ Valider avec la proposition",
            "✓ التأكيد مع الاقتراح"
        )) { validate(true) }
        button(dyn, t(
            "Valider en gardant le programme normal",
            "التأكيد مع الحفاظ على البرنامج العادي"
        )) { validate(false) }
        button(dyn, t(
            "← Retour à la séance", "← العودة إلى الحصة"
        )) { renderSession() }
    }

    // ---------- Compteur caméra de pompes ----------

    private val counter = PushupCounter()
    private var manualAdjust = 0
    private var cameraTarget = 0
    private var cameraPaused = false
    private var frontCamera = true
    private var pendingCameraTarget: Int? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null
    private var sensorOrientation = 90
    private var prevFrame: IntArray? = null
    private var lastPhaseShown: PushupCounter.Phase? = null

    private var camTexture: TextureView? = null
    private var camCountLabel: TextView? = null
    private var camPhaseLabel: TextView? = null
    private var camPauseButton: Button? = null

    private fun displayCount(): Int =
        max(0, counter.count + manualAdjust)

    fun openCameraCounter(target: Int) {
        val granted = ContextCompat.checkSelfPermission(
            act, Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            renderCamera(target)
        } else {
            // Permission demandée uniquement maintenant, jamais
            // au démarrage de l'application.
            pendingCameraTarget = target
            act.requestPermissions(
                arrayOf(Manifest.permission.CAMERA), 3101
            )
        }
    }

    /** Appelé par MainActivity après la demande de permission. */
    fun onCameraPermission(granted: Boolean) {
        val target = pendingCameraTarget
        pendingCameraTarget = null
        if (granted && target != null) {
            renderCamera(target)
        } else if (target != null) {
            toast(t(
                "Caméra refusée : aucun problème, le compteur " +
                    "manuel −1 / +1 reste disponible.",
                "تم رفض الكاميرا: لا مشكلة، العداد اليدوي " +
                    "−1 / +1 يبقى متاحا."
            ))
            if (sessionOpen) renderSession()
        }
    }

    private fun renderCamera(target: Int) {
        val dyn = dynamic ?: return
        stopTimers()
        cameraOpen = true
        cameraTarget = target
        cameraPaused = false
        manualAdjust = 0
        counter.reset()
        prevFrame = null
        lastPhaseShown = null
        val state = Data310.load(act)
        val sensitivity = state.optInt("sensitivity", 50).coerceIn(0, 100)
        counter.requiredRange = 0.28f - sensitivity / 100f * 0.22f

        dyn.removeAllViews()
        note(dyn, t(
            "📷 Compteur caméra de pompes",
            "📷 عداد الضغط بالكاميرا"
        ), 17f, bold = true)
        note(dyn, t(
            "Pose le téléphone de côté, bien stable, à environ " +
                "1,5 à 2 m, pour voir tout ton corps de profil. " +
                "Lumière normale, fond dégagé. Le compteur repart " +
                "de 0 ; « Terminer » reportera le compte dans la séance.",
            "ضع الهاتف على الجانب، ثابتا، على بعد 1.5 إلى 2 م " +
                "تقريبا، لرؤية جسمك كاملا من الجانب. إضاءة عادية، " +
                "خلفية خالية. العداد يبدأ من 0؛ «إنهاء» سينقل " +
                "العدد إلى الحصة."
        ))
        note(dyn, t(
            "🔒 Aucune image n'est enregistrée, stockée ou " +
                "envoyée : l'analyse du mouvement se fait en " +
                "mémoire, sur ce téléphone seulement.",
            "🔒 لا تُسجل أي صورة ولا تُحفظ ولا تُرسل: تحليل " +
                "الحركة يتم في الذاكرة، على هذا الهاتف فقط."
        ), 13f)

        val frame = FrameLayout(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(300)
            ).apply { topMargin = dp(6) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(android.graphics.Color.BLACK)
                setStroke(dp(2), AppTheme.current(act).accent)
            }
        }
        val texture = TextureView(act).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        camTexture = texture
        frame.addView(texture)
        val guide = TextView(act).apply {
            text = t(
                "Cadre ton corps de profil dans l'image",
                "ضع جسمك من الجانب داخل الصورة"
            )
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(0x66000000)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        frame.addView(guide)
        dyn.addView(frame)

        val countLabel = TextView(act).apply {
            textSize = 56f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(AppTheme.current(act).text)
            gravity = Gravity.CENTER
        }
        camCountLabel = countLabel
        dyn.addView(countLabel)
        note(dyn, t(
            "Cible du jour : $cameraTarget pompes",
            "هدف اليوم: $cameraTarget ضغط"
        ), 14f).gravity = Gravity.CENTER
        val phaseLabel = note(dyn, "", 14f)
        phaseLabel.gravity = Gravity.CENTER
        camPhaseLabel = phaseLabel
        updateCameraLabels()

        note(dyn, t(
            "Sensibilité de détection (à calibrer : série de 10 " +
                "pompes comptées à la main contre le compteur)",
            "حساسية الكشف (للمعايرة: سلسلة 10 ضغطات محسوبة " +
                "يدويا مقابل العداد)"
        ), 13f)
        val seek = SeekBar(act).apply {
            max = 100
            progress = sensitivity
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        seek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    bar: SeekBar?, progress: Int, fromUser: Boolean
                ) {
                    counter.requiredRange =
                        0.28f - progress / 100f * 0.22f
                    val s = Data310.load(act)
                    s.put("sensitivity", progress)
                    Data310.save(act, s)
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            }
        )
        dyn.addView(styleSeek(seek))

        val r1 = row(dyn)
        rowButton(r1, "−1") {
            manualAdjust--
            updateCameraLabels()
        }
        val pauseBtn = rowButton(r1, t("⏸️ Pause", "⏸️ إيقاف")) { }
        camPauseButton = pauseBtn
        pauseBtn.setOnClickListener {
            cameraPaused = !cameraPaused
            if (!cameraPaused) prevFrame = null
            pauseBtn.text = if (cameraPaused) t("▶️ Reprendre", "▶️ استئناف")
                else t("⏸️ Pause", "⏸️ إيقاف")
            updateCameraLabels()
        }
        rowButton(r1, "+1") {
            manualAdjust++
            updateCameraLabels()
        }
        val r2 = row(dyn)
        rowButton(r2, t(
            if (frontCamera) "🔄 Caméra arrière" else "🔄 Caméra avant",
            if (frontCamera) "🔄 الكاميرا الخلفية" else "🔄 الكاميرا الأمامية"
        )) {
            frontCamera = !frontCamera
            closeCamera()
            renderCamera(cameraTarget)
        }
        rowButton(r2, t("↺ Remettre à 0", "↺ تصفير")) {
            counter.reset()
            manualAdjust = 0
            prevFrame = null
            updateCameraLabels()
        }
        button(dyn, t(
            "✓ Terminer et reporter le compte",
            "✓ إنهاء ونقل العدد"
        )) {
            val count = displayCount()
            closeCamera()
            cameraOpen = false
            draftActual[1] = count
            if (count > 0) draftChecks[1] = true
            saveDraft()
            toast(t(
                "$count pompes reportées dans la séance.",
                "تم نقل $count ضغطة إلى الحصة."
            ))
            renderSession()
        }
        button(dyn, t(
            "← Annuler (compteur manuel)",
            "← إلغاء (العداد اليدوي)"
        )) {
            closeCamera()
            cameraOpen = false
            renderSession()
        }

        texture.surfaceTextureListener =
            object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(
                    surface: android.graphics.SurfaceTexture,
                    width: Int, height: Int
                ) {
                    startCamera(texture)
                }
                override fun onSurfaceTextureSizeChanged(
                    surface: android.graphics.SurfaceTexture,
                    width: Int, height: Int
                ) {
                    configurePreviewTransform(texture, width, height)
                }
                override fun onSurfaceTextureDestroyed(
                    surface: android.graphics.SurfaceTexture
                ): Boolean {
                    closeCamera()
                    return true
                }
                override fun onSurfaceTextureUpdated(
                    surface: android.graphics.SurfaceTexture
                ) {}
            }
        if (texture.isAvailable) startCamera(texture)
    }

    private fun updateCameraLabels() {
        camCountLabel?.text = displayCount().toString()
        val phaseText = when {
            cameraPaused -> t("En pause", "متوقف مؤقتا")
            counter.phase == PushupCounter.Phase.DOWN ->
                t("Position basse détectée…", "تم كشف الوضع المنخفض…")
            counter.phase == PushupCounter.Phase.UP ->
                t("Position haute — descends pour compter",
                    "الوضع المرتفع — انزل للعد")
            else -> t(
                "En attente de mouvement… place-toi de profil",
                "في انتظار الحركة… قف من الجانب"
            )
        }
        camPhaseLabel?.text = phaseText
    }

    private fun startCamera(texture: TextureView) {
        closeCamera()
        val thread = HandlerThread("sante-camera-310")
        thread.start()
        bgThread = thread
        val bg = Handler(thread.looper)
        bgHandler = bg
        try {
            val manager = act.getSystemService(
                Context.CAMERA_SERVICE
            ) as CameraManager
            val wantedFacing = if (frontCamera)
                CameraCharacteristics.LENS_FACING_FRONT
            else CameraCharacteristics.LENS_FACING_BACK
            var cameraId: String? = null
            for (id in manager.cameraIdList) {
                val chars = manager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) ==
                    wantedFacing
                ) {
                    cameraId = id
                    sensorOrientation = chars.get(
                        CameraCharacteristics.SENSOR_ORIENTATION
                    ) ?: 90
                    break
                }
            }
            if (cameraId == null) {
                cameraId = manager.cameraIdList.firstOrNull()
                if (cameraId != null) {
                    sensorOrientation = manager
                        .getCameraCharacteristics(cameraId)
                        .get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                }
            }
            if (cameraId == null) {
                cameraError()
                return
            }
            val reader = ImageReader.newInstance(
                320, 240, android.graphics.ImageFormat.YUV_420_888, 2
            )
            imageReader = reader
            reader.setOnImageAvailableListener(
                { r -> processImage(r) }, bg
            )
            texture.surfaceTexture?.setDefaultBufferSize(640, 480)
            configurePreviewTransform(
                texture, texture.width, texture.height
            )
            val previewSurface = Surface(texture.surfaceTexture)
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    cameraDevice = device
                    try {
                        @Suppress("DEPRECATION")
                        device.createCaptureSession(
                            listOf(previewSurface, reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(
                                    session: CameraCaptureSession
                                ) {
                                    captureSession = session
                                    try {
                                        val request = device
                                            .createCaptureRequest(
                                                CameraDevice.TEMPLATE_PREVIEW
                                            ).apply {
                                                addTarget(previewSurface)
                                                addTarget(reader.surface)
                                                set(
                                                    CaptureRequest
                                                        .CONTROL_AF_MODE,
                                                    CaptureRequest
                                                        .CONTROL_AF_MODE_CONTINUOUS_VIDEO
                                                )
                                                set(
                                                    CaptureRequest
                                                        .CONTROL_AE_MODE,
                                                    CaptureRequest
                                                        .CONTROL_AE_MODE_ON
                                                )
                                            }
                                        session.setRepeatingRequest(
                                            request.build(), null, bg
                                        )
                                    } catch (e: Exception) {
                                        cameraError()
                                    }
                                }
                                override fun onConfigureFailed(
                                    session: CameraCaptureSession
                                ) {
                                    cameraError()
                                }
                            }, bg
                        )
                    } catch (e: Exception) {
                        cameraError()
                    }
                }
                override fun onDisconnected(device: CameraDevice) {
                    device.close()
                    if (cameraDevice == device) cameraDevice = null
                }
                override fun onError(device: CameraDevice, error: Int) {
                    device.close()
                    if (cameraDevice == device) cameraDevice = null
                    cameraError()
                }
            }, bg)
        } catch (e: SecurityException) {
            cameraError()
        } catch (e: Exception) {
            cameraError()
        }
    }

    /**
     * Oriente l'aperçu selon la rotation du capteur par rapport
     * à l'écran (et miroir pour la caméra avant, comme un miroir).
     * À confirmer visuellement lors de la calibration Samsung.
     */
    private fun configurePreviewTransform(
        texture: TextureView, viewWidth: Int, viewHeight: Int
    ) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val displayRotation = when (
            @Suppress("DEPRECATION")
            act.windowManager.defaultDisplay.rotation
        ) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        val imageRotation = if (frontCamera) {
            (sensorOrientation + displayRotation) % 360
        } else {
            (sensorOrientation - displayRotation + 360) % 360
        }
        val cx = viewWidth / 2f
        val cy = viewHeight / 2f
        val matrix = android.graphics.Matrix()
        if (imageRotation == 90 || imageRotation == 270) {
            val scale = max(
                viewHeight.toFloat() / viewWidth,
                viewWidth.toFloat() / viewHeight
            )
            matrix.postScale(scale, scale, cx, cy)
        }
        if (imageRotation != 0) {
            matrix.postRotate(-imageRotation.toFloat(), cx, cy)
        }
        if (frontCamera) {
            matrix.postScale(-1f, 1f, cx, cy)
        }
        texture.setTransform(matrix)
    }

    private fun cameraError() {
        handler.post {
            if (!cameraOpen) return@post
            closeCamera()
            cameraOpen = false
            toast(t(
                "Caméra indisponible : utilise le compteur " +
                    "manuel −1 / +1.",
                "الكاميرا غير متاحة: استعمل العداد اليدوي −1 / +1."
            ))
            if (sessionOpen) renderSession()
        }
    }

    /** Analyse en mémoire seulement : aucune image conservée. */
    private fun processImage(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (e: Exception) {
            null
        } ?: return
        try {
            if (cameraPaused || !cameraOpen) {
                prevFrame = null
                return
            }
            val plane = image.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val w = 64
            val h = 48
            val curr = IntArray(w * h)
            for (y in 0 until h) {
                val srcY = y * image.height / h
                for (x in 0 until w) {
                    val srcX = x * image.width / w
                    val idx = srcY * rowStride + srcX * pixelStride
                    curr[y * w + x] =
                        if (idx < buffer.capacity()) {
                            buffer.get(idx).toInt() and 0xFF
                        } else 0
                }
            }
            val prev = prevFrame
            prevFrame = curr
            if (prev == null) return
            val centroid = Motion310.motionCentroid(prev, curr, w, h)
                ?: return
            val displayRotation = when (
                @Suppress("DEPRECATION")
                act.windowManager.defaultDisplay.rotation
            ) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
            val imageRotation = if (frontCamera) {
                (sensorOrientation + displayRotation) % 360
            } else {
                (sensorOrientation - displayRotation + 360) % 360
            }
            val signal = Motion310.verticalCoordinate(
                centroid.first, centroid.second, imageRotation
            )
            val counted = counter.feed(
                signal, System.currentTimeMillis()
            )
            if (counted || counter.phase != lastPhaseShown) {
                lastPhaseShown = counter.phase
                handler.post {
                    if (cameraOpen) {
                        if (counted) beep()
                        updateCameraLabels()
                    }
                }
            }
        } catch (e: Exception) {
            // Image illisible : on ignore cette image.
        } finally {
            image.close()
        }
    }

    fun closeCamera() {
        try { captureSession?.close() } catch (e: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (e: Exception) {}
        cameraDevice = null
        try { imageReader?.close() } catch (e: Exception) {}
        imageReader = null
        try { bgThread?.quitSafely() } catch (e: Exception) {}
        bgThread = null
        bgHandler = null
        prevFrame = null
    }
}
