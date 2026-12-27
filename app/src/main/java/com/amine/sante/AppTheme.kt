package com.amine.sante

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** Les 4 thèmes choisis le 2026-12-18. */
data class Palette(
    val key: String,
    val bgTop: Int, val bgBottom: Int,
    val headerTop: Int, val headerBottom: Int,
    val card: Int, val cardStroke: Int,
    val text: Int, val soft: Int,
    val accent: Int, val accent2: Int,
    val onAccent: Int,
    val field: Int,
    val dark: Boolean,
    val headerText: Int = Color.WHITE
)

object AppTheme {
    val VERT = Palette(
        "vert",
        Color.parseColor("#E8F7EE"), Color.parseColor("#F4FBF6"),
        Color.parseColor("#7ED957"), Color.parseColor("#1FA463"),
        Color.WHITE, Color.parseColor("#D9EFE2"),
        Color.parseColor("#123B2A"), Color.parseColor("#4E6B5E"),
        Color.parseColor("#18A058"), Color.parseColor("#57C84B"),
        Color.WHITE, Color.parseColor("#EFF8F2"), false
    )
    val NUIT = Palette(
        "nuit",
        Color.parseColor("#071426"), Color.parseColor("#0B1E38"),
        Color.parseColor("#0E2A4A"), Color.parseColor("#071426"),
        Color.parseColor("#10263F"), Color.parseColor("#1E3D5C"),
        Color.parseColor("#F2F7FC"), Color.parseColor("#A9BFD3"),
        Color.parseColor("#17BEBB"), Color.parseColor("#E3B341"),
        Color.parseColor("#06222B"), Color.parseColor("#0B1E38"), true
    )
    val BLEU = Palette(
        "bleu",
        Color.parseColor("#E7F1FC"), Color.parseColor("#F5F9FE"),
        Color.parseColor("#8FC1F5"), Color.parseColor("#2E7CD6"),
        Color.WHITE, Color.parseColor("#DCEAF8"),
        Color.parseColor("#16324F"), Color.parseColor("#55708C"),
        Color.parseColor("#2E7CD6"), Color.parseColor("#5EA9F0"),
        Color.WHITE, Color.parseColor("#EFF5FC"), false
    )
    val ORANGE = Palette(
        "orange",
        Color.parseColor("#FFF3E4"), Color.parseColor("#FFFBF4"),
        Color.parseColor("#FFB25E"), Color.parseColor("#F97316"),
        Color.WHITE, Color.parseColor("#FBE3CB"),
        Color.parseColor("#4A2A10"), Color.parseColor("#7A5A3E"),
        Color.parseColor("#F97316"), Color.parseColor("#FFB25E"),
        Color.WHITE, Color.parseColor("#FFF6EA"), false
    )
    // --- v2.7 : 5 dashboards modernes inspirés des maquettes du
    // 2026-12-19, approuvés. Chaque modèle = palette
    // complète + mise en page d'accueil (voir MainActivity).
    // --- v2.8 : Dashboard Premium (recommande, en premier) :
    // synthese originale du 2026-12-19, bleu nuit calme +
    // turquoise/or, une couleur constante par mesure, forts
    // contrastes (texte quasi blanc sur cartes bleu nuit).
    val DASH_PREMIUM = Palette(
        "dash_premium",
        Color.parseColor("#071A30"), Color.parseColor("#0B2745"),
        Color.parseColor("#0E2F52"), Color.parseColor("#071A30"),
        Color.parseColor("#102E4D"), Color.parseColor("#2C5A80"),
        Color.parseColor("#F7FAFC"), Color.parseColor("#C7D8EA"),
        Color.parseColor("#2DD4BF"), Color.parseColor("#E3B341"),
        Color.parseColor("#052A30"), Color.parseColor("#0B2440"), true
    )
    val DASH_NEON = Palette(
        "dash_neon",
        Color.parseColor("#05060A"), Color.parseColor("#0A0C18"),
        Color.parseColor("#1B1238"), Color.parseColor("#05060A"),
        Color.parseColor("#10121F"), Color.parseColor("#2E3358"),
        Color.parseColor("#F5F7FF"), Color.parseColor("#AEB6D6"),
        Color.parseColor("#A3E635"), Color.parseColor("#22D3EE"),
        Color.parseColor("#0A1405"), Color.parseColor("#14172A"), true
    )
    val DASH_SPA = Palette(
        "dash_spa",
        Color.parseColor("#F7F1E8"), Color.parseColor("#FBF8F2"),
        Color.parseColor("#DCE8D8"), Color.parseColor("#F3E2D3"),
        Color.WHITE, Color.parseColor("#E7DCCB"),
        Color.parseColor("#2F4034"), Color.parseColor("#5F7163"),
        Color.parseColor("#4E7A5A"), Color.parseColor("#C96F4A"),
        Color.WHITE, Color.parseColor("#F4EEE3"), false,
        Color.parseColor("#2F4034")
    )
    val DASH_GLASS = Palette(
        "dash_glass",
        Color.parseColor("#7FB2F0"), Color.parseColor("#A8E0C8"),
        Color.parseColor("#5B8DEF"), Color.parseColor("#9B7EDE"),
        Color.argb(190, 255, 255, 255), Color.argb(170, 255, 255, 255),
        Color.parseColor("#1D2A4A"), Color.parseColor("#3D4E78"),
        Color.parseColor("#6D5DF6"), Color.parseColor("#0E7C66"),
        Color.WHITE, Color.argb(205, 255, 255, 255), false
    )
    val DASH_LIME = Palette(
        "dash_lime",
        Color.parseColor("#0B0D08"), Color.parseColor("#12150C"),
        Color.parseColor("#1D2212"), Color.parseColor("#0B0D08"),
        Color.parseColor("#171B10"), Color.parseColor("#39431F"),
        Color.parseColor("#F2F7E4"), Color.parseColor("#BCC9A4"),
        Color.parseColor("#A3E635"), Color.parseColor("#4ADE80"),
        Color.parseColor("#101604"), Color.parseColor("#12150C"), true
    )
    val DASH_NUITPLUS = Palette(
        "dash_nuitplus",
        Color.parseColor("#04101F"), Color.parseColor("#081A30"),
        Color.parseColor("#0D2B4F"), Color.parseColor("#04101F"),
        Color.parseColor("#0A1F38"), Color.parseColor("#33587E"),
        Color.parseColor("#F7F3E8"), Color.parseColor("#BCCBDC"),
        Color.parseColor("#E3B341"), Color.parseColor("#17BEBB"),
        Color.parseColor("#231A02"), Color.parseColor("#081A30"), true
    )
    val DASHBOARDS = listOf(
        DASH_PREMIUM, DASH_NEON, DASH_SPA, DASH_GLASS, DASH_LIME,
        DASH_NUITPLUS
    )

