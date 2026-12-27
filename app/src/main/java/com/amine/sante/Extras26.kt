package com.amine.sante

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v2.6 (cinquième liste, points 1-10 et 12-15 ; le 11, profil famille,
 * explicitement refusé, n'est pas intégré) : résumé audio du
 * matin, alerte plateau, meilleur jour de la semaine, objectif eau
 * intelligent, aliments marocains, idées de repas légers, liste de
 * courses, test de marche 6 minutes, étirements guidés, respiration,
 * carte d'urgence, mode sombre automatique, raccourcis d'accueil
 * (manifest), sauvegarde locale automatique nocturne.
 * Données locales JSON dans les préférences (donc dans les sauvegardes),
 * sauf l'autorisation d'affichage urgence sur l'écran verrouillé
 * (propre à ce téléphone, exclue des sauvegardes comme l'empreinte).
 */
object Data26 {
    fun getInt(c: Context, key: String, def: Int) = Data23.getInt(c, key, def)
    fun putInt(c: Context, key: String, v: Int) = Data23.putInt(c, key, v)
    fun getBool(c: Context, key: String, def: Boolean) =
        Data23.getBool(c, key, def)
    fun putBool(c: Context, key: String, v: Boolean) =
        Data23.putBool(c, key, v)
    fun getStr(c: Context, key: String, def: String = "") =
        Prefs.prefs(c).getString(key, def)?: def
    fun putStr(c: Context, key: String, v: String) =
        Prefs.prefs(c).edit().putString(key, v).apply()

    // Ville météo choisie par l'utilisateur (aucun défaut).
    fun weatherCity(c: Context) = getStr(c, "v26_weather_city")
    fun weatherLat(c: Context): Double? =
        Prefs.prefs(c).takeIf { it.contains("v26_weather_lat") }
            ?.getFloat("v26_weather_lat", 0f)?.toDouble()
    fun weatherLon(c: Context): Double? =
        Prefs.prefs(c).takeIf { it.contains("v26_weather_lon") }
            ?.getFloat("v26_weather_lon", 0f)?.toDouble()
    fun setWeatherPlace(c: Context, city: String, lat: Double, lon: Double) {
        Prefs.prefs(c).edit()
            .putString("v26_weather_city", city)
            .putFloat("v26_weather_lat", lat.toFloat())
            .putFloat("v26_weather_lon", lon.toFloat())
            .apply()
    }

    // --- 1. Résumé audio : lire aussi avec le conseil du matin ---
    fun ttsWithAdvice(c: Context) = getBool(c, "v26_tts_advice", false)

    fun morningSummaryText(c: Context): String {
        val ar = I18n.isArabic(c)
        val ySteps = Prefs.bestStepsForDay(c, Prefs.dayKey(1))
        val yWater = Prefs.waterForDay(c, Prefs.dayKey(1))
        val sleepMin = Data25.sleepMinutes(c, Prefs.todayKey())
        val goal = Prefs.effectiveStepGoal(c)
        val lastWeight = Prefs.weightEntries(c).lastOrNull()?.second
        val stop = "%02d:%02d".format(Prefs.stopHour(c), Prefs.stopMinute(c))
        val sb = StringBuilder()
        if (ar) {
            sb.append("صباح الخير. ")
            if (ySteps > 0) sb.append("أمس مشيت $ySteps خطوة وشربت $yWater كأس ماء. ")
            if (sleepMin > 0) sb.append(
                "نمت ${Data23.fmtDuration(sleepMin.toInt())}. ")
            sb.append("هدف اليوم $goal خطوة. ")
            if (lastWeight != null) {
                val target = Prefs.targetWeightKg(c)
                if (target != null) sb.append(
                    "آخر وزن ${"%.1f".format(lastWeight)} كلغ، والهدف " +
                        "${ProfileLogic.formatKg(target)} كلغ. ")
                else sb.append(
                    "آخر وزن ${"%.1f".format(lastWeight)} كلغ. ")
            }
            sb.append("توقف عن الأكل على الساعة $stop. يوم موفق!")
        } else {
            sb.append("Bonjour. ")
            if (ySteps > 0) sb.append(
                "Hier, tu as marché $ySteps pas et bu $yWater verres d'eau. ")
            if (sleepMin > 0) sb.append(
                "Tu as dormi ${Data23.fmtDuration(sleepMin.toInt())}. ")
            sb.append("Objectif du jour : $goal pas. ")
            if (lastWeight != null) {
                val target = Prefs.targetWeightKg(c)
                if (target != null) sb.append(
                    "Dernier poids ${"%.1f".format(lastWeight)} kilos, " +
                        "objectif ${ProfileLogic.formatKg(target)} kilos. ")
                else sb.append(
                    "Dernier poids ${"%.1f".format(lastWeight)} kilos. ")
            }
            sb.append("Arrêt des repas à $stop. Bonne journée!")
        }
        return sb.toString()
    }

    // --- 4. Objectif eau intelligent ---
    fun waterGoal(c: Context) = getInt(c, "v26_water_goal", 8)
    fun heatLevel(c: Context) = getInt(c, "v26_heat_level", 1) // 0..3
    fun weatherTemp(c: Context): Pair<Double, String>? {
        val raw = getStr(c, "v26_weather")
        val parts = raw.split("|")
        if (parts.size!= 2) return null
        val temp = parts[0].toDoubleOrNull()?: return null
        return temp to parts[1]
    }

    /**
     * Verres conseillés : ~35 ml/kg + chaleur, verre de 250 ml.
     * Sans poids connu : repère générique de 8 verres + chaleur.
     */
    fun recommendedGlasses(c: Context): Int {
        val kg = Prefs.weightEntries(c).lastOrNull()?.second
            ?: Prefs.startWeightKg(c)
        val base = if (kg != null) kg * 35.0 / 250.0 else 8.0
        val temp = weatherTemp(c)
        val heatBonus = if (temp!= null && temp.second == Prefs.todayKey()) {
            when {
                temp.first >= 38 -> 3.0
                temp.first >= 32 -> 2.0
                temp.first >= 27 -> 1.0
                else -> 0.0
            }
        } else heatLevel(c).toDouble() - 1.0 // froid -1, normal 0, chaud +1, très chaud +2
        return (base + heatBonus).roundToInt().coerceIn(6, 24)
    }

    // --- 12. Carte d'urgence ---
    fun emergencyEnabled(c: Context) = getBool(c, "v26_emerg_enabled", false)
    fun emergencyOnLock(c: Context) = getBool(c, "v26_emerg_lock", false)

    fun emergencyText(c: Context): String {
        val blood = getStr(c, "v26_emerg_blood")
        val allergies = getStr(c, "v26_emerg_allergies")
        val name = getStr(c, "v26_emerg_name")
        val phone = getStr(c, "v26_emerg_phone")
        val lines = mutableListOf<String>()
        if (blood.isNotBlank()) lines.add(
            I18n.t(c, "🩸 Groupe sanguin : $blood", "🩸 فصيلة الدم: $blood"))
        if (allergies.isNotBlank()) lines.add(
            I18n.t(c, "⚠️ Allergies : $allergies", "⚠️ الحساسية: $allergies"))
        if (name.isNotBlank() || phone.isNotBlank()) lines.add(
            I18n.t(c, "📞 Contact d'urgence : $name $phone",
                "📞 جهة اتصال الطوارئ: $name $phone"))
        if (lines.isEmpty()) lines.add(I18n.t(
            c, "Carte d'urgence vide : remplis-la dans Profil.",
            "بطاقة الطوارئ فارغة: املأها في الملف الشخصي."))
        return lines.joinToString("\n")
    }

    // --- 13. Mode sombre automatique ---
    fun autoDarkEnabled(c: Context) = getBool(c, "v26_autodark", false)
    fun autoDarkStart(c: Context) = getInt(c, "v26_autodark_start", 20 * 60)
    fun autoDarkEnd(c: Context) = getInt(c, "v26_autodark_end", 7 * 60)

    fun autoDarkActive(c: Context): Boolean {
        if (!autoDarkEnabled(c)) return false
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 +
            cal.get(Calendar.MINUTE)
        val start = autoDarkStart(c); val end = autoDarkEnd(c)
        return if (start <= end) nowMin in start until end
        else nowMin >= start || nowMin < end
    }

    // --- 15. Sauvegarde locale automatique ---
    fun localBackupEnabled(c: Context) =
        getBool(c, "v26_local_backup", true)

    fun backupDir(c: Context): File =
        File(c.filesDir, "backups").apply { mkdirs() }

    fun localBackups(c: Context): List<File> =
        (backupDir(c).listFiles { f -> f.name.endsWith(".json") }
            ?: emptyArray()).sortedByDescending { it.lastModified() }

    /** Écrit la copie du jour (rotation : 7 copies gardées). */
    fun writeLocalBackup(c: Context): File? = try {
        val file = File(backupDir(c), "sante-${Prefs.todayKey()}.json")
        file.writeText(Prefs.exportJson(c))
        localBackups(c).drop(7).forEach { it.delete() }
        Prefs.prefs(c).edit()
           .putLong("v26_local_backup_at", System.currentTimeMillis())
           .apply()
        file
    } catch (e: Exception) {
        null
    }

    fun maybeLocalBackup(c: Context) {
        if (!localBackupEnabled(c)) return
        val last = Prefs.prefs(c).getLong("v26_local_backup_at", 0L)
        val todayFile = File(backupDir(c), "sante-${Prefs.todayKey()}.json")
        if (!todayFile.exists() ||
            System.currentTimeMillis() - last > 20L * 60 * 60 * 1000
        ) writeLocalBackup(c)
    }
}

/** Lecture à voix haute avec la voix du téléphone (TTS Android). */
object MorningVoice {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var pendingArabic = false

    fun speak(c: Context, text: String) {
        val arabic = I18n.isArabic(c)
        val app = c.applicationContext
        if (tts == null) {
            pending = text; pendingArabic = arabic
            tts = TextToSpeech(app) { status ->
                ready = status == TextToSpeech.SUCCESS
                val p = pending; pending = null
                if (ready && p!= null) speakNow(p, pendingArabic)
            }
        } else if (ready) {
            speakNow(text, arabic)
        } else {
            pending = text; pendingArabic = arabic
        }
    }

    private fun speakNow(text: String, arabic: Boolean) {
        val engine = tts?: return
        val locales = if (arabic) listOf(Locale("ar", "MA"), Locale("ar"))
        else listOf(Locale.FRANCE, Locale.FRENCH)
        for (loc in locales) {
            val r = engine.setLanguage(loc)
            if (r!= TextToSpeech.LANG_MISSING_DATA &&
                r!= TextToSpeech.LANG_NOT_SUPPORTED
            ) break
        }
        engine.setSpeechRate(0.95f)
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sante")
    }

    fun stop() {
        try { tts?.stop() } catch (e: Exception) { /* déjà arrêté */ }
    }
}

/** Aliment marocain : nom FR/AR, portion FR/AR, kcal, protéines,
 * glucides et graisses estimés (v2.9.6). Estimations approximatives. */
data class MoroccanFood(
    val fr: String, val ar: String,
    val portionFr: String, val portionAr: String,
    val kcal: Int, val protein: Int,
    val carbs: Int = 0, val fat: Int = 0
)

object MoroccanFoods {
    val ALL = listOf(
        MoroccanFood("Tajine poulet citron", "طاجين الدجاج بالليمون", "1 portion", "حصة واحدة", 450, 35, 18, 22),
        MoroccanFood("Tajine bœuf pruneaux", "طاجين اللحم بالبرقوق", "1 portion", "حصة واحدة", 620, 32, 45, 28),
        MoroccanFood("Tajine légumes", "طاجين الخضار", "1 portion", "حصة واحدة", 320, 9, 38, 12),
        MoroccanFood("Tajine kefta œufs", "طاجين الكفتة بالبيض", "1 portion", "حصة واحدة", 540, 30, 20, 34),
        MoroccanFood("Couscous poulet légumes", "كسكس بالدجاج والخضار", "1 assiette", "طبق واحد", 650, 34, 85, 18),
        MoroccanFood("Couscous tfaya", "كسكس التفاية", "1 assiette", "طبق واحد", 720, 28, 95, 22),
        MoroccanFood("Harira", "الحريرة", "1 bol", "زلافة واحدة", 280, 12, 38, 8),
        MoroccanFood("Soupe de légumes (chorba)", "شوربة الخضار", "1 bol", "زلافة واحدة", 180, 6, 28, 4),
        MoroccanFood("Msemen", "المسمن", "1 pièce", "قطعة واحدة", 320, 6, 42, 14),
        MoroccanFood("Baghrir miel", "البغرير بالعسل", "2 pièces", "قطعتان", 260, 5, 48, 4),
        MoroccanFood("Harcha", "الحرشة", "1 part", "قطعة واحدة", 300, 5, 40, 12),
        MoroccanFood("Pain khobz", "الخبز", "1/2 pain", "نصف خبزة", 180, 6, 36, 2),
        MoroccanFood("Thé à la menthe sucré", "أتاي بالنعناع محلى", "1 verre", "كأس واحد", 90, 0, 22, 0),
        MoroccanFood("Thé à la menthe sans sucre", "أتاي بالنعناع دون سكر", "1 verre", "كأس واحد", 5, 0, 1, 0),
        MoroccanFood("Café noir sans sucre", "قهوة سوداء دون سكر", "1 tasse", "فنجان واحد", 5, 0, 0, 0),
        MoroccanFood("Jus d'orange frais", "عصير البرتقال الطازج", "1 verre", "كأس واحد", 120, 2, 26, 0),
        MoroccanFood("Avocat au lait", "الأفوكادو بالحليب", "1 verre", "كأس واحد", 320, 7, 28, 20),
        MoroccanFood("Brochettes poulet", "قطبان الدجاج", "2 brochettes", "قطبانان", 340, 38, 4, 14),
        MoroccanFood("Brochettes bœuf", "قطبان اللحم", "2 brochettes", "قطبانان", 420, 34, 3, 24),
        MoroccanFood("Poisson grillé", "السمك المشوي", "1 portion", "حصة واحدة", 330, 36, 2, 14),
        MoroccanFood("Sardines grillées", "السردين المشوي", "4 sardines", "4 سردينات", 360, 30, 0, 20),
        MoroccanFood("Pastilla poulet", "بسطيلة الدجاج", "1 part", "قطعة واحدة", 580, 24, 55, 26),
        MoroccanFood("Briouates viande", "البريوات باللحم", "3 pièces", "3 قطع", 390, 15, 32, 20),
        MoroccanFood("Salade marocaine", "السلطة المغربية", "1 assiette", "طبق واحد", 120, 3, 14, 6),
        MoroccanFood("Zaalouk aubergines", "الزعلوك", "1 portion", "حصة واحدة", 190, 4, 12, 12),
        MoroccanFood("Taktouka poivrons", "التكتوكة", "1 portion", "حصة واحدة", 150, 3, 12, 8),
        MoroccanFood("Loubia haricots blancs", "اللوبيا", "1 portion", "حصة واحدة", 380, 16, 55, 8),
        MoroccanFood("Lentilles (aads)", "العدس", "1 portion", "حصة واحدة", 340, 17, 50, 6),
        MoroccanFood("Fèves (bissara)", "البصارة", "1 bol", "زلافة واحدة", 300, 14, 42, 8),
        MoroccanFood("Œufs durs", "البيض المسلوق", "2 œufs", "بيضتان", 160, 13, 1, 11),
        MoroccanFood("Omelette berbère", "العجة الأمازيغية", "1 portion", "حصة واحدة", 290, 15, 8, 20),
        MoroccanFood("Raïb", "الرايب", "1 pot", "علبة واحدة", 150, 6, 18, 5),
        MoroccanFood("Yaourt nature", "ياغورت طبيعي", "1 pot", "علبة واحدة", 90, 5, 7, 3),
        MoroccanFood("Fromage blanc (jben)", "الجبن", "50 g", "50 غرام", 90, 6, 2, 6),
        MoroccanFood("Dattes", "التمر", "3 dattes", "3 تمرات", 200, 1, 54, 0),
        MoroccanFood("Amandes", "اللوز", "30 g", "30 غرام", 175, 6, 6, 15),
        MoroccanFood("Noix", "الجوز", "30 g", "30 غرام", 195, 4, 4, 19),
        MoroccanFood("Olives", "الزيتون", "10 olives", "10 زيتونات", 60, 0, 2, 6),
        MoroccanFood("Huile d'olive", "زيت الزيتون", "1 cuillère", "ملعقة واحدة", 120, 0, 0, 14),
        MoroccanFood("Chebakia", "الشباكية", "2 pièces", "قطعتان", 280, 3, 42, 11),
        MoroccanFood("Cornes de gazelle", "كعب غزال", "2 pièces", "قطعتان", 240, 4, 36, 9),
        MoroccanFood("Riz au lait", "الأرز بالحليب", "1 bol", "زلافة واحدة", 310, 8, 52, 7),
        MoroccanFood("Soupe de poisson", "شوربة السمك", "1 bol", "زلافة واحدة", 240, 18, 20, 8),
        MoroccanFood("Poulet rôti", "الدجاج المحمر", "1/4 poulet", "ربع دجاجة", 480, 40, 2, 26),
        MoroccanFood("Méchoui agneau", "المشوي", "1 portion", "حصة واحدة", 640, 38, 0, 44)
    )
}

/** Idée de repas léger du soir, avec ingrédients pour la liste de courses. */
data class LightIdea(
    val fr: String, val ar: String, val kcal: Int,
    val ingredientsFr: List<String>, val ingredientsAr: List<String>
)

object LightIdeas {
    val ALL = listOf(
        LightIdea("Soupe de légumes + yaourt nature", "شوربة خضار + ياغورت طبيعي", 270,
            listOf("Légumes de saison", "Yaourt nature"),
            listOf("خضار الموسم", "ياغورت طبيعي")),
        LightIdea("Salade marocaine + 2 œufs durs", "سلطة مغربية + بيضتان مسلوقتان", 280,
            listOf("Tomates", "Oignons", "Concombre", "Œufs"),
            listOf("طماطم", "بصل", "خيار", "بيض")),
        LightIdea("Harira légère sans viande", "حريرة خفيفة دون لحم", 280,
            listOf("Tomates", "Pois chiches", "Lentilles", "Céleri", "Coriandre"),
            listOf("طماطم", "حمص", "عدس", "كرافس", "قزبر")),
        LightIdea("Sardines grillées + salade", "سردين مشوي + سلطة", 420,
            listOf("Sardines fraîches", "Citron", "Laitue", "Tomates"),
            listOf("سردين طازج", "ليمون", "خس", "طماطم")),
        LightIdea("Tajine légumes léger", "طاجين خضار خفيف", 320,
            listOf("Courgettes", "Carottes", "Pommes de terre", "Olives"),
            listOf("قرع أخضر", "جزر", "بطاطس", "زيتون")),
        LightIdea("Raïb + 3 dattes + thé sans sucre", "رايب + 3 تمرات + أتاي دون سكر", 355,
            listOf("Raïb", "Dattes", "Thé vert", "Menthe"),
            listOf("رايب", "تمر", "أتاي أخضر", "نعناع")),
        LightIdea("Brochettes poulet + zaalouk", "قطبان دجاج + زعلوك", 460,
            listOf("Blanc de poulet", "Aubergines", "Tomates", "Ail"),
            listOf("صدر دجاج", "باذنجان", "طماطم", "ثوم")),
        LightIdea("Bissara + huile d'olive + olives", "بصارة + زيت الزيتون + زيتون", 380,
            listOf("Fèves sèches", "Huile d'olive", "Olives", "Cumin"),
            listOf("فول يابس", "زيت الزيتون", "زيتون", "كمون")),
        LightIdea("Omelette berbère + pain complet", "عجة أمازيغية + خبز كامل", 420,
            listOf("Œufs", "Tomates", "Oignons", "Pain complet"),
            listOf("بيض", "طماطم", "بصل", "خبز كامل")),
        LightIdea("Poisson grillé + taktouka", "سمك مشوي + تكتوكة", 450,
            listOf("Poisson frais", "Poivrons", "Tomates", "Citron"),
            listOf("سمك طازج", "فلفل", "طماطم", "ليمون"))
    )
}

/** Cercle qui grandit/rétrécit pour la respiration guidée. */
class BreathingView(context: Context) : View(context) {
    var fraction = 0.35f
        set(v) { field = v.coerceIn(0.15f, 1f); invalidate() }
    var circleColor = 0xFF18A058.toInt()
    var trackColor = 0xFFE6ECE9.toInt()

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 0.62f).toInt().coerceAtLeast(160))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f; val cy = height / 2f
        val maxR = min(width, height) / 2f - 12f
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor; style = Paint.Style.STROKE; strokeWidth = 6f
        }
        canvas.drawCircle(cx, cy, maxR, track)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = circleColor }
        canvas.drawCircle(cx, cy, maxR * fraction, fill)
    }
}

