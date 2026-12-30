package com.amine.sante

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Calendar

/**
 * v2.9.9 : interface « Essentiel » approuvée le 2026-12-27
 * (« Vasi, intègre les 4 thèmes »), d'après la maquette testée avec
 * Impeccable, Unslop et UI UX Pro Max.
 *
 * - Accueil simplifié : score + conseil du moment (données réelles,
 *   état vide honnête), route vers l'objectif par paliers, pas avec
 *   leur source réelle, eau avec action directe, entrée ressenti
 *   qui réutilise la carte « Comment je me sens? » v2.9.5.
 * - Activité rangée en 5 sections par filtrage des cartes
 *   existantes : aucune vue n'est déplacée, aucune logique n'est
 *   dupliquée, chaque fonction reste atteignable exactement une
 *   fois. Ramadan, heure d'arrêter de manger et exports vivent
 *   dans Profil : la section concernée y mène par une ligne de
 *   navigation, sans déplacer la fonction.
 * - 4 palettes Essentiel (voir AppTheme), choix persisté dans
 *   Prefs.essentielTheme, Nuit Premium Or par défaut.
 * Les anciennes interfaces, dashboards et thèmes sont inchangés.
 */
object EssentielLogic {
    val SECTIONS = listOf("manger", "bouger", "jeuner", "bienetre", "suivi")

    /** Fraction de la route départ -> objectif, bornée 0..1. */
    fun routeFraction(current: Double?, start: Double, target: Double): Float =
        ProfileLogic.routeFraction(current, start, target)

    /** Palier actuel sur la route départ -> cible de l'utilisateur. */
    fun palier(current: Double?, start: Double?, target: Double?): Double? =
        ProfileLogic.palier(current, start, target)

    /**
     * Section d'une carte Activité d'après son titre (FR ou AR).
     * L'ordre compte : jeûner avant manger (défi 32 jours), suivi
     * avant bien-être (prévision, paliers).
     */
    fun classify(title: String): String {
        val s = title.lowercase()
        fun has(vararg words: String) = words.any { s.contains(it) }
        return when {
            has("jeûne", "défi 32", "ramadan", "صيام", "تحدي 32", "رمضان") ->
                "jeuner"
            has(
                "tension", "médicament", "rapport", "mensuration",
                "glycémie", "tour de taille", "montre", "export",
                "prévision", "paliers de poids",
                "ضغط", "أدوية", "تقرير", "قياسات", "سكر الدم",
                "محيط الخصر", "ساعة", "تصدير", "توقع", "مراحل الوزن"
            ) -> "suivi"
            has(
                "repas", "calories", "macros", "aliments", "courses",
                "eau intelligent", "وجبات", "سعرات", "أطعمة", "تسوق",
                "ماء الذكي", "ماكروز"
            ) -> "manger"
            has(
                "sport", "marches gps", "test de marche", "étirements",
                "ma semaine", "défi doux", "رياضة", "مشيات", "اختبار المشي",
                "إطالة", "أسبوعي", "تحدي لطيف"
            ) -> "bouger"
            else -> "bienetre"
        }
    }
}

class Extras299(private val act: MainActivity) {
    private fun t(fr: String, ar: String) = I18n.t(act, fr, ar)
    private fun dp(v: Int) = (v * act.resources.displayMetrics.density).toInt()

    /** Section Activité choisie, null = liste des sections seule. */
    var selectedSection: String? = null
        private set
    private var showAll = false

    /** Carte ressenti v2.9.5 révélée depuis l'accueil Essentiel. */
    var feelingVisible = false

    /** Carte classique révélée ponctuellement (ex. raccourci poids). */
    var revealedClassic: String? = null

    private var activityHeader: LinearLayout? = null

    fun isEssentiel() = Prefs.interfaceLayout(act) == "essentiel"

    fun onEnter() {
        selectedSection = null
        showAll = false
        feelingVisible = false
        revealedClassic = null
    }

    fun onExit() = onEnter()

    /** Prépare une section avant l'ouverture de l'onglet Activité. */
    fun prepareSection(key: String) {
        if (!isEssentiel()) return
        selectedSection = key
        showAll = false
    }

    /** Une carte précise doit devenir visible (actions ressenti, etc.). */
    fun revealCard(view: View?) {
        if (!isEssentiel() || view == null) return
        selectedSection = EssentielLogic.classify(titleOf(view))
        showAll = false
    }

