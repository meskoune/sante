package com.amine.sante

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.text.InputType
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * v2.3 : journal des repas + heures + jeûne + protéines, séances de sport,
 * marches GPS, tension, médicaments, rapport médecin PDF, commande vocale,
 * mode Ramadan. Données locales en JSON dans les préférences (donc incluses
 * dans les sauvegardes), sauf les photos de repas (fichiers locaux réduits,
 * trop lourdes pour la sauvegarde) et la clé API (jamais sauvegardée).
 * Défis entre proches : explicitement exclus.
 */
object Data23 {
    private fun p(c: Context) = Prefs.prefs(c)

    fun array(c: Context, key: String): JSONArray = try {
        JSONArray(p(c).getString(key, "[]")?: "[]")
    } catch (e: Exception) { JSONArray() }

    fun saveArray(c: Context, key: String, arr: JSONArray) =
        p(c).edit().putString(key, arr.toString()).apply()

    fun obj(c: Context, key: String): JSONObject = try {
        JSONObject(p(c).getString(key, "{}")?: "{}")
    } catch (e: Exception) { JSONObject() }

    fun saveObj(c: Context, key: String, o: JSONObject) =
        p(c).edit().putString(key, o.toString()).apply()

    fun getInt(c: Context, key: String, def: Int) = p(c).getInt(key, def)
    fun putInt(c: Context, key: String, v: Int) = p(c).edit().putInt(key, v).apply()
    fun getBool(c: Context, key: String, def: Boolean) = p(c).getBoolean(key, def)
    fun putBool(c: Context, key: String, v: Boolean) =
        p(c).edit().putBoolean(key, v).apply()

    fun nowTime(): String =
        SimpleDateFormat("HH:mm", Locale.FRANCE).format(Calendar.getInstance().time)

    fun minutesOf(hhmm: String): Int {
        val parts = hhmm.split(":")
        return (parts.getOrNull(0)?.toIntOrNull()?: 0) * 60 +
            (parts.getOrNull(1)?.toIntOrNull()?: 0)
    }

    fun fmtMinutes(min: Int): String = "%02d:%02d".format(min / 60, min % 60)
    fun fmtDuration(min: Int): String =
        if (min >= 60) "${min / 60} h %02d".format(min % 60) else "$min min"

    // --- Repas ---
    fun meals(c: Context): MutableList<JSONObject> {
        val arr = array(c, "v23_meals")
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
           .toMutableList()
    }
    fun saveMeals(c: Context, list: List<JSONObject>) {
        val arr = JSONArray()
        list.takeLast(400).forEach { arr.put(it) }
        saveArray(c, "v23_meals", arr)
    }
    fun mealsForDay(c: Context, day: String) =
        meals(c).filter { it.optString("d") == day }
           .sortedBy { it.optString("t") }

    fun mealPhotoFile(c: Context, name: String): File =
        File(File(c.filesDir, "meals").apply { mkdirs() }, name)

    // --- Sport / marches / tension / médicaments ---
    fun listOf(c: Context, key: String): MutableList<JSONObject> {
        val arr = array(c, key)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
           .toMutableList()
    }
    fun saveList(c: Context, key: String, list: List<JSONObject>, cap: Int = 400) {
        val arr = JSONArray()
        list.takeLast(cap).forEach { arr.put(it) }
        saveArray(c, key, arr)
    }

    // --- Ramadan ---
    fun ramadan(c: Context) = getBool(c, "v23_ramadan", false)
    fun ftourMin(c: Context) = getInt(c, "v23_ftour_min", 19 * 60)
    fun suhurMin(c: Context) = getInt(c, "v23_suhur_min", 5 * 60)
}

/** Tracé schématique d'une marche GPS (pas de tuiles externes). */
class TrackView(context: Context) : View(context) {
    private var points: List<Pair<Double, Double>> = emptyList()
    private var lineColor = 0xFF0E9F6E.toInt()
    private var bgColor = 0xFFE8F7EE.toInt()

    fun setTrack(pts: List<Pair<Double, Double>>, p: Palette) {
        points = pts; lineColor = p.accent; bgColor = p.field; invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.62f).toInt().coerceAtLeast(120))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 28f, 28f, bg)
        if (points.size < 2) return
        val lats = points.map { it.first }; val lons = points.map { it.second }
        val minLat = lats.min(); val maxLat = lats.max()
        val minLon = lons.min(); val maxLon = lons.max()
        val pad = 36f
        fun x(lon: Double): Float {
            val span = max(maxLon - minLon, 0.00001)
            return pad + ((lon - minLon) / span).toFloat() * (width - 2 * pad)
        }
        fun y(lat: Double): Float {
            val span = max(maxLat - minLat, 0.00001)
            return height - pad - ((lat - minLat) / span).toFloat() * (height - 2 * pad)
        }
        val path = Path()
        points.forEachIndexed { i, pt ->
            if (i == 0) path.moveTo(x(pt.second), y(pt.first))
            else path.lineTo(x(pt.second), y(pt.first))
        }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor; style = Paint.Style.STROKE; strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(path, line)
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lineColor }
        canvas.drawCircle(x(points.first().second), y(points.first().first), 11f, dot)
        canvas.drawCircle(x(points.last().second), y(points.last().first), 11f, dot)
    }
}

