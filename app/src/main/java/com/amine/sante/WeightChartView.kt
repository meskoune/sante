package com.amine.sante

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/** Courbe simple des pesées, dessinée en code, sans librairie. */
class WeightChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var entries: List<Pair<String, Double>> = emptyList()
    private var goalValue: Double? = null
    private var startValue: Double? = null
    var emptyLabel: String = "Aucune pesée pour le moment."

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 121, 107)
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 121, 107)
        style = Paint.Style.FILL
    }
    private val goalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(230, 126, 34)
        strokeWidth = 3f
        style = Paint.Style.STROKE
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(158, 158, 158)
        strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(97, 97, 97)
        textSize = 30f
    }

    fun setThemeColors(p: Palette) {
        linePaint.color = p.accent
        pointPaint.color = p.accent
        goalPaint.color = p.accent2
        textPaint.color = p.soft
        axisPaint.color = p.cardStroke
        invalidate()
    }

    /** Couleurs libres (Dashboard Premium v2.8 : courbe or). */
    fun setCustomColors(line: Int, goal: Int, text: Int, axis: Int) {
        linePaint.color = line
        pointPaint.color = line
        goalPaint.color = goal
        textPaint.color = text
        axisPaint.color = axis
        invalidate()
    }

    fun setEntries(
        newEntries: List<Pair<String, Double>>,
        goal: Double? = null,
        start: Double? = null
    ) {
        entries = newEntries
        goalValue = goal
        startValue = start
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padLeft = 90f
        val padRight = 30f
        val padTop = 40f
        val padBottom = 50f
        val chartW = width - padLeft - padRight
        val chartH = height - padTop - padBottom
        if (chartW <= 0 || chartH <= 0) return

        if (entries.isEmpty()) {
            canvas.drawText(
                emptyLabel,
                padLeft, padTop + chartH / 2, textPaint
            )
            return
        }

        val weights = entries.map { it.second }
        var minW = if (goalValue!= null) minOf(weights.min(), goalValue!!) else weights.min() - 2.0
        var maxW = maxOf(weights.max(), startValue ?: weights.max()) + 2.0
        if (maxW - minW < 5.0) { maxW += 2.5; minW -= 2.5 }

        fun x(index: Int): Float =
            if (entries.size == 1) padLeft + chartW / 2
            else padLeft + chartW * index / (entries.size - 1)

        fun y(weight: Double): Float =
            (padTop + chartH * (maxW - weight) / (maxW - minW)).toFloat()

        // Axes
        canvas.drawLine(padLeft, padTop, padLeft, padTop + chartH, axisPaint)
        canvas.drawLine(
            padLeft, padTop + chartH, padLeft + chartW, padTop + chartH, axisPaint
        )

        // Ligne d'objectif (poids cible de l'utilisateur ; tour de taille : aucune)
        goalValue?.let { goal ->
            val goalY = y(goal)
            canvas.drawLine(padLeft, goalY, padLeft + chartW, goalY, goalPaint)
            canvas.drawText("%.0f".format(goal), 10f, goalY + 10f, textPaint)
        }

        // Étiquettes min / max
        canvas.drawText("%.0f".format(maxW), 10f, padTop + 10f, textPaint)
        canvas.drawText("%.0f".format(minW), 10f, padTop + chartH, textPaint)

        // Courbe
        val path = Path()
        entries.forEachIndexed { index, entry ->
            val px = x(index)
            val py = y(entry.second)
            if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        if (entries.size > 1) canvas.drawPath(path, linePaint)
        entries.forEachIndexed { index, entry ->
            canvas.drawCircle(x(index), y(entry.second), 9f, pointPaint)
        }

        // Dates première / dernière pesée (format jj/MM)
        fun shortDate(key: String): String {
            val parts = key.split("-")
            return if (parts.size == 3) "${parts[2]}/${parts[1]}" else key
        }
        canvas.drawText(
            shortDate(entries.first().first), padLeft, height - 8f, textPaint
        )
        if (entries.size > 1) {
            val last = shortDate(entries.last().first)
            canvas.drawText(
                last, padLeft + chartW - textPaint.measureText(last),
                height - 8f, textPaint
            )
        }
    }
}
