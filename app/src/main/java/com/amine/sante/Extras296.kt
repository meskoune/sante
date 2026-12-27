package com.amine.sante

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v2.9.6 : les 5 idées retenues d'une vidéo partagée (calcul
 * calories/macros), approuvées le 2026-12-23, en version
 * DOUCE et tenable, jamais agressive :
 * 1. calculateur calories et macros basé sur le poids cible et un
 *    poids de référence ajusté, pas sur le poids actuel brut ;
 * 2. glucides et graisses dans le journal des repas et les aliments
 *    marocains (estimations libellées comme telles) ;
 * 3. bilan du jour en anneaux (calories, protéines, glucides,
 *    graisses) avec le restant du jour ;
 * 4. paliers de la route départ -> cible reliés au calculateur, macros
 *    recalculées à chaque palier atteint si les objectifs automatiques
 *    sont actifs ;
 * 5. avertissement honnête permanent : repères, pas un régime médical.
 * Réglages dans les préférences principales : inclus sauvegardes.
 */
object Data296 {
    data class Macros(
        val kcal: Int, val protein: Int, val carbs: Int, val fat: Int,
        val refWeight: Double, val bmr: Int, val maintenance: Int,
        val deficit: Int
    )

    /** Dernier poids connu, sinon poids de départ, sinon null (vide). */
    fun currentWeight(c: Context): Double? =
        Prefs.weightEntries(c).maxByOrNull { it.first }?.second
            ?: Prefs.startWeightKg(c)

    /** Poids cible de l'utilisateur, null si non configuré. */
    fun targetWeight(c: Context): Double? = Prefs.targetWeightKg(c)

    /** Âge renseigné par l'utilisateur, null si non configuré. */
    fun age(c: Context): Int? =
        Data23.getInt(c, "v296_age", 0).takeIf { it in 15..100 }

    /** 0 sédentaire, 1 léger, 2 modéré, 3 actif. */
    fun activity(c: Context) =
        Data23.getInt(c, "v296_activity", 1).coerceIn(0, 3)

    /** 0 = -0,25 kg/sem, 1 = -0,5 kg/sem. Jamais plus agressif. */
    fun pace(c: Context) = Data23.getInt(c, "v296_pace", 0).coerceIn(0, 1)

    fun autoGoals(c: Context) = Data23.getBool(c, "v296_auto_goals", false)

    fun kcalGoal(c: Context) =
        Data23.getInt(c, "v296_kcal_goal", 0).takeIf { it > 0 }
            ?: compute(c)?.kcal ?: 0

    fun carbsGoal(c: Context) =
        Data23.getInt(c, "v296_carbs_goal", 0).takeIf { it > 0 }
            ?: compute(c)?.carbs ?: 0

    fun fatGoal(c: Context) =
        Data23.getInt(c, "v296_fat_goal", 0).takeIf { it > 0 }
            ?: compute(c)?.fat ?: 0

    fun proteinGoal(c: Context) =
        Data23.getInt(c, "v23_protein_goal", 0).takeIf { it > 0 }
            ?: compute(c)?.protein ?: 0

    /**
     * Calcul doux et transparent, seulement si poids actuel, cible,
     * taille et âge sont renseignés (sinon null, aucun chiffre inventé) :
     * poids de référence = cible + 1/4 de l'écart actuel-cible ;
     * métabolisme de base (Mifflin, homme) sur ce poids de référence ;
     * entretien = base x facteur d'activité ;
     * déficit doux 275 ou 550 kcal/jour, plancher 1 800 kcal ;
     * protéines 1,6 g/kg de poids CIBLE (pas 2,2 x poids actuel) ;
     * graisses 0,8 g/kg de poids cible ; glucides = le reste.
     * Estimation, pas un régime médical.
     */
    fun compute(
        c: Context,
        current: Double? = currentWeight(c),
        target: Double? = targetWeight(c),
        heightCm: Int = Prefs.heightCm(c),
        ageYears: Int? = age(c),
        activityIdx: Int = activity(c),
        paceIdx: Int = pace(c)
    ): Macros? {
        if (current == null || target == null || ageYears == null ||
            heightCm !in 100..250 || current !in 30.0..400.0 ||
            target !in 30.0..400.0
        ) return null
        val ref = if (current > target)
            target + 0.25 * (current - target) else current
        val bmr = (10 * ref + 6.25 * heightCm - 5 * ageYears + 5)
            .roundToInt()
        val factor = listOf(1.2, 1.375, 1.55, 1.725)[activityIdx]
        val maintenance = (bmr * factor).roundToInt()
        val wantedDeficit = if (paceIdx == 0) 275 else 550
        val kcal = max(1800, maintenance - wantedDeficit)
        val deficit = max(0, maintenance - kcal)
        val protein = (1.6 * target).roundToInt()
        val fat = (0.8 * target).roundToInt()
        val carbs = max(50, (kcal - protein * 4 - fat * 9) / 4)
        return Macros(kcal, protein, carbs, fat, ref, bmr, maintenance, deficit)
    }