    // --- v2.9.9 : interface Essentiel, 4 palettes approuvées par
    // l'utilisateur le 2026-12-27 (« Les 4 en thèmes »), valeurs exactes de
    // la maquette. accent2 porte la couleur « route » vers l'objectif.
    val ESS_NUIT = Palette(
        "ess_nuit",
        Color.parseColor("#0D1526"), Color.parseColor("#0D1526"),
        Color.parseColor("#12284F"), Color.parseColor("#12284F"),
        Color.parseColor("#16213A"), Color.parseColor("#2A3A5E"),
        Color.parseColor("#F4F1E8"), Color.parseColor("#A9B4C8"),
        Color.parseColor("#2DD4BF"), Color.parseColor("#E8B85C"),
        Color.parseColor("#06231F"), Color.parseColor("#1B2947"), true
    )
    val ESS_LIME = Palette(
        "ess_lime",
        Color.parseColor("#10140F"), Color.parseColor("#10140F"),
        Color.parseColor("#26351C"), Color.parseColor("#26351C"),
        Color.parseColor("#1A2117"), Color.parseColor("#33402C"),
        Color.parseColor("#F2F7E9"), Color.parseColor("#AEBAA4"),
        Color.parseColor("#B7E33C"), Color.parseColor("#F2C94C"),
        Color.parseColor("#1D2A05"), Color.parseColor("#222B1D"), true
    )
    val ESS_BLEU = Palette(
        "ess_bleu",
        Color.parseColor("#EEF5FB"), Color.parseColor("#EEF5FB"),
        Color.parseColor("#155E8A"), Color.parseColor("#155E8A"),
        Color.parseColor("#FFFFFF"), Color.parseColor("#CFE0EE"),
        Color.parseColor("#16324A"), Color.parseColor("#63798C"),
        Color.parseColor("#0E7C86"), Color.parseColor("#E39A2D"),
        Color.WHITE, Color.parseColor("#E3EEF8"), false
    )
    val ESS_TERRA = Palette(
        "ess_terra",
        Color.parseColor("#FAF1E8"), Color.parseColor("#FAF1E8"),
        Color.parseColor("#8A3B1F"), Color.parseColor("#8A3B1F"),
        Color.parseColor("#FFFAF4"), Color.parseColor("#E6CDB6"),
        Color.parseColor("#3A2418"), Color.parseColor("#846A59"),
        Color.parseColor("#17604C"), Color.parseColor("#D97706"),
        Color.WHITE, Color.parseColor("#F3E2D2"), false
    )
    val ESSENTIEL = listOf(ESS_NUIT, ESS_LIME, ESS_BLEU, ESS_TERRA)
    val ALL = listOf(VERT, NUIT, BLEU, ORANGE) + DASHBOARDS + ESSENTIEL