class Extras26(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private val texts = mutableMapOf<String, TextView>()
    private val edits = mutableMapOf<String, EditText>()
    private val containers = mutableMapOf<String, LinearLayout>()
    private val switches = mutableMapOf<String, Switch>()
    private var uiUpdating = false
    private var ideaOffset = 0
    private var bloodChoice = ""

    // Test de marche 6 minutes
    private var walkTestRunning = false
    private var walkTestEndAt = 0L
    private var walkTestDistanceM = 0.0
    private var walkTestListener: LocationListener? = null
    private var walkTestLastLoc: Location? = null
    var awaitingLocation = false
    private val handler = Handler(Looper.getMainLooper())

    // Étirements + respiration
    private var stretchRunning = false
    private var stretchIndex = 0
    private var stretchLeftSec = 0
    private var stretchRoutine: List<Pair<String, String>> = emptyList()
    private var breathRunning = false
    private var breathEndAt = 0L
    private var breathPattern = listOf(4, 4, 6) // inspirer, retenir, expirer
    private var breathMinutes = 5
    private var breathingView: BreathingView? = null
    private var stretchBox: LinearLayout? = null
    private var breathingBox: LinearLayout? = null

    /** v2.9.5 : depuis « Comment je me sens? ». */
    fun focusStretchCard() = act.showActivityCard(stretchBox)
    fun focusBreathingCard() = act.showActivityCard(breathingBox)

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
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(p.text)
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

    private fun plainNote(parent: LinearLayout, initial: String): TextView {
        val tv = TextView(act).apply {
            text = initial; textSize = 15f
            setTextColor(AppTheme.current(act).soft)
            setPadding(0, dp(6), 0, dp(6))
        }
        parent.addView(tv); return tv
    }

    private fun editText(
        parent: LinearLayout, key: String, hint: String,
        numeric: Boolean = false, decimal: Boolean = false
    ): EditText {
        val e = EditText(act).apply {
            this.hint = hint; textSize = 16f
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or
                if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
            else InputType.TYPE_CLASS_TEXT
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

    private fun rowButton(parent: LinearLayout, label: String, action: () -> Unit): Button {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 15f
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
            setOnClickListener { action() }
        }
        parent.addView(b); return b
    }

    private fun switchRow(
        parent: LinearLayout, key: String, label: String,
        onChange: (Boolean) -> Unit
    ): Switch {
        val sw = Switch(act).apply {
            text = label; textSize = 16f
            setTextColor(AppTheme.current(act).text)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnCheckedChangeListener { _, checked ->
                if (!uiUpdating) onChange(checked)
            }
        }
        switches[key] = sw; parent.addView(sw); return sw
    }

    private fun container(parent: LinearLayout, key: String): LinearLayout {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        containers[key] = box; parent.addView(box); return box
    }

    fun build() {
        val activityBox = act.findViewById<LinearLayout>(R.id.extras23)?: return
        val profileBox = act.findViewById<LinearLayout>(R.id.extras23Profile)
           ?: return
        buildAudioSummary(activityBox)
        buildPlateau(activityBox)
        buildWeekday(activityBox)
        buildSmartWater(activityBox)
        buildFoods(activityBox)
        buildLightIdeas(activityBox)
        buildShopping(activityBox)
        buildRule54321(activityBox)
        buildWalkTest(activityBox)
        buildStretches(activityBox)
        buildBreathing(activityBox)
        buildEmergency(profileBox)
        buildAutoDark(profileBox)
        buildLocalBackup(profileBox)
        refresh()
    }

    // ---------- 1. Résumé audio du matin ----------
    private fun buildAudioSummary(parent: LinearLayout) {
        val box = card(parent, t("🔊 Résumé audio du matin", "🔊 ملخص الصباح الصوتي"))
        plainNote(box, t(
            "L'application te lit ton bilan et ton objectif du jour avec " +
                "la voix de ton téléphone, en français ou en arabe selon " +
                "la langue choisie.",
            "يقرأ لك التطبيق حصيلتك وهدف اليوم بصوت هاتفك، بالفرنسية أو " +
                "العربية حسب اللغة المختارة."
        ))
        note(box, "audioSummary")
        val r = row(box)
        rowButton(r, t("▶️ Écouter mon résumé", "▶️ استمع إلى ملخصي")) {
            MorningVoice.speak(act, Data26.morningSummaryText(act))
        }
        rowButton(r, t("⏹️ Arrêter", "⏹️ إيقاف")) { MorningVoice.stop() }
        switchRow(box, "ttsAdvice",
            t("Lire aussi le résumé avec le conseil du Coach IA du matin",
                "قراءة الملخص أيضا مع نصيحة المدرب الذكي الصباحية")
        ) { checked ->
            Data26.putBool(act, "v26_tts_advice", checked)
            toast(if (checked) t(
                "Activé : le résumé sera lu avec le conseil du matin " +
                    "(seulement si le conseil est activé et ta clé API " +
                    "enregistrée, comme tu l'as demandé).",
                "تم التفعيل: سيُقرأ الملخص مع نصيحة الصباح (فقط إذا كانت " +
                    "النصيحة مفعلة ومفتاحك مسجلا، كما طلبت)."
            ) else t("Lecture automatique désactivée.",
                "تم إيقاف القراءة التلقائية."))
        }
    }

    // ---------- 2. Alerte plateau ----------
    private fun buildPlateau(parent: LinearLayout) {
        val box = card(parent, t("📉 Alerte plateau", "📉 تنبيه الثبات"))
        note(box, "plateau")
    }

    private fun plateauText(): String {
        val entries = Prefs.weightEntries(act)
        val cutoff = Prefs.dayKey(21)
        val recent = entries.filter { it.first >= cutoff }
        val span = if (recent.size >= 2)
            Data25.daysBetween(recent.first().first, recent.last().first) else 0
        if (recent.size < 3 || span < 14) return t(
            "Pas encore assez de pesées pour détecter un plateau : il faut " +
                "au moins 3 pesées étalées sur 2 semaines. Continue ta " +
                "pesée hebdomadaire.",
            "لا توجد قياسات كافية بعد لكشف الثبات: يلزم 3 قياسات على الأقل " +
                "على مدى أسبوعين. واصل وزنك الأسبوعي."
        )
        val first = recent.first().second
        val last = recent.last().second
        val variation = last - first
        val range = (recent.maxOf { it.second } - recent.minOf { it.second })
        return if (abs(variation) <= 0.5 && range <= 1.2) t(
            "🟠 Plateau détecté : ton poids est stable depuis $span jours " +
                "(${ "%.1f".format(last)} kg, variation ${"%+.1f".format(variation)} kg). " +
                "C'est normal dans une perte de poids, le corps s'adapte.\n" +
                "Petits ajustements simples à essayer, un à la fois :\n" +
                "• +1 000 pas par jour cette semaine\n" +
                "• Remplacer le thé sucré par un thé sans sucre\n" +
                "• Avancer ton heure d'arrêt des repas de 30 minutes\n" +
                "• Vérifier tes protéines (objectif dans l'onglet Activité)\n" +
                "• Bien dormir : le manque de sommeil bloque souvent la perte",
            "🟠 تم كشف ثبات: وزنك مستقر منذ $span يوما " +
                "(${ "%.1f".format(last)} كلغ، التغير ${"%+.1f".format(variation)} كلغ). " +
                "هذا طبيعي أثناء فقدان الوزن، الجسم يتأقلم.\n" +
                "تعديلات بسيطة للتجربة، واحدا تلو الآخر:\n" +
                "• +1000 خطوة في اليوم هذا الأسبوع\n" +
                "• استبدال الأتاي المحلى بأتاي دون سكر\n" +
                "• تقديم ساعة التوقف عن الأكل 30 دقيقة\n" +
                "• التحقق من البروتينات (الهدف في تبويب النشاط)\n" +
                "• النوم الجيد: قلة النوم تعيق الفقدان غالبا"
        ) else if (variation < -0.5) t(
            "🟢 Pas de plateau : ${"%+.1f".format(variation)} kg sur les " +
                "$span derniers jours. Continue comme ça!",
            "🟢 لا ثبات: ${"%+.1f".format(variation)} كلغ في آخر $span يوما. " +
                "واصل هكذا!"
        ) else t(
            "🟡 Ton poids a un peu remonté (${"%+.1f".format(variation)} kg " +
                "sur $span jours). Pas de panique : regarde ton eau, ton " +
                "sommeil et tes repas de la semaine, puis reprends le rythme.",
            "🟡 ارتفع وزنك قليلا (${"%+.1f".format(variation)} كلغ في $span يوما). " +
                "لا داعي للقلق: راجع ماءك ونومك ووجبات الأسبوع، ثم استعد الإيقاع."
        )
    }

    // ---------- 3. Meilleur jour de la semaine ----------
    private fun buildWeekday(parent: LinearLayout) {
        val box = card(parent, t("📅 Tes jours de la semaine",
            "📅 أيام أسبوعك"))
        note(box, "weekday")
    }

    private fun weekdayText(): String {
        val sums = LongArray(8); val counts = IntArray(8)
        for (ago in 0 until 56) {
            val steps = Prefs.bestStepsForDay(act, Prefs.dayKey(ago))
            if (steps <= 0) continue
            val cal = Calendar.getInstance()
            cal.add(Calendar.DAY_OF_YEAR, -ago)
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            sums[dow] += steps; counts[dow]++
        }
        val totalDays = counts.sum()
        if (totalDays < 14) return t(
            "Pas encore assez de données : il faut au moins 14 jours de pas " +
                "comptés pour comparer tes jours de semaine (tu en as " +
                "$totalDays). Synchronise Google Fit chaque jour.",
            "بيانات غير كافية بعد: يلزم 14 يوما على الأقل من الخطوات " +
                "لمقارنة أيام الأسبوع (لديك $totalDays). زامن Google Fit كل يوم."
        )
        val order = listOf(
            Calendar.MONDAY to t("Lundi", "الاثنين"),
            Calendar.TUESDAY to t("Mardi", "الثلاثاء"),
            Calendar.WEDNESDAY to t("Mercredi", "الأربعاء"),
            Calendar.THURSDAY to t("Jeudi", "الخميس"),
            Calendar.FRIDAY to t("Vendredi", "الجمعة"),
            Calendar.SATURDAY to t("Samedi", "السبت"),
            Calendar.SUNDAY to t("Dimanche", "الأحد")
        )
        val averages = order.map { (dow, name) ->
            name to if (counts[dow] > 0) (sums[dow] / counts[dow]).toInt() else 0
        }
        val withData = averages.filter { it.second > 0 }
        val best = withData.maxByOrNull { it.second }
        val worst = withData.minByOrNull { it.second }
        val lines = averages.joinToString("\n") { (name, avg) ->
            val mark = when (name) {
                best?.first -> " 🏆"
                worst?.first -> " 🐢"
                else -> ""
            }
            if (avg > 0) "• $name : $avg pas en moyenne$mark"
            else "• $name : " + t("pas de données", "لا بيانات")
        }
        return t(
            "Moyennes sur les 8 dernières semaines :\n$lines\n" +
                "🏆 Ton meilleur jour : ${best?.first}. " +
                "🐢 Ton point faible : ${worst?.first} — prévois une " +
                "marche ce jour-là.",
            "المعدلات في آخر 8 أسابيع:\n$lines\n" +
                "🏆 أفضل يوم لديك: ${best?.first}. " +
                "🐢 نقطة ضعفك: ${worst?.first} — خطط لمشية في ذلك اليوم."
        )
    }

    // ---------- 4. Objectif eau intelligent ----------
    private fun buildSmartWater(parent: LinearLayout) {
        val box = card(parent, t("💧 Objectif eau intelligent",
            "💧 هدف الماء الذكي"))
        note(box, "smartWater")
        plainNote(box, t(
            "Météo de ta ville (optionnel) : nom, latitude, longitude. " +
                "Sans ville renseignée, règle la chaleur à la main ci-dessous.",
            "طقس مدينتك (اختياري): الاسم، خط العرض، خط الطول. دون مدينة، " +
                "اضبط الحرارة يدويا أسفله."
        ))
        editText(box, "weatherCity", t("Ta ville", "مدينتك"))
            .setText(Data26.weatherCity(act))
        editText(box, "weatherLat", t("Latitude (ex. 33,59)", "خط العرض"))
            .setText(Data26.weatherLat(act)?.toString() ?: "")
        editText(box, "weatherLon", t("Longitude (ex. -7,62)", "خط الطول"))
            .setText(Data26.weatherLon(act)?.toString() ?: "")
        button(box, t("💾 Enregistrer ma ville météo", "💾 حفظ مدينة الطقس")) {
            val city = edits["weatherCity"]?.text?.toString()?.trim().orEmpty()
            val lat = edits["weatherLat"]?.text?.toString()
                ?.replace(',', '.')?.toDoubleOrNull()
            val lon = edits["weatherLon"]?.text?.toString()
                ?.replace(',', '.')?.toDoubleOrNull()
            if (city.isBlank() || lat == null || lon == null ||
                lat !in -90.0..90.0 || lon !in -180.0..180.0
            ) {
                toast(t(
                    "Entre un nom de ville, une latitude (-90 à 90) et " +
                        "une longitude (-180 à 180) valides.",
                    "أدخل اسم مدينة وخط عرض (-90 إلى 90) وخط طول " +
                        "(-180 إلى 180) صالحين."
                ))
            } else {
                Data26.setWeatherPlace(act, city, lat, lon)
                toast(t("Ville météo enregistrée : $city.",
                    "تم حفظ مدينة الطقس: $city."))
                refresh()
            }
        }
        val r = row(box)
        rowButton(r, t("🌡️ Météo de ma ville", "🌡️ طقس مدينتي")) { fetchWeather() }
        rowButton(r, t("✅ Appliquer le conseil", "✅ تطبيق النصيحة")) {
            val rec = Data26.recommendedGlasses(act)
            Data26.putInt(act, "v26_water_goal", rec)
            toast(t("Objectif eau réglé à $rec verres par jour.",
                "تم ضبط هدف الماء إلى $rec كأس في اليوم."))
            refresh()
        }
        plainNote(box, t(
            "Ou règle la chaleur toi-même si la météo ne répond pas :",
            "أو اضبط الحرارة بنفسك إذا لم يستجب الطقس:"
        ))
        val r2 = row(box)
        listOf(
            0 to t("Froid", "بارد"), 1 to t("Normal", "عادي"),
            2 to t("Chaud", "حار"), 3 to t("Très chaud", "حار جدا")
        ).forEach { (level, label) ->
            rowButton(r2, label) {
                Data26.putInt(act, "v26_heat_level", level)
                refresh()
            }
        }
    }

    private fun fetchWeather() {
        val city = Data26.weatherCity(act)
        val lat = Data26.weatherLat(act)
        val lon = Data26.weatherLon(act)
        if (city.isBlank() || lat == null || lon == null) {
            toast(t(
                "Renseigne d'abord ta ville, sa latitude et sa longitude " +
                    "ci-dessus, ou règle la chaleur à la main.",
                "أدخل أولا مدينتك وخط عرضها وخط طولها أعلاه، أو اضبط " +
                    "الحرارة يدويا."
            ))
            return
        }
        toast(t("Je demande la météo de $city…", "أطلب طقس $city…"))
        Thread {
            try {
                val url = URL(
                    "https://api.open-meteo.com/v1/forecast" +
                        "?latitude=$lat&longitude=$lon" +
                        "&daily=temperature_2m_max&forecast_days=1" +
                        "&timezone=auto"
                )
                val conn = url.openConnection()
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                val body = conn.getInputStream().bufferedReader().readText()
                val temp = JSONObject(body).getJSONObject("daily")
                    .getJSONArray("temperature_2m_max").getDouble(0)
                Data26.putStr(act, "v26_weather",
                    "$temp|${Prefs.todayKey()}")
                act.runOnUiThread {
                    toast(t(
                        "$city aujourd'hui : ${"%.0f".format(temp)} °C max.",
                        "$city اليوم: ${"%.0f".format(temp)} درجة كحد أقصى."
                    ))
                    refresh()
                }
            } catch (e: Exception) {
                act.runOnUiThread {
                    toast(t(
                        "Météo indisponible (pas de réseau?). Règle la " +
                            "chaleur toi-même avec les boutons ci-dessous.",
                        "الطقس غير متاح (لا شبكة؟). اضبط الحرارة بنفسك " +
                            "بالأزرار أسفله."
                    ))
                }
            }
        }.start()
    }

    private fun smartWaterText(): String {
        val kg = Prefs.weightEntries(act).lastOrNull()?.second
        val rec = Data26.recommendedGlasses(act)
        val goal = Data26.waterGoal(act)
        val today = Prefs.waterCountToday(act)
        val temp = Data26.weatherTemp(act)
        val city = Data26.weatherCity(act)
        val heatText = if (temp != null && temp.second == Prefs.todayKey()) t(
            "Météo ${city.ifBlank { "de ta ville" }} aujourd'hui : " +
                "${"%.0f".format(temp.first)} °C max.",
            "طقس ${city.ifBlank { "مدينتك" }} اليوم: " +
                "${"%.0f".format(temp.first)} درجة كحد أقصى."
        ) else t(
            "Chaleur réglée à la main (renseigne ta ville puis touche " +
                "« Météo de ma ville » pour la température réelle, " +
                "source gratuite sans clé).",
            "الحرارة مضبوطة يدويا (أدخل مدينتك ثم اضغط «طقس مدينتي» " +
                "للحرارة الحقيقية، مصدر مجاني دون مفتاح)."
        )
        val weightText = if (kg!= null) t(
            "Selon ton poids (${"%.1f".format(kg)} kg, environ 35 ml par kilo) " +
                "et la chaleur, je te conseille $rec verres par jour.",
            "حسب وزنك (${"%.1f".format(kg)} كلغ، حوالي 35 مل لكل كيلو) " +
                "والحرارة، أنصحك بـ $rec كأس في اليوم."
        ) else t(
            "Enregistre ton poids pour un conseil précis. Pour l'instant, " +
                "conseil estimé : $rec verres par jour.",
            "سجّل وزنك لنصيحة دقيقة. حاليا، النصيحة التقديرية: $rec كأس في اليوم."
        )
        return "$weightText\n$heatText\n" + t(
            "Ton objectif actuel : $goal verres. Aujourd'hui : $today verre(s). " +
                "Rien ne change sans ton accord : touche « Appliquer le " +
                "conseil » si tu veux adopter les $rec verres.",
            "هدفك الحالي: $goal كأس. اليوم: $today كأس. لا يتغير شيء دون " +
                "موافقتك: اضغط «تطبيق النصيحة» إذا أردت اعتماد $rec كأس."
        )
    }

    // ---------- Ajout rapide au journal des repas (v2.3) ----------
    private fun mealTypeForNow(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h < 11 -> "petit-dejeuner"
            h < 17 -> "dejeuner"
            else -> "diner"
        }
    }

    private fun addMealQuick(
        desc: String, protein: Int, kcal: Int, type: String,
        carbs: Int = 0, fat: Int = 0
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
               .put("photo", "")
        )
        Data23.saveMeals(act, list)
        act.refreshAllPublic()
    }

    // ---------- 5. Aliments marocains ----------
    private fun buildFoods(parent: LinearLayout) {
        val box = card(parent, t("🇲🇦 Aliments marocains",
            "🇲🇦 الأطعمة المغربية"))
        plainNote(box, t(
            "${MoroccanFoods.ALL.size} aliments du quotidien avec calories " +
                "estimées par portion, avec protéines, glucides et " +
                "graisses estimés. Cherche un aliment, puis touche " +
                "« + Journal » pour l'ajouter à tes repas du jour. " +
                "Valeurs approximatives, selon la recette et la portion.",
            "${MoroccanFoods.ALL.size} طعاما يوميا مع سعرات تقديرية لكل حصة. " +
                "ابحث عن طعام، ثم اضغط «+ اليوميات» لإضافته إلى وجبات اليوم. " +
                "قيم تقريبية، حسب الوصفة والحصة."
        ))
        editText(box, "foodSearch",
            t("Chercher : tajine, harira, msemen…", "ابحث: طاجين، حريرة، مسمن…"))
        button(box, t("🔎 Chercher", "🔎 بحث")) { refreshFoods() }
        container(box, "foods")
    }

    private fun refreshFoods() {
        val box = containers["foods"]?: return
        box.removeAllViews()
        val query = edits["foodSearch"]?.text?.toString()?.trim()
           ?.lowercase(Locale.FRANCE).orEmpty()
        val matches = MoroccanFoods.ALL.filter { food ->
            query.isEmpty() || food.fr.lowercase(Locale.FRANCE).contains(query) ||
                food.ar.contains(query)
        }.take(if (query.isEmpty()) 8 else 15)
        if (matches.isEmpty()) {
            plainNote(box, t(
                "Aucun aliment trouvé pour « $query ». Essaie : tajine, " +
                    "couscous, harira, sardines…",
                "لم يتم العثور على طعام لـ «$query». جرّب: طاجين، كسكس، " +
                    "حريرة، سردين…"
            ))
            return
        }
        if (query.isEmpty()) plainNote(box, t(
            "Les plus fréquents (cherche pour voir les ${MoroccanFoods.ALL.size}) :",
            "الأكثر شيوعا (ابحث لرؤية ${MoroccanFoods.ALL.size}):"
        ))
        val p = AppTheme.current(act)
        for (food in matches) {
            val name = if (I18n.isArabic(act)) food.ar else food.fr
            val portion = if (I18n.isArabic(act)) food.portionAr else food.portionFr
            val r = row(box)
            val label = TextView(act).apply {
                text = t(
                    "$name ($portion) — ~${food.kcal} kcal, " +
                        "${food.protein} g protéines, ${food.carbs} g " +
                        "glucides, ${food.fat} g graisses (estimations)",
                    "$name ($portion) — ~${food.kcal} سعرة، " +
                        "${food.protein} غ بروتين، ${food.carbs} غ " +
                        "كربوهيدرات، ${food.fat} غ دهون (تقديرات)"
                )
                textSize = 15f; setTextColor(p.soft)
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 2.2f
                ).apply { topMargin = dp(10) }
            }
            r.addView(label)
            rowButton(r, t("+ Journal", "+ اليوميات")) {
                addMealQuick(
                    "$name ($portion, ~${food.kcal} kcal)",
                    food.protein, food.kcal, mealTypeForNow(),
                    food.carbs, food.fat
                )
                toast(t("✅ $name ajouté à ton journal des repas.",
                    "✅ تمت إضافة $name إلى يوميات وجباتك."))
            }
        }
    }

    // ---------- 6. Idées de repas légers du soir ----------
    private fun buildLightIdeas(parent: LinearLayout) {
        val box = card(parent, t("🌙 Idées de repas légers du soir",
            "🌙 أفكار وجبات مسائية خفيفة"))
        note(box, "ideasIntro")
        container(box, "ideas")
        button(box, t("🔄 Autres idées", "🔄 أفكار أخرى")) {
            ideaOffset = (ideaOffset + 3) % LightIdeas.ALL.size
            refreshIdeas()
        }
    }

    private fun todaysIdeas(): List<LightIdea> {
        val day = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
        val start = (day + ideaOffset) % LightIdeas.ALL.size
        return (0 until 3).map { LightIdeas.ALL[(start + it) % LightIdeas.ALL.size] }
    }

    private fun refreshIdeas() {
        val stop = "%02d:%02d".format(Prefs.stopHour(act), Prefs.stopMinute(act))
        texts["ideasIntro"]?.text = if (Data23.ramadan(act)) t(
            "Mode Ramadan : idées légères pour le ftour et le s'hour, " +
                "avant l'heure limite. Touche « + Journal » quand tu " +
                "manges, ou « 🛒 Courses » pour ajouter les ingrédients " +
                "à ta liste.",
            "وضع رمضان: أفكار خفيفة للفطور والسحور، قبل الوقت المحدد. " +
                "اضغط «+ اليوميات» عند الأكل، أو «🛒 التسوق» لإضافة " +
                "المكونات إلى قائمتك."
        ) else t(
            "Suggestions locales et légères pour ce soir, avant ton heure " +
                "d'arrêt des repas ($stop). Touche « + Journal » quand tu " +
                "manges, ou « 🛒 Courses » pour ajouter les ingrédients " +
                "à ta liste.",
            "اقتراحات محلية وخفيفة لهذا المساء، قبل ساعة التوقف عن الأكل " +
                "($stop). اضغط «+ اليوميات» عند الأكل، أو «🛒 التسوق» " +
                "لإضافة المكونات إلى قائمتك."
        )
        val box = containers["ideas"]?: return
        box.removeAllViews()
        val p = AppTheme.current(act)
        for (idea in todaysIdeas()) {
            val name = if (I18n.isArabic(act)) idea.ar else idea.fr
            plainNote(box, t("• $name — ~${idea.kcal} kcal",
                "• $name — ~${idea.kcal} سعرة")).setTextColor(p.text)
            val r = row(box)
            rowButton(r, t("+ Journal", "+ اليوميات")) {
                addMealQuick("$name (~${idea.kcal} kcal)", 0, idea.kcal, "diner")
                toast(t("✅ Repas du soir ajouté à ton journal.",
                    "✅ تمت إضافة وجبة المساء إلى يومياتك."))
            }
            rowButton(r, t("🛒 Courses", "🛒 التسوق")) {
                val ingredients = if (I18n.isArabic(act))
                    idea.ingredientsAr else idea.ingredientsFr
                addShoppingItems(ingredients)
                toast(t("🛒 Ingrédients ajoutés à ta liste de courses.",
                    "🛒 تمت إضافة المكونات إلى قائمة التسوق."))
                refreshShopping()
            }
        }
    }

    // ---------- 7. Liste de courses santé ----------
    private fun shoppingItems(): MutableList<JSONObject> =
        Data23.listOf(act, "v26_shopping")

    private fun saveShopping(list: List<JSONObject>) =
        Data23.saveList(act, "v26_shopping", list, cap = 200)

    private fun addShoppingItems(names: List<String>) {
        val list = shoppingItems()
        val existing = list.map { it.optString("name").lowercase() }.toSet()
        for (name in names) {
            if (name.lowercase()!in existing) {
                list.add(JSONObject().put("name", name).put("done", false))
            }
        }
        saveShopping(list)
    }

    private fun buildShopping(parent: LinearLayout) {
        val box = card(parent, t("🛒 Liste de courses santé",
            "🛒 قائمة التسوق الصحية"))
        plainNote(box, t(
            "Génère ta liste depuis les idées de repas du soir, ajoute tes " +
                "propres articles, coche au marché, puis partage la liste " +
                "en texte (WhatsApp, etc.).",
            "أنشئ قائمتك من أفكار وجبات المساء، أضف موادك الخاصة، ضع علامة " +
                "في السوق، ثم شارك القائمة كنص (واتساب، إلخ)."
        ))
        container(box, "shopping")
        editText(box, "shoppingAdd",
            t("Ajouter un article, par exemple : tomates",
                "أضف مادة، مثال: طماطم"))
        val r = row(box)
        rowButton(r, t("➕ Ajouter", "➕ إضافة")) {
            val name = edits["shoppingAdd"]?.text?.toString()?.trim().orEmpty()
            if (name.isNotEmpty()) {
                addShoppingItems(listOf(name))
                edits["shoppingAdd"]?.setText("")
                refreshShopping()
            }
        }
        rowButton(r, t("🌙 Depuis les idées du soir", "🌙 من أفكار المساء")) {
            val names = todaysIdeas().flatMap {
                if (I18n.isArabic(act)) it.ingredientsAr else it.ingredientsFr
            }
            addShoppingItems(names)
            toast(t("🛒 Liste générée depuis les idées du soir.",
                "🛒 تم إنشاء القائمة من أفكار المساء."))
            refreshShopping()
        }
        val r2 = row(box)
        rowButton(r2, t("📤 Partager la liste", "📤 مشاركة القائمة")) {
            shareShopping()
        }
        rowButton(r2, t("🧹 Retirer les cochés", "🧹 حذف المعلّمة")) {
            saveShopping(shoppingItems().filter {!it.optBoolean("done") })
            refreshShopping()
        }
    }

    private fun refreshShopping() {
        val box = containers["shopping"]?: return
        box.removeAllViews()
        val list = shoppingItems()
        if (list.isEmpty()) {
            plainNote(box, t(
                "Ta liste est vide. Génère-la depuis les idées du soir ou " +
                    "ajoute un article ci-dessous.",
                "قائمتك فارغة. أنشئها من أفكار المساء أو أضف مادة أسفله."
            ))
            return
        }
        val p = AppTheme.current(act)
        list.forEachIndexed { index, item ->
            val check = CheckBox(act).apply {
                text = item.optString("name")
                textSize = 16f
                setTextColor(p.text)
                isChecked = item.optBoolean("done")
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnCheckedChangeListener { _, checked ->
                    val current = shoppingItems()
                    if (index in current.indices) {
                        current[index].put("done", checked)
                        saveShopping(current)
                    }
                }
            }
            box.addView(check)
        }
        val done = list.count { it.optBoolean("done") }
        plainNote(box, t("$done/${list.size} article(s) coché(s).",
            "$done/${list.size} مادة معلّمة."))
    }

    private fun shareShopping() {
        val list = shoppingItems()
        if (list.isEmpty()) {
            toast(t("Ta liste de courses est vide.",
                "قائمة التسوق فارغة."))
            return
        }
        val text = t("🛒 Liste de courses santé — Santé\n",
            "🛒 قائمة التسوق الصحية — صحة\n") +
            list.joinToString("\n") {
                (if (it.optBoolean("done")) "✅ " else "⬜ ") +
                    it.optString("name")
            }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        act.startActivity(Intent.createChooser(intent,
            t("Partager ma liste de courses", "مشاركة قائمة التسوق")))
    }


    // ---------- v2.9.3 : Courses 5-4-3-2-1 (aliments marocains) ----------
    private data class RuleItem(val fr: String, val ar: String, val protein: Int = 0)
    private data class RuleCat(
        val key: String, val target: Int,
        val titleFr: String, val titleAr: String,
        val items: List<RuleItem>
    )

    private val ruleCats = listOf(
        RuleCat("proteines", 5, "5 protéines", "5 بروتينات", listOf(
            RuleItem("Sardines", "السردين", 30),
            RuleItem("Poulet", "الدجاج", 35),
            RuleItem("Œufs", "البيض", 13),
            RuleItem("Viande maigre", "لحم قليل الدهن", 30),
            RuleItem("Yaourt nature / raïb allégé", "ياغورت طبيعي / رايب خفيف", 6),
            RuleItem("Poisson blanc", "السمك الأبيض", 33),
            RuleItem("Thon", "التونة", 26)
        )),
        RuleCat("fibres", 4, "4 fibres", "4 ألياف", listOf(
            RuleItem("Lentilles", "العدس"),
            RuleItem("Pois chiches", "الحمص"),
            RuleItem("Loubia", "اللوبيا"),
            RuleItem("Bissara", "البصارة"),
            RuleItem("Légumes de saison", "خضار الموسم"),
            RuleItem("Oranges", "البرتقال"),
            RuleItem("Pommes", "التفاح"),
            RuleItem("Kiwi", "الكيوي")
        )),
        RuleCat("glucides", 3, "3 glucides", "3 سكريات", listOf(
            RuleItem("Pain complet", "خبز كامل"),
            RuleItem("Couscous", "الكسكس"),
            RuleItem("Riz", "الأرز"),
            RuleItem("Pommes de terre", "البطاطس"),
            RuleItem("Avoine", "الشوفان"),
            RuleItem("Pâtes", "المعكرونة")
        )),
        RuleCat("graisses", 2, "2 bonnes graisses", "2 دهون جيدة", listOf(
            RuleItem("Huile d'olive", "زيت الزيتون"),
            RuleItem("Amandes", "اللوز"),
            RuleItem("Noix", "الجوز"),
            RuleItem("Avocat", "الأفوكادو")
        )),
        RuleCat("plaisir", 1, "1 plaisir", "1 متعة", listOf(
            RuleItem("Chocolat noir", "شوكولاتة سوداء"),
            RuleItem("Dattes (petite quantité)", "التمر (كمية صغيرة)"),
            RuleItem("Fromage", "الجبن")
        ))
    )

    private fun ruleData(): JSONObject = Data23.obj(act, "v293_rule")
    private fun saveRuleData(o: JSONObject) = Data23.saveObj(act, "v293_rule", o)

    private fun ruleSelected(): MutableSet<String> {
        val arr = ruleData().optJSONArray("sel")?: JSONArray()
        return (0 until arr.length()).map { arr.optString(it) }
           .filter { it.isNotBlank() }.toMutableSet()
    }

    private fun ruleCustom(): MutableList<JSONObject> {
        val arr = ruleData().optJSONArray("custom")?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
           .toMutableList()
    }

    private fun saveRule(sel: Set<String>, custom: List<JSONObject>) {
        val o = JSONObject()
        o.put("sel", JSONArray(sel.toList()))
        o.put("custom", JSONArray(custom))
        saveRuleData(o)
    }

    private fun ruleItemsFor(cat: RuleCat): List<RuleItem> =
        cat.items + ruleCustom().filter { it.optString("cat") == cat.key }
           .map { RuleItem(it.optString("name"), it.optString("name")) }

    private fun buildRule54321(parent: LinearLayout) {
        val box = card(parent, t("🧺 Courses 5-4-3-2-1",
            "🧺 تسوق 5-4-3-2-1"))
        note(box, "ruleIntro")
        container(box, "rule54321")
        note(box, "ruleStatus")
        note(box, "ruleMeal")
        editText(box, "ruleAdd",
            t("Ajouter ton aliment, par exemple : dinde",
                "أضف طعامك، مثال: ديك رومي"))
        button(box, t("➕ Ajouter mon aliment à une catégorie",
            "➕ إضافة طعامي إلى فئة")) {
            val name = edits["ruleAdd"]?.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                toast(t("Écris d'abord le nom de l'aliment.",
                    "اكتب اسم الطعام أولا."))
            } else {
                val labels = ruleCats.map {
                    if (I18n.isArabic(act)) it.titleAr else it.titleFr
                }.toTypedArray()
                AlertDialog.Builder(act)
                   .setTitle(t("Dans quelle catégorie?", "في أي فئة؟"))
                   .setItems(labels) { _, which ->
                        val cat = ruleCats[which]
                        val custom = ruleCustom()
                        if (custom.none {
                                it.optString("cat") == cat.key &&
                                    it.optString("name").equals(name, true)
                            }) custom.add(JSONObject()
                               .put("cat", cat.key).put("name", name))
                        val sel = ruleSelected()
                        sel.add("${cat.key}|$name")
                        saveRule(sel, custom)
                        edits["ruleAdd"]?.setText("")
                        refreshRule54321()
                    }
                   .setNegativeButton(t("Annuler", "إلغاء"), null)
                   .show()
            }
        }
        val r = row(box)
        rowButton(r, t("🛒 Envoyer à ma liste de courses",
            "🛒 إرسال إلى قائمة التسوق")) {
            val sel = ruleSelected()
            val names = ruleCats.flatMap { cat ->
                ruleItemsFor(cat).filter { "${cat.key}|${it.fr}" in sel }
                   .map { if (I18n.isArabic(act)) it.ar else it.fr }
            }
            if (names.isEmpty()) {
                toast(t("Coche d'abord des aliments dans la règle.",
                    "علّم أولا أطعمة في القاعدة."))
            } else {
                val before = shoppingItems().size
                addShoppingItems(names)
                val added = shoppingItems().size - before
                refreshShopping()
                toast(t(
                    "🛒 $added aliment(s) ajouté(s) à ta liste de courses " +
                        "(sans doublons).",
                    "🛒 تمت إضافة $added طعام إلى قائمة التسوق (دون تكرار)."
                ))
            }
        }
        rowButton(r, t("🍽️ Proposer un repas léger",
            "🍽️ اقتراح وجبة خفيفة")) { proposeRuleMeal() }
        button(box, t("↩️ Recommencer la semaine", "↩️ إعادة بدء الأسبوع")) {
            AlertDialog.Builder(act)
               .setTitle(t("Recommencer la semaine?",
                    "إعادة بدء الأسبوع؟"))
               .setMessage(t(
                    "Toutes les coches 5-4-3-2-1 seront effacées. " +
                        "Tes aliments ajoutés à la main resteront proposés.",
                    "ستُمسح كل علامات 5-4-3-2-1. أطعمتك المضافة يدويا " +
                        "ستبقى مقترحة."
                ))
               .setPositiveButton(t("Recommencer", "إعادة البدء")) { _, _ ->
                    saveRule(emptySet(), ruleCustom())
                    texts["ruleMeal"]?.text = ""
                    refreshRule54321()
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        }
        plainNote(box, t(
            "Repères simples inspirés de la règle 5-4-3-2-1, adaptés aux " +
                "aliments marocains. Ce n'est pas un régime médical : les " +
                "quantités sont à adapter à ta faim, ton activité et " +
                "l'avis de ton médecin si besoin. Les glucides ne sont " +
                "pas supprimés, et le plaisir évite la frustration.",
            "معالم بسيطة مستوحاة من قاعدة 5-4-3-2-1، مكيفة مع الأطعمة " +
                "المغربية. ليست حمية طبية: الكميات تُكيّف مع جوعك ونشاطك " +
                "ورأي طبيبك عند الحاجة. السكريات لا تُحذف، والمتعة " +
                "تتجنب الإحباط."
        ))
    }

    private fun refreshRule54321() {
        val box = containers["rule54321"]?: return
        texts["ruleIntro"]?.text = if (Data23.ramadan(act)) t(
            "🌙 Mode Ramadan : choisis tes aliments pour le ftour et le " +
                "s'hour avec la règle 5-4-3-2-1. Coche ce que tu as " +
                "acheté ou prévu cette semaine.",
            "🌙 وضع رمضان: اختر أطعمتك للفطور والسحور بقاعدة 5-4-3-2-1. " +
                "علّم ما اشتريته أو خططت له هذا الأسبوع."
        ) else t(
            "Fais tes courses de la semaine avec la règle 5-4-3-2-1 : " +
                "coche les aliments choisis dans chaque catégorie, puis " +
                "envoie-les à ta liste de courses.",
            "قم بتسوق الأسبوع بقاعدة 5-4-3-2-1: علّم الأطعمة المختارة " +
                "في كل فئة، ثم أرسلها إلى قائمة التسوق."
        )
        box.removeAllViews()
        val sel = ruleSelected()
        val p = AppTheme.current(act)
        var totalDone = 0
        var totalTarget = 0
        for (cat in ruleCats) {
            val items = ruleItemsFor(cat)
            val done = items.count { "${cat.key}|${it.fr}" in sel }
            totalDone += min(done, cat.target)
            totalTarget += cat.target
            plainNote(box, t(
                "${cat.titleFr} — $done/${cat.target}" +
                    if (done >= cat.target) " ✅" else "",
                "${cat.titleAr} — $done/${cat.target}" +
                    if (done >= cat.target) " ✅" else ""
            )).apply {
                setTextColor(p.text); textSize = 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            for (item in items) {
                val id = "${cat.key}|${item.fr}"
                val check = CheckBox(act).apply {
                    text = if (I18n.isArabic(act)) item.ar else item.fr
                    textSize = 16f
                    setTextColor(p.text)
                    isChecked = id in sel
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    setOnCheckedChangeListener { _, checked ->
                        val current = ruleSelected()
                        if (checked) current.add(id) else current.remove(id)
                        saveRule(current, ruleCustom())
                        refreshRule54321()
                    }
                }
                box.addView(check)
            }
        }
        val proteinCat = ruleCats.first()
        val proteinEst = ruleItemsFor(proteinCat)
           .filter { "${proteinCat.key}|${it.fr}" in sel }
           .sumOf { it.protein }
        val proteinGoal = Data296.proteinGoal(act)
        val complete = totalDone >= totalTarget
        texts["ruleStatus"]?.text = buildString {
            append(t(
                "Progression totale : $totalDone/$totalTarget. ",
                "التقدم الكلي: $totalDone/$totalTarget. "
            ))
            if (complete) append(t(
                "🎉 Règle 5-4-3-2-1 complète, bravo! " +
                    "Envoie-la à ta liste de courses. ",
                "🎉 قاعدة 5-4-3-2-1 كاملة، أحسنت! " +
                    "أرسلها إلى قائمة التسوق. "
            ))
            if (proteinEst > 0) append(t(
                "Protéines : si tu manges une portion de chaque aliment " +
                    "protéiné coché dans la journée, environ $proteinEst g " +
                    "(estimation)" +
                    if (proteinGoal > 0)
                        " pour un objectif de $proteinGoal g" +
                            if (proteinEst >= proteinGoal)
                                " — objectif couvert ✅."
                            else " — pense à compléter dans la journée."
                    else " — fixe ton objectif protéines pour comparer.",
                "البروتينات: إذا أكلت حصة من كل طعام بروتيني معلّم في " +
                    "اليوم، حوالي $proteinEst غ (تقدير)" +
                    if (proteinGoal > 0)
                        " لهدف $proteinGoal غ" +
                            if (proteinEst >= proteinGoal)
                                " — الهدف مغطى ✅."
                            else " — فكر في الإكمال خلال اليوم."
                    else " — حدّد هدف البروتينات للمقارنة."
            ))
        }
    }

    private fun proposeRuleMeal() {
        val sel = ruleSelected()
        fun firstChosen(key: String): RuleItem? {
            val cat = ruleCats.first { it.key == key }
            return ruleItemsFor(cat).firstOrNull { "${cat.key}|${it.fr}" in sel }
        }
        val protein = firstChosen("proteines")
        val fiber = firstChosen("fibres")
        val carb = firstChosen("glucides")
        val fat = firstChosen("graisses")
        if (protein == null && fiber == null && carb == null) {
            toast(t(
                "Coche d'abord au moins une protéine, une fibre ou un " +
                    "glucide dans la règle.",
                "علّم أولا بروتينا أو أليافا أو سكريات في القاعدة."
            ))
            return
        }
        fun name(item: RuleItem?) =
            item?.let { if (I18n.isArabic(act)) it.ar else it.fr }
        val parts = listOfNotNull(name(protein), name(fiber), name(carb),
            name(fat)?.let { t("un peu de $it", "قليل من $it") })
        val ramadan = Data23.ramadan(act)
        val desc = parts.joinToString(" + ")
        texts["ruleMeal"]?.text = t(
            (if (ramadan) "🌙 Idée ftour/s'hour léger : " else
                "🍽️ Idée repas léger du soir : ") + desc +
                ". Touche le bouton ci-dessous pour l'ajouter à ton journal.",
            (if (ramadan) "🌙 فكرة فطور/سحور خفيف: " else
                "🍽️ فكرة وجبة مساء خفيفة: ") + desc +
                ". اضغط الزر أسفله لإضافتها إلى يومياتك."
        )
        val containerBox = containers["rule54321"]?: return
        // Bouton d'ajout au journal, recréé à chaque proposition.
        val existing = containerBox.findViewWithTag<View>("ruleMealAdd")
        if (existing!= null) containerBox.removeView(existing)
        val b = button(containerBox, t(
            "➕ Ajouter ce repas à mon journal",
            "➕ إضافة هذه الوجبة إلى يومياتي")) {
            addMealQuick(desc, protein?.protein?: 0, 0, "diner")
            toast(t("✅ Repas ajouté à ton journal.",
                "✅ تمت إضافة الوجبة إلى يومياتك."))
        }
        b.tag = "ruleMealAdd"
    }

    // ---------- 8. Test de marche 6 minutes ----------
    private fun buildWalkTest(parent: LinearLayout) {
        val box = card(parent, t("⏱️ Test de marche 6 minutes",
            "⏱️ اختبار المشي 6 دقائق"))
        plainNote(box, t(
            "Marche le plus loin possible en 6 minutes, à ton rythme " +
                "soutenu mais sans courir. La distance est mesurée par GPS " +
                "si tu l'autorises, sinon tu peux la saisir à la main. " +
                "Refais le test chaque mois pour voir ton progrès. " +
                "Arrête-toi si tu te sens mal.",
            "امشِ أبعد ما يمكن في 6 دقائق، بإيقاع سريع دون جري. تُقاس " +
                "المسافة بـ GPS إذا سمحت، وإلا يمكنك إدخالها يدويا. " +
                "أعد الاختبار كل شهر لرؤية تقدمك. توقف إذا شعرت بالتعب."
        ))
        note(box, "walkTestStatus")
        val r = row(box)
        rowButton(r, t("▶️ Démarrer le test", "▶️ بدء الاختبار")) {
            startWalkTest()
        }
        rowButton(r, t("⏹️ Arrêter", "⏹️ إيقاف")) { stopWalkTest(false) }
        editText(box, "walkTestManual",
            t("Distance à la main en mètres, par exemple 520",
                "المسافة يدويا بالأمتار، مثال 520"),
            numeric = true)
        button(box, t("💾 Enregistrer cette distance",
            "💾 تسجيل هذه المسافة")) {
            val meters = edits["walkTestManual"]?.text?.toString()
               ?.trim()?.toIntOrNull()
            if (meters == null || meters!in 50..3000) {
                toast(t("Entre une distance entre 50 et 3 000 mètres.",
                    "أدخل مسافة بين 50 و3000 متر."))
            } else {
                saveWalkTest(meters)
                edits["walkTestManual"]?.setText("")
            }
        }
        note(box, "walkTestHistory")
    }

    private fun startWalkTest() {
        if (walkTestRunning) {
            toast(t("Un test est déjà en cours.", "هناك اختبار جارٍ."))
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            act, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            awaitingLocation = true
            act.launchLocationPermission()
            return
        }
        beginWalkTest()
    }

    fun onLocationPermission(granted: Boolean) {
        if (!awaitingLocation) return
        awaitingLocation = false
        if (granted) beginWalkTest() else {
            toast(t(
                "Localisation refusée : le test démarre sans GPS, tu " +
                    "saisiras ta distance à la main à la fin.",
                "تم رفض الموقع: يبدأ الاختبار دون GPS، وستدخل مسافتك " +
                    "يدويا في النهاية."
            ))
            beginWalkTest()
        }
    }

    private fun beginWalkTest() {
        walkTestRunning = true
        walkTestDistanceM = 0.0
        walkTestLastLoc = null
        walkTestEndAt = System.currentTimeMillis() + 6 * 60_000L
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val granted = ContextCompat.checkSelfPermission(
            act, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            val lm = act.getSystemService(Context.LOCATION_SERVICE)
                as? LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    if (loc.accuracy > 40f) return
                    val prev = walkTestLastLoc
                    if (prev!= null) {
                        val d = prev.distanceTo(loc).toDouble()
                        if (d >= 3.0) walkTestDistanceM += d
                    }
                    walkTestLastLoc = loc
                }
                override fun onProviderDisabled(provider: String) {}
                override fun onProviderEnabled(provider: String) {}
                @Deprecated("deprecated")
                override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
            }
            walkTestListener = listener
            try {
                if (lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER, 3000L, 4f, listener)
                }
                if (lm?.isProviderEnabled(LocationManager.NETWORK_PROVIDER) == true) {
                    lm.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER, 5000L, 8f, listener)
                }
            } catch (e: SecurityException) {
                walkTestListener = null
            }
        }
        handler.post(walkTestTicker)
        toast(t("⏱️ Test démarré : marche 6 minutes, bon courage!",
            "⏱️ بدأ الاختبار: امشِ 6 دقائق، بالتوفيق!"))
        refreshWalkTestStatus()
    }

    private val walkTestTicker = object : Runnable {
        override fun run() {
            if (!walkTestRunning) return
            if (System.currentTimeMillis() >= walkTestEndAt) {
                stopWalkTest(true)
                return
            }
            refreshWalkTestStatus()
            handler.postDelayed(this, 1000L)
        }
    }

    private fun refreshWalkTestStatus() {
        if (!walkTestRunning) return
        val leftSec = max(0L,
            (walkTestEndAt - System.currentTimeMillis()) / 1000)
        texts["walkTestStatus"]?.text = t(
            "🚶 Test en cours : encore %d:%02d — distance GPS : %d m"
               .format(leftSec / 60, leftSec % 60,
                    walkTestDistanceM.roundToInt()),
            "🚶 الاختبار جارٍ: تبقى %d:%02d — مسافة GPS: %d م"
               .format(leftSec / 60, leftSec % 60,
                    walkTestDistanceM.roundToInt())
        )
    }

    private fun stopWalkTest(finished: Boolean) {
        if (!walkTestRunning) {
            if (!finished) toast(t("Aucun test en cours.",
                "لا اختبار جاريا."))
            return
        }
        walkTestRunning = false
        handler.removeCallbacks(walkTestTicker)
        act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lm = act.getSystemService(Context.LOCATION_SERVICE)
            as? LocationManager
        walkTestListener?.let { lm?.removeUpdates(it) }
        walkTestListener = null
        val meters = walkTestDistanceM.roundToInt()
        if (finished) {
            MorningVoice.speak(act, t(
                "Test terminé. Bravo!",
                "انتهى الاختبار. أحسنت!"
            ))
            if (meters >= 50) {
                saveWalkTest(meters)
            } else {
                texts["walkTestStatus"]?.text = t(
                    "⏱️ Test terminé, mais le GPS n'a pas mesuré assez " +
                        "($meters m). Saisis ta distance à la main " +
                        "ci-dessous si tu la connais.",
                    "⏱️ انتهى الاختبار، لكن GPS لم يقس بما يكفي " +
                        "($meters م). أدخل مسافتك يدويا أسفله إن عرفتها."
                )
                toast(t("Test terminé! Distance GPS trop faible, " +
                    "saisie manuelle possible.",
                    "انتهى الاختبار! مسافة GPS ضعيفة، الإدخال اليدوي ممكن."))
            }
        } else {
            texts["walkTestStatus"]?.text = t(
                "Test arrêté avant la fin ($meters m mesurés). " +
                    "Rien n'est enregistré.",
                "توقف الاختبار قبل النهاية ($meters م مقاسة). لم يُسجَّل شيء."
            )
        }
        refreshWalkTestHistory()
    }

    private fun saveWalkTest(meters: Int) {
        val list = Data23.listOf(act, "v26_walk_tests")
        list.add(JSONObject()
           .put("d", Prefs.todayKey())
           .put("distM", meters))
        Data23.saveList(act, "v26_walk_tests", list, cap = 60)
        texts["walkTestStatus"]?.text = t(
            "✅ Test enregistré : $meters mètres en 6 minutes. Bravo!",
            "✅ تم تسجيل الاختبار: $meters متر في 6 دقائق. أحسنت!"
        )
        toast(t("✅ $meters mètres enregistrés.",
            "✅ تم تسجيل $meters متر."))
        refreshWalkTestHistory()
    }

    private fun refreshWalkTestHistory() {
        val list = Data23.listOf(act, "v26_walk_tests")
        if (list.isEmpty()) {
            texts["walkTestHistory"]?.text = t(
                "Aucun test enregistré pour l'instant. Le premier sert de " +
                    "référence, les suivants montrent ton progrès.",
                "لا اختبار مسجل بعد. الأول مرجع، والتالية تظهر تقدمك."
            )
            return
        }
        val best = list.maxOf { it.optInt("distM") }
        val first = list.first().optInt("distM")
        val last = list.last().optInt("distM")
        val progress = last - first
        val recent = list.takeLast(6).reversed().joinToString("\n") {
            "• ${it.optString("d")} : ${it.optInt("distM")} m"
        }
        texts["walkTestHistory"]?.text = t(
            "🏆 Meilleure distance : $best m\n" +
                "Progrès depuis le premier test : ${"%+d".format(progress)} m\n" +
                "Derniers tests :\n$recent",
            "🏆 أفضل مسافة: $best م\n" +
                "التقدم منذ أول اختبار: ${"%+d".format(progress)} م\n" +
                "آخر الاختبارات:\n$recent"
        )
    }

    // ---------- 9. Étirements guidés ----------
    private fun stretchRoutines(): Pair<List<Pair<String, String>>,
        List<Pair<String, String>>> {
        val morning = listOf(
            t("Cou : incline doucement la tête à gauche, puis à droite",
                "الرقبة: أمِل رأسك بلطف إلى اليسار ثم اليمين") to "",
            t("Épaules : grands cercles lents vers l'arrière",
                "الكتفان: دوائر كبيرة بطيئة إلى الخلف") to "",
            t("Dos : debout, penche-toi vers l'avant, bras relâchés",
                "الظهر: واقفا، انحنِ إلى الأمام وذراعاك مسترخيتان") to "",
            t("Hanches : une jambe en avant, fléchis doucement",
                "الوركان: ساق إلى الأمام، اثنِ بلطف") to "",
            t("Mollets : talon au sol contre un mur, jambe tendue",
                "الساقان: الكعب على الأرض مقابل جدار، الساق ممدودة") to "",
            t("Respiration profonde : inspire en levant les bras, expire en les baissant",
                "تنفس عميق: استنشق مع رفع الذراعين، ازفر مع إنزالهما") to ""
        )
        val evening = listOf(
            t("Cou et épaules : relâche tout, secoue doucement les bras",
                "الرقبة والكتفان: أرخِ كل شيء، هز ذراعيك بلطف") to "",
            t("Dos : assis, tourne le buste à gauche puis à droite",
                "الظهر: جالسا، أدر جذعك يسارا ثم يمينا") to "",
            t("Cuisses : talon vers la fesse, tiens-toi à une chaise",
                "الفخذان: الكعب نحو الأرداف، تمسك بكرسي") to "",
            t("Mollets : pointes de pied contre le mur, pousse doucement",
                "الساقان: أطراف الأصابع مقابل الجدار، ادفع بلطف") to "",
            t("Hanches : assis, cheville sur le genou opposé, penche-toi",
                "الوركان: جالسا، الكاحل على الركبة المقابلة، انحنِ") to "",
            t("Respiration lente : expire plus longtemps que tu inspires",
                "تنفس بطيء: ازفر أطول مما تستنشق") to ""
        )
        return morning to evening
    }

    private fun buildStretches(parent: LinearLayout) {
        val box = card(parent, t("🤸 Étirements guidés 5 minutes",
            "🤸 تمارين إطالة موجهة 5 دقائق"))
        stretchBox = box
        plainNote(box, t(
            "6 exercices de 50 secondes, matin ou soir, sans forcer. " +
                "L'écran reste allumé pendant la séance.",
            "6 تمارين من 50 ثانية، صباحا أو مساء، دون إجهاد. " +
                "تبقى الشاشة مضيئة أثناء الحصة."
        ))
        note(box, "stretchStatus")
        val r = row(box)
        rowButton(r, t("🌅 Séance du matin", "🌅 حصة الصباح")) {
            startStretches(stretchRoutines().first)
        }
        rowButton(r, t("🌙 Séance du soir", "🌙 حصة المساء")) {
            startStretches(stretchRoutines().second)
        }
        val r2 = row(box)
        rowButton(r2, t("⏭️ Exercice suivant", "⏭️ التمرين التالي")) {
            if (stretchRunning) nextStretch()
        }
        rowButton(r2, t("⏹️ Arrêter", "⏹️ إيقاف")) { stopStretches(false) }
    }

    private fun startStretches(routine: List<Pair<String, String>>) {
        stretchRoutine = routine
        stretchIndex = 0
        stretchRunning = true
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        beginStretchExercise()
    }

    private fun beginStretchExercise() {
        if (stretchIndex >= stretchRoutine.size) {
            stopStretches(true)
            return
        }
        stretchLeftSec = 50
        handler.removeCallbacks(stretchTicker)
        handler.post(stretchTicker)
        refreshStretchStatus()
    }

    private val stretchTicker = object : Runnable {
        override fun run() {
            if (!stretchRunning) return
            stretchLeftSec--
            if (stretchLeftSec <= 0) {
                nextStretch()
                return
            }
            refreshStretchStatus()
            handler.postDelayed(this, 1000L)
        }
    }

    private fun nextStretch() {
        stretchIndex++
        beginStretchExercise()
    }

    private fun refreshStretchStatus() {
        if (!stretchRunning || stretchIndex >= stretchRoutine.size) return
        texts["stretchStatus"]?.text = t(
            "Exercice ${stretchIndex + 1}/${stretchRoutine.size} — " +
                "encore $stretchLeftSec s\n${stretchRoutine[stretchIndex].first}",
            "التمرين ${stretchIndex + 1}/${stretchRoutine.size} — " +
                "تبقى $stretchLeftSec ثانية\n${stretchRoutine[stretchIndex].first}"
        )
    }

    private fun stopStretches(finished: Boolean) {
        if (!stretchRunning &&!finished) return
        stretchRunning = false
        handler.removeCallbacks(stretchTicker)
        act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        texts["stretchStatus"]?.text = if (finished) t(
            "✅ Séance terminée, bravo! Bois un verre d'eau.",
            "✅ انتهت الحصة، أحسنت! اشرب كأس ماء."
        ) else t("Séance arrêtée. Reprends quand tu veux.",
            "توقفت الحصة. استأنف متى شئت.")
        if (finished) MorningVoice.speak(act,
            t("Séance d'étirements terminée. Bravo!",
                "انتهت حصة الإطالة. أحسنت!"))
    }

    // ---------- 10. Respiration et relaxation ----------
    private fun buildBreathing(parent: LinearLayout) {
        val box = card(parent, t("🫁 Respiration et relaxation",
            "🫁 التنفس والاسترخاء"))
        breathingBox = box
        plainNote(box, t(
            "Suis le cercle : il grandit quand tu inspires, reste quand tu " +
                "retiens, rétrécit quand tu expires. Bien pour le stress " +
                "et avant de dormir.",
            "تابع الدائرة: تكبر عند الاستنشاق، تبقى عند الحبس، تصغر عند " +
                "الزفير. مفيد للتوتر وقبل النوم."
        ))
        val view = BreathingView(act).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            val p = AppTheme.current(act)
            circleColor = p.accent
            trackColor = if (p.dark) 0xFF1E3D5C.toInt() else 0xFFE6ECE9.toInt()
        }
        breathingView = view
        box.addView(view)
        note(box, "breathStatus")
        val r = row(box)
        rowButton(r, t("4-4-6 Détente", "4-4-6 استرخاء")) {
            breathPattern = listOf(4, 4, 6); refreshBreathChoice()
        }
        rowButton(r, t("4-7-8 Sommeil", "4-7-8 نوم")) {
            breathPattern = listOf(4, 7, 8); refreshBreathChoice()
        }
        rowButton(r, t("4-4-4-4 Carré", "4-4-4-4 مربع")) {
            breathPattern = listOf(4, 4, 4, 4); refreshBreathChoice()
        }
        val r2 = row(box)
        listOf(2, 5, 10).forEach { minutes ->
            rowButton(r2, t("$minutes min", "$minutes دقائق")) {
                breathMinutes = minutes; refreshBreathChoice()
            }
        }
        val r3 = row(box)
        rowButton(r3, t("▶️ Commencer", "▶️ بدء")) { startBreathing() }
        rowButton(r3, t("⏹️ Arrêter", "⏹️ إيقاف")) { stopBreathing(false) }
    }

    private fun refreshBreathChoice() {
        if (breathRunning) return
        texts["breathStatus"]?.text = t(
            "Rythme ${breathPattern.joinToString("-")} secondes, " +
                "durée $breathMinutes minutes. Touche « Commencer ».",
            "الإيقاع ${breathPattern.joinToString("-")} ثوانٍ، " +
                "المدة $breathMinutes دقائق. اضغط «بدء»."
        )
    }

    private var breathPhaseStart = 0L
    private var breathPhaseIndex = 0

    private fun startBreathing() {
        if (breathRunning) return
        breathRunning = true
        breathEndAt = System.currentTimeMillis() + breathMinutes * 60_000L
        breathPhaseIndex = 0
        breathPhaseStart = System.currentTimeMillis()
        act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.post(breathTicker)
    }

    private val breathTicker = object : Runnable {
        override fun run() {
            if (!breathRunning) return
            val now = System.currentTimeMillis()
            if (now >= breathEndAt) {
                stopBreathing(true)
                return
            }
            val phaseDurMs = breathPattern[breathPhaseIndex] * 1000L
            var elapsed = now - breathPhaseStart
            if (elapsed >= phaseDurMs) {
                breathPhaseIndex =
                    (breathPhaseIndex + 1) % breathPattern.size
                breathPhaseStart = now
                elapsed = 0
            }
            val frac = elapsed.toFloat() / phaseDurMs
            val phaseName: String
            when (breathPhaseIndex) {
                0 -> {
                    breathingView?.fraction = 0.35f + 0.65f * frac
                    phaseName = t("🌬️ Inspire…", "🌬️ استنشق…")
                }
                1 -> {
                    breathingView?.fraction = 1f
                    phaseName = t("✋ Retiens…", "✋ احبس…")
                }
                2 -> {
                    breathingView?.fraction = 1f - 0.65f * frac
                    phaseName = t("💨 Expire lentement…", "💨 ازفر ببطء…")
                }
                else -> {
                    breathingView?.fraction = 0.35f
                    phaseName = t("✋ Retiens…", "✋ احبس…")
                }
            }
            val leftSec = max(0L, (breathEndAt - now) / 1000)
            texts["breathStatus"]?.text = phaseName + t(
                "  (encore %d:%02d)".format(leftSec / 60, leftSec % 60),
                "  (تبقى %d:%02d)".format(leftSec / 60, leftSec % 60)
            )
            handler.postDelayed(this, 100L)
        }
    }

    private fun stopBreathing(finished: Boolean) {
        if (!breathRunning &&!finished) return
        breathRunning = false
        handler.removeCallbacks(breathTicker)
        act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        breathingView?.fraction = 0.35f
        texts["breathStatus"]?.text = if (finished) t(
            "✅ Séance terminée. Tu devrais te sentir plus calme.",
            "✅ انتهت الحصة. يفترض أن تشعر بهدوء أكبر."
        ) else t("Séance arrêtée.", "توقفت الحصة.")
    }

    // ---------- 12. Carte d'urgence ----------
    private fun buildEmergency(parent: LinearLayout) {
        val box = profileCard(parent, t("🚑 Carte d'urgence",
            "🚑 بطاقة الطوارئ"))
        plainNote(box, t(
            "Groupe sanguin, allergies et contact à appeler en cas " +
                "d'urgence. Elle ne s'affiche que si tu l'actives, et sur " +
                "l'écran verrouillé seulement si tu l'autorises séparément " +
                "ci-dessous.",
            "فصيلة الدم والحساسية وجهة الاتصال في حالة الطوارئ. لا تظهر " +
                "إلا إذا فعّلتها، وعلى شاشة القفل فقط إذا سمحت بذلك " +
                "بشكل منفصل أسفله."
        ))
        val r = row(box)
        listOf("O+", "O-", "A+", "A-").forEach { blood ->
            rowButton(r, blood) { bloodChoice = blood; refreshEmergency() }
        }
        val r2 = row(box)
        listOf("B+", "B-", "AB+", "AB-").forEach { blood ->
            rowButton(r2, blood) { bloodChoice = blood; refreshEmergency() }
        }
        editText(box, "emergAllergies",
            t("Allergies, par exemple : pénicilline, arachides",
                "الحساسية، مثال: البنسلين، الفول السوداني"))
        editText(box, "emergName",
            t("Nom du contact d'urgence", "اسم جهة اتصال الطوارئ"))
        val phoneEdit = editText(box, "emergPhone",
            t("Téléphone du contact", "هاتف جهة الاتصال"))
        phoneEdit.inputType = InputType.TYPE_CLASS_PHONE
        button(box, t("💾 Enregistrer ma carte d'urgence",
            "💾 حفظ بطاقة الطوارئ")) {
            if (bloodChoice.isNotEmpty()) {
                Data26.putStr(act, "v26_emerg_blood", bloodChoice)
            }
            Data26.putStr(act, "v26_emerg_allergies",
                edits["emergAllergies"]?.text?.toString()?.trim().orEmpty())
            Data26.putStr(act, "v26_emerg_name",
                edits["emergName"]?.text?.toString()?.trim().orEmpty())
            Data26.putStr(act, "v26_emerg_phone",
                edits["emergPhone"]?.text?.toString()?.trim().orEmpty())
            toast(t("🚑 Carte d'urgence enregistrée.",
                "🚑 تم حفظ بطاقة الطوارئ."))
            refreshEmergency()
        }
        switchRow(box, "emergEnabled",
            t("Activer ma carte d'urgence", "تفعيل بطاقة الطوارئ")
        ) { checked ->
            Data26.putBool(act, "v26_emerg_enabled", checked)
            if (!checked) Data26.putBool(act, "v26_emerg_lock", false)
            refreshEmergency()
        }
        switchRow(box, "emergLock",
            t("L'afficher aussi sur l'écran verrouillé (avant l'empreinte)",
                "إظهارها أيضا على شاشة القفل (قبل البصمة)")
        ) { checked ->
            if (checked &&!Data26.emergencyEnabled(act)) {
                toast(t(
                    "Active d'abord la carte d'urgence ci-dessus.",
                    "فعّل أولا بطاقة الطوارئ أعلاه."
                ))
                uiUpdating = true
                switches["emergLock"]?.isChecked = false
                uiUpdating = false
            } else {
                Data26.putBool(act, "v26_emerg_lock", checked)
                refreshEmergency()
            }
        }
        note(box, "emergency")
    }

    private fun refreshEmergency() {
        if (bloodChoice.isEmpty()) {
            bloodChoice = Data26.getStr(act, "v26_emerg_blood")
        }
        uiUpdating = true
        switches["emergEnabled"]?.isChecked = Data26.emergencyEnabled(act)
        switches["emergLock"]?.isChecked = Data26.emergencyOnLock(act)
        uiUpdating = false
        // Ne pas écraser une saisie en cours.
        listOf(
            "emergAllergies" to "v26_emerg_allergies",
            "emergName" to "v26_emerg_name",
            "emergPhone" to "v26_emerg_phone"
        ).forEach { (editKey, prefKey) ->
            val e = edits[editKey]
            if (e!= null && e.text.isNullOrEmpty()) {
                e.setText(Data26.getStr(act, prefKey))
            }
        }
        texts["emergency"]?.text =
            (if (bloodChoice.isNotEmpty()) t(
                "Groupe sanguin choisi : $bloodChoice\n",
                "فصيلة الدم المختارة: $bloodChoice\n"
            ) else "") +
            if (Data26.emergencyEnabled(act)) {
                t("✅ Carte active", "✅ البطاقة مفعلة") +
                    (if (Data26.emergencyOnLock(act)) t(
                        " et visible sur l'écran verrouillé.",
                        " ومرئية على شاشة القفل."
                    ) else t(
                        ", visible seulement dans l'application déverrouillée.",
                        "، مرئية فقط داخل التطبيق بعد إلغاء القفل."
                    )) + "\n" + Data26.emergencyText(act)
            } else t(
                "Carte désactivée : rien n'est affiché nulle part.",
                "البطاقة معطلة: لا شيء يظهر في أي مكان."
            )
    }

    // ---------- 13. Mode sombre automatique ----------
    private fun buildAutoDark(parent: LinearLayout) {
        val box = profileCard(parent, t("🌙 Mode sombre automatique",
            "🌙 الوضع الليلي التلقائي"))
        plainNote(box, t(
            "Le thème Nuit Premium s'applique tout seul le soir, et ton " +
                "thème choisi revient le matin. Ton choix de thème n'est " +
                "jamais modifié.",
            "يُطبق مظهر الليل الفاخر تلقائيا في المساء، ويعود مظهرك " +
                "المختار في الصباح. اختيارك للمظهر لا يتغير أبدا."
        ))
        switchRow(box, "autoDark",
            t("Activer le mode sombre automatique",
                "تفعيل الوضع الليلي التلقائي")
        ) { checked ->
            Data26.putBool(act, "v26_autodark", checked)
            act.applyThemePublic()
            refreshAutoDark()
        }
        val r = row(box)
        rowButton(r, t("🌆 Début du soir", "🌆 بداية المساء")) {
            pickAutoDarkTime(true)
        }
        rowButton(r, t("🌅 Retour le matin", "🌅 العودة صباحا")) {
            pickAutoDarkTime(false)
        }
        note(box, "autoDark")
    }

    private fun pickAutoDarkTime(start: Boolean) {
        val current = if (start) Data26.autoDarkStart(act)
        else Data26.autoDarkEnd(act)
        TimePickerDialog(act, { _, hour, minute ->
            Data26.putInt(act,
                if (start) "v26_autodark_start" else "v26_autodark_end",
                hour * 60 + minute)
            act.applyThemePublic()
            refreshAutoDark()
        }, current / 60, current % 60, true).show()
    }

    private fun refreshAutoDark() {
        uiUpdating = true
        switches["autoDark"]?.isChecked = Data26.autoDarkEnabled(act)
        uiUpdating = false
        val start = Data23.fmtMinutes(Data26.autoDarkStart(act))
        val end = Data23.fmtMinutes(Data26.autoDarkEnd(act))
        texts["autoDark"]?.text = if (!Data26.autoDarkEnabled(act)) t(
            "Désactivé. Ton thème reste celui que tu as choisi, jour et nuit.",
            "معطل. يبقى مظهرك كما اخترته، ليلا ونهارا."
        ) else if (Data26.autoDarkActive(act)) t(
            "🌙 Mode sombre actif maintenant (de $start à $end). " +
                "Ton thème choisi reviendra à $end.",
            "🌙 الوضع الليلي نشط الآن (من $start إلى $end). " +
                "سيعود مظهرك المختار على الساعة $end."
        ) else t(
            "Activé : thème nuit de $start à $end, ton thème choisi le " +
                "reste du temps.",
            "مفعّل: مظهر الليل من $start إلى $end، ومظهرك المختار " +
                "بقية الوقت."
        )
    }

    // ---------- 15. Sauvegarde locale automatique ----------
    private fun buildLocalBackup(parent: LinearLayout) {
        val box = profileCard(parent,
            t("🗄️ Sauvegarde automatique locale",
                "🗄️ النسخ الاحتياطي المحلي التلقائي"))
        plainNote(box, t(
            "Une copie de sécurité de tes données est écrite chaque nuit " +
                "dans ton téléphone (7 dernières copies gardées), en plus " +
                "de Google Drive. Utile si un réglage ou une restauration " +
                "se passe mal.",
            "تُكتب نسخة أمان من بياناتك كل ليلة في هاتفك (تُحفظ آخر 7 " +
                "نسخ)، إضافة إلى Google Drive. مفيدة إذا ساء ضبط أو استعادة."
        ))
        switchRow(box, "localBackup",
            t("Sauvegarde locale automatique chaque nuit",
                "نسخ احتياطي محلي تلقائي كل ليلة")
        ) { checked ->
            Data26.putBool(act, "v26_local_backup", checked)
            Scheduler.scheduleAll(act)
            if (checked) Data26.writeLocalBackup(act)
            refreshLocalBackup()
        }
        button(box, t("💾 Faire une copie maintenant",
            "💾 إنشاء نسخة الآن")) {
            val file = Data26.writeLocalBackup(act)
            toast(if (file!= null) t(
                "✅ Copie locale enregistrée (${file.name}).",
                "✅ تم حفظ النسخة المحلية (${file.name})."
            ) else t("Copie impossible.", "تعذر إنشاء النسخة."))
            refreshLocalBackup()
        }
        container(box, "localBackups")
    }

    private fun refreshLocalBackup() {
        uiUpdating = true
        switches["localBackup"]?.isChecked = Data26.localBackupEnabled(act)
        uiUpdating = false
        val box = containers["localBackups"]?: return
        box.removeAllViews()
        val backups = Data26.localBackups(act)
        if (backups.isEmpty()) {
            plainNote(box, t(
                "Aucune copie locale pour l'instant.",
                "لا نسخة محلية بعد."
            ))
            return
        }
        plainNote(box, t(
            "Copies disponibles (touche pour restaurer, confirmation demandée) :",
            "النسخ المتاحة (اضغط للاستعادة، سيُطلب التأكيد):"
        ))
        for (file in backups) {
            val date = file.name
                .removePrefix("sante-").removePrefix("amine-sante-")
                .removeSuffix(".json")
            val kb = max(1L, file.length() / 1024)
            button(box, t("↩️ Restaurer la copie du $date ($kb Ko)",
                "↩️ استعادة نسخة $date ($kb كيلوبايت)")) {
                AlertDialog.Builder(act)
                   .setTitle(t("Restaurer cette copie?",
                        "استعادة هذه النسخة؟"))
                   .setMessage(t(
                        "Toutes les données actuelles seront remplacées " +
                            "par la copie du $date. Ta clé API du Coach IA " +
                            "et ton verrouillage par empreinte ne sont pas " +
                            "dans les copies et resteront inchangés.",
                        "ستُستبدل كل البيانات الحالية بنسخة $date. مفتاح " +
                            "المدرب الذكي وقفل البصمة ليسا في النسخ " +
                            "وسيبقيان دون تغيير."
                    ))
                   .setPositiveButton(t("Restaurer", "استعادة")) { _, _ ->
                        try {
                            Prefs.importJson(act, file.readText())
                            toast(t("✅ Copie du $date restaurée.",
                                "✅ تمت استعادة نسخة $date."))
                            act.recreate()
                        } catch (e: Exception) {
                            toast(t("Restauration impossible : ${e.message}",
                                "تعذرت الاستعادة: ${e.message}"))
                        }
                    }
                   .setNegativeButton(t("Annuler", "إلغاء"), null)
                   .show()
            }
        }
    }

    fun refresh() {
        texts["audioSummary"]?.text = Data26.morningSummaryText(act)
        uiUpdating = true
        switches["ttsAdvice"]?.isChecked = Data26.ttsWithAdvice(act)
        uiUpdating = false
        texts["plateau"]?.text = plateauText()
        texts["weekday"]?.text = weekdayText()
        texts["smartWater"]?.text = smartWaterText()
        refreshFoods()
        refreshIdeas()
        refreshShopping()
        refreshRule54321()
        if (!walkTestRunning) refreshWalkTestHistory()
        if (!breathRunning) refreshBreathChoice()
        refreshEmergency()
        refreshAutoDark()
        refreshLocalBackup()
    }
}
