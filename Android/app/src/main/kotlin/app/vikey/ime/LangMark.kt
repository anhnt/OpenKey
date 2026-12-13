package app.vikey.ime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.View
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The strip's corner: one element for both the VI/EN switch and the Vikey mark. Port of iOS/Keyboard/LangMark.swift
 * (Tony picked design A, 2026-11-02). When the keyboard comes up it opens as [Vi] Vikey with the letters springing in,
 * then folds its letters down into VI / EN. A switch unfurls the language's name ("Tiếng Việt", "English") for a moment,
 * then folds back. Purely visual: KeyboardView routes taps on the corner to the language key under it. Drawn on the
 * keyboard's canvas; the animations are functions of the time since they started (UIKit's springs, approximated).
 */
class LangMark(private val view: View, private val d: Float) {
    var dark = false
    /** The key-coloured capsule (VI and EN look the same, Tony). */
    var keyFill = Color.WHITE
    /** The width the language key takes in the corner (the element's resting size), in dp. */
    var pillWidth = 50f
    var vietnamese = true; private set

    private enum class Mode { REST, INTRO, SWITCH }
    private var mode = Mode.REST
    private var start = 0L
    private var pressedAt = 0L

    private val brand get() = if (dark) Color.rgb(140, 135, 255) else Color.rgb(79, 70, 229)
    private val indigo = Color.rgb(79, 70, 229)
    private val ink get() = if (dark) Color.WHITE else Color.BLACK