    fun build() {
        val scroll = act.findViewById<ScrollView>(R.id.rootScroll)?: return
        val content = scroll.getChildAt(0) as? ViewGroup?: return
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            tag = "tab:activity"
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        var insertAt = content.childCount
        for (i in 0 until content.childCount) {
            if ((content.getChildAt(i).tag as? String) == "card:activity") {
                insertAt = i
                break
            }
        }
        content.addView(header, insertAt)
        activityHeader = header
    }

    fun refresh() {
        applyActivity()
    }

    // ---------- Activité : 5 sections par filtrage ----------

    private fun sectionName(key: String): String = when (key) {
        "manger" -> t("Manger", "الأكل")
        "bouger" -> t("Bouger", "الحركة")
        "jeuner" -> t("Jeûner", "الصيام")
        "bienetre" -> t("Bien-être", "الرفاهية")
        else -> t("Suivi médical", "المتابعة الطبية")
    }

    private fun sectionDetail(key: String): String = when (key) {
        "manger" -> t(
            "Journal, calories, aliments, courses",
            "اليوميات، السعرات، الأطعمة، التسوق"
        )
        "bouger" -> t(
            "Défi doux, sport, marches GPS, étirements",
            "التحدي اللطيف، الرياضة، مشيات GPS، الإطالة"
        )
        "jeuner" -> t(
            "Jeûne progressif, défi 32 jours",
            "الصيام التدريجي، تحدي 32 يوما"
        )
        "bienetre" -> t(
            "Coach IA, sommeil, humeur",
            "المدرب الذكي، النوم، المزاج"
        )
        else -> t(
            "Tension, glycémie, rapport",
            "الضغط، سكر الدم، التقرير"
        )
    }

