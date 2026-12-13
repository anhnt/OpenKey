package app.vikey.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import androidx.core.content.ContextCompat
import app.vikey.R
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A nudge in the empty suggestion strip: a few words, then an action button, and an ✕. Port of iOS/Keyboard/Nudge.swift
 * (Tony, 2026-11-07): "Thích Vikey? [★ Gửi đánh giá]" invites a review (the bug report's "Gặp lỗi?" went, 2026-12-13). It opens
 * like the corner mark: the capsule springs out, the button's symbol pops in with a turn, the words rise one after
 * another; ✕ folds it back. Drawn on the keyboard's canvas; KeyboardView routes the strip's touches to it.
 */
class NudgeView(private val view: View, private val ctx: Context, private val d: Float) {
    var dark = false
    var kind = Nudges.Kind.REVIEW; private set
    private var start = 0L
    private var foldStart = 0L; private var onFolded: (() -> Unit)? = null
    var visible = false; private set
    /** Folding away: no longer takes a tap. */
    var folding = false; private set
    /** Visible and not folding: its button and ✕ take taps. */
    val interactive get() = visible && !folding
    /** Where the button and the ✕ are (px), for touches; set while drawing. */
    val buttonRect = RectF(); val closeRect = RectF()
    private var pressedButton = false

    private fun font(weight: Int) = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, weight, false) else Typeface.DEFAULT_BOLD
    private val wordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(500) }
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font(600); color = Color.WHITE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val icons = HashMap<Int, Drawable>()
    private fun icon(id: Int) = icons.getOrPut(id) { ContextCompat.getDrawable(ctx, id)!!.mutate() }

    private val brand get() = if (dark) Color.rgb(140, 135, 255) else Color.rgb(79, 70, 229)
    private val ink get() = if (dark) Color.WHITE else Color.BLACK
    private val capsuleFill get() = if (dark) Color.argb(23, 255, 255, 255) else Color.argb(153, 255, 255, 255)

    companion object {
        /** The words and the action, as Tony wrote them, in the phone's language (the keyboard's, like iOS). */
        /** Debug builds: the copy in English or Vietnamese whatever the phone's language (narrow-screen checks). */
        var englishForTests: Boolean? = null
        fun copy(k: Nudges.Kind, english: Boolean): Pair<String, String> = when (k) {
            Nudges.Kind.REVIEW -> if (english) "Like Vikey?" to "Rate it" else "Thích Vikey?" to "Gửi đánh giá"
        }
    }
    private val english get() = englishForTests ?: (android.content.res.Resources.getSystem().configuration.locales[0].language != "vi")

    fun show(k: Nudges.Kind) { kind = k; visible = true; folding = false; start = SystemClock.uptimeMillis(); view.postInvalidateOnAnimation() }
    /** Folds away: the words drop right to left, the button spins out, the capsule closes. */
    fun fold(done: () -> Unit = {}) {
        if (!visible || folding) return
        folding = true; foldStart = SystemClock.uptimeMillis(); onFolded = done; view.postInvalidateOnAnimation()
    }
    fun hideNow() { visible = false; folding = false; onFolded = null }
    fun press(on: Boolean) { pressedButton = on; view.invalidate() }

    private fun spring(t: Double, delay: Double, dur: Double, damping: Double): Double {
        val x = t - delay
        if (x <= 0) return 0.0
        if (x >= dur) return 1.0
        val w0 = 4.6 / (damping * dur); val wd = w0 * sqrt(1 - damping * damping)
        return 1 - exp(-damping * w0 * x) * (cos(wd * x) + damping * w0 / wd * sin(wd * x))
    }
    private fun easeIn(t: Double, delay: Double, dur: Double): Double { val x = ((t - delay) / dur).coerceIn(0.0, 1.0); return x * x }
    private fun linear(t: Double, delay: Double, dur: Double) = ((t - delay) / dur).coerceIn(0.0, 1.0)
    private fun mix(a: Float, b: Float, p: Double) = (a + (b - a) * p).toFloat()

    /** Draws the nudge in `b` (px): the words from the left, the button after them, the ✕ on the right. */
    fun draw(c: Canvas, b: RectF) {
        if (!visible) return
        val now = SystemClock.uptimeMillis()
        val t = (now - start) / 1000.0
        val ft = if (folding) (now - foldStart) / 1000.0 else -1.0
        if (folding && ft >= 0.55) { visible = false; folding = false; onFolded?.invoke(); onFolded = null; return }
        val (text, action) = copy(kind, english)
        val words = text.split(" ")
        wordPaint.textSize = 15 * d; buttonPaint.textSize = 14 * d
        val H = b.height()
        val cw = 34 * d
        closeRect.set(b.right - cw, b.top, b.right, b.bottom)
        var x = b.left + 14 * d
        val wordX = words.map { val w = wordPaint.measureText(it); val at = x; x += w + 4 * d; at }
        val bh = H - 10 * d
        var bw = 10 * d + 14 * d + 5 * d + buttonPaint.measureText(action) + 12 * d
        // a long label on a narrow strip: the button stops 4 dp before the ✕, its label a little smaller
        val room = closeRect.left - 4 * d - (x + 6 * d)
        while (bw > room && buttonPaint.textSize > 11 * d) { buttonPaint.textSize -= 0.5f * d; bw = 10 * d + 14 * d + 5 * d + buttonPaint.measureText(action) + 12 * d }
        val clipLabel = bw > room   // still too long at the smallest size: the button stops there and its label is cut
        if (clipLabel) bw = maxOf(room, 10 * d + 14 * d + 5 * d)
        buttonRect.set(x + 6 * d, b.top + 5 * d, x + 6 * d + bw, b.top + 5 * d + bh)
        val full = buttonRect.right + 5 * d - b.left
        val after = 0.1 + words.size * 0.07
        // the capsule
        var capP = spring(t, 0.0, 0.6, 0.72); var capAlpha = min(1.0, capP * 1.6)
        var capW = mix(H, full, capP)
        if (ft >= 0) { val q = spring(ft, 0.12, 0.4, 0.85); capW = mix(full, H, q); capAlpha *= 1 - q }
        val capScale = mix(0.6f, 1f, capP)
        r.set(b.left, b.top + d, b.left + capW, b.bottom - d)
        c.save(); c.scale(capScale, capScale, r.left + H / 2, r.centerY())
        fill.color = capsuleFill; fill.alpha = (Color.alpha(capsuleFill) * capAlpha).toInt()
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        c.restore()
        // the words rise one after another; they drop away right to left when it folds
        for ((i, w) in words.withIndex()) {
            val p = spring(t, 0.1 + i * 0.07, 0.5, 0.6)
            var alpha = min(1.0, p * 1.4); var dy = 10 * d * (1 - p); var scale = 1.0
            if (ft >= 0) { val q = easeIn(ft, 0.05 + (words.size - 1 - i) * 0.04, 0.28); alpha *= 1 - q; dy += (9 * d * q).toFloat(); scale = 1 - 0.3 * q }
            if (alpha <= 0) continue
            wordPaint.color = ink; wordPaint.alpha = (255 * 0.75 * alpha).toInt()
            val y = b.centerY() - (wordPaint.descent() + wordPaint.ascent()) / 2 + dy.toFloat()
            c.save(); c.scale(scale.toFloat(), scale.toFloat(), wordX[i], b.centerY()); c.drawText(w, wordX[i], y, wordPaint); c.restore()
        }
        // the button grows in, its symbol turning into place (the star twinkles once it has settled)
        var bp = spring(t, after, 0.55, 0.6); var bAlpha = min(1.0, bp * 1.5); var bScale = mix(0.5f, 1f, bp)
        var sp = spring(t, after + 0.08, 0.55, 0.55); var sScale = 0.01 + 0.99 * sp; var sRot = -60 * (1 - sp)
        if (kind == Nudges.Kind.REVIEW && t > after + 1.1 && t < after + 1.7) {
            val k = (t - after - 1.1) / 0.6
            val q = if (k < 0.4) k / 0.4 else 1 - (k - 0.4) / 0.6
            sScale = 1 + 0.35 * q; sRot = 36 * q
        }
        if (ft >= 0) { val q = easeIn(ft, 0.0, 0.28); bAlpha *= 1 - q; bScale *= (1 - 0.6 * q).toFloat(); sScale = 1 - 0.8 * q; sRot = 90 * q }
        if (pressedButton) { bScale *= 0.94f; bAlpha *= 0.8 }
        if (bAlpha > 0) {
            c.save(); c.scale(bScale, bScale, buttonRect.centerX(), buttonRect.centerY())
            fill.color = brand; fill.alpha = (255 * bAlpha).toInt()
            c.drawRoundRect(buttonRect, bh / 2, bh / 2, fill)
            val s = (14 * d).toInt(); val sx = (buttonRect.left + 10 * d).toInt(); val sy = (buttonRect.centerY() - s / 2f).toInt()
            val ic = icon(R.drawable.ic_star_fill)
            ic.setTint(Color.WHITE); ic.alpha = (255 * bAlpha).toInt(); ic.setBounds(sx, sy, sx + s, sy + s)
            c.save(); c.rotate(sRot.toFloat(), sx + s / 2f, sy + s / 2f); c.scale(sScale.toFloat(), sScale.toFloat(), sx + s / 2f, sy + s / 2f); ic.draw(c); c.restore()
            buttonPaint.alpha = (255 * bAlpha).toInt()
            if (clipLabel) { c.save(); c.clipRect(buttonRect.left, buttonRect.top, buttonRect.right - 8 * d, buttonRect.bottom) }
            c.drawText(action, buttonRect.left + 29 * d, buttonRect.centerY() - (buttonPaint.descent() + buttonPaint.ascent()) / 2, buttonPaint)
            if (clipLabel) c.restore()
            c.restore()
        }
        // the ✕
        var closeAlpha = linear(t, after + 0.25, 0.3)
        if (ft >= 0) closeAlpha *= 1 - linear(ft, 0.0, 0.15)
        if (closeAlpha > 0) {
            val s = (13 * d).toInt(); val cx = closeRect.centerX().toInt(); val cy = closeRect.centerY().toInt()
            val ic = icon(R.drawable.ic_xmark); ic.setTint(ink); ic.alpha = (255 * 0.4 * closeAlpha).toInt()
            ic.setBounds(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2); ic.draw(c)
        }
        if (t < after + 1.8 || ft >= 0) view.postInvalidateOnAnimation()
    }
}
