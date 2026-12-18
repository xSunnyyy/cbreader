package com.cbreader.app

/**
 * Bounds of a speech bubble, in pixels of the scanned image.
 * exact = false: the balloon is open to a white gutter (fill leaked), so this is only a box around the tap.
 */
data class Bubble(val left: Int, val top: Int, val right: Int, val bottom: Int, val exact: Boolean)

private fun lum(c: Int) = (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000

private fun close(a: Int, b: Int) =
    Math.abs(((a shr 16) and 255) - ((b shr 16) and 255)) +
        Math.abs(((a shr 8) and 255) - ((b shr 8) and 255)) +
        Math.abs((a and 255) - (b and 255)) <= 90

/**
 * Flood-fills the light balloon background around (x, y). Letters inside are holes in the fill,
 * so the fill's bounding box is the balloon. Returns null when the tap isn't on a light area.
 */
fun findBubble(px: IntArray, w: Int, h: Int, x: Int, y: Int): Bubble? {
    // Tapped a letter? Find the nearest light pixel instead.
    val r = maxOf(3, w / 50)
    var seed = -1
    var best = Int.MAX_VALUE
    for (dy in -r..r) for (dx in -r..r) {
        val sx = x + dx
        val sy = y + dy
        if (sx !in 0 until w || sy !in 0 until h) continue
        val d = dx * dx + dy * dy
        if (d < best && lum(px[sy * w + sx]) >= 190) {
            best = d; seed = sy * w + sx
        }
    }
    if (seed < 0) return null

    val color = px[seed]
    val seen = BooleanArray(w * h)
    val queue = IntArray(w * h)
    var head = 0
    var tail = 0
    queue[tail++] = seed
    seen[seed] = true
    var l = w; var t = h; var rt = 0; var b = 0
    val limit = w * h * 3 / 10
    val leak = Bubble(
        (x - w / 5).coerceAtLeast(0), (y - h / 7).coerceAtLeast(0),
        (x + w / 5).coerceAtMost(w - 1), (y + h / 7).coerceAtMost(h - 1), false,
    )
    while (head < tail) {
        val i = queue[head++]
        val ix = i % w
        val iy = i / w
        if (ix < l) l = ix
        if (ix > rt) rt = ix
        if (iy < t) t = iy
        if (iy > b) b = iy
        if (tail > limit) return leak
        if (ix > 0 && !seen[i - 1] && close(px[i - 1], color)) { seen[i - 1] = true; queue[tail++] = i - 1 }
        if (ix < w - 1 && !seen[i + 1] && close(px[i + 1], color)) { seen[i + 1] = true; queue[tail++] = i + 1 }
        if (iy > 0 && !seen[i - w] && close(px[i - w], color)) { seen[i - w] = true; queue[tail++] = i - w }
        if (iy < h - 1 && !seen[i + w] && close(px[i + w], color)) { seen[i + w] = true; queue[tail++] = i + w }
    }
    if (rt - l > w * 0.6 || b - t > h * 0.6) return leak
    if (tail < w * h / 1500) return null // a highlight in the art, not a balloon
    return Bubble(l, t, rt, b, true)
}
