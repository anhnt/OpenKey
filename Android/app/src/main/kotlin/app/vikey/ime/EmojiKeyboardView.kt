package app.vikey.ime

import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import androidx.core.content.ContextCompat
import app.vikey.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The emoji keyboard, laid out like the iOS one (measured on the iOS 26.5 system emoji keyboard at 402 and 440 pt; dp here):
 * ‹ and a search field, a grid of 5 rows that scrolls sideways with each section's title above its first column, and a
 * bar with ABC, the categories and delete. Long-press an emoji for skin tones. In search mode only the field and one row
 * of results show; the IME types into the query. Port of iOS/Keyboard/EmojiKeyboardView.swift.
 */
class EmojiKeyboardView(ctx: Context) : View(ctx) {
    interface Listener {
        fun emojiInsert(text: String)
        fun emojiDelete()
        /** ABC: back to the letters. */
        fun emojiClose()
        /** ‹ left of the search field: out of the search, or back to the letters (Tony, after Grammarly). */
        fun emojiBack()
        /** The search field was tapped: the letter keys come back below the field and a row of results. */
        fun emojiStartSearch()
    }
    var listener: Listener? = null
    var haptics = false
    var dark = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var searching = false; private set
    var feedback: KeyHaptics? = null

    companion object {
        /** Field + one row of results, above the letter keys (dp). */
        const val SEARCH_HEIGHT = 98f
        private const val MARGIN = 8f
        /** An emoji in the grid, as tall as on the system emoji keyboard (Tony: same as the default keyboard). */
        private const val GLYPH = 29.5f
        /** How much of a search result's cell the emoji fills (Tony picked 84%). */
        private const val FILL = 0.84f
        /** Pro Max-size phones (portrait width 428 dp and up) get taller keys, like the iOS keyboard. */
        fun tallKeys(r: Resources) = min(r.configuration.screenWidthDp, r.configuration.screenHeightDp) >= 428
        /** The grid is taller than the letters, like the system emoji keyboard (Tony: too small). Measured: the system
         *  emoji keyboard vs its letters (dp). */
        fun extraHeight(r: Resources) = if (tallKeys(r)) 54f else 53f
        /** Frequently Used: 6 columns of 5, like the system. */
        const val FREQUENT = 30
    }

    private class Category(val title: String, val icon: Int, var items: List<Emoji>)
    private var categories: List<Category> = emptyList()
    private var results: List<Emoji> = emptyList()
    private var queryShown = ""
    private val d = resources.displayMetrics.density
    private val vietnameseUI = Resources.getSystem().configuration.locales[0].language == "vi"   // the phone's language, like the iOS keyboard
    private val prefs get() = Settings.prefs(context)
    /** Frequently Used lives in the keyboard's own preferences (D68). */
    private val usage get() = PrefsStore(prefs)
    private val tone get() = prefs.getInt(Settings.EMOJI_TONE, 0)

