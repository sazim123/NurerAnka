package com.nur.inkdraw

import android.content.Context
import android.graphics.Bitmap
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** একটা রঙের স্তর: কোন কোন পিক্সেল এই রঙে আঁকতে হবে */
class Layer(val color: Int, val mask: BooleanArray)

class Layers(val w: Int, val h: Int, val items: List<Layer>)

/** ব্যবহারকারীর পছন্দ — ফোনে সেভ থাকে */
object Settings {
    @Volatile var loaded = false
    @Volatile var bw = true            // true = সাদা-কালো, false = রঙিন
    @Volatile var white = false        // সাদা-কালো মোডে কোন অংশ আঁকবে
    @Volatile var thr = 128
    @Volatile var grid = 420
    @Volatile var mode = 0
    @Volatile var minArea = 6
    @Volatile var colors = 4
    @Volatile var skipBiggest = false
    @Volatile var brushPx = 8
    @Volatile var autoPause = true

    private fun pref(ctx: Context) = ctx.getSharedPreferences("ink_settings", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        try {
            val s = pref(ctx)
            bw = s.getBoolean("bw", true)
            white = s.getBoolean("white", false)
            thr = s.getInt("thr", 128).coerceIn(30, 230)
            grid = s.getInt("grid", 420).coerceIn(100, 700)
            mode = s.getInt("mode", 0).coerceIn(0, 2)
            minArea = s.getInt("minArea", 6).coerceIn(0, 40)
            colors = s.getInt("colors", 4).coerceIn(2, 8)
            skipBiggest = s.getBoolean("skipBiggest", false)
            brushPx = s.getInt("brushPx", 8).coerceIn(1, 80)
            autoPause = s.getBoolean("autoPause", true)
            Shared.speed = s.getInt("speed", 35).coerceIn(1, 100)
            loaded = true
        } catch (e: Throwable) {
        }
    }

    fun save(ctx: Context) {
        try {
            pref(ctx).edit()
                .putBoolean("bw", bw).putBoolean("white", white)
                .putInt("thr", thr).putInt("grid", grid).putInt("mode", mode)
                .putInt("minArea", minArea).putInt("colors", colors)
                .putBoolean("skipBiggest", skipBiggest).putInt("brushPx", brushPx)
                .putBoolean("autoPause", autoPause).putInt("speed", Shared.speed)
                .apply()
        } catch (e: Throwable) {
        }
    }
}

object Shared {
    @Volatile var layers: Layers? = null
    @Volatile var gridW = 0
    @Volatile var gridH = 0
    @Volatile var speed = 35            // 1..100 (কম = ধীর)
    var overlayPreview: Bitmap? = null

    // ফ্রেমের অবস্থান (স্ক্রিন পিক্সেল)
    @Volatile var fx = 0
    @Volatile var fy = 0
    @Volatile var fw = 0
    @Volatile var fh = 0
    @Volatile var offX = 0
    @Volatile var offY = 0

    private const val FILE = "layers.bin"

    fun hasData(): Boolean {
        val l = layers
        return l != null && l.items.isNotEmpty()
    }

    fun applyLayers(l: Layers) {
        layers = l
        gridW = l.w
        gridH = l.h
    }

    /** স্তরগুলো ফাইলে রাখে — অ্যাপ প্রসেস মরে গেলেও আবার পাওয়া যাবে */
    fun saveLayers(ctx: Context) {
        try {
            val l = layers ?: return
            val tmp = File(ctx.filesDir, "$FILE.tmp")
            val out = DataOutputStream(BufferedOutputStream(FileOutputStream(tmp)))
            out.writeInt(3)
            out.writeInt(l.w)
            out.writeInt(l.h)
            out.writeInt(l.items.size)
            val n = l.w * l.h
            for (ly in l.items) {
                out.writeInt(ly.color)
                val bytes = ByteArray((n + 7) / 8)
                for (i in 0 until n) {
                    if (ly.mask[i]) bytes[i shr 3] = (bytes[i shr 3].toInt() or (1 shl (i and 7))).toByte()
                }
                out.write(bytes)
            }
            out.close()
            val dst = File(ctx.filesDir, FILE)
            if (dst.exists()) dst.delete()
            tmp.renameTo(dst)
        } catch (e: Throwable) {
        }
    }

    fun loadLayers(ctx: Context): Boolean {
        try {
            val f = File(ctx.filesDir, FILE)
            if (!f.exists()) return false
            val inp = DataInputStream(BufferedInputStream(FileInputStream(f)))
            if (inp.readInt() != 3) {
                inp.close()
                return false
            }
            val w = inp.readInt()
            val h = inp.readInt()
            val cnt = inp.readInt()
            if (w <= 0 || h <= 0 || w > 4000 || h > 4000 || cnt <= 0 || cnt > 16) {
                inp.close()
                return false
            }
            val n = w * h
            val items = ArrayList<Layer>()
            for (k in 0 until cnt) {
                val color = inp.readInt()
                val bytes = ByteArray((n + 7) / 8)
                inp.readFully(bytes)
                val mask = BooleanArray(n)
                for (i in 0 until n) mask[i] = (bytes[i shr 3].toInt() and (1 shl (i and 7))) != 0
                items.add(Layer(color, mask))
            }
            inp.close()
            val l = Layers(w, h, items)
            applyLayers(l)
            try {
                overlayPreview = Tracer.maskPreview(l)
            } catch (e: Throwable) {
            }
            return true
        } catch (e: Throwable) {
            return false
        }
    }

    /** ফ্রেমের জায়গা মনে রাখে — অ্যাপ বন্ধ/ক্র্যাশ হলেও আবার ঠিক জায়গায় ফিরবে */
    fun saveFrame(ctx: Context) {
        try {
            ctx.getSharedPreferences("ink", Context.MODE_PRIVATE).edit()
                .putInt("fx", fx).putInt("fy", fy).putInt("fw", fw).putInt("fh", fh).apply()
        } catch (e: Throwable) {
        }
    }

    fun loadFrame(ctx: Context) {
        try {
            val p = ctx.getSharedPreferences("ink", Context.MODE_PRIVATE)
            val w = p.getInt("fw", 0)
            val h = p.getInt("fh", 0)
            if (w > 0 && h > 0) {
                fx = p.getInt("fx", 0)
                fy = p.getInt("fy", 0)
                fw = w
                fh = h
            }
        } catch (e: Throwable) {
        }
    }

    fun clearFrame(ctx: Context) {
        fw = 0
        fh = 0
        try {
            ctx.getSharedPreferences("ink", Context.MODE_PRIVATE).edit().remove("fw").remove("fh").apply()
        } catch (e: Throwable) {
        }
    }
}
