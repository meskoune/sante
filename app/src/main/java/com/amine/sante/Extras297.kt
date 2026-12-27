package com.amine.sante

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Context
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v2.9.7 : les 5 idées retenues d'une vidéo partagée
 * (défi 32 jours avant le Ramadan, plan jour par jour), approuvées
 * le 2026-12-23, en version réaliste et douce :
 * jamais de promesse 10-12 kg, objectif honnête 2 à 4 kg.
 * 1. carte défi avec date Ramadan réglable et compte à rebours ;
 * 2. plan de repas marocain jour par jour (45 aliments existants),
 *    portions ajustées aux objectifs calories/macros v2.9.6 ;
 * 3. échanges d'aliments de même catégorie en un toucher ;
 * 4. cases du jour, jour réussi, série, historique 32 jours ;
 * 5. avertissement médecin avant de commencer et dans la carte.
 * Données dans les préférences principales : incluses sauvegardes
 * locale et Drive.
 */
object Data297 {
    fun active(c: Context) = Data23.getBool(c, "v297_active", false)
    fun startDate(c: Context): String =
        Prefs.prefs(c).getString("v297_start", "")?: ""
    fun ramadanDate(c: Context): String =
        Prefs.prefs(c).getString("v297_ramadan_date", "")?: ""

    fun setStart(c: Context, date: String) {
        Prefs.prefs(c).edit()
           .putBoolean("v297_active", true)
           .putString("v297_start", date).apply()
    }
    fun setRamadanDate(c: Context, date: String) =
        Prefs.prefs(c).edit().putString("v297_ramadan_date", date).apply()
    fun stop(c: Context) =
        Prefs.prefs(c).edit().putBoolean("v297_active", false).apply()
    fun resetProgress(c: Context) {
        Prefs.prefs(c).edit()
           .remove("v297_checks").remove("v297_swaps").apply()
    }

    private val fmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.FRANCE)

    fun parse(date: String): Calendar? = try {
        if (date.isEmpty()) null
        else Calendar.getInstance().apply {
            time = fmt.parse(date)!!
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
    } catch (e: Exception) { null }

    fun key(cal: Calendar): String = fmt.format(cal.time)

    fun addDays(date: String, days: Int): String {
        val cal = parse(date)?: Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, days)
        return key(cal)
    }

    /** Jours entre deux dates yyyy-MM-dd (b - a). */
    fun daysBetween(a: String, b: String): Int {
        val ca = parse(a)?: return 0
        val cb = parse(b)?: return 0
        return ((cb.timeInMillis - ca.timeInMillis) / 86_400_000L).toInt()
    }

    /** Jour actuel du défi : <=0 pas commencé, 1..32 en cours, >32 fini. */
    fun currentDay(c: Context): Int {
        if (!active(c) || startDate(c).isEmpty()) return 0
        return daysBetween(startDate(c), Prefs.todayKey()) + 1
    }

    fun dateOfDay(c: Context, day: Int): String =
        addDays(startDate(c).ifEmpty { Prefs.todayKey() }, day - 1)

    // --- Échanges : {jour: {"slot_index": nom FR de l'aliment}} ---
    fun swaps(c: Context): JSONObject = Data23.obj(c, "v297_swaps")
    fun swapFor(c: Context, day: Int, slot: String): String =
        swaps(c).optJSONObject(day.toString())?.optString(slot, "")?: ""
    fun setSwap(c: Context, day: Int, slot: String, foodFr: String) {
        val all = swaps(c)
        val dayObj = all.optJSONObject(day.toString())?: JSONObject()
        dayObj.put(slot, foodFr)
        all.put(day.toString(), dayObj)
        Data23.saveObj(c, "v297_swaps", all)
    }

    // --- Cases : {date: {meals/water/steps/exercise: bool}} ---
    fun checks(c: Context): JSONObject = Data23.obj(c, "v297_checks")
    fun storedCheck(c: Context, date: String, item: String): Boolean? {
        val dayObj = checks(c).optJSONObject(date)?: return null
        return if (dayObj.has(item)) dayObj.optBoolean(item) else null
    }
    fun setCheck(c: Context, date: String, item: String, value: Boolean) {
        val all = checks(c)
        val dayObj = all.optJSONObject(date)?: JSONObject()
        dayObj.put(item, value)
        all.put(date, dayObj)
        Data23.saveObj(c, "v297_checks", all)
    }

    /** Valeur automatique connue pour eau/pas/exercice, sinon null. */
    fun autoCheck(c: Context, date: String, item: String): Boolean? =
        when (item) {
            "water" -> Prefs.waterForDay(c, date) >=
                Data26.waterGoal(c).coerceAtLeast(1)
            "steps" -> {
                val s = Prefs.bestStepsForDay(c, date)
                if (s < 0) null else s >= Prefs.effectiveStepGoal(c)
            }
            "exercise" -> Data23.listOf(c, "v23_sport")
               .any { it.optString("d") == date }
            else -> null
        }

    fun effectiveCheck(c: Context, date: String, item: String): Boolean =
        storedCheck(c, date, item)?: autoCheck(c, date, item)?: false

    val ITEMS = listOf("meals", "water", "steps", "exercise")

    fun scoreOfDay(c: Context, date: String): Int =
        ITEMS.count { effectiveCheck(c, date, it) }

    /** Jour réussi : au moins 3 cases sur 4 (doux et tenable). */
    fun daySuccess(c: Context, date: String): Boolean =
        scoreOfDay(c, date) >= 3

    /** Série de jours réussis consécutifs jusqu'à aujourd'hui/hier. */
    fun streak(c: Context): Int {
        var day = currentDay(c)
        if (day <= 0) return 0
        if (day > 32) day = 32
        // Aujourd'hui pas encore réussi ne casse pas la série.
        if (!daySuccess(c, dateOfDay(c, day))) day--
        var n = 0
        while (day >= 1 && daySuccess(c, dateOfDay(c, day))) {
            n++; day--
        }
        return n
    }
}

