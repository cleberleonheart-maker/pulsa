package com.pulsa.player.util

import android.content.Context
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Regras puras dos gestos do app. Tudo em px aqui para os testes JVM não precisarem de Android;
 * a conversão de dp vive em [GestureSwipeListener] e na Activity que usa o swipe de seções.
 */
object GestureRules {
    const val SEEK_STEP_MS = 15_000L

    const val FLING_DISTANCE_DP = 60f
    const val FLING_VELOCITY_DP_PER_SEC = 400f

    const val SECTION_SWIPE_DP = 72f
    const val SECTION_RATIO = 1.2f
    const val SECTION_MAX_MS = 900L
    const val SECTION_MIN_PX_PER_MS = 0.25f

    fun isHorizontalFling(
        dx: Float,
        dy: Float,
        velocityX: Float,
        distancePx: Float,
        minVelocityPx: Float
    ): Boolean = abs(dx) > abs(dy) && abs(dx) > distancePx && abs(velocityX) > minVelocityPx

    fun isUpwardFling(
        dx: Float,
        dy: Float,
        velocityY: Float,
        distancePx: Float,
        minVelocityPx: Float
    ): Boolean = dy < -distancePx && abs(dy) > abs(dx) && velocityY < -minVelocityPx

    /** `1` avança de seção (dedo para a esquerda), `-1` volta, `0` não é swipe. */
    fun sectionDirection(dx: Float, dy: Float, elapsedMs: Long, slopPx: Float): Int {
        if (elapsedMs <= 0L || elapsedMs > SECTION_MAX_MS) return 0
        if (abs(dx) <= slopPx || abs(dx) <= abs(dy) * SECTION_RATIO) return 0
        if (abs(dx) / elapsedMs.toFloat() < SECTION_MIN_PX_PER_MS) return 0
        return if (dx < 0f) 1 else -1
    }
}

/**
 * Detector único para os flings do mini player e da capa: limites em dp, ponteiro único,
 * ACTION_CANCEL e (opcional) `requestDisallowInterceptTouchEvent` para pais que rolam.
 */
class GestureSwipeListener(
    context: Context,
    private val direction: Direction,
    private val distanceDp: Float = GestureRules.FLING_DISTANCE_DP,
    private val velocityDpPerSec: Float = GestureRules.FLING_VELOCITY_DP_PER_SEC,
    private val onSwipe: (direction: Int) -> Unit,
    private val onDrag: ((View, MotionEvent) -> Unit)? = null
) : View.OnTouchListener {
    enum class Direction { HORIZONTAL, UP }

    private val density = context.resources.displayMetrics.density
    private val distancePx = distanceDp * density
    private val minVelocityPx = velocityDpPerSec * density
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var multiTouch = false

    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            if (multiTouch || e1 == null) return false
            val dx = e2.x - e1.x
            val dy = e2.y - e1.y
            val handled = when (direction) {
                Direction.HORIZONTAL -> GestureRules.isHorizontalFling(
                    dx, dy, velocityX, distancePx, minVelocityPx
                )
                Direction.UP -> GestureRules.isUpwardFling(
                    dx, dy, velocityY, distancePx, minVelocityPx
                )
            }
            if (handled) {
                onSwipe(if (direction == Direction.HORIZONTAL && dx > 0f) -1 else 1)
            }
            return handled
        }
    })

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerId = event.getPointerId(0)
                multiTouch = false
                // Avisa o pai já no DOWN: se esperar pelo MOVE, um ScrollView pode interceptar
                // o primeiro delta antes do filho conseguir pedir prioridade.
                onDrag?.invoke(v, event)
            }
            MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) multiTouch = true
                if (!multiTouch && event.findPointerIndex(pointerId) >= 0) onDrag?.invoke(v, event)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                multiTouch = multiTouch || event.pointerCount > 1
            }
        }
        val handled = if (multiTouch && event.actionMasked == MotionEvent.ACTION_MOVE) {
            false
        } else {
            detector.onTouchEvent(event)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            pointerId = MotionEvent.INVALID_POINTER_ID
            multiTouch = false
        }
        return handled
    }
}
