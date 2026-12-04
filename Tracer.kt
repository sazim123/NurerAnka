package com.nur.inkdraw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ছবি -> রঙের স্তর -> স্ট্রোকের তালিকা।
 * শুধু বেছে নেওয়া রঙের অংশ আঁকে, বাকি অংশ (ব্যাকগ্রাউন্ড) আঁকে না।
 * mode: 0 = অটো (মোটা অংশ: আউটলাইন + ভরাট, সরু অংশ: মাঝের রেখা ধরে)
 *       1 = শুধু রেখা অনুসরণ, 2 = শুধু ভরাট
 */
object Tracer {

    // ---------- স্তর তৈরি ----------
    fun buildLayers(
        src: Bitmap, grid: Int, bw: Boolean, drawWhite: Boolean, thr: Int,
        colors: Int, minArea: Int, skipBiggest: Boolean
    ): Layers {
        val sw = src.width
        val sh = src.height
        val g = min(grid, max(sw, sh))
        val scale = g.toFloat() / max(sw, sh)
        val w = max(8, (sw * scale).toInt())
        val h = max(8, (sh * scale).toInt())
        val rgb = gridRgb(src, w, h)
        val items = ArrayList<Layer>()
        if (bw) {
            val mask = BooleanArray(w * h) {
                val p = rgb[it]
                val gr = (((p shr 16) and 255) * 299 + ((p shr 8) and 255) * 587 + (p and 255) * 114) / 1000
                if (drawWhite) gr >= thr else gr < thr
            }
            cleanup(mask, w, h, minArea)
            items.add(Layer(if (drawWhite) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), mask))
        } else {
            val centers = kmeans(rgb, colors)
            val k = centers.size
            val label = IntArray(w * h)
            val area = IntArray(k)
            for (i in 0 until w * h) {
                val p = rgb[i]
                val r = (p shr 16) and 255
                val gg = (p shr 8) and 255
                val b = p and 255
                var best = 0
                var bd = Int.MAX_VALUE
                for (j in 0 until k) {
                    val c = centers[j]
                    val dr = r - ((c shr 16) and 255)
                    val dg = gg - ((c shr 8) and 255)
                    val db = b - (c and 255)
                    val d = dr * dr + dg * dg + db * db
                    if (d < bd) {
                        bd = d
                        best = j
                    }
                }
                label[i] = best
                area[best]++
            }
            val order = (0 until k).sortedByDescending { area[it] }
            for (c in order) {
                if (area[c] == 0) continue
                val mask = BooleanArray(w * h) { label[it] == c }
                cleanup(mask, w, h, minArea)
                var cnt = 0
                for (v in mask) if (v) cnt++
                if (cnt > 0) items.add(Layer(0xFF000000.toInt() or centers[c], mask))
            }
            if (skipBiggest && items.size > 1) items.removeAt(0)
        }
        return Layers(w, h, items)
    }

    private fun gridRgb(src: Bitmap, w: Int, h: Int): IntArray {
        val sw = src.width
        val sh = src.height
        val sr = LongArray(w * h)
        val sg = LongArray(w * h)
        val sb = LongArray(w * h)
        val cnt = IntArray(w * h)
        val row = IntArray(sw)
        for (y in 0 until sh) {
            src.getPixels(row, 0, sw, 0, y, sw, 1)
            val gy = min(h - 1, y * h / sh)
            for (x in 0 until sw) {
                val p = row[x]
                val a = Color.alpha(p)
                var r = Color.red(p)
                var gg = Color.green(p)
                var b = Color.blue(p)
                if (a < 255) {
                    r = (r * a + 255 * (255 - a)) / 255
                    gg = (gg * a + 255 * (255 - a)) / 255
                    b = (b * a + 255 * (255 - a)) / 255
                }
                val gx = min(w - 1, x * w / sw)
                val i = gy * w + gx
                sr[i] += r.toLong()
                sg[i] += gg.toLong()
                sb[i] += b.toLong()
                cnt[i]++
            }
        }
        return IntArray(w * h) {
            val c = cnt[it]
            if (c == 0) 0xFFFFFF
            else (((sr[it] / c).toInt()) shl 16) or (((sg[it] / c).toInt()) shl 8) or ((sb[it] / c).toInt())
        }
    }

    /** প্রধান রঙগুলো খুঁজে বের করে (হিস্টোগ্রাম + k-means) */
    private fun kmeans(rgb: IntArray, k: Int): IntArray {
        val n = rgb.size
        val hist = IntArray(4096)
        for (p in rgb) {
            hist[(((p shr 20) and 15) shl 8) or (((p shr 12) and 15) shl 4) or ((p shr 4) and 15)]++
        }
        val bins = (0 until 4096).sortedByDescending { hist[it] }
        val cr = ArrayList<Int>()
        val cg = ArrayList<Int>()
        val cb = ArrayList<Int>()
        for (bi in bins) {
            if (cr.size >= k) break
            if (hist[bi] < max(2, n / 400)) break
            val r = ((bi shr 8) and 15) * 16 + 8
            val g = ((bi shr 4) and 15) * 16 + 8
            val b = (bi and 15) * 16 + 8
            var far = true
            for (j in cr.indices) {
                val dr = r - cr[j]
                val dg = g - cg[j]
                val db = b - cb[j]
                if (dr * dr + dg * dg + db * db < 56 * 56) {
                    far = false
                    break
                }
            }
            if (far) {
                cr.add(r)
                cg.add(g)
                cb.add(b)
            }
        }
        if (cr.isEmpty()) {
            cr.add(128)
            cg.add(128)
            cb.add(128)
        }
        val kk = cr.size
        val xr = IntArray(kk) { cr[it] }
        val xg = IntArray(kk) { cg[it] }
        val xb = IntArray(kk) { cb[it] }
        for (iter in 0 until 5) {
            val sr = LongArray(kk)
            val sg = LongArray(kk)
            val sb = LongArray(kk)
            val cn = IntArray(kk)
            for (p in rgb) {
                val r = (p shr 16) and 255
                val g = (p shr 8) and 255
                val b = p and 255
                var best = 0
                var bd = Int.MAX_VALUE
                for (j in 0 until kk) {
                    val dr = r - xr[j]
                    val dg = g - xg[j]
                    val db = b - xb[j]
                    val d = dr * dr + dg * dg + db * db
                    if (d < bd) {
                        bd = d
                        best = j
                    }
                }
                sr[best] += r.toLong()
                sg[best] += g.toLong()
                sb[best] += b.toLong()
                cn[best]++
            }
            for (j in 0 until kk) {
                if (cn[j] > 0) {
                    xr[j] = (sr[j] / cn[j]).toInt()
                    xg[j] = (sg[j] / cn[j]).toInt()
                    xb[j] = (sb[j] / cn[j]).toInt()
                }
            }
        }
        return IntArray(kk) { (xr[it] shl 16) or (xg[it] shl 8) or xb[it] }
    }

    // ---------- একটা স্তর থেকে স্ট্রোক (তুলির মাপ অনুযায়ী) ----------
    /**
     * brushGrid = তুলির মোটা, গ্রিড-পিক্সেলে (তুলির px / স্ক্রিন-স্কেল)।
     * তুলির চেয়ে সরু অংশ = একটানা একটা দাগ, মোটা অংশ = আউটলাইন + তুলির মাপে ফাঁক রেখে ভরাট।
     */
    fun strokes(mask: BooleanArray, w: Int, h: Int, mode: Int, brushGrid: Float, maxLen: Float): List<FloatArray> {
        val bg = max(1f, brushGrid)
        val gap = max(1, (bg * 0.9f).roundToInt())
        val r = max(1, (bg * 0.75f - 0.5f).roundToInt())
        val er = (bg / 2f).toInt()
        val t: BooleanArray = when (mode) {
            0 -> opening(mask, w, h, r)
            1 -> BooleanArray(w * h)
            else -> mask.copyOf()
        }
        val te = if (er > 0) erode(t, w, h, er) else t
        val bd = boundary(te, w, h)
        val e = BooleanArray(w * h)
        for (i in 0 until w * h) e[i] = (mask[i] && !t[i]) || bd[i]
        thin(e, w, h)

        val out = ArrayList<FloatArray>()
        out.addAll(chains(e, w, h))
        out.addAll(infill(te, w, h, gap))
        val ordered: List<FloatArray> = if (out.size <= 5000) order(out) else out
        val merged = mergeNear(ordered, max(1.5f, bg * 1.2f))
        return split(merged, maxLen)
    }

    private fun erode(t: BooleanArray, w: Int, h: Int, e: Int): BooleanArray {
        val d = distance(t, w, h)
        val o = BooleanArray(w * h)
        for (i in 0 until w * h) o[i] = t[i] && d[i] > e
        return o
    }

    /** কাছাকাছি স্ট্রোক জুড়ে লম্বা করে — ছোট ছোট টুকরো কমে */
    private fun mergeNear(src: List<FloatArray>, join: Float): List<FloatArray> {
        val res = ArrayList<FloatArray>()
        var cur = ArrayList<Float>()
        for (p in src) {
            if (cur.isEmpty()) {
                for (v in p) cur.add(v)
                continue
            }
            val ex = cur[cur.size - 2]
            val ey = cur[cur.size - 1]
            val d = hypot(p[0] - ex, p[1] - ey)
            if (d <= join) {
                for (v in p) cur.add(v)
            } else {
                res.add(toArray(cur))
                cur = ArrayList<Float>()
                for (v in p) cur.add(v)
            }
        }
        if (cur.isNotEmpty()) res.add(toArray(cur))
        return res
    }

    // ---------- প্রিভিউ ----------
    fun preview(w: Int, h: Int, lists: List<List<FloatArray>>, colors: IntArray, s: Int, brushGrid: Float): Bitmap {
        val bm = Bitmap.createBitmap(w * s, h * s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bm)
        val first = if (colors.isNotEmpty()) colors[0] else 0
        val lum = (Color.red(first) * 299 + Color.green(first) * 587 + Color.blue(first) * 114) / 1000
        c.drawColor(if (lum > 170) 0xFF202020.toInt() else Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * max(1f, brushGrid * 0.9f)
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        for (li in lists.indices) {
            p.color = colors[li]
            for (st in lists[li]) {
                val path = Path()
                path.moveTo(st[0] * s, st[1] * s)
                var i = 2
                while (i < st.size) {
                    path.lineTo(st[i] * s, st[i + 1] * s)
                    i += 2
                }
                if (st.size == 2) path.lineTo(st[0] * s + 1f, st[1] * s)
                c.drawPath(path, p)
            }
        }
        return bm
    }

    /** ফ্রেমের ভেতরে হালকা নীল ছায়া — কোন অংশ আঁকা হবে তা দেখায় */
    fun maskPreview(l: Layers): Bitmap {
        val px = IntArray(l.w * l.h)
        for (ly in l.items) {
            for (i in px.indices) if (ly.mask[i]) px[i] = 0xFF0066FF.toInt()
        }
        val bm = Bitmap.createBitmap(l.w, l.h, Bitmap.Config.ARGB_8888)
        bm.setPixels(px, 0, l.w, 0, 0, l.w, l.h)
        return bm
    }

    // ---------- সময়ের হিসাব ----------
    fun msPerPx(speed: Int, boost: Int): Double = 8.0 * Math.pow(0.05, speed / 100.0) / boost

    fun minDur(boost: Int): Long = max(10, 30 / boost).toLong()

    fun strokeMs(s: FloatArray, scl: Float, speed: Int, boost: Int): Double {
        var len = 0f
        var k = 2
        while (k < s.size) {
            len += hypot(s[k] - s[k - 2], s[k + 1] - s[k - 1])
            k += 2
        }
        val d = max(minDur(boost).toDouble(), len * scl * msPerPx(speed, boost))
        return min(d, 3000.0) + 10.0 + 35.0
    }

    fun totalMs(list: List<FloatArray>, scl: Float, speed: Int, boost: Int): Long {
        var t = 0.0
        for (s in list) t += strokeMs(s, scl, speed, boost)
        return t.toLong()
    }

    private fun toArray(l: ArrayList<Float>): FloatArray {
        val a = FloatArray(l.size)
        for (i in a.indices) a[i] = l[i]
        return a
    }

    // ---------- ছোট দাগ/ফুটো পরিষ্কার ----------
    private fun removeSmall(m: BooleanArray, w: Int, h: Int, minArea: Int) {
        if (minArea <= 1) return
        val vis = BooleanArray(w * h)
        val q = IntArray(w * h)
        for (s in 0 until w * h) {
            if (!m[s] || vis[s]) continue
            var head = 0
            var tail = 0
            q[tail++] = s
            vis[s] = true
            while (head < tail) {
                val i = q[head++]
                val x = i % w
                val y = i / w
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        val ny = y + dy
                        if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                        val j = ny * w + nx
                        if (m[j] && !vis[j]) {
                            vis[j] = true
                            q[tail++] = j
                        }
                    }
                }
            }
            if (tail < minArea) {
                for (k in 0 until tail) m[q[k]] = false
            }
        }
    }

    private fun cleanup(m: BooleanArray, w: Int, h: Int, minArea: Int) {
        removeSmall(m, w, h, minArea)
        for (i in m.indices) m[i] = !m[i]
        removeSmall(m, w, h, minArea)
        for (i in m.indices) m[i] = !m[i]
    }

    // ---------- মোটা অংশ বের করা (দূরত্ব + opening) ----------
    private fun distance(m: BooleanArray, w: Int, h: Int): IntArray {
        val d = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (!m[i]) continue
                val a = if (x > 0) d[i - 1] else 0
                val b = if (y > 0) d[i - w] else 0
                val c = if (x > 0 && y > 0) d[i - w - 1] else 0
                val e = if (y > 0 && x < w - 1) d[i - w + 1] else 0
                d[i] = min(min(a, b), min(c, e)) + 1
            }
        }
        for (y in h - 1 downTo 0) {
            for (x in w - 1 downTo 0) {
                val i = y * w + x
                if (!m[i]) continue
                val a = if (x < w - 1) d[i + 1] else 0
                val b = if (y < h - 1) d[i + w] else 0
                val c = if (x < w - 1 && y < h - 1) d[i + w + 1] else 0
                val e = if (y < h - 1 && x > 0) d[i + w - 1] else 0
                d[i] = min(d[i], min(min(a, b), min(c, e)) + 1)
            }
        }
        return d
    }

    private fun opening(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val d = distance(m, w, h)
        val tmp = BooleanArray(w * h)
        val cs = IntArray(max(w, h) + 1)
        for (y in 0 until h) {
            for (x in 0 until w) cs[x + 1] = cs[x] + (if (d[y * w + x] >= r + 1) 1 else 0)
            for (x in 0 until w) {
                val lo = max(0, x - r)
                val hi = min(w - 1, x + r)
                tmp[y * w + x] = cs[hi + 1] - cs[lo] > 0
            }
        }
        val out = BooleanArray(w * h)
        for (x in 0 until w) {
            for (y in 0 until h) cs[y + 1] = cs[y] + (if (tmp[y * w + x]) 1 else 0)
            for (y in 0 until h) {
                val lo = max(0, y - r)
                val hi = min(h - 1, y + r)
                out[y * w + x] = (cs[hi + 1] - cs[lo] > 0) && m[y * w + x]
            }
        }
        return out
    }

    private fun boundary(t: BooleanArray, w: Int, h: Int): BooleanArray {
        val b = BooleanArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (!t[i]) continue
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1 ||
                    !t[i - 1] || !t[i + 1] || !t[i - w] || !t[i + w]
                ) b[i] = true
            }
        }
        return b
    }

    // ---------- ভরাট: থ্রিডি প্রিন্টারের মতো আঁকাবাঁকা (সার্পেন্টাইন) লাইন ----------
    private fun infill(t: BooleanArray, w: Int, h: Int, gap: Int): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        var opn = ArrayList<ArrayList<Float>>()
        var opnDir = ArrayList<Boolean>()      // true = শেষবার ডান দিকে গেছে
        val tol = gap + 1f
        var y = 0
        while (y < h) {
            val runs = ArrayList<FloatArray>()
            var x = 0
            while (x < w) {
                if (!t[y * w + x]) {
                    x++
                    continue
                }
                val s = x
                while (x < w && t[y * w + x]) x++
                val e = x - 1
                var x1 = e + 0.5f
                if (e == s) x1 += 0.8f
                runs.add(floatArrayOf(s + 0.5f, x1))
            }
            val yy = y + 0.5f
            val used = BooleanArray(opn.size)
            val nOpn = ArrayList<ArrayList<Float>>()
            val nDir = ArrayList<Boolean>()
            for (run in runs) {
                val x0 = run[0]
                val x1 = run[1]
                var best = -1
                var bd = Float.MAX_VALUE
                for (c in opn.indices) {
                    if (used[c]) continue
                    val pts = opn[c]
                    val px = pts[pts.size - 2]
                    val ex = if (opnDir[c]) x1 else x0
                    val dd = abs(ex - px)
                    if (dd <= tol && dd < bd) {
                        bd = dd
                        best = c
                    }
                }
                if (best >= 0) {
                    used[best] = true
                    val pts = opn[best]
                    if (opnDir[best]) {
                        pts.add(x1); pts.add(yy); pts.add(x0); pts.add(yy)
                        nOpn.add(pts)
                        nDir.add(false)
                    } else {
                        pts.add(x0); pts.add(yy); pts.add(x1); pts.add(yy)
                        nOpn.add(pts)
                        nDir.add(true)
                    }
                } else {
                    val pts = ArrayList<Float>()
                    pts.add(x0); pts.add(yy); pts.add(x1); pts.add(yy)
                    nOpn.add(pts)
                    nDir.add(true)
                }
            }
            for (c in opn.indices) {
                if (!used[c]) out.add(toArray(opn[c]))
            }
            opn = nOpn
            opnDir = nDir
            y += gap
        }
        for (c in opn) out.add(toArray(c))
        return out
    }

    // ---------- লম্বা স্ট্রোক ভেঙে ছোট করা (প্রতিটা গেসচার ছোট ও নিরাপদ থাকে) ----------
    private fun split(src: List<FloatArray>, maxLen: Float): List<FloatArray> {
        val res = ArrayList<FloatArray>()
        for (s in src) {
            val n = s.size / 2
            if (n < 2) {
                res.add(s)
                continue
            }
            var cur = ArrayList<Float>()
            cur.add(s[0]); cur.add(s[1])
            var acc = 0f
            for (k in 1 until n) {
                var px = s[2 * k - 2]
                var py = s[2 * k - 1]
                val x = s[2 * k]
                val y = s[2 * k + 1]
                var seg = hypot(x - px, y - py)
                while (acc + seg > maxLen && seg > 1e-4f) {
                    val tt = (maxLen - acc) / seg
                    val mx = px + (x - px) * tt
                    val my = py + (y - py) * tt
                    cur.add(mx); cur.add(my)
                    res.add(toArray(cur))
                    cur = ArrayList<Float>()
                    cur.add(mx); cur.add(my)
                    px = mx
                    py = my
                    seg = hypot(x - px, y - py)
                    acc = 0f
                }
                cur.add(x); cur.add(y)
                acc += seg
            }
            if (cur.size >= 4) res.add(toArray(cur))
        }
        return res
    }

    // ---------- চিকন করা (Zhang-Suen) ----------
    private fun thin(b: BooleanArray, w: Int, h: Int) {
        val del = ArrayList<Int>()
        var changed = true
        while (changed) {
            changed = false
            for (step in 0..1) {
                del.clear()
                for (y in 1 until h - 1) for (x in 1 until w - 1) {
                    val i = y * w + x
                    if (!b[i]) continue
                    val p2 = b[i - w]; val p3 = b[i - w + 1]; val p4 = b[i + 1]; val p5 = b[i + w + 1]
                    val p6 = b[i + w]; val p7 = b[i + w - 1]; val p8 = b[i - 1]; val p9 = b[i - w - 1]
                    var n = 0
                    if (p2) n++; if (p3) n++; if (p4) n++; if (p5) n++
                    if (p6) n++; if (p7) n++; if (p8) n++; if (p9) n++
                    if (n < 2 || n > 6) continue
                    var t = 0
                    if (!p2 && p3) t++; if (!p3 && p4) t++; if (!p4 && p5) t++; if (!p5 && p6) t++
                    if (!p6 && p7) t++; if (!p7 && p8) t++; if (!p8 && p9) t++; if (!p9 && p2) t++
                    if (t != 1) continue
                    if (step == 0) {
                        if (p2 && p4 && p6) continue
                        if (p4 && p6 && p8) continue
                    } else {
                        if (p2 && p4 && p8) continue
                        if (p2 && p6 && p8) continue
                    }
                    del.add(i)
                }
                if (del.isNotEmpty()) {
                    changed = true
                    for (i in del) b[i] = false
                }
            }
        }
    }

    // ---------- রেখা ধরে ধরে স্ট্রোক (চেইন) ----------
    private fun chains(e: BooleanArray, w: Int, h: Int): List<FloatArray> {
        val vis = BooleanArray(w * h)
        val dx = intArrayOf(1, 0, -1, 0, 1, -1, -1, 1)
        val dy = intArrayOf(0, 1, 0, -1, 1, 1, -1, -1)

        fun nxt(i: Int): Int {
            val x = i % w
            val y = i / w
            for (k in 0 until 8) {
                val nx = x + dx[k]
                val ny = y + dy[k]
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val j = ny * w + nx
                if (e[j] && !vis[j]) return j
            }
            return -1
        }

        fun degree(i: Int): Int {
            val x = i % w
            val y = i / w
            var d = 0
            for (k in 0 until 8) {
                val nx = x + dx[k]
                val ny = y + dy[k]
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                if (e[ny * w + nx]) d++
            }
            return d
        }

        fun walk(s: Int, l: ArrayList<Int>) {
            var cur = s
            while (true) {
                val n = nxt(cur)
                if (n < 0) break
                vis[n] = true
                l.add(n)
                cur = n
            }
        }

        val result = ArrayList<FloatArray>()
        for (pass in 0..1) {
            for (i in 0 until w * h) {
                if (!e[i] || vis[i]) continue
                if (pass == 0 && degree(i) != 1) continue
                vis[i] = true
                val a = ArrayList<Int>()
                val bb = ArrayList<Int>()
                walk(i, a)
                walk(i, bb)
                val all = ArrayList<Int>()
                all.addAll(bb.reversed())
                all.add(i)
                all.addAll(a)
                if (all.size < 4) continue
                val pts = FloatArray(all.size * 2)
                for (k in all.indices) {
                    pts[2 * k] = (all[k] % w) + 0.5f
                    pts[2 * k + 1] = (all[k] / w) + 0.5f
                }
                result.add(rdp(pts, 0.8f))
            }
        }
        return result
    }

    private fun rdp(p: FloatArray, eps: Float): FloatArray {
        val n = p.size / 2
        if (n < 3) return p
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stack = ArrayList<IntArray>()
        stack.add(intArrayOf(0, n - 1))
        while (stack.isNotEmpty()) {
            val seg = stack.removeAt(stack.size - 1)
            val a = seg[0]
            val b = seg[1]
            val ax = p[2 * a]; val ay = p[2 * a + 1]
            val dxx = p[2 * b] - ax; val dyy = p[2 * b + 1] - ay
            val len = hypot(dxx, dyy)
            var md = 0f
            var mi = -1
            for (i in a + 1 until b) {
                val d = if (len < 1e-6f) hypot(p[2 * i] - ax, p[2 * i + 1] - ay)
                else abs(dyy * (p[2 * i] - ax) - dxx * (p[2 * i + 1] - ay)) / len
                if (d > md) { md = d; mi = i }
            }
            if (mi >= 0 && md > eps) {
                keep[mi] = true
                stack.add(intArrayOf(a, mi))
                stack.add(intArrayOf(mi, b))
            }
        }
        var cnt = 0
        for (k in 0 until n) if (keep[k]) cnt++
        val o = FloatArray(cnt * 2)
        var j = 0
        for (k in 0 until n) if (keep[k]) { o[j++] = p[2 * k]; o[j++] = p[2 * k + 1] }
        return o
    }

    private fun reversePts(p: FloatArray): FloatArray {
        val n = p.size / 2
        val o = FloatArray(p.size)
        for (k in 0 until n) {
            o[2 * k] = p[2 * (n - 1 - k)]
            o[2 * k + 1] = p[2 * (n - 1 - k) + 1]
        }
        return o
    }

    /** কলম তোলা কমাতে: সবচেয়ে কাছের স্ট্রোক আগে */
    private fun order(s: List<FloatArray>): List<FloatArray> {
        val n = s.size
        val used = BooleanArray(n)
        val res = ArrayList<FloatArray>(n)
        var cx = 0f
        var cy = 0f
        repeat(n) {
            var best = -1
            var bd = Float.MAX_VALUE
            var rev = false
            for (i in 0 until n) {
                if (used[i]) continue
                val p = s[i]
                val sx = p[0] - cx; val sy = p[1] - cy
                val ex = p[p.size - 2] - cx; val ey = p[p.size - 1] - cy
                val d1 = sx * sx + sy * sy
                val d2 = ex * ex + ey * ey
                if (d1 < bd) { bd = d1; best = i; rev = false }
                if (d2 < bd) { bd = d2; best = i; rev = true }
            }
            used[best] = true
            val p = if (rev) reversePts(s[best]) else s[best]
            res.add(p)
            cx = p[p.size - 2]
            cy = p[p.size - 1]
        }
        return res
    }
}