/** Modèles de repas marocains (noms FR exacts des 45 aliments). */
object ChallengePlan {
    val BREAKFASTS = listOf(
        listOf("Œufs durs", "Pain khobz", "Thé à la menthe sans sucre"),
        listOf("Yaourt nature", "Dattes", "Café noir sans sucre"),
        listOf("Omelette berbère", "Pain khobz"),
        listOf("Fèves (bissara)", "Huile d'olive", "Thé à la menthe sans sucre"),
        listOf("Harcha", "Fromage blanc (jben)", "Thé à la menthe sans sucre"),
        listOf("Raïb", "Baghrir miel"),
        listOf("Avocat au lait", "Œufs durs"),
        listOf("Msemen", "Raïb")
    )
    val LUNCHES = listOf(
        listOf("Tajine poulet citron", "Salade marocaine"),
        listOf("Poisson grillé", "Salade marocaine", "Pain khobz"),
        listOf("Couscous poulet légumes"),
        listOf("Lentilles (aads)", "Salade marocaine"),
        listOf("Sardines grillées", "Taktouka poivrons", "Pain khobz"),
        listOf("Brochettes poulet", "Zaalouk aubergines", "Pain khobz"),
        listOf("Loubia haricots blancs", "Salade marocaine"),
        listOf("Tajine légumes", "Œufs durs"),
        listOf("Tajine kefta œufs", "Salade marocaine"),
        listOf("Poulet rôti", "Taktouka poivrons")
    )
    val DINNERS = listOf(
        listOf("Harira", "Yaourt nature"),
        listOf("Soupe de légumes (chorba)", "Fromage blanc (jben)"),
        listOf("Soupe de poisson", "Salade marocaine"),
        listOf("Omelette berbère", "Salade marocaine"),
        listOf("Yaourt nature", "Salade marocaine", "Pain khobz"),
        listOf("Tajine légumes"),
        listOf("Œufs durs", "Zaalouk aubergines"),
        listOf("Lentilles (aads)", "Thé à la menthe sans sucre")
    )
    val SNACKS = listOf(
        listOf("Yaourt nature"),
        listOf("Amandes"),
        listOf("Dattes", "Thé à la menthe sans sucre"),
        listOf("Jus d'orange frais"),
        listOf("Noix"),
        listOf("Olives", "Fromage blanc (jben)"),
        listOf("Raïb")
    )