    private fun rounded(fill: Int, stroke: Int, radiusDp: Float) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            setStroke(dp(1).coerceAtLeast(1), stroke)
            cornerRadius = radiusDp * act.resources.displayMetrics.density
        }

    private fun text(
        value: String, sizeSp: Float, color: Int, bold: Boolean = false
    ): TextView = TextView(act).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    /** Cartes Activité : enfants directs étiquetés + conteneur extras. */
    private fun activityCards(): List<View> {
        val scroll = act.findViewById<ScrollView>(R.id.rootScroll)
           ?: return emptyList()
        val content = scroll.getChildAt(0) as? ViewGroup?: return emptyList()
        val cards = mutableListOf<View>()
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            if ((child.tag as? String) == "card:activity") cards.add(child)
        }
        val extras = act.findViewById<LinearLayout>(R.id.extras23)
        if (extras!= null) {
            for (i in 0 until extras.childCount) cards.add(extras.getChildAt(i))
        }
        return cards
    }

    /** Titre d'une carte : premier texte non vide en profondeur. */
    private fun titleOf(view: View): String {
        if (view is TextView && view.text.isNotBlank()) return view.text.toString()
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = titleOf(view.getChildAt(i))
                if (found.isNotBlank()) return found
            }
        }
        return ""
    }

    /** Cherche une carte Profil par un mot de son titre. */
    private fun profileCardByTitle(vararg words: String): View? {
        val scroll = act.findViewById<ScrollView>(R.id.rootScroll)?: return null
        val content = scroll.getChildAt(0) as? ViewGroup?: return null
        fun matches(view: View): Boolean {
            val title = titleOf(view).lowercase()
            return words.any { title.contains(it.lowercase()) }
        }
        for (i in 0 until content.childCount) {
            val child = content.getChildAt(i)
            val tag = child.tag as? String?: continue
            if (tag == "card:profile" && matches(child)) return child
            if (child.id == R.id.extras23Profile && child is ViewGroup) {
                for (j in 0 until child.childCount) {
                    if (matches(child.getChildAt(j))) return child.getChildAt(j)
                }
            }
        }
        return null
    }

    private fun navRow(
        parent: LinearLayout, p: Palette, label: String, detail: String,
        target: () -> View?
    ) {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(p.card, p.cardStroke, 18f)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            minimumHeight = dp(56)
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener { act.showProfileCard(target()) }
        }
        val mid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        mid.addView(text(label, 16f, p.text, true))
        mid.addView(text(detail, 13f, p.soft))
        row.addView(mid)
        row.addView(text("›", 24f, p.soft, true).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        parent.addView(row)
    }

    /**
     * Reconstruit l'en-tête sections et applique le filtre.
     * Hors Essentiel : en-tête masqué, toutes les cartes visibles
     * (comportement d'origine restauré).
     */
    fun applyActivity() {
        val header = activityHeader?: return
        val p = AppTheme.current(act)
        header.removeAllViews()
        if (!isEssentiel()) {
            header.visibility = View.GONE
            if (act.currentTabPublic() == "activity") {
                activityCards().forEach { it.visibility = View.VISIBLE }
            }
            return
        }
        header.addView(text(
            t("Activité, sans chercher.", "النشاط، دون بحث."),
            25f, p.text, true
        ))
        header.addView(text(
            t(
                "Chaque fonction a une seule maison. Touche une section.",
                "لكل وظيفة مكان واحد. المس قسما."
            ), 14f, p.soft
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
        })
        for (key in EssentielLogic.SECTIONS) {
            val active =!showAll && selectedSection == key
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(
                    if (active) p.field else p.card,
                    if (active) p.accent else p.cardStroke, 18f
                )
                setPadding(dp(16), dp(12), dp(16), dp(12))
                minimumHeight = dp(64)
                isClickable = true
                isFocusable = true
                contentDescription = sectionName(key)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                setOnClickListener {
                    selectedSection = key
                    showAll = false
                    applyActivity()
                    act.findViewById<ScrollView>(R.id.rootScroll)
                       ?.smoothScrollTo(0, header.top)
                }
            }
            val mid = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }
            mid.addView(text(
                (if (active) "✓ " else "") + sectionName(key),
                17f, p.text, true
            ))
            mid.addView(text(sectionDetail(key), 13f, p.soft))
            row.addView(mid)
            row.addView(text(if (active) "▾" else "›", 22f, p.soft, true).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })
            header.addView(row)
        }
        val allButton = Button(act).apply {
            text = if (showAll) t("✓ Tout est affiché", "✓ الكل معروض")
            else t("Tout afficher", "عرض الكل")
            isAllCaps = false
            textSize = 15f
            minimumHeight = dp(48)
            background = rounded(p.field, p.cardStroke, 16f)
            setTextColor(p.text)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                showAll = true
                selectedSection = null
                applyActivity()
            }
        }
        header.addView(allButton)
        // Fonctions vivant dans Profil, atteignables depuis leur section.
        when {
            showAll || selectedSection == "jeuner" -> {
                navRow(
                    header, p,
                    t("Heure d'arrêter de manger", "وقت التوقف عن الأكل"),
                    t("Profil > Réglages", "الملف الشخصي > الإعدادات")
                ) {
                    profileCardByTitle(
                        "arrêter de manger", "التوقف عن الأكل"
                    )
                }
                navRow(
                    header, p,
                    t("Mode Ramadan", "وضع رمضان"),
                    t("Profil > Mode Ramadan", "الملف الشخصي > وضع رمضان")
                ) { profileCardByTitle("ramadan", "رمضان") }
            }
        }
        when {
            showAll || selectedSection == "suivi" -> {
                navRow(
                    header, p,
                    t("Export Excel et sauvegardes", "تصدير Excel والنسخ الاحتياطي"),
                    t("Profil > Export et sauvegarde", "الملف الشخصي > التصدير والحفظ")
                ) { profileCardByTitle("export excel", "تصدير excel") }
            }
        }
        if (act.currentTabPublic() == "activity") {
            header.visibility = View.VISIBLE
            for (card in activityCards()) {
                card.visibility = when {
                    showAll -> View.VISIBLE
                    selectedSection == null -> View.GONE
                    EssentielLogic.classify(titleOf(card)) == selectedSection ->
                        View.VISIBLE
                    else -> View.GONE
                }
            }
        }
    }

    // ---------- Accueil Essentiel ----------

    private fun cardBox(p: Palette, fill: Int = p.card): LinearLayout =
        LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(fill, p.cardStroke, 24f)
            elevation = 3f * act.resources.displayMetrics.density
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

    private fun bar(p: Palette, fraction: Float, color: Int): ProgressBar =
        ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = (fraction.coerceIn(0f, 1f) * 1000).toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(color)
            progressBackgroundTintList =
                android.content.res.ColorStateList.valueOf(p.field)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(8)
            ).apply { topMargin = dp(12) }
        }

    fun renderHome(container: LinearLayout, p: Palette) {
        val today = Prefs.todayKey()
        val stepsRaw = Prefs.bestStepsForDay(act, today)
        val stepsKnown = stepsRaw >= 0
        val steps = stepsRaw.coerceAtLeast(0)
        val goal = Prefs.effectiveStepGoal(act).coerceAtLeast(1)
        val water = Prefs.waterCountToday(act)
        val waterGoal = Data26.waterGoal(act).coerceAtLeast(1)
        val sleepMin = Data25.sleepMinutes(act, today)
        val meals = Data23.mealsForDay(act, today).size
        val hasData = stepsKnown || water > 0 || sleepMin > 0 || meals > 0
        val score = Data295.dayScore(act)
        val weight = Prefs.weightEntries(act).lastOrNull()?.second
        val startW = Prefs.startWeightKg(act)
        val target = Prefs.targetWeightKg(act)
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

        // Titre + date
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        top.addView(text(
            t("Aujourd'hui,\nun pas à la fois.", "اليوم،\nخطوة بعد خطوة."),
            26f, p.text, true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        top.addView(text(Prefs.dayLabel(act, 0), 13f, p.soft, true).apply {
            background = rounded(p.field, p.cardStroke, 999f)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        container.addView(top)

        // Score + conseil du moment, données réelles seulement
        val hero = cardBox(p, p.headerTop)
        hero.addView(text(t("Score du jour", "نتيجة اليوم"), 14f,
            Color.argb(200, 255, 255, 255)))
        val scoreRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        scoreRow.addView(text(
            if (hasData) score.toString() else "—", 54f, Color.WHITE, true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        scoreRow.addView(text("  / 100", 16f,
            Color.argb(200, 255, 255, 255)).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        })
        hero.addView(scoreRow)
        val conseil = when {
           !hasData -> t(
                "Pas encore de données aujourd'hui. Synchronise tes pas " +
                    "ou bois un premier verre, le score partira de là.",
                "لا بيانات بعد اليوم. زامن خطواتك أو اشرب أول كأس، " +
                    "وستنطلق النتيجة من هناك."
            )
            Data295.successToday(act) -> t(
                "Journée réussie. Continue comme ça.",
                "يوم ناجح. واصل هكذا."
            )
            sleepMin in 1 until 360 -> t(
                "Nuit courte connue. Cherche le soleil et marche " +
                    "doucement pour relancer l'énergie.",
                "ليلة قصيرة معروفة. ابحث عن الشمس وامشِ بهدوء " +
                    "لاستعادة الطاقة."
            )
            hour >= 12 && stepsKnown && steps < goal / 3 -> t(
                "Une marche de 10 minutes relance la journée.",
                "مشي 10 دقائق يعيد إطلاق اليوم."
            )
            water < waterGoal / 2 && hour >= 14 -> t(
                "Eau en retard : $water verre(s) sur $waterGoal. " +
                    "Bois un verre maintenant.",
                "الماء متأخر: $water كأس من $waterGoal. اشرب كأسا الآن."
            )
            else -> t(
                "Tout semble en ordre pour le moment. Continue.",
                "كل شيء يبدو على ما يرام الآن. واصل."
            )
        }
        hero.addView(text(conseil, 15f, Color.WHITE).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        })
        container.addView(hero)

        // Route vers l'objectif, paliers dynamiques départ -> cible
        val route = cardBox(p)
        val routeHead = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        routeHead.addView(text(
            if (target != null) t(
                "Route vers ${ProfileLogic.formatKg(target)} kg",
                "الطريق نحو ${ProfileLogic.formatKg(target)} كلغ"
            ) else t("Route vers ton objectif", "الطريق نحو هدفك"),
            17f, p.text, true
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        })
        val palier = EssentielLogic.palier(weight, startW, target)
        routeHead.addView(text(
            when {
                weight == null -> t("Première pesée à ajouter",
                    "أضف أول وزن")
                target != null && weight != null && weight <= target ->
                    t("Objectif atteint", "تحقق الهدف")
                palier != null -> t(
                    "Palier : ${ProfileLogic.formatKg(palier)} kg",
                    "المرحلة: ${ProfileLogic.formatKg(palier)} كلغ"
                )
                else -> t("Profil à configurer", "أكمل ملفك الشخصي")
            }, 13f, p.soft
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        })
        route.addView(routeHead)
        route.addView(text(
            if (startW == null || target == null) t(
                "Indique ton poids de départ, ton objectif et ta taille " +
                    "dans la carte de configuration ci-dessus.",
                "أدخل وزن البداية وهدفك وطولك في بطاقة الإعداد أعلاه."
            ) else if (weight == null) t(
                "Aucune pesée enregistrée pour le moment.",
                "لا وزن مسجل حتى الآن."
            ) else t(
                "Poids actuel : ${"%.1f".format(weight).replace('.', ',')} kg",
                "الوزن الحالي: ${"%.1f".format(weight)} كلغ"
            ), 14f, p.soft
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
        })
        route.addView(bar(
            p,
            ProfileLogic.routeFraction(weight, startW, target),
            p.accent2
        ))
        val stops = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val stopList = ProfileLogic.paliers(startW, target)
        for (stop in stopList) {
            val isEdge = stop == stopList.first() || stop == stopList.last()
            stops.addView(text(
                if (stop == target)
                    "${ProfileLogic.formatKg(stop)} kg"
                else ProfileLogic.formatKg(stop),
                12f,
                if (stop == palier || isEdge) p.text else p.soft,
                stop == palier || isEdge
            ).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
        }
        route.addView(stops)
        container.addView(route)

        // Pas + eau côte à côte
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val stepsCard = cardBox(p).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginEnd = dp(6); bottomMargin = dp(12) }
            minimumHeight = dp(132)
            isClickable = true
            isFocusable = true
            contentDescription = t(
                "Pas, toucher pour synchroniser avec Google Fit",
                "الخطوات، المس للمزامنة مع Google Fit"
            )
            setOnClickListener {
                act.findViewById<Button>(R.id.btnHealthConnect)
                   ?.performClick()
            }
        }
        val sourceText = act.findViewById<TextView>(R.id.stepsSource)
           ?.text?.toString()?.takeIf { it.isNotBlank() }
           ?: t("Source : Google Fit", "المصدر: Google Fit")
        stepsCard.addView(text(
            t("Pas", "الخطوات") + "\n" + sourceText, 13f, p.soft
        ))
        stepsCard.addView(text(
            if (stepsKnown) "%,d".format(steps).replace(',', ' ') else "—",
            30f, p.text, true
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        })
        stepsCard.addView(text(
            t("Objectif %,d".format(goal).replace(',', ' '),
                "الهدف %,d".format(goal).replace(',', ' ')),
            13f, p.soft
        ))
        stepsCard.addView(bar(p, steps.toFloat() / goal, p.accent))
        row.addView(stepsCard)

        val waterCard = cardBox(p).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            ).apply { marginStart = dp(6); bottomMargin = dp(12) }
            minimumHeight = dp(132)
        }
        waterCard.addView(text(t("Eau", "الماء"), 13f, p.soft))
        waterCard.addView(text(
            "$water / $waterGoal", 30f, p.text, true
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8)
        })
        waterCard.addView(text(
            t("verres aujourd'hui", "كأس اليوم"), 13f, p.soft
        ))
        waterCard.addView(bar(p, water.toFloat() / waterGoal, p.accent))
        row.addView(waterCard)
        container.addView(row)

        val drink = Button(act).apply {
            text = t("J'ai bu un verre", "شربت كأسا")
            isAllCaps = false
            textSize = 17f
            minimumHeight = dp(56)
            background = rounded(p.accent, p.accent, 16f)
            setTextColor(p.onAccent)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { act.addWaterGlassPublic() }
        }
        container.addView(drink)

        // Ressenti : réutilise la carte v2.9.5 existante
        val feeling = cardBox(p)
        feeling.addView(text(
            t("Comment je me sens?", "كيف أشعر؟"), 17f, p.text, true
        ))
        feeling.addView(text(
            t(
                "Choisis ton état, l'action simple suit tout de suite.",
                "اختر حالتك، والعمل البسيط يأتي مباشرة."
            ), 14f, p.soft
        ).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4)
        })
        val feelingButton = Button(act).apply {
            text = t("Choisir mon état", "اختيار حالتي")
            isAllCaps = false
            textSize = 16f
            minimumHeight = dp(52)
            background = rounded(p.field, p.cardStroke, 16f)
            setTextColor(p.text)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                feelingVisible = true
                act.showHomeCard(
                    act.findViewById(R.id.extras295Home)
                )
            }
        }
        feeling.addView(feelingButton)
        container.addView(feeling)
    }
}
