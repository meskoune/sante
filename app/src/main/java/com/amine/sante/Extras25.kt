package com.amine.sante

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * v2.5 (quatrième liste, points 1-2 et 4-13 ; le 3, conseil du matin du
 * Coach IA, est en v2.4 et le 14, verrou empreinte, dans AppLock) :
 * score de santé, prévision vers l'objectif, habitudes, photos,
 * mensurations, glycémie, humeur/énergie, défis personnels, calendrier
 * de réussite, paliers, mode voyage, export Excel (CSV français).
 * Données locales JSON dans les préférences (donc dans les sauvegardes),
 * sauf les photos de progression (fichiers locaux, hors sauvegardes,
 * comme les photos de repas).
 */
object Data25 {
    fun sleepMinutes(c: Context, dayKey: String): Long {
        val watch = Prefs.watchSleepMinutesForDay(c, dayKey)
        if (watch > 0) return watch
        return Prefs.manualSleepMinutes(c, dayKey)
    }

    fun parseDay(dayKey: String): Calendar {
        val cal = Calendar.getInstance()
        try {
            val parts = dayKey.split("-")
            cal.set(parts[0].toInt(), parts[1].toInt() - 1, parts[2].toInt(),
                12, 0, 0)
            cal.set(Calendar.MILLISECOND, 0)
        } catch (e: Exception) { /* aujourd'hui */ }
        return cal
    }

    fun dayKeyOf(cal: Calendar): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE).format(cal.time)

    fun addDays(dayKey: String, days: Int): String {
        val cal = parseDay(dayKey)
        cal.add(Calendar.DAY_OF_YEAR, days)
        return dayKeyOf(cal)
    }

    fun daysBetween(from: String, to: String): Int {
        val diff = parseDay(to).timeInMillis - parseDay(from).timeInMillis
        return (diff / 86_400_000L).toInt()
    }

    fun fmtDay(c: Context, dayKey: String): String =
        SimpleDateFormat("EEE d MMM yyyy", I18n.locale(c))
           .format(parseDay(dayKey).time)
}