    /** Catégories d'échange : même famille, macros recalculées. */
    val CATEGORIES: List<List<String>> = listOf(
        // Protéines principales
        listOf("Poisson grillé", "Sardines grillées", "Brochettes poulet",
            "Poulet rôti", "Tajine poulet citron", "Brochettes bœuf",
            "Œufs durs", "Omelette berbère", "Soupe de poisson"),
        // Légumineuses
        listOf("Lentilles (aads)", "Loubia haricots blancs",
            "Fèves (bissara)", "Harira"),
        // Féculents / pains
        listOf("Pain khobz", "Harcha", "Msemen", "Baghrir miel",
            "Couscous poulet légumes", "Couscous tfaya"),
        // Produits laitiers légers
        listOf("Yaourt nature", "Raïb", "Fromage blanc (jben)"),
        // Soupes légères
        listOf("Soupe de légumes (chorba)", "Harira", "Soupe de poisson"),
        // Salades / légumes
        listOf("Salade marocaine", "Zaalouk aubergines",
            "Taktouka poivrons", "Tajine légumes"),
        // Collations
        listOf("Amandes", "Noix", "Dattes", "Olives",
            "Jus d'orange frais", "Yaourt nature", "Raïb"),
        // Boissons
        listOf("Thé à la menthe sans sucre", "Café noir sans sucre",
            "Thé à la menthe sucré", "Jus d'orange frais")
    )

    fun alternatives(foodFr: String): List<String> =
        CATEGORIES.firstOrNull { foodFr in it }
           ?.filter { it!= foodFr }?: emptyList()

    fun food(fr: String): MoroccanFood =
        MoroccanFoods.ALL.firstOrNull { it.fr == fr }
           ?: MoroccanFoods.ALL.first()

    /** Rotation variée : le modèle avance chaque jour et chaque semaine. */
    fun planFor(day: Int): List<Pair<String, List<String>>> {
        val d = day.coerceIn(1, 32) - 1
        val week = d / 7
        fun pick(list: List<List<String>>, offset: Int) =
            list[(d + week * 2 + offset) % list.size]
        return listOf(
            "petit-dejeuner" to pick(BREAKFASTS, 0),
            "dejeuner" to pick(LUNCHES, 3),
            "collation" to pick(SNACKS, 1),
            "diner" to pick(DINNERS, 5)
        )
    }
}