class Extras23(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    // Références d'affichage remplies à la construction.
    private val texts = mutableMapOf<String, TextView>()
    private val edits = mutableMapOf<String, EditText>()
    private var proteinBar: ProgressBar? = null
    private var mealPhotoPreview: ImageView? = null
    private var trackView: TrackView? = null
    private var ramadanSwitch: Switch? = null
    private var sportBox: LinearLayout? = null
    private var gpsBox: LinearLayout? = null

    /** v2.9.5 : depuis « Comment je me sens? ». */
    fun focusSportCard() = act.showActivityCard(sportBox)
    fun focusGpsCard() = act.showActivityCard(gpsBox)

    private var pendingMealPhoto: String = ""
    private var mealType = "dejeuner"
    private var sportType = "marche"
    private var reportDays = 30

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

    private fun note(parent: LinearLayout, key: String, initial: String = ""): TextView {
        val tv = TextView(act).apply {
            text = initial; textSize = 15f
            setTextColor(AppTheme.current(act).soft)
            setPadding(0, dp(6), 0, dp(6))
        }
        texts[key] = tv; parent.addView(tv); return tv
    }

    private fun edit(
        parent: LinearLayout, key: String, hint: String, numeric: Boolean = false,
        decimal: Boolean = false
    ): EditText {
        val e = EditText(act).apply {
            this.hint = hint; textSize = 16f
            inputType = when {
                decimal -> InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL
                numeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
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

    private fun pickTime(initialMin: Int, onPick: (Int) -> Unit) {
        TimePickerDialog(
            act, { _, h, m -> onPick(h * 60 + m) },
            initialMin / 60, initialMin % 60, true
        ).show()
    }

    fun build() {
        val activityBox = act.findViewById<LinearLayout>(R.id.extras23)?: return
        val profileBox = act.findViewById<LinearLayout>(R.id.extras23Profile)
           ?: return
        buildVoice(activityBox)
        buildMeals(activityBox)
        buildSport(activityBox)
        buildGps(activityBox)
        buildBloodPressure(activityBox)
        buildMeds(activityBox)
        buildReport(activityBox)
        buildRamadan(profileBox)
        refresh()
    }

    // ---------- 9. Commande vocale ----------
    private fun buildVoice(parent: LinearLayout) {
        val box = card(parent, t("🎙️ Commande vocale", "🎙️ الأمر الصوتي"))
        note(
            box, "voiceNote",
            t(
                "Touche le bouton et dis par exemple : « j'ai bu un verre », " +
                    "« mon poids est 124 », « j'ai mangé ». " +
                    "Je te demande toujours confirmation avant d'enregistrer.",
                "اضغط الزر وقل مثلا: «شربت كأس ماء»، «وزني 124»، «أكلت». " +
                    "أطلب منك التأكيد دائما قبل التسجيل."
            )
        )
        button(box, t("🎙️ Parler", "🎙️ تحدث")) { startVoice() }
        note(box, "voiceStatus")
    }

    fun voiceIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                if (I18n.isArabic(act)) "ar-MA" else "fr-FR"
            )
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                t("Dis ta commande", "قل أمرك")
            )
        }

    private fun startVoice() {
        try {
            act.launchVoice()
        } catch (e: Exception) {
            toast(
                t(
                    "Reconnaissance vocale indisponible sur ce téléphone.",
                    "التعرف على الصوت غير متاح على هذا الهاتف."
                )
            )
        }
    }

    fun onVoiceResult(spoken: String) {
        val s = spoken.lowercase(Locale.ROOT)
        texts["voiceStatus"]?.text =
            t("J'ai entendu : « $spoken »", "سمعت: «$spoken»")
        val number = Regex("(\\d+(?:[.,]\\d+)?)").find(s)
           ?.value?.replace(',', '.')?.toDoubleOrNull()
        when {
            listOf("verre", "eau", "bu", "كأس", "ماء", "شربت").any { s.contains(it) } ->
                confirm(
                    t("Ajouter un verre d'eau?", "إضافة كأس ماء؟")
                ) {
                    val total = Prefs.addWater(act, 1)
                    StepsWidgetProvider.updateAll(act)
                    toast(t("Verre enregistré. Total : $total.", "تم تسجيل الكأس. المجموع: $total."))
                    act.refreshAllPublic()
                }
            (s.contains("poids") || s.contains("وزن") || s.contains("كيلو")) &&
                number!= null && number in 40.0..300.0 ->
                confirm(
                    t("Enregistrer ton poids : $number kg?", "تسجيل وزنك: $number كلغ؟")
                ) {
                    Prefs.addWeight(act, number)
                    toast(t("Poids enregistré : $number kg.", "تم تسجيل الوزن: $number كلغ."))
                    act.refreshAllPublic()
                }
            listOf("mangé", "mange", "repas", "أكلت", "وجبة").any { s.contains(it) } ->
                confirm(
                    t("Enregistrer un repas maintenant?", "تسجيل وجبة الآن؟")
                ) {
                    addMeal(mealTypeForNow(), spoken, 0)
                    toast(t("Repas enregistré.", "تم تسجيل الوجبة."))
                    refresh()
                }
            else -> toast(
                t(
                    "Je n'ai pas compris la commande. Essaie : « j'ai bu un verre », " +
                        "« mon poids est 124 » ou « j'ai mangé ».",
                    "لم أفهم الأمر. جرّب: «شربت كأس ماء» أو «وزني 124» أو «أكلت»."
                )
            )
        }
    }

    private fun confirm(message: String, action: () -> Unit) {
        AlertDialog.Builder(act)
           .setMessage(message)
           .setPositiveButton(t("Oui", "نعم")) { _, _ -> action() }
           .setNegativeButton(t("Non", "لا"), null)
           .show()
    }

    private fun mealTypeForNow(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h < 11 -> "petit-dejeuner"
            h < 17 -> "dejeuner"
            else -> "diner"
        }
    }

    private fun mealTypeLabel(type: String): String = when (type) {
        "petit-dejeuner" -> t("Petit-déjeuner", "الفطور")
        "diner" -> t("Dîner", "العشاء")
        "collation" -> t("Collation", "وجبة خفيفة")
        else -> t("Déjeuner", "الغداء")
    }

    // ---------- 1+2+3. Repas, heures, jeûne, protéines ----------
    private fun buildMeals(parent: LinearLayout) {
        val box = card(parent, t("🍽️ Journal des repas", "🍽️ يوميات الوجبات"))
        note(box, "mealSummary")
        val typeRow = row(box)
        rowButton(typeRow, t("Petit-déj.", "الفطور")) {
            mealType = "petit-dejeuner"; refresh()
        }
        rowButton(typeRow, t("Déjeuner", "الغداء")) {
            mealType = "dejeuner"; refresh()
        }
        rowButton(typeRow, t("Dîner", "العشاء")) {
            mealType = "diner"; refresh()
        }
        rowButton(typeRow, t("Collation", "خفيفة")) {
            mealType = "collation"; refresh()
        }
        edit(
            box, "mealDesc",
            t("Qu'as-tu mangé? (ex. : salade, poulet, riz)",
                "ماذا أكلت؟ (مثلا: سلطة، دجاج، أرز)")
        )
        edit(
            box, "mealProtein",
            t("Protéines estimées en grammes (optionnel)",
                "البروتينات التقديرية بالغرام (اختياري)"),
            numeric = true
        )
        // v2.9.6 : calories, glucides et graisses estimés (optionnels).
        edit(
            box, "mealKcal",
            t("Calories estimées en kcal (optionnel)",
                "السعرات التقديرية (اختياري)"),
            numeric = true
        )
        edit(
            box, "mealCarbs",
            t("Glucides estimés en grammes (optionnel)",
                "الكربوهيدرات التقديرية بالغرام (اختياري)"),
            numeric = true
        )
        edit(
            box, "mealFat",
            t("Graisses estimées en grammes (optionnel)",
                "الدهون التقديرية بالغرام (اختياري)"),
            numeric = true
        )
        val photoRow = row(box)
        rowButton(photoRow, t("📷 Photo galerie", "📷 صورة من المعرض")) {
            act.launchMealPhoto()
        }
        rowButton(photoRow, t("📸 Appareil photo", "📸 الكاميرا")) {
            act.launchMealCamera()
        }
        mealPhotoPreview = ImageView(act).apply {
            layoutParams = LinearLayout.LayoutParams(dp(140), dp(140))
               .apply { topMargin = dp(8) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        box.addView(mealPhotoPreview)
        button(box, t("🍽️ Je mange maintenant", "🍽️ آكل الآن")) {
            val desc = edits["mealDesc"]?.text?.toString()?.trim().orEmpty()
            val protein = edits["mealProtein"]?.text?.toString()
               ?.toIntOrNull()?: 0
            val kcal = edits["mealKcal"]?.text?.toString()
               ?.toIntOrNull()?: 0
            val carbs = edits["mealCarbs"]?.text?.toString()
               ?.toIntOrNull()?: 0
            val fat = edits["mealFat"]?.text?.toString()
               ?.toIntOrNull()?: 0
            addMeal(mealType, desc, protein, kcal, carbs, fat)
            edits["mealDesc"]?.setText("")
            edits["mealProtein"]?.setText("")
            edits["mealKcal"]?.setText("")
            edits["mealCarbs"]?.setText("")
            edits["mealFat"]?.setText("")
            pendingMealPhoto = ""
            mealPhotoPreview?.visibility = View.GONE
            toast(t("Repas enregistré.", "تم تسجيل الوجبة."))
            refresh()
        }
        button(box, t("🤖 Analyser mon dernier repas (Coach IA)",
            "🤖 تحليل وجبتي الأخيرة (المدرب)")) { analyzeLastMeal() }
        note(box, "mealAnalysis")
        note(box, "mealHistory")

        // Heures de repas habituelles + jeûne.
        note(box, "mealTimesTitle", t("Heures de repas habituelles :",
            "أوقات الوجبات المعتادة:"))
        val timesRow = row(box)
        rowButton(timesRow, t("Petit-déj.", "الفطور")) {
            pickTime(Data23.getInt(act, "v23_t_breakfast", 8 * 60)) {
                Data23.putInt(act, "v23_t_breakfast", it); refresh()
            }
        }
        rowButton(timesRow, t("Déjeuner", "الغداء")) {
            pickTime(Data23.getInt(act, "v23_t_lunch", 13 * 60)) {
                Data23.putInt(act, "v23_t_lunch", it); refresh()
            }
        }
        rowButton(timesRow, t("Dîner", "العشاء")) {
            pickTime(Data23.getInt(act, "v23_t_dinner", 20 * 60)) {
                Data23.putInt(act, "v23_t_dinner", it); refresh()
            }
        }
        note(box, "fasting")

        // Protéines.
        note(box, "proteinTitle", t("Objectif protéines du jour :",
            "هدف البروتينات اليومي:"))
        proteinBar = ProgressBar(
            act, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(18)
            ).apply { topMargin = dp(4) }
        }
        box.addView(proteinBar)
        note(box, "proteinStatus")
        val protRow = row(box)
        val protEdit = EditText(act).apply {
            hint = t("Objectif protéines en g", "هدف البروتينات بالغرام")
            inputType = InputType.TYPE_CLASS_NUMBER
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
        }
        edits["proteinGoal"] = protEdit
        protRow.addView(protEdit)
        rowButton(protRow, t("Fixer l'objectif", "تحديد الهدف")) {
            val v = protEdit.text.toString().toIntOrNull()
            if (v!= null && v in 20..400) {
                Data23.putInt(act, "v23_protein_goal", v)
                protEdit.setText(""); refresh()
            } else toast(t("Objectif entre 20 et 400 g.", "الهدف بين 20 و400 غرام."))
        }
        val quickRow = row(box)
        listOf(10, 20, 30).forEach { grams ->
            rowButton(quickRow, "+$grams g") {
                val key = "v23_protein_${Prefs.todayKey()}"
                Data23.putInt(act, key, Data23.getInt(act, key, 0) + grams)
                refresh()
            }
        }
    }

    private fun addMeal(
        type: String, desc: String, protein: Int,
        kcal: Int = 0, carbs: Int = 0, fat: Int = 0
    ) {
        val list = Data23.meals(act)
        list.add(
            JSONObject()
               .put("d", Prefs.todayKey())
               .put("t", Data23.nowTime())
               .put("type", type)
               .put("desc", desc)
               .put("protein", protein)
               .put("kcal", kcal)
               .put("carbs", carbs)
               .put("fat", fat)
               .put("photo", pendingMealPhoto)
        )
        Data23.saveMeals(act, list)
    }

    /** v2.6 raccourci « Je mange » : focus sur la description du repas. */
    fun focusMealInput() {
        edits["mealDesc"]?.requestFocus()
    }

    fun onMealPhotoUri(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            act.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            while (bounds.outWidth / sample > 900 || bounds.outHeight / sample > 900) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = act.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }?: throw IllegalStateException("image")
            saveMealBitmap(bmp)
        } catch (e: Exception) {
            toast(t("Photo illisible.", "تعذرت قراءة الصورة."))
        }
    }

    fun onMealPhotoBitmap(bmp: Bitmap?) {
        if (bmp == null) return
        try { saveMealBitmap(bmp) } catch (e: Exception) {
            toast(t("Photo illisible.", "تعذرت قراءة الصورة."))
        }
    }

    private fun saveMealBitmap(bmp: Bitmap) {
        val name = "meal_${System.currentTimeMillis()}.jpg"
        FileOutputStream(Data23.mealPhotoFile(act, name)).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        }
        pendingMealPhoto = name
        mealPhotoPreview?.apply {
            setImageBitmap(bmp); visibility = View.VISIBLE
        }
        toast(
            t(
                "Photo du repas ajoutée. Elle reste dans ton téléphone " +
                    "(pas dans les sauvegardes, pour ne pas les alourdir).",
                "تمت إضافة صورة الوجبة. تبقى في هاتفك (ليست في النسخ الاحتياطية)."
            )
        )
    }

    private fun analyzeLastMeal() {
        val last = Data23.meals(act).maxByOrNull {
            it.optString("d") + it.optString("t")
        }
        if (last == null) {
            toast(t("Enregistre d'abord un repas.", "سجّل وجبة أولا."))
            return
        }
        if (!AiCoach.hasApiKey(act)) {
            toast(
                t(
                    "Ajoute d'abord ta clé API dans la carte Coach IA.",
                    "أضف أولا مفتاح API في بطاقة المدرب الذكي."
                )
            )
            return
        }
        val provider = AiCoach.provider(act)
        val photoName = last.optString("photo")
        val photoFile = if (photoName.isNotBlank())
            Data23.mealPhotoFile(act, photoName) else null
        // Photo envoyée seulement aux fournisseurs qui la lisent proprement
        // avec le modèle par défaut ; NVIDIA/Meta : description seule, dit honnêtement.
        val sendPhoto = photoFile?.exists() == true &&
            provider!= "nvidia" && provider!= "meta"
        val imageB64 = if (sendPhoto) try {
            Base64.encodeToString(photoFile!!.readBytes(), Base64.NO_WRAP)
        } catch (e: Exception) { null } else null
        val desc = last.optString("desc").ifBlank {
            t("(sans description)", "(بدون وصف)")
        }
        val startW = Prefs.startWeightKg(act)
        val targetW = Prefs.targetWeightKg(act)
        val goalFr = if (startW != null && targetW != null)
            "Analyse ce repas pour mon objectif de passer de " +
                "${ProfileLogic.formatKg(startW)} kg à " +
                "${ProfileLogic.formatKg(targetW)} kg : "
        else "Analyse ce repas pour mon objectif santé : "
        val goalAr = if (startW != null && targetW != null)
            "حلّل هذه الوجبة لهدفي من ${ProfileLogic.formatKg(startW)} " +
                "إلى ${ProfileLogic.formatKg(targetW)} كلغ: "
        else "حلّل هذه الوجبة لهدفي الصحي: "
        val question = t(
            goalFr +
                "${mealTypeLabel(last.optString("type"))} à ${last.optString("t")} : " +
                "$desc. Estime calories et protéines, dis ce qui est bien et " +
                "une seule amélioration simple pour la prochaine fois.",
            goalAr +
                "${mealTypeLabel(last.optString("type"))} على الساعة ${last.optString("t")}: " +
                "$desc. قدّر السعرات والبروتينات، قل ما هو جيد وتحسينا واحدا بسيطا."
        )
        texts["mealAnalysis"]?.text = t(
            "Analyse en cours…" + if (imageB64!= null) " (photo envoyée au Coach)"
            else if (photoFile?.exists() == true)
                " (description seule : ce fournisseur ne lit pas la photo ici)"
            else "",
            "التحليل جارٍ…" + if (imageB64!= null) " (أُرسلت الصورة إلى المدرب)"
            else if (photoFile?.exists() == true)
                " (الوصف فقط: هذا المزوّد لا يقرأ الصورة هنا)" else ""
        )
        CoroutineScope(Dispatchers.Main).launch {
            val result = AiCoach.ask(
                act, question, healthSummary = null,
                arabic = I18n.isArabic(act), imageBase64 = imageB64
            )
            texts["mealAnalysis"]?.text = when (result) {
                is AiCoach.Result.Ok -> "🤖 " + result.text
                is AiCoach.Result.Error -> t(
                    "Analyse impossible (${result.kind} ${result.httpCode}). " +
                        result.detail.take(200),
                    "تعذر التحليل (${result.kind} ${result.httpCode}). " +
                        result.detail.take(200)
                )
            }
        }
    }

    // ---------- 4. Séances de sport ----------
    private fun buildSport(parent: LinearLayout) {
        val box = card(parent, t("🏃 Séances de sport", "🏃 حصص الرياضة"))
        sportBox = box
        note(box, "sportSummary")
        val typeRow = row(box)
        listOf(
            "marche" to t("Marche", "المشي"),
            "velo" to t("Vélo", "الدراجة"),
            "muscu" to t("Musculation", "كمال الأجسام"),
            "autre" to t("Autre", "أخرى")
        ).forEach { (key, label) ->
            rowButton(typeRow, label) { sportType = key; refresh() }
        }
        edit(box, "sportMinutes", t("Durée en minutes (ex. 45)",
            "المدة بالدقائق (مثلا 45)"), numeric = true)
        button(box, t("Enregistrer la séance", "تسجيل الحصة")) {
            val min = edits["sportMinutes"]?.text?.toString()?.toIntOrNull()
            if (min == null || min!in 1..600) {
                toast(t("Durée entre 1 et 600 minutes.", "المدة بين 1 و600 دقيقة."))
                return@button
            }
            val weight = Prefs.weightEntries(act).lastOrNull()?.second
                ?: Prefs.startWeightKg(act)
            val perMin = when (sportType) {
                "velo" -> 0.11; "muscu" -> 0.08; "marche" -> 0.06; else -> 0.08
            }
            val kcal = if (weight != null)
                (weight * perMin * min).toInt() else 0
            val list = Data23.listOf(act, "v23_sport")
            list.add(
                JSONObject().put("d", Prefs.todayKey()).put("type", sportType)
                   .put("min", min).put("kcal", kcal)
            )
            Data23.saveList(act, "v23_sport", list)
            edits["sportMinutes"]?.setText("")
            toast(t("Séance enregistrée : $min min, environ $kcal kcal (estimation).",
                "تم تسجيل الحصة: $min دقيقة، حوالي $kcal سعرة (تقدير)."))
            refresh()
        }
        note(box, "sportHistory")
    }

    private fun sportLabel(type: String): String = when (type) {
        "velo" -> t("Vélo", "الدراجة")
        "muscu" -> t("Musculation", "كمال الأجسام")
        "autre" -> t("Autre", "أخرى")
        else -> t("Marche", "المشي")
    }

    // ---------- 5. Marches GPS ----------
    private var gpsManager: LocationManager? = null
    private var gpsListener: LocationListener? = null
    private var gpsPoints = mutableListOf<Pair<Double, Double>>()
    private var gpsDistanceM = 0.0
    private var gpsStartAt = 0L
    private val gpsHandler = Handler(Looper.getMainLooper())
    private val gpsTicker = object : Runnable {
        override fun run() {
            if (gpsListener!= null) {
                refreshGpsStatus()
                gpsHandler.postDelayed(this, 5000)
            }
        }
    }

    private fun buildGps(parent: LinearLayout) {
        val box = card(parent, t("🗺️ Mes marches GPS", "🗺️ مشياتي GPS"))
        gpsBox = box
        note(
            box, "gpsNote",
            t(
                "Enregistre ta promenade : distance, durée, vitesse et tracé. " +
                    "La localisation n'est demandée qu'au démarrage et tout " +
                    "reste dans ton téléphone. Tracé schématique, sans carte externe.",
                "سجّل نزهتك: المسافة والمدة والسرعة والمسار. يُطلب الموقع عند " +
                    "البدء فقط وكل شيء يبقى في هاتفك. مسار تخطيطي بدون خريطة خارجية."
            )
        )
        trackView = TrackView(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        box.addView(trackView)
        note(box, "gpsStatus")
        val r = row(box)
        rowButton(r, t("▶️ Démarrer", "▶️ بدء")) { startGps() }
        rowButton(r, t("⏹️ Arrêter et enregistrer", "⏹️ إيقاف وتسجيل")) { stopGps() }
        note(box, "gpsHistory")
    }

    private fun startGps() {
        if (gpsListener!= null) {
            toast(t("Une marche est déjà en cours.", "هناك مشية جارية."))
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            act, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            gpsPendingPermission = true
            act.launchLocationPermission()
            return
        }
        beginGps()
    }

    private var gpsPendingPermission = false

    fun onLocationPermission(granted: Boolean) {
        if (!gpsPendingPermission) return
        gpsPendingPermission = false
        if (granted) beginGps() else toast(
            t(
                "Localisation refusée : la marche GPS ne peut pas démarrer. " +
                    "Tu peux l'autoriser dans les réglages Android de l'app.",
                "تم رفض الموقع: لا يمكن بدء المشية. يمكنك السماح في إعدادات أندرويد."
            )
        )
    }

    private fun beginGps() {
        val lm = act.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
        if (lm == null) {
            toast(t("GPS indisponible sur ce téléphone.", "GPS غير متاح."))
            return
        }
        gpsManager = lm
        gpsPoints = mutableListOf()
        gpsDistanceM = 0.0
        gpsStartAt = System.currentTimeMillis()
        var last: Location? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                if (loc.accuracy > 40f) return
                val prev = last
                if (prev!= null) {
                    val d = prev.distanceTo(loc).toDouble()
                    if (d < 3.0) return
                    gpsDistanceM += d
                }
                last = loc
                if (gpsPoints.size < 800) {
                    gpsPoints.add(loc.latitude to loc.longitude)
                }
                trackView?.setTrack(gpsPoints, AppTheme.current(act))
                refreshGpsStatus()
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("deprecated")
            override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        }
        gpsListener = listener
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 4000L, 5f, listener
                )
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER, 6000L, 10f, listener
                )
            }
        } catch (e: SecurityException) {
            gpsListener = null
            toast(t("Localisation non autorisée.", "الموقع غير مسموح."))
            return
        }
        gpsHandler.post(gpsTicker)
        refreshGpsStatus()
        toast(t("Marche GPS démarrée. Bonne promenade!",
            "بدأت المشية. نزهة سعيدة!"))
    }

    private fun gpsElapsedMin(): Long =
        if (gpsStartAt == 0L) 0
        else (System.currentTimeMillis() - gpsStartAt) / 60000

    private fun refreshGpsStatus() {
        val min = gpsElapsedMin()
        val km = gpsDistanceM / 1000.0
        val speed = if (min > 0) km / (min / 60.0) else 0.0
        texts["gpsStatus"]?.text = if (gpsListener!= null) t(
            "🚶 Marche en cours : %.2f km, %d min, %.1f km/h de moyenne."
               .format(km, min, speed),
            "🚶 المشية جارية: %.2f كم، %d دقيقة، %.1f كم/ساعة.".format(km, min, speed)
        ) else texts["gpsStatus"]?.text
    }

    private fun stopGps() {
        val listener = gpsListener
        if (listener == null) {
            toast(t("Aucune marche en cours.", "لا توجد مشية جارية."))
            return
        }
        gpsManager?.removeUpdates(listener)
        gpsListener = null
        gpsHandler.removeCallbacks(gpsTicker)
        val min = max(gpsElapsedMin(), 1)
        val km = gpsDistanceM / 1000.0
        val speed = km / (min / 60.0)
        val pointsStr = gpsPoints.joinToString(";") {
            "%.6f,%.6f".format(Locale.US, it.first, it.second)
        }
        val list = Data23.listOf(act, "v23_walks")
        list.add(
            JSONObject().put("d", Prefs.todayKey()).put("t", Data23.nowTime())
               .put("min", min).put("distM", gpsDistanceM.toInt())
               .put("speed", (speed * 10).toInt() / 10.0)
               .put("points", pointsStr)
        )
        Data23.saveList(act, "v23_walks", list, cap = 120)
        texts["gpsStatus"]?.text = t(
            "✅ Marche enregistrée : %.2f km en %d min (%.1f km/h).".format(km, min, speed),
            "✅ تم تسجيل المشية: %.2f كم في %d دقيقة (%.1f كم/ساعة).".format(km, min, speed)
        )
        refresh()
    }

    // ---------- 6. Tension artérielle ----------
    private fun buildBloodPressure(parent: LinearLayout) {
        val box = card(parent, t("🩺 Tension artérielle", "🩺 ضغط الدم"))
        note(
            box, "bpNote",
            t(
                "Note tes mesures de tensiomètre, ou synchronise les données santé du téléphone " +
                    "si ton appareil y écrit la tension. L'app affiche les " +
                    "chiffres sans les interpréter : ton médecin reste la référence.",
                "سجّل قياسات جهاز الضغط، أو زامن بيانات صحة الهاتف إذا كان جهازك " +
                    "يكتب فيها الضغط. التطبيق يعرض الأرقام دون تفسير: طبيبك هو المرجع."
            )
        )
        val r = row(box)
        listOf(
            "bpSys" to t("Systolique", "الانقباضي"),
            "bpDia" to t("Diastolique", "الانبساطي"),
            "bpPulse" to t("Pouls", "النبض")
        ).forEach { (key, hint) ->
            val e = EditText(act).apply {
                this.hint = hint
                inputType = InputType.TYPE_CLASS_NUMBER
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginEnd = dp(6); topMargin = dp(8) }
            }
            edits[key] = e; r.addView(e)
        }
        button(box, t("Enregistrer la mesure", "تسجيل القياس")) {
            val sys = edits["bpSys"]?.text?.toString()?.toIntOrNull()
            val dia = edits["bpDia"]?.text?.toString()?.toIntOrNull()
            val pulse = edits["bpPulse"]?.text?.toString()?.toIntOrNull()?: 0
            if (sys == null || dia == null || sys!in 60..260 || dia!in 30..180) {
                toast(t("Vérifie les chiffres (ex. 120 / 80).",
                    "تحقق من الأرقام (مثلا 120 / 80)."))
                return@button
            }
            addBp(sys, dia, pulse, "manuel")
            listOf("bpSys", "bpDia", "bpPulse").forEach {
                edits[it]?.setText("")
            }
            toast(t("Mesure enregistrée : $sys/$dia.", "تم تسجيل القياس: $sys/$dia."))
            refresh()
        }
        button(box, t("Synchroniser la tension (données santé)",
            "مزامنة الضغط (بيانات صحة الهاتف)")) { act.requestBpSync() }
        val chart = WeightChartView(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(150)
            ).apply { topMargin = dp(8) }
            emptyLabel = t("Aucune mesure pour le moment.", "لا قياس بعد.")
        }
        bpChart = chart
        box.addView(chart)
        note(box, "bpHistory")
    }

    private var bpChart: WeightChartView? = null

    private fun addBp(sys: Int, dia: Int, pulse: Int, src: String,
                      date: String = Prefs.todayKey(), time: String = Data23.nowTime()) {
        val list = Data23.listOf(act, "v23_bp")
        list.add(
            JSONObject().put("d", date).put("t", time).put("sys", sys)
               .put("dia", dia).put("pulse", pulse).put("src", src)
        )
        Data23.saveList(act, "v23_bp", list)
    }

    fun syncBpFromHealthConnect() {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                if (!HealthSteps.isAvailable(act)) {
                    toast(t("Données santé du téléphone indisponibles.", "بيانات صحة الهاتف غير متاحة."))
                    return@launch
                }
                val granted = withContext(Dispatchers.IO) {
                    HealthSteps.hasBpPermission(act)
                }
                if (!granted) {
                    toast(
                        t(
                            "Autorise la lecture de la tension dans les données santé du téléphone, " +
                                "puis touche à nouveau le bouton.",
                            "اسمح بقراءة ضغط الدم في بيانات صحة الهاتف ثم اضغط مجددا."
                        )
                    )
                    return@launch
                }
                val rows = withContext(Dispatchers.IO) {
                    HealthSteps.bloodPressureLast90Days(act)
                }
                val existing = Data23.listOf(act, "v23_bp")
                   .map { "${it.optString("d")}|${it.optString("t")}|${it.optInt("sys")}" }
                   .toSet()
                var added = 0
                for (row in rows) {
                    val key = "${row.date}|${row.time}|${row.sys}"
                    if (key!in existing) {
                        addBp(row.sys, row.dia, row.pulse, "sante-connect",
                            row.date, row.time)
                        added++
                    }
                }
                toast(
                    if (added > 0) t("$added mesure(s) de tension importée(s).",
                        "تم استيراد $added قياس ضغط.")
                    else t("Aucune nouvelle mesure de tension dans les données santé du téléphone.",
                        "لا قياس ضغط جديد في بيانات صحة الهاتف.")
                )
                refresh()
            } catch (e: Exception) {
                toast(t("Lecture des données santé impossible : ${e.message}",
                    "تعذرت قراءة بيانات صحة الهاتف: ${e.message}"))
            }
        }
    }

    // ---------- 7. Médicaments et vitamines ----------
    private fun buildMeds(parent: LinearLayout) {
        val box = card(parent, t("💊 Médicaments et vitamines",
            "💊 الأدوية والفيتامينات"))
        note(
            box, "medNote",
            t(
                "Ajoute chaque médicament ou vitamine avec ses heures " +
                    "(ex. : 08:00,20:00). Tu recevras un rappel à chaque heure, " +
                    "et tu toucheras « Pris » ici.",
                "أضف كل دواء أو فيتامين مع أوقاته (مثلا: 08:00,20:00). " +
                    "ستصلك تنبيهات، واضغط «أخذته» هنا."
            )
        )
        edit(box, "medName", t("Nom (ex. : Vitamine D)", "الاسم (مثلا: فيتامين د)"))
        edit(box, "medTimes", t("Heures (ex. : 08:00,20:00)",
            "الأوقات (مثلا: 08:00,20:00)"))
        button(box, t("Ajouter", "إضافة")) {
            val name = edits["medName"]?.text?.toString()?.trim().orEmpty()
            val timesRaw = edits["medTimes"]?.text?.toString()?.trim().orEmpty()
            val times = timesRaw.split(",", ";", " ")
               .map { it.trim() }
               .filter { Regex("^\\d{1,2}:\\d{2}$").matches(it) }
               .map {
                    val p = it.split(":")
                    "%02d:%02d".format(p[0].toInt(), p[1].toInt())
                }
            if (name.isBlank() || times.isEmpty()) {
                toast(t("Nom et au moins une heure au format 08:00.",
                    "الاسم ووقت واحد على الأقل بصيغة 08:00."))
                return@button
            }
            val list = Data23.listOf(act, "v23_meds")
            list.removeAll { it.optString("name").equals(name, true) }
            list.add(JSONObject().put("name", name)
               .put("times", times.joinToString(",")))
            Data23.saveList(act, "v23_meds", list, cap = 60)
            edits["medName"]?.setText(""); edits["medTimes"]?.setText("")
            Scheduler.scheduleAll(act)
            toast(t("« $name » ajouté, rappels activés.",
                "تمت إضافة «$name»، التنبيهات مفعّلة."))
            refresh()
        }
        note(box, "medToday")
        val r = row(box)
        rowButton(r, t("✔️ Tout pris aujourd'hui", "✔️ أخذت الكل اليوم")) {
            markAllMedsTaken()
        }
        rowButton(r, t("🗑️ Supprimer un médicament", "🗑️ حذف دواء")) {
            deleteMedDialog()
        }
        note(box, "medHistory")
    }

    private fun medsTakenToday(c: Context = act): MutableSet<String> {
        val taken = Data23.obj(c, "v23_med_taken")
        val arr = taken.optJSONArray(Prefs.todayKey())?: JSONArray()
        return (0 until arr.length()).map { arr.optString(it) }.toMutableSet()
    }

    private fun markAllMedsTaken() {
        val taken = medsTakenToday()
        for (med in Data23.listOf(act, "v23_meds")) {
            for (time in med.optString("times").split(",")) {
                taken.add("${med.optString("name")}|$time")
            }
        }
        saveMedsTaken(taken)
        toast(t("Bravo, tout est noté comme pris aujourd'hui.",
            "أحسنت، كل شيء مسجل كمأخوذ اليوم."))
        refresh()
    }

    private fun saveMedsTaken(taken: Set<String>) {
        val obj = Data23.obj(act, "v23_med_taken")
        val arr = JSONArray()
        taken.forEach { arr.put(it) }
        obj.put(Prefs.todayKey(), arr)
        // Garder 90 jours d'observance.
        val cutoff = Prefs.dayKey(90)
        val keys = obj.keys().asSequence().toList()
        keys.filter { it < cutoff }.forEach { obj.remove(it) }
        Data23.saveObj(act, "v23_med_taken", obj)
    }

    private fun deleteMedDialog() {
        val meds = Data23.listOf(act, "v23_meds")
        if (meds.isEmpty()) {
            toast(t("Aucun médicament enregistré.", "لا دواء مسجل."))
            return
        }
        val names = meds.map { it.optString("name") }.toTypedArray()
        AlertDialog.Builder(act)
           .setTitle(t("Supprimer lequel?", "حذف أي واحد؟"))
           .setItems(names) { _, which ->
                meds.removeAt(which)
                Data23.saveList(act, "v23_meds", meds, cap = 60)
                Scheduler.scheduleAll(act)
                refresh()
            }
           .setNegativeButton(t("Annuler", "إلغاء"), null)
           .show()
    }

    // ---------- 8. Rapport pour le médecin (PDF) ----------
    private fun buildReport(parent: LinearLayout) {
        val box = card(parent, t("🩺 Rapport pour le médecin",
            "🩺 تقرير للطبيب"))
        note(
            box, "reportNote",
            t(
                "Un résumé propre en PDF : poids, pas, sommeil, tension, " +
                    "tour de taille. Choisis la période, puis envoie-le ou " +
                    "montre-le à ton médecin.",
                "ملخص نظيف PDF: الوزن والخطوات والنوم والضغط ومحيط الخصر. " +
                    "اختر الفترة ثم أرسله أو أره لطبيبك."
            )
        )
        val r = row(box)
        listOf(7, 30, 90).forEach { days ->
            rowButton(r, t("$days jours", "$days يوما")) {
                reportDays = days; refresh()
            }
        }
        note(box, "reportPeriod")
        button(box, t("📄 Créer et partager le rapport PDF",
            "📄 إنشاء ومشاركة تقرير PDF")) { createReportPdf() }
    }

    private fun reportLines(): List<String> {
        val lines = mutableListOf<String>()
        val arabic = I18n.isArabic(act)
        lines.add(t("Santé — Rapport pour le médecin",
            "صحة — تقرير للطبيب"))
        lines.add(
            t("Période : $reportDays derniers jours, jusqu'au ${Prefs.todayKey()}",
                "الفترة: آخر $reportDays يوما، حتى ${Prefs.todayKey()}")
        )
        val startW = Prefs.startWeightKg(act)
        val targetW = Prefs.targetWeightKg(act)
        val height = Prefs.heightCm(act)
        lines.add(t(
            buildString {
                if (startW != null && targetW != null) append(
                    "Objectif : passer de ${ProfileLogic.formatKg(startW)} kg " +
                        "à ${ProfileLogic.formatKg(targetW)} kg. "
                )
                if (height > 0) append("Taille : $height cm.")
                if (isEmpty()) append("Objectif et taille non renseignés.")
            },
            buildString {
                if (startW != null && targetW != null) append(
                    "الهدف: من ${ProfileLogic.formatKg(startW)} إلى " +
                        "${ProfileLogic.formatKg(targetW)} كلغ. "
                )
                if (height > 0) append("الطول: $height سم.")
                if (isEmpty()) append("الهدف والطول غير مُدخلين.")
            }
        ))
        lines.add("")
        val cutoff = Prefs.dayKey(reportDays - 1)
        val weights = Prefs.weightEntries(act).filter { it.first >= cutoff }
        lines.add(t("POIDS", "الوزن"))
        if (weights.isEmpty()) lines.add(t("Aucune pesée sur la période.",
            "لا وزن في الفترة."))
        else {
            lines.add(t("Première : ${weights.first().second} kg (${weights.first().first})",
                "الأول: ${weights.first().second} كلغ (${weights.first().first})"))
            lines.add(t("Dernière : ${weights.last().second} kg (${weights.last().first})",
                "الأخير: ${weights.last().second} كلغ (${weights.last().first})"))
            val diff = weights.last().second - weights.first().second
            lines.add(t("Variation : %+.1f kg".format(diff),
                "التغير: %+.1f كلغ".format(diff)))
            weights.takeLast(15).forEach {
                lines.add("  ${it.first} : ${it.second} kg")
            }
        }
        lines.add("")
        lines.add(t("PAS", "الخطوات"))
        var stepsTotal = 0; var stepsDays = 0
        for (ago in 0 until reportDays) {
            val v = Prefs.bestStepsForDay(act, Prefs.dayKey(ago))
            if (v > 0) { stepsTotal += v; stepsDays++ }
        }
        lines.add(
            if (stepsDays > 0) t(
                "Moyenne : ${stepsTotal / stepsDays} pas/jour sur $stepsDays jours comptés. Objectif : ${Prefs.stepGoal(act)} pas.",
                "المتوسط: ${stepsTotal / stepsDays} خطوة/يوم على $stepsDays يوما. الهدف: ${Prefs.stepGoal(act)} خطوة."
            ) else t("Pas de données de pas sur la période.", "لا بيانات خطوات.")
        )
        lines.add("")
        lines.add(t("SOMMEIL", "النوم"))
        var sleepTotal = 0L; var sleepDays = 0
        for (ago in 0 until reportDays) {
            val key = Prefs.dayKey(ago)
            val watch = Prefs.watchSleepMinutesForDay(act, key)
            val manual = Prefs.manualSleepMinutes(act, key)
            val v = if (watch > 0) watch else manual
            if (v > 0) { sleepTotal += v; sleepDays++ }
        }
        lines.add(
            if (sleepDays > 0) t(
                "Moyenne : ${Data23.fmtDuration((sleepTotal / sleepDays).toInt())} par nuit sur $sleepDays nuits.",
                "المتوسط: ${Data23.fmtDuration((sleepTotal / sleepDays).toInt())} في الليلة على $sleepDays ليلة."
            ) else t("Pas de données de sommeil sur la période.", "لا بيانات نوم.")
        )
        lines.add("")
        lines.add(t("TENSION ARTÉRIELLE", "ضغط الدم"))
        val bps = Data23.listOf(act, "v23_bp").filter { it.optString("d") >= cutoff }
        if (bps.isEmpty()) lines.add(t("Aucune mesure sur la période.", "لا قياس."))
        else {
            val avgSys = bps.map { it.optInt("sys") }.average().toInt()
            val avgDia = bps.map { it.optInt("dia") }.average().toInt()
            lines.add(t("Moyenne : $avgSys/$avgDia sur ${bps.size} mesures.",
                "المتوسط: $avgSys/$avgDia على ${bps.size} قياسا."))
            bps.takeLast(15).forEach {
                lines.add(
                    "  ${it.optString("d")} ${it.optString("t")} : " +
                        "${it.optInt("sys")}/${it.optInt("dia")}" +
                        if (it.optInt("pulse") > 0) ", pouls ${it.optInt("pulse")}" else ""
                )
            }
        }
        lines.add("")
        // v2.5 : glycémie (mg/dL, saisie manuelle) dans le rapport.
        lines.add(t("GLYCÉMIE", "سكر الدم"))
        val glucoses = Data23.listOf(act, "v25_glucose")
           .filter { it.optString("d") >= cutoff }
        if (glucoses.isEmpty()) lines.add(t("Aucune mesure sur la période.",
            "لا قياس."))
        else {
            val avg = glucoses.map { it.optDouble("mgdl") }.average()
            lines.add(t(
                "Moyenne : %.0f mg/dL (%.2f g/L) sur ${glucoses.size} mesures."
                   .format(avg, avg / 100.0),
                "المتوسط: %.0f ملغ/دل على ${glucoses.size} قياسا.".format(avg)
            ))
            glucoses.takeLast(15).forEach {
                lines.add(
                    "  ${it.optString("d")} ${it.optString("t")} : " +
                        "%.0f mg/dL".format(it.optDouble("mgdl")) +
                        if (it.optString("ctx").isNotEmpty())
                            " (${it.optString("ctx")})" else ""
                )
            }
        }
        lines.add("")
        lines.add(t("TOUR DE TAILLE", "محيط الخصر"))
        val waists = Prefs.waistEntries(act).filter { it.first >= cutoff }
        if (waists.isEmpty()) lines.add(t("Aucune mesure sur la période.", "لا قياس."))
        else {
            lines.add(t("Premier : ${waists.first().second} cm, dernier : ${waists.last().second} cm.",
                "الأول: ${waists.first().second} سم، الأخير: ${waists.last().second} سم."))
        }
        lines.add("")
        val sports = Data23.listOf(act, "v23_sport")
           .filter { it.optString("d") >= cutoff }
        if (sports.isNotEmpty()) {
            lines.add(t("SPORT", "الرياضة"))
            lines.add(t(
                "${sports.size} séances, ${sports.sumOf { it.optInt("min") }} minutes au total.",
                "${sports.size} حصة، ${sports.sumOf { it.optInt("min") }} دقيقة في المجموع."
            ))
            lines.add("")
        }
        lines.add(t(
            "Rapport généré par l'application Santé. Chiffres saisis ou " +
                "synchronisés par l'utilisateur, sans interprétation médicale.",
            "تقرير من تطبيق صحة. أرقام سجلها المستخدم أو زامنها، دون تفسير طبي."
        ))
        if (arabic) lines.add("(النص بالعربية، الأرقام كما سُجلت)")
        return lines
    }

    private fun createReportPdf() {
        try {
            val lines = reportLines()
            val doc = PdfDocument()
            val pageW = 595; val pageH = 842
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 13f; color = 0xFF1A1A1A.toInt()
            }
            val titlePaint = Paint(paint).apply {
                textSize = 18f; typeface = Typeface.DEFAULT_BOLD
            }
            var pageNum = 1
            var page = doc.startPage(
                PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
            )
            var y = 56f
            lines.forEachIndexed { index, line ->
                if (y > pageH - 48) {
                    doc.finishPage(page); pageNum++
                    page = doc.startPage(
                        PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create()
                    )
                    y = 56f
                }
                val p = if (index == 0) titlePaint else paint
                page.canvas.drawText(line.take(95), 44f, y, p)
                y += if (index == 0) 30f else 20f
            }
            doc.finishPage(page)
            val fileName = "sante-rapport-${Prefs.todayKey()}.pdf"
            val uri: Uri? = if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                    put(MediaStore.Downloads.RELATIVE_PATH, "Download/Sante")
                }
                val u = act.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                )
                if (u!= null) {
                    act.contentResolver.openOutputStream(u)?.use { doc.writeTo(it) }
                }
                u
            } else {
                val f = File(act.getExternalFilesDir(null), fileName)
                FileOutputStream(f).use { doc.writeTo(it) }
                Uri.fromFile(f)
            }
            doc.close()
            if (uri == null) throw IllegalStateException("fichier")
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            act.startActivity(
                Intent.createChooser(
                    share,
                    t("Envoyer le rapport", "إرسال التقرير")
                )
            )
            toast(t("Rapport PDF créé dans Téléchargements/Sante.",
                "تم إنشاء تقرير PDF في التنزيلات/Sante."))
        } catch (e: Exception) {
            // Repli honnête : rapport texte partageable.
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, reportLines().joinToString("\n"))
            }
            act.startActivity(
                Intent.createChooser(share, t("Envoyer le rapport", "إرسال التقرير"))
            )
            toast(t("PDF impossible ici, rapport envoyé en texte.",
                "تعذر PDF هنا، أُرسل التقرير نصا."))
        }
    }

    // ---------- 10. Mode Ramadan (onglet Profil) ----------
    private fun buildRamadan(parent: LinearLayout) {
        val box = card(parent, t("🌙 Mode Ramadan", "🌙 وضع رمضان"))
        ramadanSwitch = Switch(act).apply {
            text = t("Activer le mode Ramadan", "تفعيل وضع رمضان")
            textSize = 16f
            isChecked = Data23.ramadan(act)
            setOnCheckedChangeListener { _, checked ->
                Data23.putBool(act, "v23_ramadan", checked)
                Scheduler.scheduleAll(act)
                refresh()
                toast(
                    if (checked) t(
                        "Mode Ramadan activé : eau entre ftour et s'hour, " +
                            "arrêt de manger au s'hour.",
                        "وضع رمضان مفعّل: الماء بين الفطور والسحور، " +
                            "التوقف عن الأكل عند السحور."
                    ) else t("Mode Ramadan désactivé, horaires habituels.",
                        "وضع رمضان معطّل، الأوقات المعتادة.")
                )
            }
        }
        box.addView(ramadanSwitch)
        val r = row(box)
        rowButton(r, t("🌅 Heure du ftour", "🌅 وقت الفطور")) {
            pickTime(Data23.ftourMin(act)) {
                Data23.putInt(act, "v23_ftour_min", it)
                Scheduler.scheduleAll(act); refresh()
            }
        }
        rowButton(r, t("🌙 Heure du s'hour", "🌙 وقت السحور")) {
            pickTime(Data23.suhurMin(act)) {
                Data23.putInt(act, "v23_suhur_min", it)
                Scheduler.scheduleAll(act); refresh()
            }
        }
        note(box, "ramadanStatus")
    }

    // ---------- Actualisation ----------
    fun refresh() {
        val today = Prefs.todayKey()
        // Repas du jour + protéines.
        val todayMeals = Data23.mealsForDay(act, today)
        texts["mealSummary"]?.text = t(
            "Type choisi : ${mealTypeLabel(mealType)}. " +
                "Aujourd'hui : ${todayMeals.size} repas enregistré(s).",
            "النوع المختار: ${mealTypeLabel(mealType)}. " +
                "اليوم: ${todayMeals.size} وجبة مسجلة."
        )
        texts["mealHistory"]?.text = if (todayMeals.isEmpty()) t(
            "Aucun repas enregistré aujourd'hui.",
            "لا وجبة مسجلة اليوم."
        ) else todayMeals.joinToString("\n") { m ->
            "• ${m.optString("t")} ${mealTypeLabel(m.optString("type"))}" +
                (if (m.optString("desc").isNotBlank())
                    " : ${m.optString("desc")}" else "") +
                (if (m.optInt("protein") > 0)
                    " (${m.optInt("protein")} g protéines)" else "") +
                (if (m.optInt("kcal") > 0)
                    " (~${m.optInt("kcal")} kcal" +
                        (if (m.optInt("carbs") > 0)
                            ", ${m.optInt("carbs")} g glucides" else "") +
                        (if (m.optInt("fat") > 0)
                            ", ${m.optInt("fat")} g graisses" else "") +
                        ")" else "") +
                (if (m.optString("photo").isNotBlank()) " 📷" else "")
        }
        val breakfast = Data23.getInt(act, "v23_t_breakfast", 8 * 60)
        val lunch = Data23.getInt(act, "v23_t_lunch", 13 * 60)
        val dinner = Data23.getInt(act, "v23_t_dinner", 20 * 60)
        texts["mealTimesTitle"]?.text = t(
            "Heures habituelles : petit-déjeuner ${Data23.fmtMinutes(breakfast)}, " +
                "déjeuner ${Data23.fmtMinutes(lunch)}, dîner ${Data23.fmtMinutes(dinner)}.",
            "الأوقات المعتادة: الفطور ${Data23.fmtMinutes(breakfast)}، " +
                "الغداء ${Data23.fmtMinutes(lunch)}، العشاء ${Data23.fmtMinutes(dinner)}."
        )
        val yesterdayMeals = Data23.mealsForDay(act, Prefs.dayKey(1))
        val lastYesterday = yesterdayMeals.lastOrNull()
        val firstToday = todayMeals.firstOrNull()
        texts["fasting"]?.text = when {
            lastYesterday!= null && firstToday!= null -> {
                val fast = (24 * 60 - Data23.minutesOf(lastYesterday.optString("t"))) +
                    Data23.minutesOf(firstToday.optString("t"))
                t(
                    "🌙 Jeûne de la nuit : ${Data23.fmtDuration(fast)} " +
                        "(dernier repas hier ${lastYesterday.optString("t")}, " +
                        "premier aujourd'hui ${firstToday.optString("t")}).",
                    "🌙 صيام الليل: ${Data23.fmtDuration(fast)} " +
                        "(آخر وجبة أمس ${lastYesterday.optString("t")}، " +
                        "أول وجبة اليوم ${firstToday.optString("t")})."
                )
            }
            todayMeals.isNotEmpty() -> t(
                "Dernier repas aujourd'hui à ${todayMeals.last().optString("t")}. " +
                    "Le jeûne de la nuit se calculera demain matin.",
                "آخر وجبة اليوم على ${todayMeals.last().optString("t")}. " +
                    "سيُحسب صيام الليل غدا صباحا."
            )
            else -> t(
                "Le jeûne entre le dernier repas du soir et le premier du " +
                    "lendemain se calculera automatiquement.",
                "سيُحسب الصيام بين آخر وجبة مسائية وأول وجبة غدا تلقائيا."
            )
        }
        val proteinGoal = Data296.proteinGoal(act)
        val proteinToday = todayMeals.sumOf { it.optInt("protein") } +
            Data23.getInt(act, "v23_protein_$today", 0)
        proteinBar?.progress =
            min(100, proteinToday * 100 / max(proteinGoal, 1))
        texts["proteinStatus"]?.text = if (proteinGoal > 0) t(
            "Protéines aujourd'hui : $proteinToday g / $proteinGoal g" +
                if (proteinToday >= proteinGoal) " — objectif atteint, bravo!" else ".",
            "البروتينات اليوم: $proteinToday غ / $proteinGoal غ" +
                if (proteinToday >= proteinGoal) " — الهدف تحقق، أحسنت!" else "."
        ) else t(
            "Protéines aujourd'hui : $proteinToday g. Fixe ton objectif " +
                "ci-dessous ou calcule-le dans la carte calories/macros.",
            "البروتينات اليوم: $proteinToday غ. حدّد هدفك أسفله أو احسبه " +
                "في بطاقة السعرات والماكروز."
        )

        // Sport.
        val sports = Data23.listOf(act, "v23_sport")
        val weekCutoff = Prefs.dayKey(6)
        val weekSports = sports.filter { it.optString("d") >= weekCutoff }
        texts["sportSummary"]?.text = t(
            "Type choisi : ${sportLabel(sportType)}. Cette semaine : " +
                "${weekSports.size} séance(s), ${weekSports.sumOf { it.optInt("min") }} min, " +
                "environ ${weekSports.sumOf { it.optInt("kcal") }} kcal.",
            "النوع المختار: ${sportLabel(sportType)}. هذا الأسبوع: " +
                "${weekSports.size} حصة، ${weekSports.sumOf { it.optInt("min") }} دقيقة، " +
                "حوالي ${weekSports.sumOf { it.optInt("kcal") }} سعرة."
        )
        texts["sportHistory"]?.text = if (sports.isEmpty()) t(
            "Aucune séance enregistrée.", "لا حصة مسجلة."
        ) else sports.takeLast(7).reversed().joinToString("\n") { s ->
            "• ${s.optString("d")} ${sportLabel(s.optString("type"))} : " +
                "${s.optInt("min")} min, ~${s.optInt("kcal")} kcal"
        }

        // Marches GPS.
        val walks = Data23.listOf(act, "v23_walks")
        if (gpsListener == null) {
            texts["gpsStatus"]?.text = if (walks.isEmpty()) t(
                "Aucune marche GPS enregistrée pour le moment.",
                "لا مشية GPS مسجلة بعد."
            ) else {
                val last = walks.last()
                t(
                    "Dernière marche : %.2f km en %d min le %s.".format(
                        last.optInt("distM") / 1000.0, last.optInt("min"),
                        last.optString("d")
                    ),
                    "آخر مشية: %.2f كم في %d دقيقة يوم %s.".format(
                        last.optInt("distM") / 1000.0, last.optInt("min"),
                        last.optString("d")
                    )
                )
            }
            val lastPoints = walks.lastOrNull()?.optString("points").orEmpty()
            if (lastPoints.isNotBlank()) {
                val pts = lastPoints.split(";").mapNotNull { pair ->
                    val xy = pair.split(",")
                    val lat = xy.getOrNull(0)?.toDoubleOrNull()
                    val lon = xy.getOrNull(1)?.toDoubleOrNull()
                    if (lat!= null && lon!= null) lat to lon else null
                }
                trackView?.setTrack(pts, AppTheme.current(act))
            }
        }
        texts["gpsHistory"]?.text = walks.takeLast(5).reversed()
           .joinToString("\n") { w ->
                "• ${w.optString("d")} ${w.optString("t")} : " +
                    "%.2f km, %d min, %.1f km/h".format(
                        w.optInt("distM") / 1000.0, w.optInt("min"),
                        w.optDouble("speed")
                    )
            }

        // Tension.
        val bps = Data23.listOf(act, "v23_bp")
           .sortedBy { it.optString("d") + it.optString("t") }
        bpChart?.apply {
            setThemeColors(AppTheme.current(act))
            setEntries(
                bps.takeLast(20).map { it.optString("d") to it.optInt("sys").toDouble() },
                goal = null
            )
        }
        texts["bpHistory"]?.text = if (bps.isEmpty()) t(
            "Aucune mesure enregistrée.", "لا قياس مسجل."
        ) else bps.takeLast(7).reversed().joinToString("\n") { b ->
            "• ${b.optString("d")} ${b.optString("t")} : " +
                "${b.optInt("sys")}/${b.optInt("dia")}" +
                (if (b.optInt("pulse") > 0)
                    t(", pouls ${b.optInt("pulse")}", "، النبض ${b.optInt("pulse")}")
                else "")
        }

        // Médicaments.
        val meds = Data23.listOf(act, "v23_meds")
        val taken = medsTakenToday()
        texts["medToday"]?.text = if (meds.isEmpty()) t(
            "Aucun médicament ou vitamine enregistré.",
            "لا دواء أو فيتامين مسجل."
        ) else meds.joinToString("\n") { med ->
            val name = med.optString("name")
            val times = med.optString("times").split(",")
            "💊 $name : " + times.joinToString("  ") { time ->
                if ("$name|$time" in taken) "✔️ $time" else "○ $time"
            }
        }
        val takenObj = Data23.obj(act, "v23_med_taken")
        var fullDays = 0
        for (ago in 1..7) {
            val key = Prefs.dayKey(ago)
            val arr = takenObj.optJSONArray(key)?: continue
            val expected = meds.sumOf { it.optString("times").split(",").size }
            if (expected > 0 && arr.length() >= expected) fullDays++
        }
        texts["medHistory"]?.text = if (meds.isEmpty()) "" else t(
            "Observance : $fullDays jour(s) complet(s) sur les 7 derniers jours.",
            "الالتزام: $fullDays يوم كامل في آخر 7 أيام."
        )

        // Rapport.
        texts["reportPeriod"]?.text = t(
            "Période choisie : $reportDays jours.",
            "الفترة المختارة: $reportDays يوما."
        )

        // Ramadan.
        ramadanSwitch?.isChecked = Data23.ramadan(act)
        texts["ramadanStatus"]?.text = if (Data23.ramadan(act)) t(
            "🌙 Mode Ramadan actif : ftour à ${Data23.fmtMinutes(Data23.ftourMin(act))}, " +
                "s'hour à ${Data23.fmtMinutes(Data23.suhurMin(act))}. " +
                "Rappels d'eau uniquement entre ftour et s'hour ; " +
                "arrêt de manger et bilan au s'hour.",
            "🌙 وضع رمضان مفعّل: الفطور ${Data23.fmtMinutes(Data23.ftourMin(act))}، " +
                "السحور ${Data23.fmtMinutes(Data23.suhurMin(act))}. " +
                "تنبيهات الماء بين الفطور والسحور فقط؛ التوقف والحصيلة عند السحور."
        ) else t(
            "Mode Ramadan désactivé. Ftor ${Data23.fmtMinutes(Data23.ftourMin(act))}, " +
                "s'hour ${Data23.fmtMinutes(Data23.suhurMin(act))} (réglables à l'avance).",
            "وضع رمضان معطّل. الفطور ${Data23.fmtMinutes(Data23.ftourMin(act))}، " +
                "السحور ${Data23.fmtMinutes(Data23.suhurMin(act))}."
        )
    }
}