    fun applyGoals(c: Context, m: Macros) {
        Data23.putInt(c, "v23_protein_goal", m.protein)
        Data23.putInt(c, "v296_kcal_goal", m.kcal)
        Data23.putInt(c, "v296_carbs_goal", m.carbs)
        Data23.putInt(c, "v296_fat_goal", m.fat)
        Data23.putBool(c, "v296_auto_goals", true)
        currentPalier(c)?.let {
            Prefs.prefs(c).edit().putFloat("v300_last_palier", it.toFloat())
                .apply()
        }
    }

    /** Totaux du jour depuis le journal des repas. */
    fun todayTotals(c: Context): IntArray {
        val meals = Data23.mealsForDay(c, Prefs.todayKey())
        val kcal = meals.sumOf { it.optInt("kcal") }
        val protein = meals.sumOf { it.optInt("protein") } +
            Data23.getInt(c, "v23_protein_${Prefs.todayKey()}", 0)
        val carbs = meals.sumOf { it.optInt("carbs") }
        val fat = meals.sumOf { it.optInt("fat") }
        return intArrayOf(kcal, protein, carbs, fat)
    }

    /** Paliers de la route de l'utilisateur, départ exclu. */
    fun paliers(c: Context): List<Double> =
        ProfileLogic.paliers(Prefs.startWeightKg(c), targetWeight(c)).drop(1)

    /** Palier actuel sur la route, null sans poids/profil. */
    fun currentPalier(c: Context): Double? = ProfileLogic.palier(
        currentWeight(c), Prefs.startWeightKg(c), targetWeight(c)
    )

    fun nextPalier(c: Context): Double? = ProfileLogic.nextPalier(
        currentWeight(c), Prefs.startWeightKg(c), targetWeight(c)
    )

    /**
     * À chaque palier nouvellement atteint, si l'utilisateur a appliqué les
     * objectifs du calculateur, on recalcule et on réapplique en douceur.
     * Retourne le palier franchi, ou null. L'ancien marqueur entier
     * v296_last_palier est repris tel quel à la première lecture.
     */
    fun maybeRecalcForPalier(c: Context): Double? {
        val palier = currentPalier(c) ?: return null
        val sp = Prefs.prefs(c)
        val last = if (sp.contains("v300_last_palier")) {
            sp.getFloat("v300_last_palier", 0f).toDouble()
        } else if (sp.contains("v296_last_palier")) {
            sp.getInt("v296_last_palier", 0).toDouble()
        } else {
            sp.edit().putFloat("v300_last_palier", palier.toFloat()).apply()
            return null
        }
        if (palier == last) return null
        sp.edit().putFloat("v300_last_palier", palier.toFloat()).apply()
        if (!autoGoals(c) || palier > last) return null
        val m = compute(c) ?: return null
        Data23.putInt(c, "v23_protein_goal", m.protein)
        Data23.putInt(c, "v296_kcal_goal", m.kcal)
        Data23.putInt(c, "v296_carbs_goal", m.carbs)
        Data23.putInt(c, "v296_fat_goal", m.fat)
        return palier
    }
}

/** Anneau de progression dessiné en code, comme les anneaux pas/eau. */
class MacroRingView(context: Context) : View(context) {
    var fraction = 0f
    var ringColor = 0xFF0E9F6E.toInt()
    var trackColor = 0xFFE8F7EE.toInt()
    var centerText = ""