class Extras297(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private var statusNote: TextView? = null
    private var planBox: LinearLayout? = null
    private var checksBox: LinearLayout? = null
    private var historyNote: TextView? = null
    private var progress: ProgressBar? = null
    private var viewedDay: Int = 1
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
        "⚠️ Avant de commencer, parle-en à ton médecin, surtout en " +
            "cas de diabète, de thyroïde, de traitement en cours, de " +
            "grossesse ou d'allaitement. Ce défi est un repère doux, " +
            "pas un régime médical. Objectif honnête : 2 à 4 kg en " +
            "32 jours, jamais les 10 à 12 kg promis par la vidéo.",
        "⚠️ قبل البدء، تحدث مع طبيبك، خاصة في حالة السكري أو الغدة " +
            "الدرقية أو علاج جار أو الحمل أو الرضاعة. هذا التحدي معلم " +
            "لطيف، وليس نظاما طبيا. الهدف الصادق: 2 إلى 4 كلغ في 32 " +
            "يوما، أبدا ليس 10 إلى 12 كلغ التي وعد بها الفيديو."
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
                "🌙 Défi 32 jours avant le Ramadan",
                "🌙 تحدي 32 يوما قبل رمضان"
            )
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(p.text)
        })
        // Juste après bilan + calculateur macros (indices 2 et 3).
        activityBox.addView(box, min(4, activityBox.childCount))

        note(box, t(
            "Le plan jour par jour de la vidéo, adapté en douceur : " +
                "repas marocains, échanges en un toucher, cases du " +
                "jour. Objectif réaliste : 2 à 4 kg en 32 jours.",
            "خطة يوما بيوم من الفيديو، مكيّفة بهدوء: وجبات مغربية، " +
                "تبديلات بلمسة واحدة، خانات اليوم. هدف واقعي: 2 إلى " +
                "4 كلغ في 32 يوما."
        ))
        note(box, warningText())
        statusNote = note(box)
        progress = ProgressBar(
            act, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 32
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        box.addView(progress)

        val r1 = row(box)
        rowButton(r1, t("📅 Date du Ramadan", "📅 تاريخ رمضان")) {
            pickRamadanDate()
        }
        rowButton(r1, t("▶️ Commencer aujourd'hui", "▶️ البدء اليوم")) {
            confirmStart(Prefs.todayKey())
        }
        val r2 = row(box)
        rowButton(r2, t("🌙 Programmer avant Ramadan",
            "🌙 البرمجة قبل رمضان")) {
            val ram = Data297.ramadanDate(act)
            if (ram.isEmpty()) toast(t(
                "Choisis d'abord la date du Ramadan (à confirmer " +
                    "selon l'annonce officielle).",
                "اختر أولا تاريخ رمضان (يُؤكَّد حسب الإعلان الرسمي)."
            )) else confirmStart(Data297.addDays(ram, -32))
        }
        rowButton(r2, t("⏹️ Arrêter", "⏹️ إيقاف")) {
            Data297.stop(act)
            toast(t("Défi arrêté. Tu peux le recommencer quand tu veux.",
                "تم إيقاف التحدي. يمكنك إعادة البدء متى شئت."))
            refresh()
        }
        button(box, t("🔄 Recommencer à zéro (aujourd'hui)",
            "🔄 إعادة البدء من الصفر (اليوم)")) {
            AlertDialog.Builder(act)
               .setTitle(t("Recommencer le défi?",
                    "إعادة بدء التحدي؟"))
               .setMessage(t(
                    "Les cases et les échanges des 32 jours seront " +
                        "effacés, et le défi repartira aujourd'hui.\n\n" +
                        warningText(),
                    "ستُمحى الخانات والتبديلات للأيام الـ32، وسيبدأ " +
                        "التحدي من جديد اليوم.\n\n" + warningText()
                ))
               .setPositiveButton(t("J'ai compris, recommencer",
                    "فهمت، إعادة البدء")) { _, _ ->
                    Data297.resetProgress(act)
                    Data297.setStart(act, Prefs.todayKey())
                    viewedDay = 1
                    refresh()
                }
               .setNegativeButton(t("Annuler", "إلغاء"), null)
               .show()
        }

        val nav = row(box)
        rowButton(nav, t("◀ Jour précédent", "◀ اليوم السابق")) {
            viewedDay = max(1, viewedDay - 1); refresh()
        }
        rowButton(nav, t("Jour suivant ▶", "اليوم التالي ▶")) {
            viewedDay = min(32, viewedDay + 1); refresh()
        }

        planBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        box.addView(planBox)
        checksBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
        }
        box.addView(checksBox)
        historyNote = note(box)
        built = true
        val cur = Data297.currentDay(act)
        viewedDay = cur.coerceIn(1, 32)
        refresh()
    }

    private fun pickRamadanDate() {
        val existing = Data297.parse(Data297.ramadanDate(act))
        val cal = existing?: Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 40)
        }
        DatePickerDialog(
            act,
            { _, y, m, d ->
                val chosen = Calendar.getInstance().apply {
                    set(y, m, d, 12, 0, 0)
                }
                Data297.setRamadanDate(act, Data297.key(chosen))
                toast(t(
                    "Date du Ramadan enregistrée : " +
                        "${Data297.key(chosen)} (à confirmer selon " +
                        "l'annonce officielle). Le défi de 32 jours " +
                        "commencerait le " +
                        Data297.addDays(Data297.key(chosen), -32) + ".",
                    "تم حفظ تاريخ رمضان: ${Data297.key(chosen)} " +
                        "(يُؤكَّد حسب الإعلان الرسمي). تحدي 32 يوما " +
                        "سيبدأ في " +
                        Data297.addDays(Data297.key(chosen), -32) + "."
                ))
                refresh()
            },
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun confirmStart(startDate: String) {
        AlertDialog.Builder(act)
           .setTitle(t("Commencer le défi 32 jours?",
                "بدء تحدي 32 يوما؟"))
           .setMessage(t(
                "Début : $startDate. Fin : " +
                    "${Data297.addDays(startDate, 31)}.\n\n" +
                    warningText(),
                "البداية: $startDate. النهاية: " +
                    "${Data297.addDays(startDate, 31)}.\n\n" +
                    warningText()
            ))
           .setPositiveButton(t("J'ai compris, commencer",
                "فهمت، البدء")) { _, _ ->
                Data297.setStart(act, startDate)
                viewedDay = Data297.currentDay(act).coerceIn(1, 32)
                toast(t(
                    "Défi enregistré. Bon courage, en douceur!",
                    "تم تسجيل التحدي. بالتوفيق، بهدوء!"
                ))
                refresh()
            }
           .setNegativeButton(t("Annuler", "إلغاء"), null)
           .show()
    }

    private fun mealLabel(type: String): String = when (type) {
        "petit-dejeuner" -> t("🌅 Petit-déjeuner", "🌅 الفطور")
        "dejeuner" -> t("☀️ Déjeuner", "☀️ الغداء")
        "collation" -> t("🍎 Collation", "🍎 وجبة خفيفة")
        else -> t("🌆 Dîner", "🌆 العشاء")
    }

    /** Aliments effectifs du jour consulté, échanges appliqués. */
    private fun effectivePlan(day: Int):
        List<Pair<String, List<MoroccanFood>>> =
        ChallengePlan.planFor(day).map { (type, names) ->
            type to names.mapIndexed { idx, name ->
                val swapped = Data297.swapFor(act, day, "${type}_$idx")
                ChallengePlan.food(swapped.ifEmpty { name })
            }
        }

    private fun refreshPlan(day: Int) {
        val parent = planBox?: return
        parent.removeAllViews()
        val p = AppTheme.current(act)
        val plan = effectivePlan(day)
        val baseKcal = plan.sumOf { (_, foods) -> foods.sumOf { it.kcal } }
        val goalKcal = Data296.kcalGoal(act)
        // Portions ajustées pour approcher l'objectif v2.9.6.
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
            "🍽️ Plan du jour $day/32 (${Data297.dateOfDay(act, day)})" +
                " — portions ×${"%.2f".format(factor).replace('.', ',')} " +
                "pour approcher ton objectif de $goalKcal kcal " +
                "(macros v2.9.6). Total estimé : ~${totals[0]} kcal, " +
                "${totals[1]} g protéines, ${totals[2]} g glucides, " +
                "${totals[3]} g graisses. Estimations approximatives.",
            "🍽️ خطة اليوم $day/32 (${Data297.dateOfDay(act, day)})" +
                " — الحصص ×${"%.2f".format(factor)} للاقتراب من هدفك " +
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
                                Data297.setSwap(
                                    act, day, "${type}_$idx", alts[which]
                                )
                                toast(t(
                                    "Échange enregistré pour le jour " +
                                        "$day, macros recalculées.",
                                    "تم حفظ التبديل لليوم $day، " +
                                        "وأعيد حساب الماكروز."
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
                } + t(" (défi 32 jours, jour $day)",
                    " (تحدي 32 يوما، اليوم $day)")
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
                    "Repas ajouté à ton journal d'aujourd'hui.",
                    "أضيفت الوجبة إلى يومياتك اليوم."
                ))
                act.refreshAllPublic()
            }
        }
    }

    private fun refreshChecks(day: Int) {
        val parent = checksBox?: return
        parent.removeAllViews()
        val p = AppTheme.current(act)
        val date = Data297.dateOfDay(act, day)
        parent.addView(TextView(act).apply {
            text = t("✅ Cases du jour $day ($date)",
                "✅ خانات اليوم $day ($date)")
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(p.text)
            setPadding(0, dp(12), 0, dp(2))
        })
        val water = Prefs.waterForDay(act, date)
        val waterGoal = Data26.waterGoal(act)
        val steps = Prefs.bestStepsForDay(act, date)
        val stepGoal = Prefs.effectiveStepGoal(act)
        val labels = mapOf(
            "meals" to t("Repas suivis (plan du jour)",
                "الوجبات متبعة (خطة اليوم)"),
            "water" to t("Eau : $water/$waterGoal verres",
                "الماء: $water/$waterGoal كأس"),
            "steps" to t(
                "Pas : ${if (steps < 0) "inconnus" else steps.toString()}" +
                    "/$stepGoal",
                "الخطوات: ${if (steps < 0) "غير معروفة" else steps.toString()}" +
                    "/$stepGoal"
            ),
            "exercise" to t("Exercice / séance de sport",
                "تمرين / حصة رياضة")
        )
        for (item in Data297.ITEMS) {
            val cb = CheckBox(act).apply {
                text = labels[item]
                textSize = 15f
                setTextColor(p.soft)
                isChecked = Data297.effectiveCheck(act, date, item)
                setOnCheckedChangeListener { _, checked ->
                    Data297.setCheck(act, date, item, checked)
                    refresh()
                }
            }
            parent.addView(cb)
        }
        val score = Data297.scoreOfDay(act, date)
        note(parent, if (score >= 3) t(
            "🎉 Jour réussi : $score/4 cases (3 suffisent). " +
                "Série du défi : ${Data297.streak(act)} jour(s).",
            "🎉 يوم ناجح: $score/4 خانات (3 تكفي). سلسلة التحدي: " +
                "${Data297.streak(act)} يوم/أيام."
        ) else t(
            "Cases cochées : $score/4. Un jour réussi = 3 cases. " +
                "Eau, pas et exercice se cochent aussi tout seuls " +
                "quand tes objectifs sont atteints.",
            "الخانات المعلّمة: $score/4. اليوم الناجح = 3 خانات. " +
                "الماء والخطوات والتمرين تُعلَّم أيضا تلقائيا عند " +
                "بلوغ أهدافك."
        ))
    }

    fun refresh() {
        if (!built) return
        val cur = Data297.currentDay(act)
        val ram = Data297.ramadanDate(act)
        val ramText = if (ram.isEmpty()) t(
            "Date du Ramadan : à régler par toi (à confirmer selon " +
                "l'annonce officielle).",
            "تاريخ رمضان: تضبطه أنت (يُؤكَّد حسب الإعلان الرسمي)."
        ) else {
            val left = Data297.daysBetween(Prefs.todayKey(), ram)
            t(
                "Ramadan : $ram (à confirmer), dans $left jour(s). " +
                    "Début des 32 jours : ${Data297.addDays(ram, -32)}.",
                "رمضان: $ram (يُؤكَّد)، بعد $left يوم/أيام. بداية " +
                    "الـ32 يوما: ${Data297.addDays(ram, -32)}."
            )
        }
        statusNote?.text = when {
           !Data297.active(act) -> t(
                "Défi pas encore commencé. Choisis la date du " +
                    "Ramadan, puis programme les 32 jours avant, ou " +
                    "commence aujourd'hui.\n$ramText",
                "التحدي لم يبدأ بعد. اختر تاريخ رمضان ثم برمج " +
                    "الـ32 يوما قبله، أو ابدأ اليوم.\n$ramText"
            )
            cur <= 0 -> t(
                "Défi programmé : début le ${Data297.startDate(act)}" +
                    " (dans ${1 - cur} jour(s)).\n$ramText",
                "التحدي مبرمج: البداية في ${Data297.startDate(act)}" +
                    " (بعد ${1 - cur} يوم/أيام).\n$ramText"
            )
            cur in 1..32 -> {
                val done = (1..cur).count {
                    Data297.daySuccess(act, Data297.dateOfDay(act, it))
                }
                t(
                    "Jour $cur/32 — début ${Data297.startDate(act)}, " +
                        "fin ${Data297.dateOfDay(act, 32)}. Jours " +
                        "réussis : $done. Série : " +
                        "${Data297.streak(act)} jour(s). Objectif " +
                        "honnête : 2 à 4 kg.\n$ramText",
                    "اليوم $cur/32 — البداية ${Data297.startDate(act)}، " +
                        "النهاية ${Data297.dateOfDay(act, 32)}. الأيام " +
                        "الناجحة: $done. السلسلة: " +
                        "${Data297.streak(act)} يوم/أيام. الهدف " +
                        "الصادق: 2 إلى 4 كلغ.\n$ramText"
                )
            }
            else -> t(
                "🎉 Défi terminé! Les 32 jours sont passés. Active " +
                    "le mode Ramadan dans Profil quand il commence : " +
                    "eau entre ftour et s'hour, horaires adaptés.\n" +
                    ramText,
                "🎉 انتهى التحدي! مرت الأيام الـ32. فعّل وضع رمضان " +
                    "في الملف الشخصي عند بدايته: الماء بين الفطور " +
                    "والسحور، وأوقات مكيفة.\n$ramText"
            )
        }
        progress?.progress = cur.coerceIn(0, 32)
        if (Data297.active(act) && cur > 32 &&
           !Data23.ramadan(act)
        ) {
            // Bouton de fin de défi, relié au mode Ramadan existant.
            val parent = checksBox?: return
            parent.removeAllViews()
            button(parent, t("🌙 Activer le mode Ramadan maintenant",
                "🌙 تفعيل وضع رمضان الآن")) {
                Data23.putBool(act, "v23_ramadan", true)
                Scheduler.scheduleAll(act)
                toast(t(
                    "Mode Ramadan activé : eau entre ftour et s'hour. " +
                        "Règle les heures dans Profil > Mode Ramadan.",
                    "تم تفعيل وضع رمضان: الماء بين الفطور والسحور. " +
                        "اضبط الأوقات في الملف الشخصي > وضع رمضان."
                ))
                act.refreshAllPublic()
            }
            planBox?.removeAllViews()
            historyNote?.text = historyText()
            return
        }
        refreshPlan(viewedDay)
        refreshChecks(viewedDay)
        historyNote?.text = historyText()
    }

    private fun historyText(): String {
        if (!Data297.active(act)) return ""
        val cur = Data297.currentDay(act)
        val symbols = (1..32).map { day ->
            val date = Data297.dateOfDay(act, day)
            when {
                day > cur -> "·"
                Data297.daySuccess(act, date) -> "✅"
                Data297.scoreOfDay(act, date) > 0 -> "◐"
                else -> "○"
            }
        }
        val rows = symbols.chunked(8).mapIndexed { i, chunk ->
            "${i * 8 + 1}-${i * 8 + chunk.size} : " +
                chunk.joinToString(" ")
        }
        return t(
            "📅 Historique des 32 jours (✅ réussi, ◐ commencé, " +
                "○ rien, · à venir) :\n" + rows.joinToString("\n"),
            "📅 سجل الأيام الـ32 (✅ ناجح، ◐ بدأ، ○ لا شيء، " +
                "· قادم):\n" + rows.joinToString("\n")
        )
    }
}
