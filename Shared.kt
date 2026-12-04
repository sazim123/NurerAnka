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

object Shared {
    // গ্রিড কোঅর্ডিনেটে স্ট্রোক: x0,y0,x1,y1,...
    @Volatile var strokes: List<FloatArray> = emptyList()
    @Volatile var gridW = 0
    @Volatile var gridH = 0
    @Volatile var speed = 35            // 1..100 (কম = ধীর)
    var preview: Bitmap? = null
    var overlayPreview: Bitmap? = null

    // ফ্রেমের অবস্থান (স্ক্রিন পিক্সেল)
    @Volatile var fx = 0
    @Volatile var fy = 0
    @Volatile var fw = 0
    @Volatile var fh = 0
    @Volatile var offX = 0
    @Volatile var offY = 0

    private const val FILE = "strokes.bin"

    /** প্রসেস করা স্ট্রোক ফাইলে রাখে — অ্যাপ প্রসেস মরে গেলেও আবার পাওয়া যাবে */
    fun save(ctx: Context) {
        try {
            val list = strokes
            val tmp = File(ctx.filesDir, "$FILE.tmp")
            val out = DataOutputStream(BufferedOutputStream(FileOutputStream(tmp)))
            out.writeInt(2)
            out.writeInt(gridW)
            out.writeInt(gridH)
            out.writeInt(speed)
            out.writeInt(list.size)
            for (s in list) {
                out.writeInt(s.size)
                for (v in s) out.writeFloat(v)
            }
            out.close()
            val dst = File(ctx.filesDir, FILE)
            if (dst.exists()) dst.delete()
            tmp.renameTo(dst)
        } catch (e: Throwable) {
        }
    }

    fun load(ctx: Context): Boolean {
        try {
            val f = File(ctx.filesDir, FILE)
            if (!f.exists()) return false
            val inp = DataInputStream(BufferedInputStream(FileInputStream(f)))
            if (inp.readInt() != 2) {
                inp.close()
                return false
            }
            val gw = inp.readInt()
            val gh = inp.readInt()
            val sp = inp.readInt()
            val n = inp.readInt()
            if (gw <= 0 || gh <= 0 || n < 0 || n > 3000000) {
                inp.close()
                return false
            }
            val list = ArrayList<FloatArray>(n)
            for (i in 0 until n) {
                val len = inp.readInt()
                if (len < 2 || len > 2000000) {
                    inp.close()
                    return false
                }
                val a = FloatArray(len)
                for (k in 0 until len) a[k] = inp.readFloat()
                list.add(a)
            }
            inp.close()
            gridW = gw
            gridH = gh
            speed = sp.coerceIn(1, 100)
            strokes = list
            return true
        } catch (e: Throwable) {
            return false
        }
    }
}