    // the grid (px): cells in content coordinates (x before scrolling), titles above each section's first column
    private class Cell(val e: Emoji, val section: Int, val rect: RectF)
    private class Title(val x: Float, val text: String)
    private val cells = ArrayList<Cell>()
    private val titles = ArrayList<Title>()
    private var band = 0f                  // the title strip above the cells
    private var firstLeft = 0f             // the first column's left edge
    private var glyphSize = 0f             // text size of an emoji in the grid
    private val gridRect = RectF(); private val fieldRect = RectF(); private val backRect = RectF()
    /** Where the grid's touches end and the category bar's begin (px): the top of the bar's icons, or the grid's end. */
    private var gridSplit = 0f
    private val barRect = RectF(); private val abcRect = RectF(); private val delRect = RectF()
    private val catRects = ArrayList<RectF>()
    private var contentW = 0f
    private var scrollX = 0f
    private val scroller = OverScroller(ctx)
    private var velocity: VelocityTracker? = null
    private var downX = 0f; private var downY = 0f; private var dragging = false; private var lastX = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val handler = Handler(Looper.getMainLooper())
    private var longPress: Runnable? = null
    private var deleteRepeat: Runnable? = null
    private var pressedCell: Cell? = null
    private var pressedButton = 0          // what the finger went down on: 1 back, 2 field, 3 ABC, 10 + i a category
    // skin tone popup
    private var skinFor: Emoji? = null; private var skinItems: List<String> = emptyList(); private var skinIndex = 0; private val skinRect = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val tmp = RectF()
    private val semibold: Typeface = if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false) else Typeface.DEFAULT_BOLD

    private val fg get() = if (dark) Color.WHITE else Color.BLACK
    private val secondary get() = if (dark) Color.argb(153, 235, 235, 245) else Color.argb(153, 60, 60, 67)
    /** iOS tertiaryLabel: the section titles. */
    private val tertiary get() = if (dark) Color.argb(77, 235, 235, 245) else Color.argb(77, 60, 60, 67)
    private val brand = Color.rgb(79, 69, 229)

    /** Builds the categories (the index loads in the background when the keyboard opens, so this is quick). */
    fun load() {
        if (categories.isNotEmpty()) { reloadRecents(); return }
        EmojiUsage.migrate(usage)   // Android's fading scores from before D68, once
        val all = EmojiIndex.get(context).all
        fun g(vararg ids: Int) = all.filter { it.group in ids }
        val t = listOf(
            Triple("Dùng thường xuyên", "Frequently Used", R.drawable.ic_cat_clock) to emptyList<Emoji>(),
            Triple("Mặt cười & người", "Smileys & People", R.drawable.ic_cat_face) to g(0, 1),
            Triple("Động vật & thiên nhiên", "Animals & Nature", R.drawable.ic_cat_paw) to g(3),
            Triple("Đồ ăn & thức uống", "Food & Drink", R.drawable.ic_cat_food) to g(4),
            Triple("Hoạt động", "Activity", R.drawable.ic_cat_ball) to g(6),
            Triple("Du lịch & địa điểm", "Travel & Places", R.drawable.ic_cat_car) to g(5),
            Triple("Đồ vật", "Objects", R.drawable.ic_cat_bulb) to g(7),
            Triple("Biểu tượng", "Symbols", R.drawable.ic_cat_heart) to g(8),
            Triple("Cờ", "Flags", R.drawable.ic_cat_flag) to g(9),
        )
        categories = t.map { (h, items) -> Category(if (vietnameseUI) h.first else h.second, h.third, items) }
        reloadRecents()
    }

    private fun reloadRecents() {
        if (categories.isEmpty()) return
        val byChar = EmojiIndex.get(context).byChar
        categories[0].items = EmojiUsage.frequent(usage, FREQUENT).mapNotNull { byChar[it] }
        layoutGrid()
    }

    fun setSearching(on: Boolean) {
        searching = on
        results = emptyList()
        setQuery("")
        scrollX = 0f; scroller.forceFinished(true)
        requestLayout(); layoutGrid()
    }

    /** The query as shown (already read as Telex in Vietnamese mode) and its results. */
    fun setQuery(display: String, r: List<Emoji> = emptyList()) {
        queryShown = display
        if (searching) { results = r; scrollX = 0f; scroller.forceFinished(true) }
        layoutGrid()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { layoutGrid() }

    /** The text size that draws an emoji `glyph` px wide. Android's emoji font draws a wider glyph than Apple's at the
     *  same size, so the size comes from the glyph (iOS: a 31 pt font draws a 29.5 pt emoji). */
    private fun sizeFor(glyph: Float): Float { text.textSize = 100f; val w = text.measureText("😀"); return if (w > 0) 100f * glyph / w else glyph }

    private fun layoutGrid() {
        val Wpx = width.toFloat(); val Hpx = height.toFloat()
        if (Wpx <= 0) return
        val W = Wpx / d; val H = Hpx / d
        // measured at 402 and 440 dp; in between, interpolated; wider windows (landscape, tablets) keep the 440 numbers
        val Wl = W.coerceIn(402f, 440f)
        fun lerp(at402: Float, at440: Float) = at402 + (Wl - 402) * (at440 - at402) / 38
        val fieldH = 40f; val backW = 44f; val inner = 12f
        backRect.set(2 * d, 9.33f * d, (2 + backW) * d, (9.33f + fieldH) * d)                       // ‹ in the corner, the field after it
        fieldRect.set((backW + 2) * d, 9.33f * d, (W - 10) * d, (9.33f + fieldH) * d)               // 10 from the right, 9.33 from the top
        val alignX = fieldRect.left + inner * d                                                     // the magnifier's left edge
        cells.clear(); titles.clear(); catRects.clear()
        if (searching) {
            val cell = 44 * d
            gridRect.set(0f, fieldRect.bottom + 2 * d, Wpx, Hpx)
            val glyph = floor(44 * FILL) * GLYPH / 31 * d
            glyphSize = sizeFor(glyph)
            text.textSize = glyphSize
            val pad = (cell - ceil(text.measureText("😀"))) / 2
            val lead = max(0f, alignX - pad)                                                       // the first emoji under the magnifier
            val y = gridRect.top + max(0f, (gridRect.height() - cell) / 2)
            for ((i, e) in results.withIndex()) cells.add(Cell(e, 0, RectF(lead + i * cell, y, lead + (i + 1) * cell, y + cell)))
            contentW = lead + results.size * cell + MARGIN * d
        } else {
            val rowPitch = lerp(38.4f, 40f); val colPitch = lerp(46.2f, 42.2f)
            val glyphTop = lerp(83.2f, 79.33f); val glyphLeft = lerp(10.33f, 12.33f)
            val titleTop = glyphTop - 21                                                            // 18 above the first emoji's top
            val sectionGap = lerp(13.8f, 20f)
            band = (glyphTop - (rowPitch - GLYPH) / 2 - titleTop) * d
            firstLeft = (glyphLeft - (colPitch - GLYPH) / 2) * d
            glyphSize = sizeFor(GLYPH * d)
            // 5 rows like the system; fewer when the window is shorter (compact landscape): every row's emoji ends above
            // the category bar's icons (their grey circle, 15 from the bar's middle), so both stay tappable
            val iconTop = H - 26.67f - 15
            val rowsTop = titleTop + band / d
            var rows = 5
            while (rows > 1 && rowsTop + (rows - 1) * rowPitch + (rowPitch + GLYPH) / 2 > iconTop) rows--
            gridRect.set(0f, titleTop * d, Wpx, titleTop * d + band + rows * rowPitch * d)
            gridSplit = minOf(gridRect.bottom, iconTop * d)
            // columns of 5, sections side by side with a little more air between them (SystemEmojiLayout)
            var x = firstLeft
            for ((s, c) in categories.withIndex()) {
                val n = c.items.size
                if (n == 0) continue
                if (s > 0) x += sectionGap * d
                titles.add(Title(x, c.title.uppercase()))
                for (i in 0 until n) {
                    val l = x + (i / rows) * colPitch * d; val t = gridRect.top + band + (i % rows) * rowPitch * d
                    cells.add(Cell(c.items[i], s, RectF(l, t, l + colPitch * d, t + rowPitch * d)))
                }
                x += ((n + rows - 1) / rows) * colPitch * d
            }
            contentW = x + 8 * d
            // the category bar: centred 26.67 above the bottom edge; ABC, 9 icons 35.4 apart (at 440) around the middle, delete
            val barH = 44f; val mid = H - 26.67f
            barRect.set(0f, (mid - barH / 2) * d, Wpx, (mid + barH / 2) * d)
            abcRect.set(6 * d, barRect.top, 56 * d, barRect.bottom)
            delRect.set((W - 51.5f) * d, barRect.top, (W - 5.5f) * d, barRect.bottom)
            // the icons stay between ABC and delete: on narrow keyboards (320) the iOS spacing would reach into delete
            val n = categories.size; val left = 56f; val right = W - 51.5f
            val step = minOf(35.4f * W / 440, (right - left) / max(1, n))
            val half = n * step / 2; val lo = left + half; val hi = right - half
            val centre = if (lo <= hi) (W / 2).coerceIn(lo, hi) else (left + right) / 2
            for (i in 0 until n) {
                val cx = centre + (i - (n - 1) / 2f) * step
                catRects.add(RectF((cx - step / 2) * d, barRect.top, (cx + step / 2) * d, barRect.bottom))
            }
        }
        scrollX = scrollX.coerceIn(0f, maxScroll())
        invalidate()
    }
    private fun maxScroll() = max(0f, contentW - width)

    private fun drawIcon(c: Canvas, id: Int, cx: Float, cy: Float, sizeDp: Float, tint: Int) {
        val dr = ContextCompat.getDrawable(context, id)!!.mutate(); dr.setTint(tint)
        val h = (sizeDp * d / 2).toInt()
        dr.setBounds(cx.toInt() - h, cy.toInt() - h, cx.toInt() + h, cy.toInt() + h); dr.draw(c)
    }
    private fun baseline(cy: Float) = cy - (text.descent() + text.ascent()) / 2

    override fun onDraw(c: Canvas) {
        val W = width.toFloat()
        // ‹ and the search field: soft glass, not a grey box; concentric with the keyboard's corner
        drawIcon(c, R.drawable.ic_chevron_left, backRect.centerX(), backRect.centerY(), 26f,
            if (pressedButton == 1) secondary else if (dark) Color.argb(191, 255, 255, 255) else Color.argb(153, 0, 0, 0))
        fill.color = if (dark) Color.argb(31, 255, 255, 255) else Color.argb(140, 255, 255, 255)
        c.drawRoundRect(fieldRect, 16.67f * d, 16.67f * d, fill)
        drawIcon(c, R.drawable.ic_search, fieldRect.left + 12 * d + 9 * d, fieldRect.centerY(), 18f, secondary)
        text.typeface = Typeface.DEFAULT; text.textSize = 17 * d; text.textAlign = Paint.Align.LEFT
        val empty = queryShown.isEmpty()
        text.color = if (empty) secondary else fg
        val shown = if (empty) (if (vietnameseUI) "Tìm emoji" else "Search Emoji") else queryShown
        val tx = fieldRect.left + 12 * d + 18 * d + 6 * d
        c.save(); c.clipRect(tx - 2 * d, fieldRect.top, fieldRect.right - 10 * d, fieldRect.bottom)
        c.drawText(shown, tx, baseline(fieldRect.centerY()), text)
        c.restore()
        if (searching) {   // the caret: before the placeholder, after typed text
            val cx = if (empty) tx - d else min(tx + text.measureText(shown) + d, fieldRect.right - 10 * d)
            fill.color = brand
            c.drawRect(cx, fieldRect.centerY() - 10 * d, cx + 2 * d, fieldRect.centerY() + 10 * d, fill)
        }
        text.textAlign = Paint.Align.CENTER
        // grid: titles scroll with their sections
        c.save(); c.clipRect(gridRect)
        if (!searching) {
            text.typeface = semibold; text.textSize = 12 * d; text.color = tertiary; text.textAlign = Paint.Align.LEFT
            for (t in titles) {
                val x = t.x - scrollX
                if (x > W || x + 260 * d < 0) continue
                c.drawText(t.text, x, baseline(gridRect.top + band / 2), text)
            }
            text.textAlign = Paint.Align.CENTER
        }
        text.typeface = Typeface.DEFAULT; text.textSize = glyphSize; text.color = fg
        val tone = tone
        for (cell in cells) {
            val r = cell.rect
            val x = r.left - scrollX
            if (x + r.width() < 0) continue
            if (x > W) { if (searching) break else continue }
            if (pressedCell === cell) {
                fill.color = Color.argb(64, 128, 128, 128); tmp.set(x, r.top, x + r.width(), r.bottom)
                c.drawRoundRect(tmp, 8 * d, 8 * d, fill)
            }
            c.drawText(cell.e.withSkin(tone), x + r.width() / 2, baseline(r.centerY()), text)
        }
        c.restore()
        if (!searching && categories.isNotEmpty()) drawBar(c)
        if (skinFor != null) drawSkinPopup(c)
    }

    /** ABC, the categories (a grey circle behind the selected one, like the system bar) and delete. */
    private fun drawBar(c: Canvas) {
        val s = currentSection()
        catRects.getOrNull(s)?.let { r ->
            fill.color = if (dark) Color.argb(41, 255, 255, 255) else Color.argb(20, 0, 0, 0)
            c.drawCircle(r.centerX(), r.centerY(), 15 * d, fill)
        }
        for ((i, r) in catRects.withIndex()) drawIcon(c, categories[i].icon, r.centerX(), r.centerY(), 19f, if (i == s) fg else secondary)
        text.color = if (pressedButton == 3) secondary else fg; text.typeface = Typeface.DEFAULT; text.textSize = 17 * d
        c.drawText("ABC", abcRect.centerX(), baseline(abcRect.centerY()), text)
        drawIcon(c, R.drawable.ic_delete, delRect.centerX(), delRect.centerY(), 22f, fg)
    }

    private fun drawSkinPopup(c: Canvas) {
        fill.color = if (dark) Color.rgb(92, 92, 92) else Color.WHITE
        fill.setShadowLayer(6 * d, 0f, 2 * d, Color.argb(77, 0, 0, 0))
        c.drawRoundRect(skinRect, 12 * d, 12 * d, fill); fill.clearShadowLayer()
        val w = 44 * d
        text.color = fg; text.typeface = Typeface.DEFAULT; text.textSize = sizeFor(28f * d)
        for ((i, s) in skinItems.withIndex()) {
            tmp.set(skinRect.left + 4 * d + i * w, skinRect.top + 4 * d, skinRect.left + 4 * d + (i + 1) * w, skinRect.top + 48 * d)
            if (i == skinIndex) { fill.color = Color.argb(64, 79, 69, 229); tmp.inset(d, d); c.drawRoundRect(tmp, 8 * d, 8 * d, fill); tmp.inset(-d, -d) }
            c.drawText(s, tmp.centerX(), baseline(tmp.centerY()), text)
        }
    }

    /** The first section with an emoji right of the left edge (+30 dp), like the system's selected category. */
    private fun currentSection(): Int {
        val x = scrollX + 30 * d
        return cells.firstOrNull { it.rect.right > x }?.section ?: 0
    }

    private fun cellAt(x: Float, y: Float): Cell? {
        if (!gridRect.contains(x, y)) return null
        if (!searching && y >= gridSplit) return null   // the category bar's icons
        val cx = x + scrollX
        return cells.firstOrNull { it.rect.contains(cx, y) }
    }

    private fun buttonAt(x: Float, y: Float): Int {
        tmp.set(backRect); tmp.inset(0f, -4 * d)
        if (tmp.contains(x, y)) return 1
        if (fieldRect.contains(x, y)) return 2
        // the system's grid (measured) lets the last row's cells reach a few dp into the bar's box, above its icons: the
        // bar takes touches from its icons' top (or the grid's end, if higher), the grid above that
        if (searching || !barRect.contains(x, y) || y < gridSplit) return 0
        if (abcRect.contains(x, y)) return 3
        if (delRect.contains(x, y)) return 4
        for ((i, r) in catRects.withIndex()) if (r.contains(x, y)) return 10 + i
        return 0
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x; val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                velocity?.recycle(); velocity = VelocityTracker.obtain().also { it.addMovement(e) }
                downX = x; downY = y; lastX = x; dragging = false
                pressedButton = buttonAt(x, y)
                if (pressedButton == 4) {   // delete, repeating while held
                    listener?.emojiDelete(); if (haptics) feedback?.tick(this)
                    val rep = object : Runnable { override fun run() { listener?.emojiDelete(); handler.postDelayed(this, 90) } }
                    deleteRepeat = rep; handler.postDelayed(rep, 450)
                } else if (pressedButton == 0) cellAt(x, y)?.let { cell ->
                    pressedCell = cell
                    if (cell.e.skins.size == 5) {
                        val r = RectF(cell.rect.left - scrollX, cell.rect.top, cell.rect.right - scrollX, cell.rect.bottom)
                        val run = Runnable { pressedCell = null; showSkins(cell.e, r); invalidate() }
                        longPress = run; handler.postDelayed(run, 350)
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(e)
                if (skinFor != null) { skinIndex = (((x - skinRect.left - 4 * d) / (44 * d)).toInt()).coerceIn(0, skinItems.size - 1); invalidate(); return true }
                if (!dragging && pressedButton == 0 && abs(x - downX) > slop && gridRect.contains(downX, downY)) { dragging = true; cancelLong(); pressedCell = null }
                if (dragging) { scrollX = (scrollX - (x - lastX)).coerceIn(0f, maxScroll()); lastX = x }
            }
            MotionEvent.ACTION_UP -> {
                cancelLong(); stopDeleteRepeat()
                val b = pressedButton; pressedButton = 0
                if (skinFor != null) {
                    val em = skinFor!!
                    prefs.edit().putInt(Settings.EMOJI_TONE, skinIndex).apply()
                    choose(if (skinIndex == 0) em.char else em.skins[skinIndex - 1], em)
                    skinFor = null
                } else if (dragging) {
                    velocity?.let { it.computeCurrentVelocity(1000); scroller.fling(scrollX.toInt(), 0, (-it.xVelocity).toInt(), 0, 0, maxScroll().toInt(), 0, 0); postInvalidateOnAnimation() }
                } else if (b != 0 && b != 4 && buttonAt(x, y) == b) {   // buttons act on lift, still over them
                    when (b) {
                        1 -> listener?.emojiBack()
                        2 -> if (!searching) listener?.emojiStartSearch()
                        3 -> listener?.emojiClose()
                        else -> tapCategory(b - 10)
                    }
                } else pressedCell?.let { choose(it.e.withSkin(tone), it.e) }
                pressedCell = null; dragging = false
                velocity?.recycle(); velocity = null
            }
            MotionEvent.ACTION_CANCEL -> { cancelLong(); stopDeleteRepeat(); pressedCell = null; pressedButton = 0; skinFor = null; dragging = false; velocity?.recycle(); velocity = null }
        }
        invalidate()
        return true
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) { scrollX = scroller.currX.toFloat().coerceIn(0f, maxScroll()); postInvalidateOnAnimation() }
    }

    private fun cancelLong() { longPress?.let { handler.removeCallbacks(it) }; longPress = null }
    private fun stopDeleteRepeat() { deleteRepeat?.let { handler.removeCallbacks(it) }; deleteRepeat = null }

    /** A category: its first emoji at the first column's place (or as far as the grid scrolls). */
    private fun tapCategory(s: Int) {
        if (s !in categories.indices || categories[s].items.isEmpty()) return
        val first = cells.firstOrNull { it.section == s } ?: return
        scrollX = max(0f, min(first.rect.left - firstLeft, maxScroll()))
        scroller.forceFinished(true)
    }

    private fun choose(s: String, e: Emoji) {
        if (haptics) feedback?.tick(this) else feedback?.click()
        listener?.emojiInsert(s)
        EmojiUsage.record(e.char, usage)
    }

    private fun showSkins(e: Emoji, over: RectF) {
        skinFor = e; skinItems = listOf(e.char) + e.skins
        skinIndex = tone.coerceIn(0, skinItems.size - 1)
        val w = 44 * d; val total = w * skinItems.size + 8 * d
        var x = over.centerX() - total / 2
        x = min(max(4 * d, x), width - total - 4 * d)
        val y = max(2 * d, over.top - 54 * d)
        skinRect.set(x, y, x + total, y + 52 * d)
        if (haptics) feedback?.tick(this)
    }
}