    fun isDashboard(key: String): Boolean = DASHBOARDS.any { it.key == key }

    fun isEssentiel(key: String): Boolean = ESSENTIEL.any { it.key == key }

    fun current(c: Context): Palette {
        val chosen = ALL.firstOrNull { it.key == Prefs.theme(c) }?: VERT
        // v2.6 : mode sombre automatique le soir (le thème choisi par
        // l'utilisateur dans les réglages n'est jamais modifié). Un dashboard
        // déjà sombre garde son identité ; un modèle clair passe en
        // Nuit Premium le soir, mise en page conservée.
        // v2.9.9 : une palette Essentiel garde toujours son identité,
        // claire ou sombre, c'est le choix explicite de l'utilisateur.
        return if (Data26.autoDarkActive(c) &&!chosen.dark &&
           !isEssentiel(chosen.key)
        ) NUIT else chosen
    }
}

/** Anneau de progression circulaire des pas, avec pourcentage au centre. */
class StepsRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private var percent = 0
    private var accent = Color.parseColor("#18A058")
    private var accent2 = Color.parseColor("#57C84B")
    private var track = Color.parseColor("#E2E8F0")
    private var textColor = Color.parseColor("#123B2A")
    private var centerLabel: String? = null

    fun setData(steps: Int, goal: Int, center: String? = null) {
        percent = if (goal > 0 && steps > 0) (steps * 100 / goal) else 0
        centerLabel = center
        invalidate()
    }

    /** Couleurs libres pour les dashboards v2.7 (une couleur par mesure). */
    fun setRingColors(c1: Int, c2: Int, text: Int, trackColor: Int) {
        accent = c1; accent2 = c2; textColor = text; track = trackColor
        invalidate()
    }

    fun setColors(p: Palette) {
        accent = p.accent; accent2 = p.accent2; textColor = p.text
        track = if (p.dark) Color.parseColor("#1E3D5C")
        else Color.parseColor("#E6ECE9")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0) return
        val stroke = size * 0.11f
        val inset = stroke / 2 + 4f
        val rect = RectF(inset, inset, size - inset, size - inset)
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = track
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawArc(rect, 0f, 360f, false, trackPaint)
        val sweep = (percent.coerceIn(0, 100) * 3.6f)
        if (sweep > 0f) {
            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                shader = android.graphics.SweepGradient(
                    size / 2, size / 2,
                    intArrayOf(accent, accent2, accent), null
                )
            }
            canvas.drawArc(rect, -90f, sweep, false, arcPaint)
        }
        val label = centerLabel?: "$percent%"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor; textAlign = Paint.Align.CENTER
            textSize = size * if (label.length > 6) 0.15f else 0.20f
            isFakeBoldText = true
        }
        val y = size / 2 - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(label, size / 2, y, textPaint)
    }
}