    override fun onMeasure(w: Int, h: Int) {
        val size = min(
            MeasureSpec.getSize(w).takeIf { it > 0 }?: 200,
            (72 * resources.displayMetrics.density).toInt()
        )
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val stroke = 10f * resources.displayMetrics.density
        val inset = stroke / 2 + 2f
        val rect = RectF(inset, inset, width - inset, height - inset)
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor; style = Paint.Style.STROKE
            strokeWidth = stroke
        }
        canvas.drawArc(rect, 0f, 360f, false, track)
        val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ringColor; style = Paint.Style.STROKE
            strokeWidth = stroke; strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(rect, -90f, 360f * fraction.coerceIn(0f, 1f),
            false, arc)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ringColor; textAlign = Paint.Align.CENTER
            textSize = 15f * resources.displayMetrics.density
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        canvas.drawText(
            centerText, width / 2f,
            height / 2f - (text.descent() + text.ascent()) / 2, text
        )
    }
}

class Extras296(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()
    private fun toast(msg: String) =
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()

    private var bilanNote: TextView? = null
    private var resultNote: TextView? = null
    private var palierNote: TextView? = null
    private var activityNote: TextView? = null
    private val rings = mutableListOf<MacroRingView>()
    private val ringLabels = mutableListOf<TextView>()
    private val edits = mutableMapOf<String, EditText>()

    private fun card(parent: LinearLayout, title: String, index: Int): LinearLayout {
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
        parent.addView(box, min(index, parent.childCount))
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

    private fun button(parent: LinearLayout, label: String, action: () -> Unit) {
        val b = Button(act).apply {
            text = label; isAllCaps = false; textSize = 16f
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

    private fun edit(
        parent: LinearLayout, key: String, hint: String, initial: String,
        decimal: Boolean = false
    ) {
        val e = EditText(act).apply {
            this.hint = hint
            setText(initial)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_NUMBER or
                if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); topMargin = dp(8) }
        }
        styleEdit(e)
        edits[key] = e
        parent.addView(e)
    }

    fun build() {
        val activityBox = act.findViewById<LinearLayout>(R.id.extras23)
           ?: return
        // Après voix + journal des repas, avant sport : près des
        // protéines et, plus bas, des aliments marocains.
        buildBilan(activityBox, 2)
        buildCalculator(activityBox, 3)
        refresh()
    }

    // ---------- 3. Bilan du jour en anneaux ----------
    private fun buildBilan(parent: LinearLayout, index: Int) {
        val box = card(parent, t(
            "🎯 Bilan du jour — calories et macros",
            "🎯 حصيلة اليوم — السعرات والماكروز"
        ), index)
        val r = row(box)
        repeat(4) {
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            val ring = MacroRingView(act)
            rings.add(ring)
            col.addView(ring)
            val label = TextView(act).apply {
                textSize = 13f; gravity = Gravity.CENTER
                setTextColor(AppTheme.current(act).soft)
            }
            ringLabels.add(label)
            col.addView(label)
            r.addView(col)
        }
        bilanNote = note(box)
    }

    // ---------- 1+4+5. Calculateur, paliers, avertissement ----------
    private fun buildCalculator(parent: LinearLayout, index: Int) {
        val box = card(parent, t(
            "🧮 Mes calories et macros (en douceur)",
            "🧮 سعراتي والماكروز (بهدوء)"
        ), index)
        note(box, t(
            "Le calcul simple de la vidéo, mais adapté à toi : basé sur " +
                "ton poids cible et un poids de référence ajusté, avec un " +
                "déficit doux et tenable. Jamais agressif.",
            "الحساب البسيط من الفيديو، لكن مكيفا معك: يعتمد على وزنك " +
                "المستهدف ووزن مرجعي معدّل، مع عجز لطيف قابل للاستمرار. " +
                "أبدا ليس عدوانيا."
        ))
        val r1 = row(box)
        edit(r1, "current", t("Poids actuel kg", "الوزن الحالي كلغ"),
            Data296.currentWeight(act)?.let {
                "%.1f".format(it).replace(',', '.')
            } ?: "",
            decimal = true)
        edit(r1, "target", t("Poids cible kg", "الوزن المستهدف كلغ"),
            Data296.targetWeight(act)?.let { ProfileLogic.formatKg(it) } ?: "",
            decimal = true)
        val r2 = row(box)
        edit(r2, "height", t("Taille cm", "الطول سم"),
            Prefs.heightCm(act).takeIf { it > 0 }?.toString() ?: "")
        edit(r2, "age", t("Âge", "العمر"),
            Data296.age(act)?.toString() ?: "")

        activityNote = note(box)
        val ra = row(box)
        val activities = listOf(
            t("Sédentaire", "قليل الحركة"), t("Léger", "خفيف"),
            t("Modéré", "متوسط"), t("Actif", "نشيط")
        )
        activities.forEachIndexed { i, label ->
            rowButton(ra, label) {
                saveInputs()
                Data23.putInt(act, "v296_activity", i)
                refresh()
            }
        }
        val rp = row(box)
        rowButton(rp, t("Rythme doux : −0,25 kg/sem",
            "إيقاع لطيف: −0.25 كلغ/أسبوع")) {
            saveInputs(); Data23.putInt(act, "v296_pace", 0); refresh()
        }
        rowButton(rp, t("Rythme doux : −0,5 kg/sem",
            "إيقاع لطيف: −0.5 كلغ/أسبوع")) {
            saveInputs(); Data23.putInt(act, "v296_pace", 1); refresh()
        }

        resultNote = note(box)
        button(box, t("🔄 Recalculer", "🔄 إعادة الحساب")) {
            saveInputs(); refresh()
        }
        button(box, t(
            "✅ Appliquer comme objectifs du jour",
            "✅ تطبيقها كأهداف يومية"
        )) {
            saveInputs()
            val m = Data296.compute(act)
            if (m == null) {
                toast(t(
                    "Renseigne d'abord poids actuel, poids cible, taille " +
                        "et âge, puis réessaie.",
                    "أدخل أولا الوزن الحالي والوزن المستهدف والطول والعمر، ثم حاول مجددا."
                ))
                refresh()
                return@button
            }
            Data296.applyGoals(act, m)
            toast(t(
                "Objectifs appliqués : ${m.kcal} kcal, ${m.protein} g " +
                    "protéines, ${m.carbs} g glucides, ${m.fat} g graisses.",
                "تم تطبيق الأهداف: ${m.kcal} سعرة، ${m.protein} غ " +
                    "بروتين، ${m.carbs} غ كربوهيدرات، ${m.fat} غ دهون."
            ))
            act.refreshAllPublic()
        }

        note(box, t(
            "Ajuster mes objectifs à la main (laisser vide = inchangé) :",
            "تعديل أهدافي يدويا (اترك فارغا = دون تغيير):"
        ))
        val rg = row(box)
        edit(rg, "goalKcal", t("kcal", "سعرة"), "")
        edit(rg, "goalProtein", t("Protéines g", "بروتين غ"), "")
        val rg2 = row(box)
        edit(rg2, "goalCarbs", t("Glucides g", "كربوهيدرات غ"), "")
        edit(rg2, "goalFat", t("Graisses g", "دهون غ"), "")
        button(box, t("💾 Enregistrer mes objectifs manuels",
            "💾 حفظ أهدافي اليدوية")) {
            var changed = false
            edits["goalKcal"]?.text?.toString()?.toIntOrNull()
               ?.takeIf { it in 1200..5000 }?.let {
                    Data23.putInt(act, "v296_kcal_goal", it); changed = true
                }
            edits["goalProtein"]?.text?.toString()?.toIntOrNull()
               ?.takeIf { it in 20..400 }?.let {
                    Data23.putInt(act, "v23_protein_goal", it); changed = true
                }
            edits["goalCarbs"]?.text?.toString()?.toIntOrNull()
               ?.takeIf { it in 20..800 }?.let {
                    Data23.putInt(act, "v296_carbs_goal", it); changed = true
                }
            edits["goalFat"]?.text?.toString()?.toIntOrNull()
               ?.takeIf { it in 10..300 }?.let {
                    Data23.putInt(act, "v296_fat_goal", it); changed = true
                }
            if (changed) {
                // Objectifs manuels : plus de recalcul automatique.
                Data23.putBool(act, "v296_auto_goals", false)
                listOf("goalKcal", "goalProtein", "goalCarbs", "goalFat")
                   .forEach { edits[it]?.setText("") }
                toast(t("Objectifs manuels enregistrés.",
                    "تم حفظ الأهداف اليدوية."))
                act.refreshAllPublic()
            } else toast(t(
                "Entre au moins un objectif valide.",
                "أدخل هدفا صالحا واحدا على الأقل."
            ))
        }

        palierNote = note(box)
        // 5. Avertissement honnête permanent.
        note(box, t(
            "⚠️ Ce sont des repères de calcul, pas un régime médical. " +
                "Valide-les avec ton médecin, surtout pour les protéines " +
                "élevées. Aucun objectif extrême n'est proposé ici : " +
                "le rythme reste doux, pour tenir dans la durée.",
            "⚠️ هذه معالم حسابية، وليست نظاما طبيا. تحقق منها مع طبيبك، " +
                "خاصة بخصوص البروتينات العالية. لا يُقترح هنا أي هدف " +
                "متطرف: الإيقاع يبقى لطيفا للاستمرار على المدى الطويل."
        ))
    }

    private fun saveInputs() {
        edits["target"]?.text?.toString()?.replace(',', '.')?.toDoubleOrNull()
           ?.takeIf { it in 30.0..400.0 }
           ?.let { Prefs.setTargetWeightKg(act, it) }
        edits["height"]?.text?.toString()?.toIntOrNull()
           ?.takeIf { it in 120..230 }
           ?.let { Prefs.setHeightCm(act, it) }
        edits["age"]?.text?.toString()?.toIntOrNull()
           ?.takeIf { it in 15..100 }
           ?.let { Data23.putInt(act, "v296_age", it) }
        // Poids actuel saisi : enregistré comme pesée du jour si différent.
        val typed = edits["current"]?.text?.toString()
           ?.replace(',', '.')?.toDoubleOrNull()
        val known = Data296.currentWeight(act)
        if (typed != null && typed in 30.0..400.0 &&
            (known == null || kotlin.math.abs(typed - known) > 0.05)
        ) Prefs.addWeight(act, typed)
    }

    fun refresh() {
        val franchi = Data296.maybeRecalcForPalier(act)
        if (franchi!= null) toast(t(
            "🏁 Palier ${ProfileLogic.formatKg(franchi)} kg atteint! Tes calories et macros " +
                "ont été recalculées en douceur.",
            "🏁 تم بلوغ مرحلة ${ProfileLogic.formatKg(franchi)} كلغ! أعيد حساب سعراتك " +
                "والماكروز بهدوء."
        ))

        // Anneaux du bilan.
        val totals = Data296.todayTotals(act)
        val goals = intArrayOf(
            Data296.kcalGoal(act), Data296.proteinGoal(act),
            Data296.carbsGoal(act), Data296.fatGoal(act)
        )
        val names = listOf(
            t("Calories", "السعرات"), t("Protéines", "البروتين"),
            t("Glucides", "الكربوهيدرات"), t("Graisses", "الدهون")
        )
        val units = listOf("kcal", "g", "g", "g")
        val p = AppTheme.current(act)
        val colors = listOf(p.accent, p.accent2, p.accent, p.accent2)
        for (i in 0 until 4) {
            val ring = rings.getOrNull(i)?: continue
            ring.fraction = if (goals[i] > 0)
                totals[i].toFloat() / goals[i] else 0f
            ring.ringColor = colors[i]
            ring.trackColor = p.field
            ring.centerText = if (goals[i] > 0)
                "${min(999, totals[i] * 100 / goals[i])}%" else "—"
            ring.invalidate()
            ringLabels.getOrNull(i)?.text = t(
                "${names[i]}\n${totals[i]} / ${goals[i]} ${units[i]}",
                "${names[i]}\n${totals[i]} / ${goals[i]} ${units[i]}"
            )
        }
        val leftKcal = goals[0] - totals[0]
        bilanNote?.text = if (totals[0] == 0) t(
            "Ajoute tes repas dans le journal (ou depuis les aliments " +
                "marocains) : calories, protéines, glucides et graisses " +
                "estimés rempliront les anneaux.",
            "أضف وجباتك في اليوميات (أو من الأطعمة المغربية): السعرات " +
                "والبروتين والكربوهيدرات والدهون التقديرية ستملأ الحلقات."
        ) else if (leftKcal >= 0) t(
            "Il te reste environ $leftKcal kcal aujourd'hui. " +
                "Valeurs estimées depuis ton journal des repas.",
            "بقي لك حوالي $leftKcal سعرة اليوم. قيم تقديرية من " +
                "يوميات وجباتك."
        ) else t(
            "Tu dépasses ton objectif d'environ ${-leftKcal} kcal " +
                "aujourd'hui. Pas de panique : un jour ne fait pas le " +
                "résultat, reprends le rythme demain.",
            "تجاوزت هدفك بحوالي ${-leftKcal} سعرة اليوم. لا تقلق: يوم " +
                "واحد لا يصنع النتيجة، استأنف الإيقاع غدا."
        )

        // Champs vides remplis depuis le profil quand il vient
        // d'être configuré (sans écraser une saisie en cours).
        fun syncEdit(key: String, value: String?) {
            val e = edits[key] ?: return
            if (e.text.isNullOrBlank() && !value.isNullOrBlank()) {
                e.setText(value)
            }
        }
        syncEdit("current", Data296.currentWeight(act)?.let {
            "%.1f".format(it).replace(',', '.')
        })
        syncEdit("target", Data296.targetWeight(act)?.let {
            ProfileLogic.formatKg(it)
        })
        syncEdit("height",
            Prefs.heightCm(act).takeIf { it > 0 }?.toString())
        syncEdit("age", Data296.age(act)?.toString())

        // Résultat du calculateur, étape par étape.
        val current = Data296.currentWeight(act)
        val target = Data296.targetWeight(act)
        val m = Data296.compute(act)
        val actLabels = listOf(
            t("sédentaire", "قليل الحركة"), t("léger", "خفيف"),
            t("modéré", "متوسط"), t("actif", "نشيط")
        )
        activityNote?.text = t(
            "Activité : ${actLabels[Data296.activity(act)]} • " +
                "Rythme : −${if (Data296.pace(act) == 0) "0,25" else "0,5"} " +
                "kg par semaine (doux).",
            "النشاط: ${actLabels[Data296.activity(act)]} • الإيقاع: " +
                "−${if (Data296.pace(act) == 0) "0.25" else "0.5"} " +
                "كلغ في الأسبوع (لطيف)."
        )
        if (current == null || target == null || m == null) {
            resultNote?.text = t(
                "Pour calculer tes calories et macros (estimation), " +
                    "renseigne ton poids actuel, ton poids cible, ta " +
                    "taille et ton âge ci-dessus, puis touche " +
                    "« Recalculer ». Aucun chiffre n'est inventé sans " +
                    "ces valeurs.",
                "لحساب سعراتك والماكروز (تقدير)، أدخل وزنك الحالي " +
                    "ووزنك المستهدف وطولك وعمرك أعلاه، ثم اضغط " +
                    "«إعادة الحساب». لا يُخترع أي رقم دون هذه القيم."
            )
            palierNote?.text = t(
                "🏁 Tes paliers apparaîtront ici dès que ton poids de " +
                    "départ et ton objectif seront renseignés.",
                "🏁 ستظهر مراحلك هنا بمجرد إدخال وزن البداية وهدفك."
            )
            return
        }
        val videoProtein = (2.2 * current).roundToInt()
        resultNote?.text = t(
            "Ton calcul, étape par étape :\n" +
                "• Poids actuel : ${"%.1f".format(current)} kg, cible : " +
                "${ProfileLogic.formatKg(target)} kg\n" +
                "• Poids de référence ajusté : " +
                "${"%.1f".format(m.refWeight)} kg (cible + 1/4 de l'écart)\n" +
                "• Métabolisme de base estimé : ${m.bmr} kcal\n" +
                "• Entretien estimé (avec ton activité) : " +
                "${m.maintenance} kcal\n" +
                "• Déficit doux : −${m.deficit} kcal/jour\n" +
                "🎯 Objectif du jour : ${m.kcal} kcal\n" +
                "🥩 Protéines : ${m.protein} g (1,6 g/kg de poids cible)\n" +
                "🍞 Glucides : ${m.carbs} g\n" +
                "🫒 Graisses : ${m.fat} g (0,8 g/kg de poids cible)\n" +
                "Pourquoi pas ${videoProtein} g de protéines? La vidéo " +
                "multiplie 2,2 par le poids actuel : à " +
                "${"%.0f".format(current)} kg, ça donne ${videoProtein} g, " +
                "énorme et très difficile à tenir. Ici, on part de ton " +
                "poids cible : ${m.protein} g suffisent comme repère doux.",
            "حسابك، خطوة بخطوة:\n" +
                "• الوزن الحالي: ${"%.1f".format(current)} كلغ، " +
                "المستهدف: ${ProfileLogic.formatKg(target)} كلغ\n" +
                "• الوزن المرجعي المعدّل: " +
                "${"%.1f".format(m.refWeight)} كلغ (المستهدف + ربع الفرق)\n" +
                "• الأيض الأساسي التقديري: ${m.bmr} سعرة\n" +
                "• سعرات الحفاظ التقديرية (مع نشاطك): " +
                "${m.maintenance} سعرة\n" +
                "• العجز اللطيف: −${m.deficit} سعرة/يوم\n" +
                "🎯 هدف اليوم: ${m.kcal} سعرة\n" +
                "🥩 البروتين: ${m.protein} غ (1.6 غ/كلغ من الوزن المستهدف)\n" +
                "🍞 الكربوهيدرات: ${m.carbs} غ\n" +
                "🫒 الدهون: ${m.fat} غ (0.8 غ/كلغ من الوزن المستهدف)\n" +
                "لماذا ليس ${videoProtein} غ بروتين؟ الفيديو تضرب 2.2 " +
                "في الوزن الحالي: عند ${"%.0f".format(current)} كلغ، " +
                "يعطي ${videoProtein} غ، كمية ضخمة وصعبة جدا. هنا " +
                "ننطلق من وزنك المستهدف: ${m.protein} غ تكفي كمعلم لطيف."
        )

        // Paliers dynamiques de la route départ -> cible.
        val palier = Data296.currentPalier(act)
        val next = Data296.nextPalier(act)
        val startW = Prefs.startWeightKg(act)
        val lines = Data296.paliers(act).map { step ->
            val done = current <= step
            val mStep = Data296.compute(act, current = step)
            val label = ProfileLogic.formatKg(step)
            if (mStep == null) t(
                "${if (done) "✅" else "🔒"} $label kg",
                "${if (done) "✅" else "🔒"} $label كلغ"
            ) else t(
                "${if (done) "✅" else "🔒"} $label kg → ${mStep.kcal} kcal, " +
                    "${mStep.protein} g protéines, ${mStep.carbs} g " +
                    "glucides, ${mStep.fat} g graisses",
                "${if (done) "✅" else "🔒"} $label كلغ ← ${mStep.kcal} " +
                    "سعرة، ${mStep.protein} غ بروتين، ${mStep.carbs} غ " +
                    "كربوهيدرات، ${mStep.fat} غ دهون"
            )
        }
        palierNote?.text = t(
            "🏁 Tes paliers et leurs macros recalculées :\n" +
                lines.joinToString("\n") + "\n" +
                (if (next != null)
                    "Palier actuel : " +
                        (if (palier == startW) "départ"
                         else "${palier?.let { ProfileLogic.formatKg(it) }} kg") +
                        ". Prochain palier : ${ProfileLogic.formatKg(next)} kg " +
                        "(plus que ${"%.1f".format(current - next)} kg)."
                else "🎉 Tous les paliers sont atteints, bravo!") +
                if (Data296.autoGoals(act))
                    "\nObjectifs automatiques actifs : à chaque palier " +
                        "atteint, tes macros seront recalculées et " +
                        "appliquées toutes seules."
                else
                    "\nTouche « Appliquer comme objectifs du jour » pour " +
                        "que les macros se recalculent à chaque palier.",
            "🏁 مراحلك والماكروز المعاد حسابها:\n" +
                lines.joinToString("\n") + "\n" +
                (if (next != null)
                    "المرحلة الحالية: " +
                        (if (palier == startW) "الانطلاق"
                         else "${palier?.let { ProfileLogic.formatKg(it) }} كلغ") +
                        ". المرحلة التالية: ${ProfileLogic.formatKg(next)} كلغ " +
                        "(بقي ${"%.1f".format(current - next)} كلغ)."
                else "🎉 تم بلوغ كل المراحل، أحسنت!") +
                if (Data296.autoGoals(act))
                    "\nالأهداف التلقائية مفعّلة: عند بلوغ كل مرحلة، " +
                        "سيعاد حساب الماكروز وتطبيقها تلقائيا."
                else
                    "\nاضغط «تطبيقها كأهداف يومية» ليعاد حساب الماكروز " +
                        "عند كل مرحلة."
        )
    }
}