class Extras25(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private val texts = mutableMapOf<String, TextView>()
    private val edits = mutableMapOf<String, EditText>()
    private var scoreBar: ProgressBar? = null
    private var measureChart: WeightChartView? = null
    private var glucoseChart: WeightChartView? = null
    private var measureType = "chest"
    private var glucoseUnit = "mgdl"
    private var glucoseCtx = "jeun"
    private var moodValue = 0
    private var moodBox: LinearLayout? = null

    /** v2.9.5 : depuis « Comment je me sens? ». */
    fun focusMoodCard() = act.showActivityCard(moodBox)
    private var energyValue = 0
    private var calMonthOffset = 0
    private var calendarGrid: LinearLayout? = null
    private var beforeImage: ImageView? = null
    private var afterImage: ImageView? = null
    private var travelSwitch: Switch? = null
    private var travelUiUpdating = false

    private fun card(parent: LinearLayout, title: String): LinearLayout {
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
            text = title; textSize = 20f
            setTypeface(typeface, Typeface.BOLD); setTextColor(p.text)
        })
        parent.addView(box)
        return box
    }

    private fun profileCard(parent: LinearLayout, title: String): LinearLayout {
        val box = card(parent, title)
        box.tag = "card:profile"
        return box
    }

    private fun note(parent: LinearLayout, key: String, initial: String = ""): TextView {
        val tv = TextView(act).apply {
            text = initial; textSize = 15f
            setTextColor(AppTheme.current(act).soft)
            setPadding(0, dp(6), 0, dp(6))
        }
        texts[key] = tv; parent.addView(tv); return tv
    }

    private fun edit(
        parent: LinearLayout, key: String, hint: String,
        decimal: Boolean = true
    ): EditText {
        val e = EditText(act).apply {
            this.hint = hint; textSize = 16f
            inputType = InputType.TYPE_CLASS_NUMBER or
                if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        edits[key] = e; parent.addView(e); return e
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

    private fun rowButton(
        parent: LinearLayout, label: String, action: () -> Unit
    ): Button {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
            setOnClickListener { action() }
        }
        parent.addView(b); return b
    }

    private fun chart(parent: LinearLayout, empty: String): WeightChartView {
        val v = WeightChartView(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(150)
            ).apply { topMargin = dp(8) }
            emptyLabel = empty
            setThemeColors(AppTheme.current(act))
        }
        parent.addView(v); return v
    }

    fun build() {
        val activityBox = act.findViewById<LinearLayout>(R.id.extras23)?: return
        val profileBox = act.findViewById<LinearLayout>(R.id.extras23Profile)
           ?: return
        buildScore(activityBox)
        buildForecast(activityBox)
        buildHabits(activityBox)
        buildProgressPhotos(activityBox)
        buildMeasures(activityBox)
        buildGlucose(activityBox)
        buildMood(activityBox)
        buildChallenges(activityBox)
        buildCalendar(activityBox)
        buildMilestones(activityBox)
        buildTravel(profileBox)
        buildExcel(profileBox)
        refresh()
    }

    // ---------- 1. Score de santé du jour ----------
    private fun buildScore(parent: LinearLayout) {
        val box = card(parent, t("💯 Score de santé du jour", "💯 نتيجة صحة اليوم"))
        val bar = ProgressBar(
            act, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(18)
            ).apply { topMargin = dp(10) }
        }
        scoreBar = bar; box.addView(bar)
        note(box, "score")
    }

    /** Pas 40 + eau 25 + sommeil 20 + repas 15 = 100, expliqué ligne par ligne. */
    private fun dayScore(dayKey: String): Pair<Int, List<String>> {
        val steps = Prefs.bestStepsForDay(act, dayKey).coerceAtLeast(0)
        val goal = Prefs.effectiveStepGoal(act).coerceAtLeast(1)
        val stepsPts = min(40, steps * 40 / goal)
        val water = Prefs.waterForDay(act, dayKey)
        val waterPts = min(25, water * 25 / 8)
        val sleepMin = Data25.sleepMinutes(act, dayKey)
        val sleepPts = when {
            sleepMin <= 0 -> 0
            sleepMin in 420..540 -> 20
            sleepMin < 420 -> (sleepMin * 20 / 420).toInt()
            else -> max(10, 20 - ((sleepMin - 540) / 30).toInt())
        }
        val meals = Data23.mealsForDay(act, dayKey).size
        val mealPts = min(15, meals * 5)
        val lines = listOf(
            t("👣 Pas : $stepsPts/40 ($steps pas, objectif $goal)",
                "👣 الخطوات: $stepsPts/40 ($steps خطوة، الهدف $goal)"),
            t("💧 Eau : $waterPts/25 ($water verres, objectif 8)",
                "💧 الماء: $waterPts/25 ($water كأس، الهدف 8)"),
            if (sleepMin > 0) t(
                "😴 Sommeil : $sleepPts/20 (${Data23.fmtDuration(sleepMin.toInt())}, idéal 7 à 9 h)",
                "😴 النوم: $sleepPts/20 (${Data23.fmtDuration(sleepMin.toInt())}، المثالي 7 إلى 9 ساعات)"
            ) else t(
                "😴 Sommeil : 0/20 (pas encore de données de sommeil)",
                "😴 النوم: 0/20 (لا بيانات نوم بعد)"
            ),
            t("🍽️ Repas notés : $mealPts/15 ($meals repas dans le journal)",
                "🍽️ الوجبات المسجلة: $mealPts/15 ($meals وجبة في اليوميات)")
        )
        return (stepsPts + waterPts + sleepPts + mealPts) to lines
    }

    // ---------- 2. Prévision vers l'objectif de l'utilisateur ----------
    private fun buildForecast(parent: LinearLayout) {
        val target = Prefs.targetWeightKg(act)
        val box = card(parent, if (target != null) t(
            "🎯 Prévision : cap sur les ${ProfileLogic.formatKg(target)} kg",
            "🎯 التوقع: نحو ${ProfileLogic.formatKg(target)} كلغ"
        ) else t("🎯 Prévision vers ton objectif", "🎯 التوقع نحو هدفك"))
        note(box, "forecast")
    }

    private fun forecastText(): String {
        val entries = Prefs.weightEntries(act)
        val last = entries.lastOrNull()
           ?: return t(
                "Enregistre ta première pesée dans la carte « Mon poids » " +
                    "pour lancer la prévision.",
                "سجّل أول وزن لك في بطاقة «وزني» لبدء التوقع."
            )
        val target = Prefs.targetWeightKg(act) ?: return t(
            "Indique ton poids de départ et ton objectif dans la carte " +
                "de configuration (Accueil) ou dans Profil pour lancer " +
                "la prévision.",
            "أدخل وزن البداية وهدفك في بطاقة الإعداد (الرئيسية) أو في " +
                "الملف الشخصي لبدء التوقع."
        )
        val targetLabel = ProfileLogic.formatKg(target)
        if (last.second <= target) return t(
            "👑 Objectif atteint : ${last.second} kg. Bravo!",
            "👑 تحقق الهدف: ${last.second} كلغ. أحسنت!"
        )
        val cutoff = Prefs.dayKey(90)
        val recent = entries.filter { it.first >= cutoff }
        val span = if (recent.size >= 2)
            Data25.daysBetween(recent.first().first, recent.last().first) else 0
        if (recent.size < 3 || span < 14) return t(
            "Données insuffisantes pour une prévision honnête : il faut " +
                "au moins 3 pesées étalées sur 2 semaines. Tu en as " +
                "${recent.size} sur les 90 derniers jours. Pèse-toi " +
                "chaque semaine, la prévision apparaîtra ici.",
            "بيانات غير كافية لتوقع صادق: يلزم 3 قياسات على الأقل على " +
                "مدى أسبوعين. لديك ${recent.size} في آخر 90 يوما. زِن " +
                "نفسك كل أسبوع وسيظهر التوقع هنا."
        )
        // Régression linéaire simple sur les pesées récentes.
        val xs = recent.map {
            Data25.daysBetween(recent.first().first, it.first).toDouble()
        }
        val ys = recent.map { it.second }
        val mx = xs.average(); val my = ys.average()
        var num = 0.0; var den = 0.0
        for (i in xs.indices) {
            num += (xs[i] - mx) * (ys[i] - my)
            den += (xs[i] - mx) * (xs[i] - mx)
        }
        val slope = if (den > 0) num / den else 0.0 // kg par jour
        if (slope >= -0.005) return t(
            "Au rythme des dernières semaines (${"%+.2f".format(slope * 7)} " +
                "kg/semaine), la courbe ne descend pas encore vers les " +
                "$targetLabel kg. Pas de date inventée : reprends les pas, l'eau " +
                "et l'heure d'arrêt, puis re-pèse-toi dans une semaine.",
            "بإيقاع الأسابيع الأخيرة، المنحنى لا ينزل بعد نحو $targetLabel كلغ. " +
                "لا تاريخ مخترع: عد إلى الخطوات والماء ووقت التوقف، ثم " +
                "زِن نفسك بعد أسبوع."
        )
        val daysLeft = ((last.second - target) / abs(slope)).toInt()
        val eta = Data25.addDays(last.first, daysLeft)
        return t(
            "📉 Rythme actuel : ${"%.2f".format(abs(slope) * 7)} kg perdus " +
                "par semaine (sur ${recent.size} pesées, $span jours).\n" +
                "🎯 À ce rythme, les $targetLabel kg arriveraient vers le " +
                "${Data25.fmtDay(act, eta)} (dans environ $daysLeft jours).\n" +
                "C'est une estimation, pas une promesse : elle se met à " +
                "jour à chaque pesée.",
            "📉 الإيقاع الحالي: ${"%.2f".format(abs(slope) * 7)} كلغ " +
                "مفقودة في الأسبوع.\n🎯 بهذا الإيقاع، تصل إلى $targetLabel كلغ " +
                "حوالي ${Data25.fmtDay(act, eta)} (بعد حوالي $daysLeft " +
                "يوما).\nهذا تقدير وليس وعدا: يتحدث مع كل قياس وزن."
        )
    }

    // ---------- 4. Détection des habitudes ----------
    private fun buildHabits(parent: LinearLayout) {
        val box = card(parent, t("🔎 Tes habitudes", "🔎 عاداتك"))
        note(box, "habits")
    }

    private fun habitsText(): String {
        val lines = mutableListOf<String>()
        // Sommeil de la nuit -> pas du jour (30 derniers jours).
        val goodSleepSteps = mutableListOf<Int>()
        val badSleepSteps = mutableListOf<Int>()
        val waterSteps = mutableListOf<Int>()
        val lowWaterSteps = mutableListOf<Int>()
        val goalMood = mutableListOf<Int>()
        val noGoalMood = mutableListOf<Int>()
        for (ago in 0..29) {
            val day = Prefs.dayKey(ago)
            val steps = Prefs.bestStepsForDay(act, day)
            if (steps <= 0) continue
            val sleep = Data25.sleepMinutes(act, day)
            if (sleep > 0) {
                if (sleep >= 420) goodSleepSteps += steps
                else badSleepSteps += steps
            }
            if (Prefs.waterForDay(act, day) >= 8) waterSteps += steps
            else lowWaterSteps += steps
            val mood = moodForDay(day)?.first
            if (mood!= null) {
                if (steps >= Prefs.effectiveStepGoal(act)) goalMood += mood
                else noGoalMood += mood
            }
        }
        fun avg(list: List<Int>) = if (list.isEmpty()) 0 else list.average().toInt()
        if (goodSleepSteps.size >= 5 && badSleepSteps.size >= 5) {
            lines += t(
                "😴 Après une bonne nuit (7 h et plus), tu fais en " +
                    "moyenne ${avg(goodSleepSteps)} pas, contre " +
                    "${avg(badSleepSteps)} après une nuit courte " +
                    "(${goodSleepSteps.size} nuits contre " +
                    "${badSleepSteps.size}).",
                "😴 بعد ليلة جيدة (7 ساعات فأكثر)، تمشي في المتوسط " +
                    "${avg(goodSleepSteps)} خطوة، مقابل " +
                    "${avg(badSleepSteps)} بعد ليلة قصيرة."
            )
        }
        if (waterSteps.size >= 5 && lowWaterSteps.size >= 5) {
            lines += t(
                "💧 Les jours où tu bois 8 verres ou plus, tu fais en " +
                    "moyenne ${avg(waterSteps)} pas, contre " +
                    "${avg(lowWaterSteps)} les autres jours.",
                "💧 في الأيام التي تشرب فيها 8 أكواب أو أكثر، تمشي في " +
                    "المتوسط ${avg(waterSteps)} خطوة، مقابل " +
                    "${avg(lowWaterSteps)} في الأيام الأخرى."
            )
        }
        if (goalMood.size >= 5 && noGoalMood.size >= 5) {
            lines += t(
                "😊 Ton humeur du soir est en moyenne de " +
                    "${"%.1f".format(goalMood.average())}/5 les jours " +
                    "d'objectif atteint, contre " +
                    "${"%.1f".format(noGoalMood.average())}/5 les autres jours.",
                "😊 مزاجك في المساء في المتوسط " +
                    "${"%.1f".format(goalMood.average())}/5 في أيام " +
                    "تحقيق الهدف، مقابل " +
                    "${"%.1f".format(noGoalMood.average())}/5 في الأيام الأخرى."
            )
        }
        if (lines.isEmpty()) return t(
            "Pas encore assez de données pour voir tes habitudes sans " +
                "inventer. Continue quelques semaines : pas synchronisés, " +
                "sommeil (montre ou manuel), eau et humeur du soir. " +
                "Les liens apparaîtront ici dès qu'ils seront réels " +
                "(au moins 5 jours de chaque côté).",
            "لا بيانات كافية بعد لرؤية عاداتك دون اختراع. واصل بضعة " +
                "أسابيع: الخطوات والنوم والماء ومزاج المساء. ستظهر " +
                "الروابط هنا عندما تصبح حقيقية."
        )
        return lines.joinToString("\n\n") + "\n\n" + t(
            "(Liens observés sur tes 30 derniers jours, pas des certitudes.)",
            "(روابط ملاحظة على آخر 30 يوما، ليست يقينا.)"
        )
    }

    // ---------- 5. Photos de progression ----------
    private fun progressDir(): File =
        File(act.filesDir, "progress").apply { mkdirs() }

    private fun progressPhotos(): List<File> =
        (progressDir().listFiles { f -> f.name.endsWith(".jpg") }
           ?: emptyArray()).sortedBy { it.name }

    private fun buildProgressPhotos(parent: LinearLayout) {
        val box = card(parent, t("📸 Photos de progression",
            "📸 صور التقدم"))
        note(
            box, "progressNote",
            t(
                "Une photo par mois, privée, dans ton téléphone " +
                    "uniquement. Elles ne sont pas dans les sauvegardes " +
                    "(comme les photos de repas). Si le verrouillage " +
                    "par empreinte est activé, elles sont protégées " +
                    "avec le reste de l'application.",
                "صورة كل شهر، خاصة، في هاتفك فقط. ليست في النسخ " +
                    "الاحتياطية. إذا كان قفل البصمة مفعّلا، فهي محمية " +
                    "مع بقية التطبيق."
            )
        )
        val r = row(box)
        val before = ImageView(act).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(220), 1f)
               .apply { marginEnd = dp(6); topMargin = dp(8) }
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val after = ImageView(act).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(220), 1f)
               .apply { topMargin = dp(8) }
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        beforeImage = before; afterImage = after
        r.addView(before); r.addView(after)
        note(box, "progressLabels")
        button(box, t("📸 Ajouter la photo du mois",
            "📸 إضافة صورة الشهر")) { act.launchProgressPhoto() }
        button(box, t("Supprimer la dernière photo",
            "حذف آخر صورة")) {
            val photos = progressPhotos()
            if (photos.isEmpty()) {
                toast(t("Aucune photo pour le moment.", "لا صورة بعد."))
                return@button
            }
            AlertDialog.Builder(act)
               .setTitle(t("Supprimer la dernière photo?",
                    "حذف آخر صورة؟"))
               .setMessage(photos.last().name.removeSuffix(".jpg"))
               .setPositiveButton(t("Supprimer", "حذف")) { _, _ ->
                    photos.last().delete()
                    refresh()
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        }
    }

    fun onProgressPhotoUri(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            act.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 900 ||
                bounds.outHeight / sample > 900
            ) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = act.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }?: throw IllegalStateException("image")
            val file = File(progressDir(), "${Prefs.todayKey()}.jpg")
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
            }
            toast(t("Photo de progression enregistrée (privée, hors sauvegarde).",
                "تم حفظ صورة التقدم (خاصة، خارج النسخة الاحتياطية)."))
            refresh()
        } catch (e: Exception) {
            toast(t("Photo impossible à lire : ${e.message}",
                "تعذرت قراءة الصورة: ${e.message}"))
        }
    }

    private fun refreshProgressPhotos() {
        val photos = progressPhotos()
        val before = beforeImage?: return
        val after = afterImage?: return
        if (photos.isEmpty()) {
            before.setImageBitmap(null); after.setImageBitmap(null)
            texts["progressLabels"]?.text = t(
                "Aucune photo pour le moment. Ajoute la première : " +
                    "dans un mois, la comparaison avant/après te motivera.",
                "لا صورة بعد. أضف الأولى: بعد شهر، ستكون مقارنة " +
                    "قبل/بعد محفزة لك."
            )
            return
        }
        val first = photos.first(); val last = photos.last()
        before.setImageBitmap(BitmapFactory.decodeFile(first.absolutePath))
        after.setImageBitmap(BitmapFactory.decodeFile(last.absolutePath))
        val thisMonth = Prefs.todayKey().substring(0, 7)
        val hasThisMonth = photos.any { it.name.startsWith(thisMonth) }
        texts["progressLabels"]?.text = t(
            "Avant : ${first.name.removeSuffix(".jpg")}   •   " +
                "Après : ${last.name.removeSuffix(".jpg")}" +
                if (hasThisMonth) "\n✓ Photo de ce mois faite."
                else "\n📸 Pas encore de photo ce mois-ci.",
            "قبل: ${first.name.removeSuffix(".jpg")}   •   " +
                "بعد: ${last.name.removeSuffix(".jpg")}" +
                if (hasThisMonth) "\n✓ صورة هذا الشهر جاهزة."
                else "\n📸 لا صورة هذا الشهر بعد."
        )
    }

    // ---------- 6. Mensurations complètes ----------
    private fun measureLabel(type: String): String = when (type) {
        "chest" -> t("Poitrine", "الصدر")
        "arm" -> t("Bras", "الذراع")
        "thigh" -> t("Cuisse", "الفخذ")
        else -> t("Tour de taille", "محيط الخصر")
    }

    private fun measureEntries(type: String): List<Pair<String, Double>> {
        if (type == "waist") return Prefs.waistEntries(act)
        return Data23.listOf(act, "v25_measures")
           .filter { it.optString("type") == type }
           .map { it.optString("d") to it.optDouble("cm") }
           .sortedBy { it.first }
    }

    private fun buildMeasures(parent: LinearLayout) {
        val box = card(parent, t("📏 Mensurations", "📏 القياسات"))
        note(
            box, "measureNote",
            t(
                "Poitrine, bras, cuisse, en plus du tour de taille " +
                    "(carte existante). Remplis ce que tu as mesuré, " +
                    "puis enregistre. Une fois par semaine suffit.",
                "الصدر والذراع والفخذ، إضافة إلى محيط الخصر. املأ ما " +
                    "قسته ثم سجّل. مرة في الأسبوع تكفي."
            )
        )
        edit(box, "measureChest", t("Poitrine en cm", "الصدر بالسم"))
        edit(box, "measureArm", t("Bras en cm", "الذراع بالسم"))
        edit(box, "measureThigh", t("Cuisse en cm", "الفخذ بالسم"))
        button(box, t("Enregistrer mes mensurations",
            "تسجيل قياساتي")) {
            val fields = listOf(
                "chest" to "measureChest", "arm" to "measureArm",
                "thigh" to "measureThigh"
            )
            val list = Data23.listOf(act, "v25_measures")
            var added = 0
            for ((type, key) in fields) {
                val v = edits[key]?.text?.toString()
                   ?.replace(',', '.')?.toDoubleOrNull()
                if (v!= null && v in 10.0..250.0) {
                    list.removeAll {
                        it.optString("d") == Prefs.todayKey() &&
                            it.optString("type") == type
                    }
                    list.add(
                        JSONObject().put("d", Prefs.todayKey())
                           .put("type", type).put("cm", v)
                    )
                    added++
                    edits[key]?.setText("")
                }
            }
            if (added == 0) {
                toast(t("Remplis au moins une mensuration en cm.",
                    "املأ قياسا واحدا على الأقل بالسم."))
                return@button
            }
            Data23.saveList(act, "v25_measures", list)
            toast(t("Mensurations enregistrées.", "تم تسجيل القياسات."))
            refresh()
        }
        val r = row(box)
        listOf("chest", "arm", "thigh", "waist").forEach { type ->
            rowButton(r, measureLabel(type)) {
                measureType = type; refresh()
            }
        }
        measureChart = chart(box,
            t("Aucune mesure pour le moment.", "لا قياس بعد."))
        note(box, "measureHistory")
    }

    private fun refreshMeasures() {
        val entries = measureEntries(measureType)
        measureChart?.setEntries(entries, null)
        val lines = mutableListOf<String>()
        lines += t("Courbe : ${measureLabel(measureType)}",
            "المنحنى: ${measureLabel(measureType)}")
        for (type in listOf("chest", "arm", "thigh", "waist")) {
            val list = measureEntries(type)
            if (list.isEmpty()) continue
            val first = list.first(); val last = list.last()
            val diff = last.second - first.second
            lines += "${measureLabel(type)} : ${"%.1f".format(last.second)} cm" +
                " (${last.first})" +
                if (list.size > 1) "  ${"%+.1f".format(diff)} cm" +
                    t(" depuis le début", " منذ البداية") else ""
        }
        if (lines.size == 1) lines += t(
            "Aucune mensuration pour le moment.",
            "لا قياسات بعد."
        )
        texts["measureHistory"]?.text = lines.joinToString("\n")
    }

    // ---------- 7. Glycémie ----------
    private fun buildGlucose(parent: LinearLayout) {
        val box = card(parent, t("🩸 Glycémie", "🩸 سكر الدم"))
        note(
            box, "glucoseNote",
            t(
                "Note tes mesures de glycémie. Choisis l'unité de ton " +
                    "appareil, l'application convertit et garde tout en " +
                    "mg/dL. Elle affiche les chiffres sans les " +
                    "interpréter, et ils partent dans le rapport médecin.",
                "سجّل قياسات سكر الدم. اختر وحدة جهازك، التطبيق يحوّل " +
                    "ويحفظ كل شيء بملغ/دل. يعرض الأرقام دون تفسير، " +
                    "وتذهب إلى تقرير الطبيب."
            )
        )
        val r1 = row(box)
        rowButton(r1, "mg/dL") { glucoseUnit = "mgdl"; refresh() }
        rowButton(r1, "g/L") { glucoseUnit = "gl"; refresh() }
        val r2 = row(box)
        rowButton(r2, t("À jeun", "على الريق")) {
            glucoseCtx = "jeun"; refresh()
        }
        rowButton(r2, t("Après repas", "بعد الأكل")) {
            glucoseCtx = "apres-repas"; refresh()
        }
        rowButton(r2, t("Autre", "أخرى")) {
            glucoseCtx = "autre"; refresh()
        }
        note(box, "glucoseChoice")
        edit(box, "glucoseValue",
            t("Valeur (ex. 110 en mg/dL, ou 1,10 en g/L)",
                "القيمة (مثلا 110 ملغ/دل أو 1.10 غ/ل)"))
        button(box, t("Enregistrer la glycémie", "تسجيل سكر الدم")) {
            val v = edits["glucoseValue"]?.text?.toString()
               ?.replace(',', '.')?.toDoubleOrNull()
            val mgdl = when {
                v == null -> null
                glucoseUnit == "gl" -> v * 100.0
                else -> v
            }
            if (mgdl == null || mgdl!in 30.0..600.0) {
                toast(t(
                    "Vérifie la valeur et l'unité (ex. 110 mg/dL = 1,10 g/L).",
                    "تحقق من القيمة والوحدة (مثلا 110 ملغ/دل = 1.10 غ/ل)."
                ))
                return@button
            }
            val list = Data23.listOf(act, "v25_glucose")
            list.add(
                JSONObject().put("d", Prefs.todayKey())
                   .put("t", Data23.nowTime()).put("mgdl", mgdl)
                   .put("ctx", glucoseCtx)
            )
            Data23.saveList(act, "v25_glucose", list)
            edits["glucoseValue"]?.setText("")
            toast(t(
                "Glycémie enregistrée : %.0f mg/dL (%.2f g/L)."
                   .format(mgdl, mgdl / 100.0),
                "تم تسجيل سكر الدم: %.0f ملغ/دل.".format(mgdl)
            ))
            refresh()
        }
        glucoseChart = chart(box,
            t("Aucune mesure pour le moment.", "لا قياس بعد."))
        note(box, "glucoseHistory")
    }

    private fun refreshGlucose() {
        val ctxLabel = when (glucoseCtx) {
            "jeun" -> t("à jeun", "على الريق")
            "apres-repas" -> t("après repas", "بعد الأكل")
            else -> t("autre moment", "وقت آخر")
        }
        texts["glucoseChoice"]?.text = t(
            "Unité choisie : ${if (glucoseUnit == "gl") "g/L" else "mg/dL"}" +
                "  •  Moment : $ctxLabel",
            "الوحدة: ${if (glucoseUnit == "gl") "غ/ل" else "ملغ/دل"}" +
                "  •  الوقت: $ctxLabel"
        )
        val list = Data23.listOf(act, "v25_glucose")
           .sortedWith(compareBy({ it.optString("d") }, { it.optString("t") }))
        glucoseChart?.setEntries(
            list.map { it.optString("d") to it.optDouble("mgdl") }, null
        )
        texts["glucoseHistory"]?.text = if (list.isEmpty()) t(
            "Aucune mesure pour le moment.", "لا قياس بعد."
        ) else {
            val avg = list.map { it.optDouble("mgdl") }.average()
            t(
                "Moyenne : %.0f mg/dL (%.2f g/L) sur ${list.size} mesures.\n"
                   .format(avg, avg / 100.0),
                "المتوسط: %.0f ملغ/دل على ${list.size} قياسا.\n".format(avg)
            ) + list.takeLast(7).reversed().joinToString("\n") {
                "${it.optString("d")} ${it.optString("t")} : " +
                    "%.0f mg/dL".format(it.optDouble("mgdl")) +
                    " (${it.optString("ctx")})"
            }
        }
    }

    // ---------- 8. Humeur et énergie ----------
    private fun moodForDay(dayKey: String): Pair<Int, Int>? {
        val entry = Data23.listOf(act, "v25_mood")
           .lastOrNull { it.optString("d") == dayKey }?: return null
        return entry.optInt("mood") to entry.optInt("energy")
    }

    private fun buildMood(parent: LinearLayout) {
        val box = card(parent, t("😊 Humeur et énergie du soir",
            "😊 المزاج والطاقة في المساء"))
        moodBox = box
        note(
            box, "moodNote",
            t(
                "Chaque soir, note comment tu te sens : humeur et " +
                    "énergie de 1 (bas) à 5 (top). L'application " +
                    "cherchera le lien avec ton sommeil et tes pas.",
                "كل مساء، سجّل شعورك: المزاج والطاقة من 1 (منخفض) إلى " +
                    "5 (ممتاز). سيبحث التطبيق عن الرابط مع نومك وخطواتك."
            )
        )
        note(box, "moodLabel", t("Humeur :", "المزاج:"))
        val r1 = row(box)
        for (v in 1..5) rowButton(r1, "$v") { moodValue = v; refresh() }
        note(box, "energyLabel", t("Énergie :", "الطاقة:"))
        val r2 = row(box)
        for (v in 1..5) rowButton(r2, "$v") { energyValue = v; refresh() }
        note(box, "moodChoice")
        button(box, t("Enregistrer ma soirée", "تسجيل مسائي")) {
            if (moodValue == 0 || energyValue == 0) {
                toast(t("Choisis une note d'humeur et d'énergie (1 à 5).",
                    "اختر علامة للمزاج والطاقة (1 إلى 5)."))
                return@button
            }
            val list = Data23.listOf(act, "v25_mood")
            list.removeAll { it.optString("d") == Prefs.todayKey() }
            list.add(
                JSONObject().put("d", Prefs.todayKey())
                   .put("mood", moodValue).put("energy", energyValue)
            )
            Data23.saveList(act, "v25_mood", list)
            toast(t("Soirée enregistrée, merci.",
                "تم تسجيل المساء، شكرا."))
            refresh()
        }
        note(box, "moodHistory")
        // v2.9.5 : journal privé « écris pourquoi » sur l'accueil.
        button(box, t("📓 Écrire pourquoi (journal privé)",
            "📓 اكتب السبب (يوميات خاصة)")) {
            act.extras295.focusJournalCard()
        }
    }

    private fun refreshMood() {
        val today = moodForDay(Prefs.todayKey())
        if (moodValue == 0 && today!= null) {
            moodValue = today.first; energyValue = today.second
        }
        texts["moodChoice"]?.text = t(
            "Choix : humeur ${if (moodValue > 0) "$moodValue/5" else "—"}" +
                "  •  énergie ${if (energyValue > 0) "$energyValue/5" else "—"}" +
                if (today!= null) "\n✓ Déjà noté aujourd'hui " +
                    "(${today.first}/5 et ${today.second}/5), tu peux corriger."
                else "",
            "الاختيار: المزاج ${if (moodValue > 0) "$moodValue/5" else "—"}" +
                "  •  الطاقة ${if (energyValue > 0) "$energyValue/5" else "—"}"
        )
        val list = Data23.listOf(act, "v25_mood")
           .sortedBy { it.optString("d") }
        if (list.isEmpty()) {
            texts["moodHistory"]?.text = t(
                "Aucune soirée notée pour le moment.",
                "لا مساء مسجل بعد."
            )
            return
        }
        val last14 = list.takeLast(14)
        val lines = mutableListOf<String>()
        lines += t(
            "Moyenne ${last14.size} derniers jours : humeur " +
                "${"%.1f".format(last14.map { it.optInt("mood") }.average())}/5, " +
                "énergie ${"%.1f".format(last14.map { it.optInt("energy") }.average())}/5.",
            "متوسط آخر ${last14.size} يوما: المزاج " +
                "${"%.1f".format(last14.map { it.optInt("mood") }.average())}/5، " +
                "الطاقة ${"%.1f".format(last14.map { it.optInt("energy") }.average())}/5."
        )
        // Lien sommeil -> humeur, seulement si assez de données.
        val goodSleepMood = mutableListOf<Int>()
        val badSleepMood = mutableListOf<Int>()
        for (entry in list.takeLast(30)) {
            val sleep = Data25.sleepMinutes(act, entry.optString("d"))
            if (sleep <= 0) continue
            if (sleep >= 420) goodSleepMood += entry.optInt("mood")
            else badSleepMood += entry.optInt("mood")
        }
        if (goodSleepMood.size >= 5 && badSleepMood.size >= 5) {
            lines += t(
                "😴 Après une bonne nuit, ton humeur moyenne est de " +
                    "${"%.1f".format(goodSleepMood.average())}/5, contre " +
                    "${"%.1f".format(badSleepMood.average())}/5 après " +
                    "une nuit courte.",
                "😴 بعد ليلة جيدة، مزاجك في المتوسط " +
                    "${"%.1f".format(goodSleepMood.average())}/5، مقابل " +
                    "${"%.1f".format(badSleepMood.average())}/5 بعد ليلة قصيرة."
            )
        }
        lines += last14.takeLast(7).reversed().joinToString("\n") {
            "${it.optString("d")} : 😊 ${it.optInt("mood")}/5  " +
                "⚡ ${it.optInt("energy")}/5"
        }
        texts["moodHistory"]?.text = lines.joinToString("\n")
    }

    // ---------- 9. Défis personnels ----------
    private data class ChallengeTemplate(
        val type: String, val days: Int, val target: Int,
        val fr: String, val ar: String
    )

    private val challengeTemplates = listOf(
        ChallengeTemplate("soda", 7, 7,
            "🥤 7 jours sans soda", "🥤 7 أيام دون صودا"),
        ChallengeTemplate("steps10k", 7, 5,
            "👣 10 000 pas, 5 jours sur 7", "👣 10,000 خطوة، 5 أيام من 7"),
        ChallengeTemplate("water8", 7, 7,
            "💧 8 verres d'eau pendant 7 jours",
            "💧 8 أكواب ماء لمدة 7 أيام"),
        ChallengeTemplate("stop", 7, 7,
            "🍽️ Respecter mon heure d'arrêt 7 soirs",
            "🍽️ احترام وقت التوقف 7 أمسيات"),
        ChallengeTemplate("mood", 7, 7,
            "😊 Noter mon humeur 7 soirs", "😊 تسجيل مزاجي 7 أمسيات")
    )

    private fun buildChallenges(parent: LinearLayout) {
        val box = card(parent, t("🏆 Défis personnels", "🏆 تحديات شخصية"))
        note(
            box, "challengeNote",
            t(
                "Choisis un défi, ou crée le tien. La progression est " +
                    "honnête : réussie quand l'objectif est atteint, " +
                    "ratée quand le délai passe sans l'atteindre. " +
                    "Pas de défi entre proches, que pour toi.",
                "اختر تحديا أو أنشئ تحدّيك. التقدم صادق: نجاح عند " +
                    "تحقيق الهدف، وفشل عند مرور الأجل دونه."
            )
        )
        for (template in challengeTemplates) {
            button(box, t("Commencer : ${template.fr}",
                "ابدأ: ${template.ar}")) {
                startChallenge(
                    template.type, template.days, template.target,
                    t(template.fr, template.ar)
                )
            }
        }
        edit(box, "challengeName",
            t("Mon défi personnalisé (ex. pas de sucre le soir)",
                "تحدّيّ الخاص"), decimal = false)
        // Le champ nom n'est pas numérique : corriger le type d'entrée.
        edits["challengeName"]?.inputType =
            android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        edit(box, "challengeDays",
            t("Durée en jours (ex. 10)", "المدة بالأيام (مثلا 10)"),
            decimal = false)
        button(box, t("Commencer mon défi personnalisé",
            "ابدأ تحدّيّ الخاص")) {
            val name = edits["challengeName"]?.text?.toString()?.trim()?: ""
            val days = edits["challengeDays"]?.text?.toString()
               ?.toIntOrNull()
            if (name.isEmpty() || days == null || days!in 1..90) {
                toast(t(
                    "Donne un nom à ton défi et une durée de 1 à 90 jours.",
                    "أعطِ تحدّيك اسما ومدة من 1 إلى 90 يوما."
                ))
                return@button
            }
            startChallenge("custom", days, days, "⭐ $name")
            edits["challengeName"]?.setText("")
            edits["challengeDays"]?.setText("")
        }
        note(box, "challengeList")
        button(box, t("✓ Je tiens mon défi aujourd'hui",
            "✓ أنا ملتزم بتحدّيّ اليوم")) { checkTodayChallenges() }
        button(box, t("Abandonner le défi en cours",
            "التخلي عن التحدي الجاري")) {
            val list = Data23.listOf(act, "v25_challenges")
            val active = list.lastOrNull { it.optString("status") == "active" }
            if (active == null) {
                toast(t("Aucun défi en cours.", "لا تحدي جارٍ."))
                return@button
            }
            active.put("status", "abandoned")
            Data23.saveList(act, "v25_challenges", list)
            toast(t("Défi abandonné, sans jugement. Le prochain sera le bon.",
                "تم التخلي عن التحدي، دون حكم. التالي سيكون الأفضل."))
            refresh()
        }
    }

    private fun startChallenge(type: String, days: Int, target: Int, name: String) {
        val list = Data23.listOf(act, "v25_challenges")
        if (list.any { it.optString("status") == "active" }) {
            toast(t(
                "Un défi est déjà en cours. Termine-le ou abandonne-le " +
                    "avant d'en commencer un autre.",
                "هناك تحدي جارٍ. أنهِه أو تخلَّ عنه قبل بدء آخر."
            ))
            return
        }
        list.add(
            JSONObject().put("type", type).put("name", name)
               .put("days", days).put("target", target)
               .put("start", Prefs.todayKey()).put("status", "active")
               .put("checks", org.json.JSONArray())
        )
        Data23.saveList(act, "v25_challenges", list)
        toast(t("Défi commencé : $name. Bon courage!",
            "بدأ التحدي: $name. بالتوفيق!"))
        refresh()
    }

    private fun checkTodayChallenges() {
        val list = Data23.listOf(act, "v25_challenges")
        val active = list.lastOrNull { it.optString("status") == "active" }
        if (active == null) {
            toast(t("Aucun défi en cours.", "لا تحدي جارٍ."))
            return
        }
        val type = active.optString("type")
        if (type in listOf("steps10k", "water8", "mood")) {
            toast(t(
                "Ce défi se compte tout seul avec tes données " +
                    "(pas, eau ou humeur du soir).",
                "هذا التحدي يُحسب تلقائيا من بياناتك."
            ))
            return
        }
        val checks = active.optJSONArray("checks")?: org.json.JSONArray()
        val today = Prefs.todayKey()
        val already = (0 until checks.length())
           .any { checks.optString(it) == today }
        if (already) {
            toast(t("Déjà coché aujourd'hui, bravo.",
                "تم التأشير اليوم، أحسنت."))
            return
        }
        checks.put(today)
        active.put("checks", checks)
        Data23.saveList(act, "v25_challenges", list)
        toast(t("Jour coché pour ton défi. Continue!",
            "تم تأشير اليوم لتحدّيك. واصل!"))
        refresh()
    }

    /** Jours réussis d'un défi, comptés honnêtement depuis ses données. */
    private fun challengeProgress(ch: JSONObject): Int {
        val start = ch.optString("start")
        val days = ch.optInt("days", 7)
        val today = Prefs.todayKey()
        var count = 0
        for (i in 0 until days) {
            val day = Data25.addDays(start, i)
            if (day > today) break
            val ok = when (ch.optString("type")) {
                "steps10k" -> Prefs.bestStepsForDay(act, day) >= 10_000
                "water8" -> Prefs.waterForDay(act, day) >= 8
                "mood" -> moodForDay(day)!= null
                else -> {
                    val checks = ch.optJSONArray("checks")
                    checks!= null && (0 until checks.length())
                       .any { checks.optString(it) == day }
                }
            }
            if (ok) count++
        }
        return count
    }

    private fun refreshChallenges() {
        val list = Data23.listOf(act, "v25_challenges")
        if (list.isEmpty()) {
            texts["challengeList"]?.text = t(
                "Aucun défi pour le moment. Choisis-en un ci-dessus.",
                "لا تحدي بعد. اختر واحدا أعلاه."
            )
            return
        }
        var changed = false
        val lines = mutableListOf<String>()
        for (ch in list.takeLast(5).reversed()) {
            val start = ch.optString("start")
            val end = Data25.addDays(start, ch.optInt("days", 7) - 1)
            val target = ch.optInt("target", ch.optInt("days", 7))
            val progress = challengeProgress(ch)
            var status = ch.optString("status", "active")
            if (status == "active") {
                status = when {
                    progress >= target -> "won"
                    Prefs.todayKey() > end -> "lost"
                    else -> "active"
                }
                if (status!= "active") {
                    ch.put("status", status); changed = true
                }
            }
            val label = when (status) {
                "won" -> t("🏆 Réussi!", "🏆 نجح!")
                "lost" -> t("❌ Raté cette fois", "❌ فشل هذه المرة")
                "abandoned" -> t("⏹️ Abandonné", "⏹️ تم التخلي عنه")
                else -> t("🔥 En cours", "🔥 جارٍ")
            }
            lines += "${ch.optString("name")}\n" +
                t(
                    "$label — $progress/$target jours réussis, " +
                        "du $start au $end.",
                    "$label — $progress/$target يوم ناجح، من $start إلى $end."
                )
        }
        if (changed) Data23.saveList(act, "v25_challenges", list)
        texts["challengeList"]?.text = lines.joinToString("\n\n")
    }

    // ---------- 10. Calendrier de réussite ----------
    private fun buildCalendar(parent: LinearLayout) {
        val box = card(parent, t("🗓️ Calendrier de réussite",
            "🗓️ تقويم النجاح"))
        note(
            box, "calendarNote",
            t(
                "Vert : objectif de pas atteint. Orange : au moins la " +
                    "moitié. Gris : pas de données ou jour à venir. " +
                    "Touche un jour pour son détail.",
                "أخضر: تحقق هدف الخطوات. برتقالي: النصف على الأقل. " +
                    "رمادي: لا بيانات أو يوم قادم. المس يوما لتفاصيله."
            )
        )
        val nav = row(box)
        rowButton(nav, "◀") { calMonthOffset--; refresh() }
        rowButton(nav, t("Ce mois", "هذا الشهر")) {
            calMonthOffset = 0; refresh()
        }
        rowButton(nav, "▶") { calMonthOffset++; refresh() }
        note(box, "calendarTitle")
        val grid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        calendarGrid = grid; box.addView(grid)
        note(box, "calendarDetail")
    }

    private fun refreshCalendar() {
        val grid = calendarGrid?: return
        val p = AppTheme.current(act)
        grid.removeAllViews()
        val cal = Calendar.getInstance()
        cal.add(Calendar.MONTH, calMonthOffset)
        cal.set(Calendar.DAY_OF_MONTH, 1)
        val monthName = SimpleDateFormat("MMMM yyyy", I18n.locale(act))
           .format(cal.time)
        texts["calendarTitle"]?.text =
            monthName.replaceFirstChar { it.uppercase() }
        val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val firstDow = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7 // lundi = 0
        val goal = Prefs.effectiveStepGoal(act)
        var dayNum = 1
        var weekRow: LinearLayout? = null
        var cellIndex = 0
        while (dayNum <= daysInMonth) {
            if (cellIndex % 7 == 0) {
                weekRow = row(grid)
            }
            if (cellIndex < firstDow) {
                weekRow?.addView(TextView(act).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                })
                cellIndex++
                continue
            }
            val dayCal = cal.clone() as Calendar
            dayCal.set(Calendar.DAY_OF_MONTH, dayNum)
            val dayKey = Data25.dayKeyOf(dayCal)
            val steps = Prefs.bestStepsForDay(act, dayKey)
            val future = dayKey > Prefs.todayKey()
            val bg = when {
                future || steps <= 0 -> if (p.dark) 0xFF1E3D5C.toInt()
                    else 0xFFE6ECE9.toInt()
                steps >= goal -> 0xFF22C55E.toInt()
                steps >= goal / 2 -> 0xFFF59E0B.toInt()
                else -> if (p.dark) 0xFF334155.toInt() else 0xFFCBD5E1.toInt()
            }
            val cellDay = dayNum
            val cellKey = dayKey
            weekRow?.addView(TextView(act).apply {
                text = "$cellDay"
                gravity = Gravity.CENTER
                textSize = 15f
                setTextColor(
                    if (bg == 0xFF22C55E.toInt() || bg == 0xFFF59E0B.toInt())
                        0xFFFFFFFF.toInt() else p.soft
                )
                if (dayKey == Prefs.todayKey()) {
                    setTypeface(typeface, Typeface.BOLD)
                }
                background = android.graphics.drawable.GradientDrawable()
                   .apply {
                        shape = android.graphics.drawable.GradientDrawable
                           .OVAL
                        setColor(bg)
                    }
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                   .apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                setOnClickListener { showCalendarDay(cellKey) }
            })
            dayNum++
            cellIndex++
        }
    }

    private fun showCalendarDay(dayKey: String) {
        val steps = Prefs.bestStepsForDay(act, dayKey)
        val goal = Prefs.effectiveStepGoal(act)
        val water = Prefs.waterForDay(act, dayKey)
        val sleep = Data25.sleepMinutes(act, dayKey)
        val weight = Prefs.weightEntries(act)
           .lastOrNull { it.first == dayKey }?.second
        val mood = moodForDay(dayKey)
        val (score, _) = dayScore(dayKey)
        texts["calendarDetail"]?.text = t(
            "📅 ${Data25.fmtDay(act, dayKey)}\n" +
                "👣 Pas : ${if (steps > 0) "$steps / $goal" else "pas de données"}\n" +
                "💧 Eau : $water verres\n" +
                "😴 Sommeil : ${if (sleep > 0) Data23.fmtDuration(sleep.toInt()) else "pas de données"}\n" +
                "⚖️ Poids : ${weight?.let { "$it kg" }?: "pas de pesée ce jour"}\n" +
                "😊 Humeur : ${mood?.let { "${it.first}/5, énergie ${it.second}/5" }?: "pas notée"}\n" +
                "💯 Score du jour : $score/100",
            "📅 ${Data25.fmtDay(act, dayKey)}\n" +
                "👣 الخطوات: ${if (steps > 0) "$steps / $goal" else "لا بيانات"}\n" +
                "💧 الماء: $water كأس\n" +
                "😴 النوم: ${if (sleep > 0) Data23.fmtDuration(sleep.toInt()) else "لا بيانات"}\n" +
                "⚖️ الوزن: ${weight?.let { "$it كلغ" }?: "لا قياس هذا اليوم"}\n" +
                "😊 المزاج: ${mood?.let { "${it.first}/5، الطاقة ${it.second}/5" }?: "غير مسجل"}\n" +
                "💯 نتيجة اليوم: $score/100"
        )
    }

    // ---------- 11. Récompense à chaque palier ----------
    private fun buildMilestones(parent: LinearLayout) {
        val box = card(parent, t("🏁 Paliers de poids", "🏁 مراحل الوزن"))
        note(box, "milestones")
    }

    private fun refreshMilestones() {
        val last = Prefs.weightEntries(act).lastOrNull()?.second
        val earned = Prefs.earnedBadges(act)
        val paliers = ProfileLogic.paliers(
            Prefs.startWeightKg(act), Prefs.targetWeightKg(act)
        ).drop(1)
        if (paliers.isEmpty()) {
            texts["milestones"]?.text = t(
                "Indique ton poids de départ et ton objectif dans la " +
                    "carte de configuration (Accueil) ou dans Profil : " +
                    "tes paliers apparaîtront ici.",
                "أدخل وزن البداية وهدفك في بطاقة الإعداد (الرئيسية) أو " +
                    "في الملف الشخصي: ستظهر مراحلك هنا."
            )
            return
        }
        val lines = mutableListOf<String>()
        for (palier in paliers) {
            val label = ProfileLogic.formatKg(palier)
            val done = earned.containsKey("palier$label") ||
                (last != null && last <= palier)
            lines += if (done) t(
                "🏁 $label kg : atteint, badge gagné!",
                "🏁 $label كلغ: تم بلوغه، شارة مكتسبة!"
            ) else t(
                "🔒 $label kg : " +
                    if (last != null)
                        "plus que ${"%.1f".format(last - palier)} kg à perdre."
                    else "en attente de ta première pesée.",
                "🔒 $label كلغ: " +
                    if (last != null)
                        "بقي ${"%.1f".format(last - palier)} كلغ لخسارتها."
                    else "في انتظار أول قياس وزن."
            )
        }
        texts["milestones"]?.text = lines.joinToString("\n") + "\n\n" + t(
            "À chaque palier franchi, message spécial et badge dans " +
                "« Mes badges ».",
            "عند تجاوز كل مرحلة، رسالة خاصة وشارة في «شاراتي»."
        )
    }

    // ---------- 12. Mode voyage (Profil) ----------
    private fun buildTravel(parent: LinearLayout) {
        val box = profileCard(parent, t("✈️ Mode voyage", "✈️ وضع السفر"))
        val switch = Switch(act).apply {
            text = t("Activer le mode voyage", "تفعيل وضع السفر")
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnCheckedChangeListener { _, checked ->
                if (travelUiUpdating) return@setOnCheckedChangeListener
                Prefs.setTravelEnabled(act, checked)
                Scheduler.scheduleAll(act)
                toast(
                    if (checked) t(
                        "Mode voyage activé : objectif de pas réduit, " +
                            "série préservée, rappel de marche suspendu.",
                        "تم تفعيل وضع السفر: هدف خطوات مخفض، السلسلة " +
                            "محفوظة، تنبيه المشي موقوف."
                    ) else t(
                        "Mode voyage désactivé : retour à l'objectif normal.",
                        "تم تعطيل وضع السفر: عودة إلى الهدف العادي."
                    )
                )
                act.refreshAllPublic()
            }
        }
        travelSwitch = switch; box.addView(switch)
        note(
            box, "travelNote",
            t(
                "En déplacement, ton objectif de pas du jour baisse " +
                    "temporairement, sans casser ta série. Le rappel " +
                    "de marche est suspendu et l'objectif progressif " +
                    "mis en pause. Eau et heure d'arrêt continuent.",
                "أثناء التنقل، ينخفض هدف خطواتك مؤقتا دون كسر سلسلتك. " +
                    "يُوقف تنبيه المشي والهدف التدريجي. الماء ووقت " +
                    "التوقف يستمران."
            )
        )
        edit(box, "travelGoal",
            t("Objectif voyage en pas (ex. 4000)",
                "هدف السفر بالخطوات (مثلا 4000)"), decimal = false)
        button(box, t("Enregistrer l'objectif voyage",
            "حفظ هدف السفر")) {
            val v = edits["travelGoal"]?.text?.toString()?.toIntOrNull()
            if (v == null || v!in 500..20000) {
                toast(t("Objectif voyage : entre 500 et 20 000 pas.",
                    "هدف السفر: بين 500 و20,000 خطوة."))
                return@button
            }
            Prefs.setTravelGoal(act, v)
            toast(t("Objectif voyage : $v pas.",
                "هدف السفر: $v خطوة."))
            act.refreshAllPublic()
        }
        val r = row(box)
        rowButton(r, t("Date de début", "تاريخ البداية")) {
            pickDate(Prefs.travelStart(act)) { picked ->
                Prefs.setTravelDates(act, picked, Prefs.travelEnd(act))
                Scheduler.scheduleAll(act)
                act.refreshAllPublic()
            }
        }
        rowButton(r, t("Date de fin", "تاريخ النهاية")) {
            pickDate(Prefs.travelEnd(act)) { picked ->
                Prefs.setTravelDates(act, Prefs.travelStart(act), picked)
                Scheduler.scheduleAll(act)
                act.refreshAllPublic()
            }
        }
        button(box, t("Effacer les dates (voyage sans fin fixe)",
            "مسح التواريخ")) {
            Prefs.setTravelDates(act, "", "")
            Scheduler.scheduleAll(act)
            act.refreshAllPublic()
        }
        note(box, "travelStatus")
    }

    private fun pickDate(current: String, onPick: (String) -> Unit) {
        val cal = if (current.isNotEmpty()) Data25.parseDay(current)
        else Calendar.getInstance()
        DatePickerDialog(
            act,
            { _, y, m, d ->
                onPick("%04d-%02d-%02d".format(y, m + 1, d))
            },
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun refreshTravel() {
        travelUiUpdating = true
        travelSwitch?.isChecked = Prefs.travelEnabled(act)
        travelUiUpdating = false
        if (edits["travelGoal"]?.text.isNullOrEmpty()) {
            edits["travelGoal"]?.setText(Prefs.travelGoal(act).toString())
        }
        val start = Prefs.travelStart(act)
        val end = Prefs.travelEnd(act)
        texts["travelStatus"]?.text = when {
            Prefs.travelActive(act) -> t(
                "✈️ Voyage en cours : objectif du jour " +
                    "${Prefs.effectiveStepGoal(act)} pas au lieu de " +
                    "${Prefs.stepGoal(act)}." +
                    if (end.isNotEmpty()) " Fin prévue : $end." else "",
                "✈️ سفر جارٍ: هدف اليوم " +
                    "${Prefs.effectiveStepGoal(act)} خطوة بدل " +
                    "${Prefs.stepGoal(act)}."
            )
            Prefs.travelEnabled(act) -> t(
                "Mode voyage activé mais pas encore commencé" +
                    if (start.isNotEmpty()) " (début : $start)." else ".",
                "وضع السفر مفعّل لكنه لم يبدأ بعد."
            )
            else -> t(
                "Mode voyage désactivé. Objectif normal : " +
                    "${Prefs.stepGoal(act)} pas.",
                "وضع السفر معطّل. الهدف العادي: " +
                    "${Prefs.stepGoal(act)} خطوة."
            )
        }
    }

    // ---------- 13. Export Excel (CSV français) ----------
    private fun buildExcel(parent: LinearLayout) {
        val box = profileCard(parent, t("📊 Export Excel", "📊 تصدير Excel"))
        note(
            box, "excelNote",
            t(
                "Un fichier CSV pour Excel français (séparateur « ; », " +
                    "décimales avec virgule) : date, pas, objectif, " +
                    "eau, sommeil, poids, tour de taille, tension, " +
                    "glycémie, humeur. 90 derniers jours.",
                "ملف CSV لبرنامج Excel الفرنسي: التاريخ والخطوات " +
                    "والهدف والماء والنوم والوزن ومحيط الخصر والضغط " +
                    "وسكر الدم والمزاج. آخر 90 يوما."
            )
        )
        button(box, t("📊 Enregistrer le fichier Excel (CSV)",
            "📊 حفظ ملف Excel")) { act.launchCsvExport() }
        button(box, t("Partager le fichier Excel (CSV)",
            "مشاركة ملف Excel")) { shareCsv() }
    }

    /** CSV Excel français : BOM UTF-8, séparateur ;, décimales virgule. */
    fun buildCsv(): String {
        fun num(v: Double?): String =
            v?.let { "%.1f".format(it).replace('.', ',') }?: ""
        val sb = StringBuilder()
        sb.append("\uFEFF")
        sb.append(
            "Date;Pas;Objectif pas;Eau (verres);Sommeil (min);" +
                "Poids (kg);Tour de taille (cm);Tension sys;" +
                "Tension dia;Glycémie (mg/dL);Humeur (/5);Énergie (/5)\n"
        )
        val weights = Prefs.weightEntries(act).toMap()
        val waists = Prefs.waistEntries(act).toMap()
        val bps = Data23.listOf(act, "v23_bp")
           .groupBy { it.optString("d") }
        val glucoses = Data23.listOf(act, "v25_glucose")
           .groupBy { it.optString("d") }
        for (ago in 89 downTo 0) {
            val day = Prefs.dayKey(ago)
            val steps = Prefs.bestStepsForDay(act, day)
            val sleep = Data25.sleepMinutes(act, day)
            val bp = bps[day]?.lastOrNull()
            val glucose = glucoses[day]?.lastOrNull()
               ?.optDouble("mgdl")
            val mood = moodForDay(day)
            sb.append(day).append(';')
               .append(if (steps > 0) steps.toString() else "").append(';')
               .append(Prefs.effectiveStepGoal(act)).append(';')
               .append(Prefs.waterForDay(act, day)).append(';')
               .append(if (sleep > 0) sleep.toString() else "").append(';')
               .append(num(weights[day])).append(';')
               .append(num(waists[day])).append(';')
               .append(bp?.optInt("sys")?.toString()?: "").append(';')
               .append(bp?.optInt("dia")?.toString()?: "").append(';')
               .append(num(glucose)).append(';')
               .append(mood?.first?.toString()?: "").append(';')
               .append(mood?.second?.toString()?: "")
               .append('\n')
        }
        // v3.1.0 : section Défi doux 14 jours dans le même export.
        try {
            val defi = Data310.load(act)
            val days = Data310.days(defi)
            if (days.length() > 0 || Data310.history(defi).length() > 0) {
                sb.append("\nDéfi doux 14 jours\n")
                sb.append(
                    "Jour;Date;Statut;Effort (/10);Douleur;" +
                        "Squats;Pompes;Fentes par côté;Planche (s);" +
                        "Chaise mur (s);Marche (min);Note\n"
                )
                for (d in 1..14) {
                    val rec = days.optJSONObject(d.toString())
                        ?: continue
                    val actual = rec.optJSONArray("actual")
                    fun actAt(i: Int): String =
                        actual?.optInt(i)?.toString() ?: ""
                    val cleanNote = rec.optString("note")
                        .replace(';', ',').replace('\n', ' ')
                    sb.append(d).append(';')
                        .append(rec.optString("date")).append(';')
                        .append(rec.optString("status")).append(';')
                        .append(
                            if (rec.has("effort"))
                                rec.optInt("effort").toString() else ""
                        ).append(';')
                        .append(
                            if (rec.optBoolean("pain")) "oui" else ""
                        ).append(';')
                        .append(actAt(0)).append(';')
                        .append(actAt(1)).append(';')
                        .append(actAt(2)).append(';')
                        .append(actAt(3)).append(';')
                        .append(actAt(4)).append(';')
                        .append(
                            if (rec.has("walkMinutes"))
                                rec.optInt("walkMinutes").toString()
                            else ""
                        ).append(';')
                        .append(cleanNote).append('\n')
                }
            }
        } catch (e: Exception) {
            // Export principal déjà construit : la section défi
            // ne doit jamais faire échouer l'export entier.
        }
        return sb.toString()
    }

    private fun shareCsv() {
        try {
            val fileName = "sante-excel-${Prefs.todayKey()}.csv"
            val uri: Uri? = if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH,
                        "Download/Sante")
                }
                val u = act.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                )
                if (u!= null) {
                    act.contentResolver.openOutputStream(u)?.use {
                        it.write(buildCsv().toByteArray(Charsets.UTF_8))
                    }
                }
                u
            } else {
                val f = File(act.getExternalFilesDir(null), fileName)
                FileOutputStream(f).use {
                    it.write(buildCsv().toByteArray(Charsets.UTF_8))
                }
                Uri.fromFile(f)
            }
            if (uri == null) throw IllegalStateException("fichier")
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.startActivity(
                Intent.createChooser(
                    share, t("Envoyer le fichier Excel", "إرسال ملف Excel")
                )
            )
            toast(t(
                "Fichier Excel créé dans Téléchargements/Sante.",
                "تم إنشاء ملف Excel في التنزيلات/Sante."
            ))
        } catch (e: Exception) {
            toast(t("Export Excel impossible ici : ${e.message}",
                "تعذر تصدير Excel هنا: ${e.message}"))
        }
    }

    fun refresh() {
        val (score, lines) = dayScore(Prefs.todayKey())
        scoreBar?.progress = score
        texts["score"]?.text = t(
            "Score du jour : $score/100\n", "نتيجة اليوم: $score/100\n"
        ) + lines.joinToString("\n")
        texts["forecast"]?.text = forecastText()
        texts["habits"]?.text = habitsText()
        refreshProgressPhotos()
        refreshMeasures()
        refreshGlucose()
        refreshMood()
        refreshChallenges()
        refreshCalendar()
        refreshMilestones()
        refreshTravel()
    }
}
