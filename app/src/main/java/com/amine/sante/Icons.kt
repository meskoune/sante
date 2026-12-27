package com.amine.sante

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import java.io.File
import kotlin.math.min

/**
 * Icônes modernes dessinées en code (v1.9), comme la maquette des thèmes :
 * badge circulaire aux couleurs du thème + pictogramme en trait.
 * Le type d'icône est donné par le tag de la vue dans le layout
 * (ex. android:tag="icon:shoe").
 */
class IconBadgeView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var palette: Palette = AppTheme.VERT
    private var headerMode = false
    private var active = true
    private var plain = false

    fun setPalette(p: Palette) { palette = p; invalidate() }
    private var customColor: Int? = null
    /** Couleur libre (dashboards v2.7 : une couleur par mesure). */
    fun setCustomColor(c: Int) { customColor = c; invalidate() }
    fun setHeaderMode(v: Boolean) { headerMode = v; invalidate() }
    fun setActive(v: Boolean) { active = v; invalidate() }
    /** Sans badge circulaire (barre de navigation du bas). */
    fun setPlain(v: Boolean) { plain = v; invalidate() }

    private val kind: String
        get() = (tag as? String)?.substringAfter("icon:", "heart")?: "heart"

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0) return
        val cx = width / 2f
        val cy = height / 2f
        val p = palette
        val strokeColor = when {
            customColor!= null -> customColor!!
            headerMode -> p.headerText
           !active -> p.soft
            else -> p.accent
        }
        val badgeColor = when {
            headerMode -> if (p.headerText == Color.WHITE)
                Color.argb(64, 255, 255, 255)
            else Color.argb(30, 47, 64, 52)
            customColor!= null -> Color.argb(38, Color.red(customColor!!),
                Color.green(customColor!!), Color.blue(customColor!!))
            p.dark -> Color.argb(46, Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent))
            else -> Color.argb(34, Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent))
        }
        if (!plain) {
            val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeColor }
            canvas.drawCircle(cx, cy, size / 2f, badge)
            if (headerMode) {
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = size * 0.03f
                    color = if (p.headerText == Color.WHITE)
                        Color.argb(120, 255, 255, 255)
                    else Color.argb(90, 47, 64, 52)
                }
                canvas.drawCircle(cx, cy, size / 2f - ring.strokeWidth, ring)
            }
        }
        // Zone de dessin de l'icône : coordonnées normalisées 0..1
        val box = size * if (plain) 0.92f else 0.62f
        val ox = cx - box / 2f
        val oy = cy - box / 2f
        fun x(v: Float) = ox + v * box
        fun y(v: Float) = oy + v * box
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = box * 0.085f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = strokeColor
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = strokeColor
        }
        fun heartPath(scale: Float = 1f, dy: Float = 0f): Path {
            val s = scale
            return Path().apply {
                moveTo(x(0.5f), y(0.88f * s + dy))
                cubicTo(x(0.08f), y(0.58f * s + dy), x(0.06f), y(0.22f * s + dy), x(0.28f), y(0.14f * s + dy))
                cubicTo(x(0.42f), y(0.09f * s + dy), x(0.5f), y(0.2f * s + dy), x(0.5f), y(0.3f * s + dy))
                cubicTo(x(0.5f), y(0.2f * s + dy), x(0.58f), y(0.09f * s + dy), x(0.72f), y(0.14f * s + dy))
                cubicTo(x(0.94f), y(0.22f * s + dy), x(0.92f), y(0.58f * s + dy), x(0.5f), y(0.88f * s + dy))
                close()
            }
        }
        when (kind) {
            "logo" -> {
                canvas.drawPath(heartPath(), line)
                val pulse = Path().apply {
                    moveTo(x(0.24f), y(0.5f)); lineTo(x(0.4f), y(0.5f))
                    lineTo(x(0.47f), y(0.36f)); lineTo(x(0.55f), y(0.62f))
                    lineTo(x(0.61f), y(0.5f)); lineTo(x(0.76f), y(0.5f))
                }
                canvas.drawPath(pulse, line)
            }
            "heart" -> canvas.drawPath(heartPath(), line)
            "shoe" -> {
                val shoe = Path().apply {
                    moveTo(x(0.08f), y(0.72f))
                    lineTo(x(0.08f), y(0.42f))
                    quadTo(x(0.08f), y(0.3f), x(0.2f), y(0.3f))
                    lineTo(x(0.34f), y(0.3f))
                    quadTo(x(0.44f), y(0.48f), x(0.62f), y(0.56f))
                    quadTo(x(0.88f), y(0.62f), x(0.92f), y(0.72f))
                    close()
                }
                canvas.drawPath(shoe, line)
                canvas.drawLine(x(0.06f), y(0.84f), x(0.94f), y(0.84f), line)
                canvas.drawLine(x(0.36f), y(0.4f), x(0.46f), y(0.34f), line)
                canvas.drawLine(x(0.44f), y(0.5f), x(0.54f), y(0.44f), line)
            }
            "drop" -> {
                val drop = Path().apply {
                    moveTo(x(0.5f), y(0.08f))
                    cubicTo(x(0.5f), y(0.08f), x(0.16f), y(0.48f), x(0.16f), y(0.66f))
                    cubicTo(x(0.16f), y(0.84f), x(0.31f), y(0.94f), x(0.5f), y(0.94f))
                    cubicTo(x(0.69f), y(0.94f), x(0.84f), y(0.84f), x(0.84f), y(0.66f))
                    cubicTo(x(0.84f), y(0.48f), x(0.5f), y(0.08f), x(0.5f), y(0.08f))
                    close()
                }
                canvas.drawPath(drop, line)
                canvas.drawArc(
                    RectF(x(0.32f), y(0.58f), x(0.52f), y(0.82f)),
                    90f, 110f, false, line
                )
            }
            "plate" -> {
                canvas.drawCircle(cx, cy, box * 0.42f, line)
                canvas.drawCircle(cx, cy, box * 0.24f, line)
            }
            "scale" -> {
                val body = RectF(x(0.14f), y(0.16f), x(0.86f), y(0.88f))
                canvas.drawRoundRect(body, box * 0.14f, box * 0.14f, line)
                canvas.drawArc(RectF(x(0.32f), y(0.26f), x(0.68f), y(0.56f)), 180f, 180f, false, line)
                canvas.drawLine(x(0.5f), y(0.44f), x(0.62f), y(0.32f), line)
                canvas.drawCircle(x(0.5f), y(0.44f), box * 0.035f, fill)
                canvas.drawLine(x(0.3f), y(0.72f), x(0.7f), y(0.72f), line)
            }
            "ruler" -> {
                canvas.save()
                canvas.rotate(-24f, cx, cy)
                val body = RectF(x(0.06f), y(0.36f), x(0.94f), y(0.64f))
                canvas.drawRoundRect(body, box * 0.06f, box * 0.06f, line)
                for (i in 1..5) {
                    val tx = x(0.06f + i * 0.147f)
                    val len = if (i % 2 == 0) 0.16f else 0.1f
                    canvas.drawLine(tx, y(0.36f), tx, y(0.36f + len), line)
                }
                canvas.restore()
            }
            "moon" -> {
                val moon = Path().apply {
                    addCircle(cx, cy, box * 0.4f, Path.Direction.CW)
                }
                val cut = Path().apply {
                    addCircle(cx + box * 0.22f, cy - box * 0.16f, box * 0.34f, Path.Direction.CW)
                }
                moon.op(cut, Path.Op.DIFFERENCE)
                canvas.drawPath(moon, fill)
                canvas.drawCircle(x(0.8f), y(0.24f), box * 0.045f, fill)
            }
            "watch" -> {
                canvas.drawLine(x(0.38f), y(0.06f), x(0.38f), y(0.22f), line)
                canvas.drawLine(x(0.62f), y(0.06f), x(0.62f), y(0.22f), line)
                canvas.drawLine(x(0.38f), y(0.78f), x(0.38f), y(0.94f), line)
                canvas.drawLine(x(0.62f), y(0.78f), x(0.62f), y(0.94f), line)
                val body = RectF(x(0.24f), y(0.2f), x(0.76f), y(0.8f))
                canvas.drawRoundRect(body, box * 0.16f, box * 0.16f, line)
                canvas.drawLine(x(0.5f), y(0.5f), x(0.5f), y(0.34f), line)
                canvas.drawLine(x(0.5f), y(0.5f), x(0.62f), y(0.56f), line)
            }
            "calendar" -> {
                val body = RectF(x(0.12f), y(0.18f), x(0.88f), y(0.86f))
                canvas.drawRoundRect(body, box * 0.1f, box * 0.1f, line)
                canvas.drawLine(x(0.12f), y(0.38f), x(0.88f), y(0.38f), line)
                canvas.drawLine(x(0.3f), y(0.1f), x(0.3f), y(0.26f), line)
                canvas.drawLine(x(0.7f), y(0.1f), x(0.7f), y(0.26f), line)
                for (r in 0..1) for (c in 0..2) {
                    canvas.drawCircle(x(0.3f + c * 0.2f), y(0.54f + r * 0.18f), box * 0.035f, fill)
                }
            }
            "medal" -> {
                val ribbon = Path().apply {
                    moveTo(x(0.34f), y(0.06f)); lineTo(x(0.46f), y(0.4f))
                    moveTo(x(0.66f), y(0.06f)); lineTo(x(0.54f), y(0.4f))
                }
                canvas.drawPath(ribbon, line)
                canvas.drawCircle(cx, y(0.64f), box * 0.27f, line)
                canvas.drawPath(heartPath(0.34f, 0.42f), fill)
            }
            "bell" -> {
                val bell = Path().apply {
                    moveTo(x(0.5f), y(0.12f))
                    cubicTo(x(0.3f), y(0.12f), x(0.24f), y(0.3f), x(0.24f), y(0.52f))
                    cubicTo(x(0.24f), y(0.68f), x(0.16f), y(0.74f), x(0.12f), y(0.8f))
                    lineTo(x(0.88f), y(0.8f))
                    cubicTo(x(0.84f), y(0.74f), x(0.76f), y(0.68f), x(0.76f), y(0.52f))
                    cubicTo(x(0.76f), y(0.3f), x(0.7f), y(0.12f), x(0.5f), y(0.12f))
                    close()
                }
                canvas.drawPath(bell, line)
                canvas.drawArc(RectF(x(0.4f), y(0.8f), x(0.6f), y(0.98f)), 0f, 180f, false, line)
            }
            "home" -> {
                val roof = Path().apply {
                    moveTo(x(0.12f), y(0.48f)); lineTo(x(0.5f), y(0.14f)); lineTo(x(0.88f), y(0.48f))
                }
                canvas.drawPath(roof, line)
                val walls = Path().apply {
                    moveTo(x(0.24f), y(0.42f)); lineTo(x(0.24f), y(0.86f))
                    lineTo(x(0.76f), y(0.86f)); lineTo(x(0.76f), y(0.42f))
                }
                canvas.drawPath(walls, line)
                val door = RectF(x(0.42f), y(0.6f), x(0.58f), y(0.86f))
                canvas.drawRoundRect(door, box * 0.05f, box * 0.05f, line)
            }
            "person" -> {
                canvas.drawCircle(cx, y(0.34f), box * 0.17f, line)
                val shoulders = Path().apply {
                    moveTo(x(0.16f), y(0.88f))
                    cubicTo(x(0.2f), y(0.64f), x(0.34f), y(0.56f), x(0.5f), y(0.56f))
                    cubicTo(x(0.66f), y(0.56f), x(0.8f), y(0.64f), x(0.84f), y(0.88f))
                }
                canvas.drawPath(shoulders, line)
            }
            "palette" -> {
                canvas.drawCircle(cx, cy, box * 0.4f, line)
                canvas.drawCircle(x(0.36f), y(0.38f), box * 0.055f, fill)
                canvas.drawCircle(x(0.58f), y(0.3f), box * 0.055f, fill)
                canvas.drawCircle(x(0.68f), y(0.52f), box * 0.055f, fill)
                canvas.drawCircle(x(0.42f), y(0.62f), box * 0.055f, fill)
            }
            "globe" -> {
                canvas.drawCircle(cx, cy, box * 0.4f, line)
                canvas.drawLine(x(0.1f), y(0.5f), x(0.9f), y(0.5f), line)
                canvas.drawOval(RectF(x(0.32f), y(0.1f), x(0.68f), y(0.9f)), line)
            }
            "cloud" -> {
                val cloud = Path().apply {
                    moveTo(x(0.28f), y(0.78f))
                    cubicTo(x(0.12f), y(0.78f), x(0.08f), y(0.6f), x(0.18f), y(0.5f))
                    cubicTo(x(0.22f), y(0.32f), x(0.4f), y(0.22f), x(0.54f), y(0.3f))
                    cubicTo(x(0.72f), y(0.26f), x(0.88f), y(0.4f), x(0.86f), y(0.58f))
                    cubicTo(x(0.94f), y(0.68f), x(0.86f), y(0.78f), x(0.74f), y(0.78f))
                    close()
                }
                canvas.drawPath(cloud, line)
            }
            "fingerprint" -> {
                // Arcs concentriques ouverts en bas, comme une empreinte.
                for (i in 0..3) {
                    val inset = 0.08f + i * 0.13f
                    val rect = RectF(
                        x(inset), y(0.06f + i * 0.1f),
                        x(1f - inset), y(0.94f - i * 0.04f)
                    )
                    canvas.drawArc(rect, 150f, 240f, false, line)
                }
                canvas.drawLine(x(0.5f), y(0.42f), x(0.5f), y(0.78f), line)
                canvas.drawCircle(x(0.5f), y(0.38f), box * 0.035f, fill)
            }
            "shield" -> {
                val shield = Path().apply {
                    moveTo(x(0.5f), y(0.1f))
                    lineTo(x(0.82f), y(0.2f))
                    cubicTo(x(0.82f), y(0.52f), x(0.7f), y(0.76f), x(0.5f), y(0.9f))
                    cubicTo(x(0.3f), y(0.76f), x(0.18f), y(0.52f), x(0.18f), y(0.2f))
                    close()
                }
                canvas.drawPath(shield, line)
                val check = Path().apply {
                    moveTo(x(0.36f), y(0.5f)); lineTo(x(0.47f), y(0.62f)); lineTo(x(0.66f), y(0.38f))
                }
                canvas.drawPath(check, line)
            }
            "chat" -> {
                // Bulle de discussion du coach IA (v2.2)
                val bubble = Path().apply {
                    moveTo(x(0.18f), y(0.16f))
                    lineTo(x(0.82f), y(0.16f))
                    cubicTo(x(0.9f), y(0.16f), x(0.92f), y(0.24f), x(0.92f), y(0.34f))
                    lineTo(x(0.92f), y(0.58f))
                    cubicTo(x(0.92f), y(0.68f), x(0.9f), y(0.74f), x(0.82f), y(0.74f))
                    lineTo(x(0.42f), y(0.74f))
                    lineTo(x(0.24f), y(0.9f))
                    lineTo(x(0.26f), y(0.74f))
                    lineTo(x(0.18f), y(0.74f))
                    cubicTo(x(0.1f), y(0.74f), x(0.08f), y(0.68f), x(0.08f), y(0.58f))
                    lineTo(x(0.08f), y(0.34f))
                    cubicTo(x(0.08f), y(0.24f), x(0.1f), y(0.16f), x(0.18f), y(0.16f))
                    close()
                }
                canvas.drawPath(bubble, line)
                canvas.drawCircle(x(0.32f), y(0.45f), box * 0.05f, fill)
                canvas.drawCircle(x(0.5f), y(0.45f), box * 0.05f, fill)
                canvas.drawCircle(x(0.68f), y(0.45f), box * 0.05f, fill)
            }
            else -> canvas.drawPath(heartPath(), line)
        }
    }
}

