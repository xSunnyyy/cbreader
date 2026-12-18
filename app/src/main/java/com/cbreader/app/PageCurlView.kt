package com.cbreader.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.LruCache
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Shows one page, or a two-page spread when the screen is wide (unfolded foldable, tablet, landscape).
 * Swipe or tap the side edges to curl the page; tap a speech bubble to zoom to it; pinch to zoom.
 *
 * "View" = what's on screen at once: page i in single mode; [cover] then [1,2], [3,4]... in spread mode.
 * Coordinates are "world" coordinates; the camera (zoom, panX, panY) maps them to the screen.
 */
class PageCurlView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    enum class Mode { AUTO, SINGLE, DOUBLE }

    var onPageChanged: (Int) -> Unit = {}
    var onCenterTap: () -> Unit = {}
    var mode = Mode.AUTO
        set(value) { field = value; relayout() }

    private var source: PageSource? = null
    private var pageCount = 0
    private val worker = Executors.newSingleThreadExecutor()
    private val cache = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 3).toInt()) {
        override fun sizeOf(key: Int, value: Bitmap) = value.allocationByteCount
    }
    /** Bytes of decoded pages kept in memory. */
    var memoryBudget: Int
        get() = cache.maxSize()
        set(value) = cache.resize(value)
    private val pending = HashSet<Int>()
    private val failed = HashSet<Int>()

    private var view = 0
    private var anchorPage = 0 // first page of the view; survives fold/unfold and mode changes
    private var aspect = 0.66f

    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var animator: ValueAnimator? = null
    private var focusedBubble: RectF? = null
    private var bubblePixels: Triple<Int, IntArray, IntArray>? = null // page, pixels, [w, h]

    private var turning = false
    private var base = 0 // the turn goes from view `base` to `base + 1`
    private val corner = PointF()
    private val tip = PointF() // where the dragged corner is now
    private val startTip = PointF()
    private val sheet = RectF() // the right page (or the only page)
    private val leftRect = RectF()

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ghostPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 35 }
    private val placeholder = Paint().apply { color = 0xFF222222.toInt() }
    private val blank = Paint().apply { color = Color.BLACK }
    private val flapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF4F1EA.toInt(); setShadowLayer(28f, 0f, 0f, 0x88000000.toInt()) }
    private val shade = Paint()
    private val refl = Matrix()
    private val mirror = Matrix()
    private val tmp = RectF()

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var multiTouch = false
    private var velocity: VelocityTracker? = null

    private val spread get() = when (mode) {
        Mode.SINGLE -> false
        Mode.DOUBLE -> true
        Mode.AUTO -> width > height * 0.8f && width / density >= 600
    }
    private val viewCount get() = if (spread) pageCount / 2 + 1 else pageCount
    private fun viewOf(page: Int) = if (spread) (page + 1) / 2 else page
    /** [left page, right page], -1 or out of range = none. Single mode uses only the right slot. */
    private fun pagesOf(v: Int) = if (!spread) intArrayOf(-1, v) else if (v == 0) intArrayOf(-1, 0) else intArrayOf(2 * v - 1, 2 * v)
    private fun firstPage(v: Int) = pagesOf(v).firstOrNull { it in 0 until pageCount } ?: 0

    fun setSource(src: PageSource, startPage: Int) {
        source = src
        pageCount = src.count
        anchorPage = startPage.coerceIn(0, maxOf(0, pageCount - 1))
        relayout()
    }

    fun goTo(page: Int) {
        animator?.end()
        anchorPage = page.coerceIn(0, maxOf(0, pageCount - 1))
        relayout()
    }

    fun release() {
        animator?.cancel()
        val s = source
        source = null
        worker.execute { s?.close() }
        worker.shutdown()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = relayout()

    private fun relayout() {
        animator?.end()
        turning = false
        zoom = 1f; panX = 0f; panY = 0f
        focusedBubble = null
        view = viewOf(anchorPage).coerceIn(0, maxOf(0, viewCount - 1))
        settle()
    }

    private fun settle() {
        anchorPage = firstPage(view)
        onPageChanged(anchorPage)
        invalidate()
    }

    // ---- loading ----

    private fun request(p: Int) {
        if (p !in 0 until pageCount || cache.get(p) != null || p in failed || !pending.add(p)) return
        val src = source ?: return
        // Decode at about 2x the on-screen size so zoomed bubbles stay sharp, but small enough that
        // every page we keep (3 views = up to 6 pages, +1 spare) fits the budget. Otherwise pages
        // evict each other forever and flicker.
        var maxW = (width * 2 / (if (spread) 2 else 1)).coerceIn(400, 2000)
        var maxH = (height * 2).coerceIn(600, 3000)
        val k = Math.sqrt(memoryBudget / 4.0 / ((if (spread) 6 else 3) + 1) / (maxW.toDouble() * maxH))
        if (k < 1) { maxW = (maxW * k).toInt(); maxH = (maxH * k).toInt() }
        worker.execute {
            val bmp = try { if (source == null) null else src.decode(p, maxW, maxH) } catch (e: Throwable) { null }
            post {
                pending.remove(p)
                if (bmp != null) { cache.put(p, bmp); invalidate() } else failed.add(p)
            }
        }
    }

    private fun updateAspect(v: Int) {
        pagesOf(v).asSequence().mapNotNull { cache.get(it) }.firstOrNull()?.let { aspect = it.width.toFloat() / it.height }
    }

    private fun layout(left: RectF, right: RectF) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (spread) {
            val pw = min(w / 2, h * aspect)
            val ph = pw / aspect
            val top = (h - ph) / 2
            left.set(w / 2 - pw, top, w / 2, top + ph)
            right.set(w / 2, top, w / 2 + pw, top + ph)
        } else {
            val pw = min(w, h * aspect)
            val ph = pw / aspect
            right.set((w - pw) / 2, (h - ph) / 2, (w + pw) / 2, (h + ph) / 2)
            left.set(right.left - pw, right.top, right.left, right.bottom) // where a turned page lands
        }
    }

    /** Where bitmap [b] is drawn inside [r], keeping its proportions. */
    private fun fit(b: Bitmap, r: RectF, out: RectF): RectF {
        val s = min(r.width() / b.width, r.height() / b.height)
        val w = b.width * s / 2
        val h = b.height * s / 2
        out.set(r.centerX() - w, r.centerY() - h, r.centerX() + w, r.centerY() + h)
        return out
    }

    private fun drawPage(c: Canvas, p: Int, r: RectF, paint: Paint = bmpPaint) {
        if (p !in 0 until pageCount) return
        val b = cache.get(p)
        if (b == null) { c.drawRect(r, placeholder); request(p); return }
        c.drawBitmap(b, null, fit(b, r, tmp), paint)
    }

    // ---- drawing ----

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        if (pageCount == 0) return
        // Neighbours first, so the cache sees the visible pages as most recently used.
        for (v in view - 1..view + 1) if (v in 0 until viewCount) pagesOf(v).forEach(::request)
        c.save()
        c.translate(panX, panY)
        c.scale(zoom, zoom)
        if (turning) drawTurn(c) else {
            updateAspect(view)
            layout(leftRect, sheet)
            val pg = pagesOf(view)
            drawPage(c, pg[0], leftRect)
            drawPage(c, pg[1], sheet)
        }
        c.restore()
    }

    /**
     * The curl: the dragged corner sits at `tip`. The fold line is the perpendicular bisector of
     * corner→tip. The part of the sheet beyond the fold is mirrored across it and shows the back.
     */
    private fun drawTurn(c: Canvas) {
        layout(leftRect, sheet)
        val from = pagesOf(base)
        val to = pagesOf(base + 1)
        drawPage(c, from[0], leftRect)
        drawPage(c, to[1], sheet)

        val dx = tip.x - corner.x
        val dy = tip.y - corner.y
        val len = hypot(dx, dy)
        if (len < 1f) { drawPage(c, from[1], sheet); return }
        val nx = dx / len
        val ny = dy / len
        val mx = (corner.x + tip.x) / 2
        val my = (corner.y + tip.y) / 2
        val side = { p: PointF -> (p.x - mx) * nx + (p.y - my) * ny } // >= 0: still flat
        val rect = listOf(PointF(sheet.left, sheet.top), PointF(sheet.right, sheet.top), PointF(sheet.right, sheet.bottom), PointF(sheet.left, sheet.bottom))
        val flat = toPath(clip(rect, side))
        val folded = toPath(clip(rect) { -side(it) })
        val sl = min(len / 2, sheet.width() * 0.3f)

        // Front of the turning page, still flat.
        c.save(); c.clipPath(flat); c.drawRect(sheet, blank); drawPage(c, from[1], sheet); c.restore()

        // Shadow the flap casts on the page underneath.
        shade.shader = LinearGradient(mx, my, mx - nx * sl, my - ny * sl, 0x77000000, 0, Shader.TileMode.CLAMP)
        c.save(); c.clipPath(folded); c.drawPaint(shade); c.restore()

        // The flap: folded part mirrored across the fold line.
        val k = 2 * (mx * nx + my * ny)
        refl.setValues(floatArrayOf(1 - 2 * nx * nx, -2 * nx * ny, k * nx, -2 * nx * ny, 1 - 2 * ny * ny, k * ny, 0f, 0f, 1f))
        folded.transform(refl)
        c.drawPath(folded, flapPaint)
        c.save()
        c.clipPath(folded)
        if (spread) {
            // Back of the sheet = left page of the next spread, positioned so it lands exactly on the left when fully turned.
            mirror.setValues(floatArrayOf(-1f, 0f, 2 * sheet.left, 0f, 1f, 0f, 0f, 0f, 1f))
            val m = Matrix(refl)
            m.preConcat(mirror)
            c.save(); c.concat(m); drawPage(c, to[0], leftRect); c.restore()
        } else {
            c.save(); c.concat(refl); drawPage(c, from[1], sheet, ghostPaint); c.restore() // ink showing through the paper
        }
        shade.shader = LinearGradient(mx, my, mx + nx * sl * 0.6f, my + ny * sl * 0.6f, 0x55000000, 0, Shader.TileMode.CLAMP)
        c.drawPaint(shade)
        c.restore()
    }

    /** Keeps the part of polygon [poly] where f >= 0. */
    private fun clip(poly: List<PointF>, f: (PointF) -> Float): List<PointF> {
        val out = ArrayList<PointF>(6)
        for (i in poly.indices) {
            val p = poly[i]
            val q = poly[(i + 1) % poly.size]
            val fp = f(p)
            val fq = f(q)
            if (fp >= 0) out.add(p)
            if ((fp >= 0) != (fq >= 0)) {
                val t = fp / (fp - fq)
                out.add(PointF(p.x + (q.x - p.x) * t, p.y + (q.y - p.y) * t))
            }
        }
        return out
    }

    private fun toPath(pts: List<PointF>) = Path().apply {
        if (pts.size < 3) return@apply
        moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
        close()
    }

    // ---- turning ----

    private fun startTurn(forward: Boolean, y: Float): Boolean {
        if (forward && view >= viewCount - 1 || !forward && view <= 0) return false
        base = if (forward) view else view - 1
        updateAspect(base)
        layout(leftRect, sheet)
        corner.set(sheet.right, if (y < sheet.centerY()) sheet.top else sheet.bottom)
        startTip.set(if (forward) corner.x else sheet.left - sheet.width(), corner.y)
        tip.set(startTip)
        turning = true
        return true
    }

    /** A sheet bound at the spine can't stretch: keep the corner within reach of the spine's ends. */
    private fun constrain(p: PointF) {
        val x0 = sheet.left
        val w = sheet.width()
        val other = if (corner.y == sheet.top) sheet.bottom else sheet.top
        var d = hypot(p.x - x0, p.y - corner.y)
        if (d > w) p.set(x0 + (p.x - x0) * w / d, corner.y + (p.y - corner.y) * w / d)
        val diag = hypot(w, sheet.height())
        d = hypot(p.x - x0, p.y - other)
        if (d > diag) p.set(x0 + (p.x - x0) * diag / d, other + (p.y - other) * diag / d)
    }

    private fun animateTip(x: Float, y: Float, lift: Float, done: () -> Unit) {
        val sx = tip.x
        val sy = tip.y
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                tip.set(sx + (x - sx) * t, sy + (y - sy) * t - lift * sin(PI * t).toFloat())
                constrain(tip)
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { animator = null; done() }
            })
            start()
        }
    }

    fun turn(forward: Boolean) {
        animator?.end()
        if (zoom > 1.01f || !startTurn(forward, Float.MAX_VALUE)) return
        val x = if (forward) sheet.left - sheet.width() else corner.x
        animateTip(x, corner.y, sheet.height() * 0.12f) {
            view = if (forward) base + 1 else base
            turning = false
            settle()
        }
    }

    private fun releaseTurn(vx: Float) {
        val fling = 600 * density
        // Commit once the corner has travelled a third of the page (either direction), or on a fling.
        val third = sheet.width() / 3
        val done = if (abs(vx) > fling) vx < 0
        else if (startTip.x == corner.x) tip.x < corner.x - third // forward drag
        else tip.x < startTip.x + third // backward drag: not pulled back far enough
        animateTip(if (done) sheet.left - sheet.width() else corner.x, corner.y, 0f) {
            view = if (done) base + 1 else base
            turning = false
            settle()
        }
    }

    // ---- camera ----

    private fun clampAxis(p: Float, lo: Float, hi: Float, size: Int, z: Float): Float {
        val min = size - hi * z
        val max = -lo * z
        return if (min > max) (min + max) / 2 else p.coerceIn(min, max)
    }

    private fun clampPan(z: Float, x: Float, y: Float, out: PointF) {
        layout(leftRect, sheet)
        val lo = if (spread) leftRect.left else sheet.left
        out.set(clampAxis(x, lo, sheet.right, width, z), clampAxis(y, sheet.top, sheet.bottom, height, z))
    }

    private fun applyCamera(z: Float, x: Float, y: Float) {
        val p = PointF()
        clampPan(z, x, y, p)
        zoom = z; panX = p.x; panY = p.y
        invalidate()
    }

    private fun animateCamera(z: Float, x: Float, y: Float) {
        animator?.end()
        val target = PointF()
        clampPan(z, x, y, target)
        val z0 = zoom
        val x0 = panX
        val y0 = panY
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 320
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                zoom = z0 + (z - z0) * t; panX = x0 + (target.x - x0) * t; panY = y0 + (target.y - y0) * t
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { animator = null }
            })
            start()
        }
    }

    private fun zoomOut() {
        focusedBubble = null
        animateCamera(1f, 0f, 0f)
    }

    // ---- bubbles ----

    private fun bubbleAt(wx: Float, wy: Float): RectF? {
        layout(leftRect, sheet)
        val pg = pagesOf(view)
        for ((p, r) in listOf(pg[0] to leftRect, pg[1] to sheet)) {
            val bmp = cache.get(p) ?: continue
            val dst = fit(bmp, r, RectF())
            if (!dst.contains(wx, wy)) continue
            val (_, px, size) = bubblePixels?.takeIf { it.first == p } ?: run {
                val s = 600f / maxOf(bmp.width, bmp.height)
                val small = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
                val arr = IntArray(small.width * small.height)
                small.getPixels(arr, 0, small.width, 0, 0, small.width, small.height)
                Triple(p, arr, intArrayOf(small.width, small.height)).also { bubblePixels = it }
            }
            val sw = size[0]
            val sh = size[1]
            val b = findBubble(px, sw, sh, ((wx - dst.left) / dst.width() * sw).toInt(), ((wy - dst.top) / dst.height() * sh).toInt()) ?: return null
            val k = dst.width() / sw
            return RectF(dst.left + b.left * k, dst.top + b.top * k, dst.left + (b.right + 1) * k, dst.top + (b.bottom + 1) * k).apply {
                inset(-width() * 0.08f, -height() * 0.08f)
            }
        }
        return null
    }

    private fun onTap(x: Float, y: Float) {
        if (turning) return
        val zoomed = zoom > 1.01f
        if (!zoomed && x < width * 0.2f) return turn(false)
        if (!zoomed && x > width * 0.8f) return turn(true)
        val target = bubbleAt((x - panX) / zoom, (y - panY) / zoom)
        if (target == null || (zoomed && target == focusedBubble)) {
            if (zoomed) zoomOut() else onCenterTap()
            return
        }
        focusedBubble = target
        val z = min(width * 0.92f / target.width(), height * 0.92f / target.height()).coerceIn(1.6f, 5f)
        animateCamera(z, width / 2f - z * target.centerX(), height / 2f - z * target.centerY())
    }

    // ---- touch ----

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
            animator?.end()
            if (turning) { turning = false; dragging = false; invalidate() }
            return true
        }

        override fun onScale(d: ScaleGestureDetector): Boolean {
            val z = (zoom * d.scaleFactor).coerceIn(1f, 6f)
            applyCamera(z, d.focusX - (d.focusX - panX) * z / zoom, d.focusY - (d.focusY - panY) * z / zoom)
            focusedBubble = null
            return true
        }

        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (zoom < 1.05f) zoomOut()
        }
    })

    private val taps = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapUp(e: MotionEvent): Boolean { onTap(e.x, e.y); return true }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (pageCount == 0) return true
        scaler.onTouchEvent(e)
        taps.onTouchEvent(e)
        val vt = velocity ?: VelocityTracker.obtain().also { velocity = it }
        vt.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animator?.end() // finish a running turn so fast taps/swipes chain
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                dragging = false; multiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> multiTouch = true
            MotionEvent.ACTION_MOVE -> {
                if (!multiTouch && !scaler.isInProgress) {
                    if (zoom > 1.01f) {
                        applyCamera(zoom, panX + e.x - lastX, panY + e.y - lastY)
                    } else if (!dragging && abs(e.x - downX) > slop && abs(e.x - downX) > abs(e.y - downY)) {
                        dragging = startTurn(e.x < downX, downY)
                    }
                    if (dragging && turning) {
                        tip.set(startTip.x + e.x - downX, startTip.y + e.y - downY)
                        constrain(tip)
                        invalidate()
                    }
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt.computeCurrentVelocity(1000)
                if (dragging && turning) releaseTurn(if (e.actionMasked == MotionEvent.ACTION_UP) vt.xVelocity else 0f)
                dragging = false
                vt.recycle()
                velocity = null
            }
        }
        return true
    }
}