/** Gouttes d'eau visuelles : une goutte par verre, jusqu'à 15. */
class WaterDropsView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private var count = 0
    private var filled = Color.parseColor("#2E9BD6")
    private var empty = Color.parseColor("#D5E6F2")

    fun setCount(c: Int) { count = c; invalidate() }

    fun setColors(p: Palette) {
        filled = if (p.dark) Color.parseColor("#38BDF8")
        else Color.parseColor("#2E9BD6")
        empty = if (p.dark) Color.parseColor("#1E3D5C")
        else Color.parseColor("#DCE9F2")
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        setMeasuredDimension(measuredWidth, (34 * resources.displayMetrics.density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val total = 15
        val density = resources.displayMetrics.density
        val r = 7f * density
        val gap = if (width > 0) width.toFloat() / total else r * 2.4f
        val cy = height / 2f + r * 0.35f
        for (i in 0 until total) {
            val cx = gap * i + gap / 2f
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (i < count) filled else empty
                style = Paint.Style.FILL
            }
            // Goutte : pointe en haut + cercle en bas
            val path = android.graphics.Path().apply {
                moveTo(cx, cy - r * 1.7f)
                quadTo(cx + r * 0.95f, cy - r * 0.25f, cx + r * 0.82f, cy + r * 0.35f)
                arcTo(
                    RectF(cx - r * 0.82f, cy - r * 0.47f, cx + r * 0.82f, cy + r * 1.17f),
                    20f, 140f, false
                )
                quadTo(cx - r * 0.95f, cy - r * 0.25f, cx, cy - r * 1.7f)
                close()
            }
            canvas.drawPath(path, paint)
        }
    }
}


/** Trois anneaux concentriques : pas, eau, progression du poids vers l'objectif. */
class TripleRingsView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private var fractions = floatArrayOf(0f, 0f, 0f)
    private var colors = intArrayOf(
        Color.parseColor("#17BEBB"), Color.parseColor("#38BDF8"),
        Color.parseColor("#E3B341")
    )
    private var track = Color.parseColor("#1E3D5C")

    fun setData(stepsFraction: Float, waterFraction: Float, weightFraction: Float) {
        fractions = floatArrayOf(
            stepsFraction.coerceIn(0f, 1f),
            waterFraction.coerceIn(0f, 1f),
            weightFraction.coerceIn(0f, 1f)
        )
        invalidate()
    }

    fun setColors(p: Palette) {
        colors = intArrayOf(
            p.accent,
            if (p.dark) Color.parseColor("#38BDF8") else Color.parseColor("#2E9BD6"),
            p.accent2
        )
        track = if (p.dark) Color.parseColor("#1E3D5C")
        else Color.parseColor("#E6ECE9")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0) return
        val cx = width / 2f
        val cy = height / 2f
        val stroke = size * 0.075f
        val gap = stroke * 0.55f
        var radius = size / 2f - stroke / 2f - 4f
        for (i in 0..2) {
            val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND; color = track
            }
            canvas.drawArc(rect, 0f, 360f, false, trackPaint)
            if (fractions[i] > 0f) {
                val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = stroke
                    strokeCap = Paint.Cap.ROUND; color = colors[i]
                }
                canvas.drawArc(rect, -90f, fractions[i] * 360f, false, arcPaint)
            }
            radius -= stroke + gap
        }
    }
}

/** Courbe de nuit des dashboards v2.7 : vague douce + remplissage. */
class NightCurveView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {
    private var lineColor = Color.parseColor("#818CF8")
    fun setLineColor(c: Int) { lineColor = c; invalidate() }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val w = width.toFloat(); val h = height.toFloat()
        val pts = listOf(
            0f to 0.35f, 0.16f to 0.62f, 0.34f to 0.78f, 0.52f to 0.55f,
            0.68f to 0.82f, 0.84f to 0.66f, 1f to 0.42f
        )
        val path = android.graphics.Path()
        pts.forEachIndexed { i, (fx, fy) ->
            val x = fx * w; val y = h - fy * h
            if (i == 0) path.moveTo(x, y) else {
                val (px, py) = pts[i - 1]
                path.quadTo(px * w, h - py * h, (px + fx) / 2 * w,
                    h - (py + fy) / 2 * h)
                if (i == pts.size - 1) path.lineTo(x, y)
            }
        }
        val fillPath = android.graphics.Path(path).apply {
            lineTo(w, h); lineTo(0f, h); close()
        }
        canvas.drawPath(fillPath, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(46, Color.red(lineColor),
                Color.green(lineColor), Color.blue(lineColor))
        })
        canvas.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 4f
            strokeCap = Paint.Cap.ROUND; color = lineColor
        })
    }
}