/**
 * Photo de profil circulaire (v1.9) : photo choisie par l'utilisateur, copiée en
 * local dans l'app, ou avatar par défaut avec l'initiale « A ».
 */
class ProfilePhotoView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var palette: Palette = AppTheme.VERT
    private var bitmap: Bitmap? = null

    fun setPalette(p: Palette) { palette = p; invalidate() }

    fun reload() {
        val file = photoFile(context)
        bitmap = if (file.exists()) {
            try { BitmapFactory.decodeFile(file.absolutePath) } catch (e: Exception) { null }
        } else null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0) return
        val cx = width / 2f
        val cy = height / 2f
        val r = size / 2f
        val bmp = bitmap
        if (bmp!= null) {
            val clip = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(clip)
            val side = min(bmp.width, bmp.height)
            val src = Rect(
                (bmp.width - side) / 2, (bmp.height - side) / 2,
                (bmp.width + side) / 2, (bmp.height + side) / 2
            )
            val dst = RectF(cx - r, cy - r, cx + r, cy + r)
            canvas.drawBitmap(bmp, src, dst, Paint(Paint.ANTI_ALIAS_FLAG))
            canvas.restore()
        } else {
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    cx - r, cy - r, cx + r, cy + r,
                    palette.accent, palette.accent2, Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(cx, cy, r, bg)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.onAccent
                textAlign = Paint.Align.CENTER
                textSize = size * 0.44f
                isFakeBoldText = true
            }
            val ty = cy - (text.descent() + text.ascent()) / 2
            canvas.drawText("A", cx, ty, text)
        }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = size * 0.045f
            color = Color.argb(200, 255, 255, 255)
        }
        canvas.drawCircle(cx, cy, r - ring.strokeWidth / 2, ring)
    }

    companion object {
        fun photoFile(context: Context): File =
            File(context.filesDir, "profile_photo.jpg")
    }
}
