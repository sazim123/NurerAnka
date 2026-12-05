package com.nur.inkdraw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlin.math.max

object Pipeline {

    /** ছবি পড়ে (বেশি বড় হলে ছোট করে, ঘোরানো থাকলে সোজা করে) */
    fun loadBitmap(ctx: Context, uri: Uri): Bitmap? {
        try {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            ctx.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o) }
            var ss = 1
            while (max(o.outWidth, o.outHeight) / ss > 1600) ss *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = ss
            var bm = ctx.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o2) }
            if (bm == null) return null
            try {
                val ori = ctx.contentResolver.openInputStream(uri).use {
                    ExifInterface(it!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
                }
                val deg = when (ori) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
                if (deg != 0f) {
                    val m = Matrix()
                    m.postRotate(deg)
                    bm = Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, m, true)
                }
            } catch (e: Exception) {
            }
            return bm
        } catch (e: Throwable) {
            return null
        }
    }

    /** শর্টকাট: সেভ করা পছন্দ দিয়ে ছবিটা সরাসরি আঁকার জন্য তৈরি করে */
    fun quick(ctx: Context, uri: Uri): Boolean {
        try {
            if (!Settings.loaded) Settings.load(ctx)
            val bm = loadBitmap(ctx, uri) ?: return false
            val layers = Tracer.buildLayers(
                bm, Settings.grid, Settings.bw, Settings.white, Settings.thr,
                Settings.colors, Settings.minArea, Settings.skipBiggest
            )
            if (layers.items.isEmpty()) return false
            Shared.applyLayers(layers)
            Shared.overlayPreview = Tracer.maskPreview(layers)
            Shared.clearFrame(ctx)
            Shared.saveLayers(ctx)
            return true
        } catch (e: Throwable) {
            return false
        }
    }
}
