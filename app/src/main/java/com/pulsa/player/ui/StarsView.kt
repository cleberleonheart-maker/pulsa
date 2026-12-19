package com.pulsa.player.ui
import com.pulsa.player.core.Season
import com.pulsa.player.core.SeasonPeriod
import com.pulsa.player.core.Settings

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class StarsView(context: Context) : View(context) {

    private inner class Star {
        var x0 = 0f
        var y0 = 0f
        var radius = 1f
        var phase = 0f
        var twinkle = 1f
        var drift = 0f
        var weight = 1f
    }

    private inner class Decoration {
        var x0 = 0f
        var y0 = 0f
        var size = 6f
        var speed = 0.02f
        var phase = 0f
        var kind = 0
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEAF6FF.toInt() }
    private val path = Path()
    private val stars = mutableListOf<Star>()
    private val decorations = mutableListOf<Decoration>()
    private val random = Random(System.nanoTime())
    private val baseNanos = System.nanoTime()

    private var running = false
    private var showStars = true
    private var season = Season.NONE
    private var opacity = 0.6f
    private var drawWidth = 0
    private var drawHeight = 0

    // Laço de frames próprio: ao contrário do ValueAnimator, NÃO é desligado pela
    // escala global de animação ("remover animações"/economia de bateria, comum no
    // MIUI/HyperOS) — que era o motivo das estrelas ficarem paradas.
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            // Reavalia a virada mesmo se a Activity continuar aberta à meia-noite.
            if (SeasonPeriod.season() != season) {
                refresh()
                if (!running) return
            }
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        isClickable = false
        isFocusable = false
        generateStars()
        generateDecorations()
    }

    private fun generateStars() {
        stars.clear()
        val density = resources.displayMetrics.density
        val densityFactor = (density * 0.5f).coerceIn(0.8f, 2.5f)
        val layers = listOf(
            70 to 0.35f,
            22 to 0.8f,
            5 to 1.7f
        )
        for ((count, size) in layers) {
            repeat(count) {
                stars += Star().apply {
                    x0 = random.nextFloat()
                    y0 = random.nextFloat()
                    radius = size * densityFactor * (0.6f + random.nextFloat() * 0.9f)
                    phase = random.nextFloat() * PI.toFloat() * 2f
                    twinkle = 0.5f + random.nextFloat() * 1.3f
                    drift = (random.nextFloat() - 0.5f) * 0.02f
                    weight = 0.5f + random.nextFloat() * 0.5f
                }
            }
        }
    }

    private fun generateDecorations() {
        decorations.clear()
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        if (season == Season.NEW_YEAR) {
            // Ano Novo: fogos que abrem no lugar, confetes caindo e brilhos fixos.
            repeat(18) { index ->
                decorations += Decoration().apply {
                    x0 = 0.06f + random.nextFloat() * 0.88f
                    y0 = 0.05f + random.nextFloat() * 0.5f
                    size = density * (5f + random.nextFloat() * 3f)
                    speed = 0.012f + random.nextFloat() * 0.018f
                    phase = random.nextFloat() * PI.toFloat() * 2f
                    kind = if (index < 5) 0 else if (index < 12) 1 else 2
                }
            }
            return
        }
        repeat(18) { index ->
            decorations += Decoration().apply {
                x0 = random.nextFloat()
                y0 = random.nextFloat()
                size = density * (4.5f + random.nextFloat() * 3.5f)
                speed = 0.012f + random.nextFloat() * 0.018f
                phase = random.nextFloat() * PI.toFloat() * 2f
                // Flocos de neve, árvores e bolinhas: discretos e sem usar emojis.
                kind = if (index < 10) 0 else if (index < 14) 1 else 2
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        drawWidth = w
        drawHeight = h
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        refresh()
    }

    override fun onDetachedFromWindow() {
        stopTween()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (drawWidth <= 0 || drawHeight <= 0) return
        val seconds = (System.nanoTime() - baseNanos) / 1_000_000_000f
        val twoPi = (PI * 2).toFloat()
        if (showStars) {
            paint.style = Paint.Style.FILL
            paint.color = 0xFFEAF6FF.toInt()
            for (star in stars) {
                val glow = 0.5f + 0.5f * sin(seconds * star.twinkle * twoPi + star.phase)
                val alpha = (0.10f + 0.7f * glow) * star.weight * opacity
                paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
                if (paint.alpha <= 0) continue
                var x = (star.x0 + star.drift * seconds) % 1f
                if (x < 0f) x += 1f
                var r = star.radius
                if (star.weight > 0.9f) {
                    r += 0.8f * densityScale() * glow
                }
                canvas.drawCircle(x * drawWidth, star.y0 * drawHeight, r, paint)
            }
        }
        when (season) {
            Season.CHRISTMAS -> drawChristmasDecorations(canvas, seconds)
            Season.NEW_YEAR -> drawNewYearDecorations(canvas, seconds)
            Season.NONE -> Unit
        }
    }

    private fun drawChristmasDecorations(canvas: Canvas, seconds: Float) {
        for (decoration in decorations) {
            val y = ((decoration.y0 + seconds * decoration.speed) % 1.16f) *
                drawHeight - drawHeight * 0.08f
            val x = (decoration.x0 + sin(seconds * 0.35f + decoration.phase) * 0.018f) *
                drawWidth
            val shimmer = 0.55f + 0.25f * sin(seconds * 0.8f + decoration.phase)
            val alpha = (255 * shimmer).toInt().coerceIn(0, 255)
            when (decoration.kind) {
                0 -> drawSnowflake(canvas, x, y, decoration.size, alpha)
                1 -> drawTree(canvas, x, y, decoration.size, alpha)
                else -> drawOrnament(canvas, x, y, decoration.size, alpha)
            }
        }
    }

    private fun drawNewYearDecorations(canvas: Canvas, seconds: Float) {
        for (decoration in decorations) {
            when (decoration.kind) {
                0 -> drawFirework(
                    canvas,
                    decoration.x0 * drawWidth,
                    decoration.y0 * drawHeight,
                    decoration.size,
                    seconds,
                    decoration.phase
                )
                1 -> {
                    val y = ((decoration.y0 + seconds * decoration.speed) % 1.16f) *
                        drawHeight - drawHeight * 0.08f
                    val x = (decoration.x0 + sin(seconds * 0.35f + decoration.phase) * 0.018f) *
                        drawWidth
                    drawConfetti(canvas, x, y, decoration.size, seconds, decoration.phase)
                }
                else -> drawSparkle(
                    canvas,
                    decoration.x0 * drawWidth,
                    decoration.y0 * drawHeight,
                    decoration.size,
                    seconds,
                    decoration.phase
                )
            }
        }
    }

    /** Fogos de artifício: abrem no lugar e apagam, como no céu da virada. */
    private fun drawFirework(
        canvas: Canvas,
        x: Float,
        y: Float,
        size: Float,
        seconds: Float,
        phase: Float
    ) {
        val cycle = (seconds * 0.26f + phase / (PI.toFloat() * 2f)) % 1f
        if (cycle > 0.5f) return
        val progress = cycle / 0.5f
        val radius = size * (0.4f + progress * 4.4f)
        val alpha = ((1f - progress) * 210f).toInt().coerceIn(0, 255)
        val cores = intArrayOf(0xFFFFD166.toInt(), 0xFF60A5FA.toInt(), 0xFFF472B6.toInt(), 0xFF34D399.toInt())
        val cor = cores[((phase * 3).toInt().let { if (it < 0) 0 else it }) % cores.size]
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = (size * 0.13f).coerceAtLeast(0.8f)
        paint.color = cor
        paint.alpha = alpha
        for (arm in 0 until 8) {
            val angle = arm * PI.toFloat() / 4f
            val dx = cos(angle)
            val dy = sin(angle)
            canvas.drawLine(
                x + dx * radius * 0.3f,
                y + dy * radius * 0.3f,
                x + dx * radius,
                y + dy * radius,
                paint
            )
        }
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x, y, size * 0.2f * (1f - progress), paint)
        paint.strokeCap = Paint.Cap.BUTT
    }

    /** Confete: retângulo que cai girando, na cor da festa. */
    private fun drawConfetti(
        canvas: Canvas,
        x: Float,
        y: Float,
        size: Float,
        seconds: Float,
        phase: Float
    ) {
        val cores = intArrayOf(0xFFFFD166.toInt(), 0xFF60A5FA.toInt(), 0xFFF472B6.toInt(), 0xFFFFFFFF.toInt())
        val cor = cores[((phase * 3).toInt().let { if (it < 0) 0 else it }) % cores.size]
        paint.style = Paint.Style.FILL
        paint.color = cor
        paint.alpha = 205
        canvas.save()
        canvas.rotate(seconds * 2.4f + phase, x, y)
        canvas.drawRect(
            x - size * 0.2f,
            y - size * 0.42f,
            x + size * 0.2f,
            y + size * 0.42f,
            paint
        )
        canvas.restore()
    }

    /** Brilho de quatro pontas, que pulsa no lugar. */
    private fun drawSparkle(
        canvas: Canvas,
        x: Float,
        y: Float,
        size: Float,
        seconds: Float,
        phase: Float
    ) {
        val glow = 0.5f + 0.5f * sin(seconds * 1.5f + phase)
        val alpha = ((0.35f + 0.65f * glow) * 200f).toInt().coerceIn(0, 255)
        val r = size * (0.5f + 0.35f * glow)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFE08A.toInt()
        paint.alpha = alpha
        path.reset()
        path.moveTo(x, y - r)
        path.lineTo(x + r * 0.26f, y - r * 0.26f)
        path.lineTo(x + r, y)
        path.lineTo(x + r * 0.26f, y + r * 0.26f)
        path.lineTo(x, y + r)
        path.lineTo(x - r * 0.26f, y + r * 0.26f)
        path.lineTo(x - r, y)
        path.lineTo(x - r * 0.26f, y - r * 0.26f)
        path.close()
        canvas.drawPath(path, paint)
    }

    private fun drawSnowflake(canvas: Canvas, x: Float, y: Float, radius: Float, alpha: Int) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = (radius * 0.13f).coerceAtLeast(0.7f)
        paint.color = 0xFFDDF7FF.toInt()
        paint.alpha = alpha
        for (branch in 0 until 6) {
            val angle = branch * PI.toFloat() / 3f
            val dx = cos(angle)
            val dy = sin(angle)
            canvas.drawLine(x - dx * radius, y - dy * radius, x + dx * radius, y + dy * radius, paint)
            val baseX = x + dx * radius * 0.58f
            val baseY = y + dy * radius * 0.58f
            for (sideIndex in 0..1) {
                val side = if (sideIndex == 0) -1 else 1
                val twigAngle = angle + PI.toFloat() + side * PI.toFloat() / 4f
                canvas.drawLine(
                    baseX,
                    baseY,
                    baseX + cos(twigAngle) * radius * 0.34f,
                    baseY + sin(twigAngle) * radius * 0.34f,
                    paint
                )
            }
        }
        paint.strokeCap = Paint.Cap.BUTT
    }

    private fun drawTree(canvas: Canvas, x: Float, y: Float, radius: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        paint.alpha = alpha
        paint.color = 0xFF8B5A2B.toInt()
        canvas.drawRect(x - radius * 0.12f, y + radius * 0.55f, x + radius * 0.12f, y + radius, paint)
        paint.color = 0xFF2F9E68.toInt()
        path.reset()
        path.moveTo(x, y - radius)
        path.lineTo(x - radius * 0.58f, y + radius * 0.08f)
        path.lineTo(x + radius * 0.58f, y + radius * 0.08f)
        path.close()
        canvas.drawPath(path, paint)
        path.reset()
        path.moveTo(x, y - radius * 0.42f)
        path.lineTo(x - radius * 0.82f, y + radius * 0.68f)
        path.lineTo(x + radius * 0.82f, y + radius * 0.68f)
        path.close()
        canvas.drawPath(path, paint)
        paint.color = 0xFFFFD166.toInt()
        canvas.drawCircle(x, y - radius, radius * 0.18f, paint)
    }

    private fun drawOrnament(canvas: Canvas, x: Float, y: Float, radius: Float, alpha: Int) {
        paint.style = Paint.Style.FILL
        paint.alpha = alpha
        paint.color = 0xFFFFD166.toInt()
        canvas.drawRect(x - radius * 0.22f, y - radius, x + radius * 0.22f, y - radius * 0.62f, paint)
        paint.color = 0xFFE63956.toInt()
        canvas.drawCircle(x, y, radius * 0.78f, paint)
        paint.color = 0xCCFFFFFF.toInt()
        canvas.drawCircle(x - radius * 0.24f, y - radius * 0.24f, radius * 0.16f, paint)
    }

    private fun densityScale(): Float =
        resources.displayMetrics.density.coerceAtLeast(1f)

    fun startTween() {
        if (running) return
        running = true
        removeCallbacks(tick)
        postOnAnimation(tick)
    }

    fun stopTween() {
        running = false
        removeCallbacks(tick)
    }

    fun refresh() {
        showStars = Settings.starsOn(context)
        val current = SeasonPeriod.season()
        if (current != season) {
            season = current
            generateDecorations()
        }
        val on = showStars || season != Season.NONE
        visibility = if (on) View.VISIBLE else View.GONE
        if (on) startTween() else stopTween()
        invalidate()
    }

    companion object {
        private const val TAG = "pulsa_stars"

        fun attach(activity: Activity) {
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            val existing = content.findViewWithTag<StarsView>(TAG)
            if (existing != null) {
                existing.refresh()
                return
            }
            val stars = StarsView(activity)
            stars.tag = TAG
            stars.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            content.addView(stars)
            stars.refresh()
        }

        fun pause(activity: Activity) {
            val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
            content.findViewWithTag<StarsView>(TAG)?.stopTween()
        }
    }
}