    private fun font(weight: Int) = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, weight, false) else Typeface.DEFAULT_BOLD
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = font(700) }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(700) }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = font(900); color = Color.WHITE }
    private val word = "Vikey"
    private val r = RectF()

    val animating get() = mode != Mode.REST || SystemClock.uptimeMillis() - pressedAt < 330

    fun setLanguage(vi: Boolean, animated: Boolean) {
        val changed = vi != vietnamese
        vietnamese = vi
        if (!changed) return
        if (!animated || mode == Mode.INTRO) { if (mode != Mode.INTRO) mode = Mode.REST; view.invalidate(); return }
        mode = Mode.SWITCH; start = SystemClock.uptimeMillis()
        view.postInvalidateOnAnimation()
    }

    /** A finger on the corner: the capsule dims a little, like a key being pressed. */
    fun pressed() { if (mode == Mode.INTRO) return; pressedAt = SystemClock.uptimeMillis(); view.postInvalidateOnAnimation() }

    /** The keyboard came up: the mark has its moment, then becomes the language switch. */
    fun playIntro() { mode = Mode.INTRO; start = SystemClock.uptimeMillis(); view.postInvalidateOnAnimation() }

    // MARK: timing (seconds)

    /** A UIKit-style spring from 0 to 1 over `dur` with this damping ratio (overshoots below 1). */
    private fun spring(t: Double, delay: Double, dur: Double, damping: Double): Double {
        val x = t - delay
        if (x <= 0) return 0.0
        if (x >= dur) return 1.0
        val w0 = 4.6 / (damping * dur)
        val wd = w0 * sqrt(1 - damping * damping)
        return 1 - exp(-damping * w0 * x) * (cos(wd * x) + damping * w0 / wd * sin(wd * x))
    }
    private fun easeIn(t: Double, delay: Double, dur: Double): Double { val x = ((t - delay) / dur).coerceIn(0.0, 1.0); return x * x }
    private fun easeOut(t: Double, delay: Double, dur: Double): Double { val x = ((t - delay) / dur).coerceIn(0.0, 1.0); return 1 - (1 - x) * (1 - x) }
    private fun linear(t: Double, delay: Double, dur: Double) = ((t - delay) / dur).coerceIn(0.0, 1.0)
    private fun mix(a: Float, b: Float, p: Double) = (a + (b - a) * p).toFloat()

    /** Draws the element with its top-left corner at (x0, y0) px, H px tall. */
    fun draw(c: Canvas, x0: Float, y0: Float, H: Float) {
        val now = SystemClock.uptimeMillis()
        val t = (now - start) / 1000.0
        if (mode == Mode.INTRO && t >= 1.45 + 0.75) mode = Mode.REST
        if (mode == Mode.SWITCH && t >= 1.6) mode = Mode.REST
        label.textSize = 15 * d; letterPaint.textSize = 16.5f * d; tilePaint.textSize = 10.5f * d
        val pill = pillWidth * d
        when (mode) {
            Mode.REST -> {
                val pressed = (now - pressedAt) / 1000.0
                val alpha = if (pressed < 0.08) mix(1f, 0.6f, pressed / 0.08) else if (pressed < 0.33) mix(0.6f, 1f, easeOut(pressed, 0.08, 0.25)) else 1f
                capsule(c, x0, y0, pill, H, 1f, 1f, alpha)
                text(c, if (vietnamese) "VI" else "EN", x0 + pill / 2, y0 + H / 2, brand, alpha)
            }
            Mode.INTRO -> drawIntro(c, x0, y0, H, pill, t)
            Mode.SWITCH -> drawSwitch(c, x0, y0, H, pill, t)
        }
        if (animating) view.postInvalidateOnAnimation()
    }

    private fun capsule(c: Canvas, x: Float, y: Float, w: Float, h: Float, sx: Float, sy: Float, alpha: Float) {
        r.set(x, y, x + w, y + h)
        c.save(); c.scale(sx, sy, r.centerX(), r.centerY())
        fill.color = keyFill; fill.alpha = (Color.alpha(keyFill) * alpha).toInt()
        c.drawRoundRect(r, h / 2, h / 2, fill)
        c.restore()
    }

    private fun text(c: Canvas, s: String, cx: Float, cy: Float, color: Int, alpha: Float, scale: Float = 1f, dy: Float = 0f) {
        if (alpha <= 0f) return
        label.color = color; label.alpha = (255 * alpha.coerceIn(0f, 1f)).toInt()
        c.save(); c.scale(scale, scale, cx, cy)
        c.drawText(s, cx, cy + dy - 0.5f * d - (label.descent() + label.ascent()) / 2, label)
        c.restore()
    }

    private fun drawIntro(c: Canvas, x0: Float, y0: Float, H: Float, pill: Float, t: Double) {
        val tileS = 21 * d
        val widths = word.map { letterPaint.measureText(it.toString()) }
        val wide = 12 * d + tileS + 7 * d + widths.sum() + 14 * d
        val tc = t - 1.45   // the collapse
        // the capsule: springs out from the pill to the wide mark, then back
        val out = spring(t, 0.0, 0.6, 0.72)
        var capW = mix(pill, wide, out)
        val capScale = mix(0.6f, 1f, out)
        val capAlpha = min(1.0, out * 1.6).toFloat()
        if (tc > 0) capW = mix(wide, pill, spring(tc, 0.12, 0.5, 0.75))
        r.set(x0, y0, x0 + capW, y0 + H)
        val cx = r.centerX(); val cy = r.centerY()
        c.save(); c.scale(capScale, capScale, cx, cy)
        val layer = if (capAlpha < 1f) c.saveLayerAlpha(r, (255 * capAlpha).toInt()) else -1
        capsule(c, x0, y0, capW, H, 1f, 1f, 1f)
        // the tile: pops in turning, spins out in the collapse
        var tileP = spring(t, 0.08, 0.55, 0.55)
        var tileAlpha = 1.0; var tileRot = -60.0 * (1 - tileP); var tileScale = 0.01 + 0.99 * tileP
        if (tc > 0) { val q = easeIn(tc, 0.05, 0.3); tileAlpha = 1 - q; tileScale = 1 - 0.8 * q; tileRot = 90.0 * q }
        if (tileAlpha > 0) {
            r.set(x0 + 12 * d, y0 + (H - tileS) / 2, x0 + 12 * d + tileS, y0 + (H + tileS) / 2)
            c.save(); c.rotate(tileRot.toFloat(), r.centerX(), r.centerY()); c.scale(tileScale.toFloat(), tileScale.toFloat(), r.centerX(), r.centerY())
            fill.color = indigo; fill.alpha = (255 * tileAlpha).toInt(); c.drawRoundRect(r, 6 * d, 6 * d, fill)
            tilePaint.alpha = (255 * tileAlpha).toInt()
            c.drawText("Vi", r.centerX(), r.centerY() - (tilePaint.descent() + tilePaint.ascent()) / 2, tilePaint)
            c.restore()
        }
        // the letters: rise one after another; "key" drops away right to left, "Vi" settles into the pill
        var x = x0 + 12 * d + tileS + 7 * d
        val viW = widths[0] + widths[1]
        var vx = x0 + pill / 2 - viW / 2
        val viFade = if (tc > 0.42) linear(tc, 0.42, 0.22) else 0.0
        for ((i, ch) in word.withIndex()) {
            val p = spring(t, 0.16 + i * 0.045, 0.5, 0.6)
            var alpha = min(1.0, p * 1.4); var dy = 10 * d * (1 - p); var scale = 1.0; var lx = x
            var color = if (i >= 2) brand else ink
            if (tc > 0) {
                if (i >= 2) { val q = easeIn(tc, (4 - i) * 0.04, 0.28); alpha = 1 - q; dy = (9 * d * q).toDouble(); scale = 1 - 0.3 * q }
                else { lx = mix(x, vx, spring(tc, 0.12, 0.5, 0.75)); color = brand; alpha = 1 - viFade }
            }
            if (alpha > 0) {
                letterPaint.color = color; letterPaint.alpha = (255 * alpha.coerceIn(0.0, 1.0)).toInt()
                val baseY = y0 + H / 2 - (letterPaint.descent() + letterPaint.ascent()) / 2
                c.save(); c.scale(scale.toFloat(), scale.toFloat(), lx + widths[i] / 2, y0 + H / 2)
                c.drawText(ch.toString(), lx, baseY + dy.toFloat(), letterPaint)
                c.restore()
            }
            x += widths[i]
            if (i < 2) vx += widths[i]
        }
        if (viFade > 0) text(c, if (vietnamese) "VI" else "EN", x0 + pill / 2, y0 + H / 2, brand, viFade.toFloat())
        if (layer >= 0) c.restoreToCount(layer)
        c.restore()
    }

    private fun drawSwitch(c: Canvas, x0: Float, y0: Float, H: Float, pill: Float, t: Double) {
        val name = if (vietnamese) "Tiếng Việt" else "English"
        val short = if (vietnamese) "VI" else "EN"
        val old = if (vietnamese) "EN" else "VI"
        val w = label.measureText(name) + 28 * d
        // squash, unfurl the language's name, fold back
        val sq = linear(t, 0.0, 0.25)
        val sx = if (sq < 0.5) mix(1f, 0.9f, sq * 2) else mix(0.9f, 1f, (sq - 0.5) * 2)
        val sy = if (sq < 0.5) mix(1f, 1.08f, sq * 2) else mix(1.08f, 1f, (sq - 0.5) * 2)
        var capW = mix(pill, w, spring(t, 0.05, 0.5, 0.7))
        if (t > 0.95) capW = mix(w, pill, spring(t, 1.0, 0.45, 0.8))
        capsule(c, x0, y0, capW, H, sx, sy, 1f)
        c.save(); r.set(x0, y0, x0 + capW, y0 + H); c.clipRect(r)
        val cx = x0 + capW / 2; val cy = y0 + H / 2
        if (t < 0.25) {   // the new name rolls in (from the top into VI, from the bottom into EN), the old one out
            val p = easeOut(t, 0.0, 0.25).toFloat(); val dir = if (vietnamese) 1 else -1
            text(c, old, x0 + pill / 2, cy, brand, 1 - p, dy = dir * H * p)
            text(c, name, cx, cy, brand, p, dy = -dir * H * (1 - p))
        } else if (t < 1.15) {
            text(c, name, cx, cy, brand, (1 - linear(t, 0.95, 0.14)).toFloat())
        } else {
            val p = spring(t, 1.15, 0.35, 0.6)
            text(c, short, x0 + pill / 2, cy, brand, min(1.0, p * 1.5).toFloat(), scale = mix(0.7f, 1f, p))
        }
        c.restore()
    }

    /** Tests and renders: how long the opening lasts. */
    companion object { const val INTRO_SECONDS = 2.2 }
}
