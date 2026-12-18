package com.cbreader.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Drives the real PageCurlView with touches and saves what it draws (set -Dshots=dir to keep the PNGs). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ReaderRenderTest {
    private val hues = intArrayOf(0xFF3B6EA5.toInt(), 0xFFB5523B.toInt(), 0xFF3E8E5A.toInt(), 0xFF8A4FA3.toInt(), 0xFFC49A2C.toInt(), 0xFF2E8C8C.toInt())

    /** Fake comic: coloured pages with a big number and a white speech bubble at (50%, 30%). */
    private val fake = object : PageSource {
        override val count = 6
        override fun decode(i: Int, maxW: Int, maxH: Int): Bitmap {
            val b = Bitmap.createBitmap(1000, 1500, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(hues[i])
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 600f; textAlign = Paint.Align.CENTER }
            c.drawText("${i + 1}", 500f, 1200f, p)
            c.drawOval(250f, 340f, 750f, 560f, p)
            p.color = Color.BLACK
            p.textSize = 48f
            c.drawText("HELLO THERE!", 500f, 440f, p)
            c.drawText("PAGE ${i + 1}", 500f, 500f, p)
            return b
        }
        override fun close() {}
    }

    private fun idle(ms: Long = 0) {
        repeat(30) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
        if (ms > 0) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    private fun reader(w: Int, h: Int, pages: MutableList<Int>): PageCurlView {
        RuntimeEnvironment.setQualifiers("w${w}dp-h${h}dp-mdpi")
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = PageCurlView(act, null)
        act.setContentView(v) // View.post only runs once attached
        v.onPageChanged = { pages.add(it) }
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        v.setSource(fake, 0)
        idle()
        snap(v, "warmup") // first draw requests the pages
        idle()
        return v
    }

    private fun touch(v: View, action: Int, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        v.onTouchEvent(MotionEvent.obtain(t, t, action, x, y, 0))
    }

    private fun snap(v: View, name: String): Bitmap {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        System.getProperty("shots")?.let { dir -> File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        return b
    }

    @Test fun swipeCurlsToNextPage() {
        val pages = mutableListOf<Int>()
        val v = reader(1080, 2400, pages)
        touch(v, MotionEvent.ACTION_DOWN, 1000f, 1900f)
        touch(v, MotionEvent.ACTION_MOVE, 960f, 1890f)
        touch(v, MotionEvent.ACTION_MOVE, 500f, 1650f)
        val mid = snap(v, "phone_curl")
        // Bottom-right corner is lifted: page 2's colour shows there, page 1's colour remains top-left.
        val lifted = mid.getPixel(1075, 2005) // shaded by the curl's shadow, so compare channels
        assertTrue(Color.red(lifted) > Color.blue(lifted))
        assertEquals(hues[0], mid.getPixel(20, 400))
        touch(v, MotionEvent.ACTION_UP, 500f, 1650f)
        idle(600)
        assertEquals(1, pages.last())
        assertEquals(hues[1], snap(v, "phone_page2").getPixel(20, 400))
    }

    @Test fun tapOnBubbleZoomsToIt() {
        val pages = mutableListOf<Int>()
        val v = reader(1080, 2400, pages)
        // Page fills width: 1080x1620 at y=390. Bubble centre is page (500, 450) -> screen (540, 876).
        touch(v, MotionEvent.ACTION_DOWN, 540f, 876f)
        touch(v, MotionEvent.ACTION_UP, 540f, 876f)
        idle(600)
        val z = snap(v, "phone_bubble_zoom")
        // Bubble now spans most of the screen width (page top stays pinned to the screen top).
        assertEquals(Color.WHITE, z.getPixel(200, 790))
        assertEquals(Color.WHITE, z.getPixel(880, 790))
        assertEquals(0, pages.last())
    }

    @Test fun unfoldedShowsSpreadAndCurls() {
        val pages = mutableListOf<Int>()
        val v = reader(2200, 1800, pages)
        touch(v, MotionEvent.ACTION_DOWN, 2100f, 1700f) // cover alone on the right; turn it
        touch(v, MotionEvent.ACTION_UP, 2100f, 1700f)
        idle(600)
        val spread = snap(v, "fold_spread_2_3")
        assertEquals(1, pages.last())
        assertEquals(hues[1], spread.getPixel(400, 100))
        assertEquals(hues[2], spread.getPixel(1800, 100))
        idle() // reading time: the next spread loads in the background
        touch(v, MotionEvent.ACTION_DOWN, 1900f, 1600f)
        touch(v, MotionEvent.ACTION_MOVE, 1850f, 1590f)
        touch(v, MotionEvent.ACTION_MOVE, 1300f, 1300f)
        val mid = snap(v, "fold_curl")
        val under = mid.getPixel(2190, 1715) // page 5 (yellow, shaded) shows under the lifted corner
        assertTrue(Color.green(under) > Color.blue(under) + 40)
    }

    /** Unfolded spread with big scans and a phone-sized memory budget: pages must not keep reloading (seen as flicker). */
    @Test fun spreadPagesStayLoadedOnTightMemory() {
        var decodes = 0
        val big = object : PageSource {
            override val count = 12
            override fun decode(i: Int, maxW: Int, maxH: Int): Bitmap {
                decodes++
                val s = minOf(maxW / 2000f, maxH / 3000f) // honours the box, like PdfSource
                return Bitmap.createBitmap((2000 * s).toInt(), (3000 * s).toInt(), Bitmap.Config.ARGB_8888).apply { eraseColor(hues[i % hues.size]) }
            }
            override fun close() {}
        }
        RuntimeEnvironment.setQualifiers("w2176dp-h1812dp-mdpi")
        val act = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = PageCurlView(act, null)
        act.setContentView(v)
        v.memoryBudget = 85 * 1024 * 1024 // a normal 256 MB app heap / 3
        v.measure(View.MeasureSpec.makeMeasureSpec(2176, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1812, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 2176, 1812)
        v.setSource(big, 3) // view [3, 4]
        repeat(10) { snap(v, "tight"); idle() }
        val settled = decodes
        repeat(5) { snap(v, "tight"); idle() }
        assertEquals("pages are being re-decoded on every frame", settled, decodes)
        val shot = snap(v, "tight_spread")
        assertEquals(hues[3], shot.getPixel(600, 900)) // left page shown, not the grey placeholder
        assertEquals(hues[4], shot.getPixel(1600, 900))
    }
}
