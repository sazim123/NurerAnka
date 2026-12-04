package com.nur.inkdraw

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max

class MainActivity : Activity() {

    private var src: Bitmap? = null
    private lateinit var img: ImageView
    private lateinit var status: TextView
    private lateinit var acc: TextView
    private lateinit var rgInk: RadioGroup
    private lateinit var rBlack: RadioButton
    private lateinit var rWhite: RadioButton
    private lateinit var rgMode: RadioGroup
    private lateinit var m0: RadioButton
    private lateinit var m1: RadioButton
    private lateinit var m2: RadioButton
    private lateinit var thrSb: SeekBar
    private lateinit var gridSb: SeekBar
    private lateinit var gapSb: SeekBar
    private lateinit var thickSb: SeekBar
    private lateinit var minSb: SeekBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(24), dp(16), dp(32))
        val sv = ScrollView(this)
        sv.addView(root)
        setContentView(sv)

        fun text(t: String, sp: Float = 15f, bold: Boolean = false): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = sp
            if (bold) v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
            v.setPadding(0, dp(6), 0, dp(6))
            return v
        }

        fun button(t: String, onClick: () -> Unit): Button {
            val b = Button(this)
            b.text = t
            b.setOnClickListener { onClick() }
            return b
        }

        fun radio(t: String): RadioButton {
            val r = RadioButton(this)
            r.text = t
            r.id = View.generateViewId()
            return r
        }

        root.addView(text("নূরের আঁকা — অটো ড্রয়িং", 22f, true))
        acc = text("")
        root.addView(acc)
        root.addView(button("১. Accessibility চালু করুন") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("ব্যাটারি সীমা বন্ধ করুন (ক্র্যাশ/বন্ধ হওয়া কমায়)") {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Exception) {
                toast("সেটিংস খোলা যায়নি")
            }
        })
        root.addView(button("২. ছবি বাছাই করুন") {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 1)
        })

        img = ImageView(this)
        img.adjustViewBounds = true
        img.setBackgroundColor(0xFFEEEEEE.toInt())
        root.addView(img, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        root.addView(text("কোন রঙের অংশ আঁকবেন?", 15f, true))
        rgInk = RadioGroup(this)
        rBlack = radio("⚫ ছবির কালো অংশ (সাদা অংশে কিছু আঁকবে না)")
        rWhite = radio("⚪ ছবির সাদা অংশ (কালো অংশে কিছু আঁকবে না)")
        rgInk.addView(rBlack)
        rgInk.addView(rWhite)
        rgInk.check(rBlack.id)
        root.addView(rgInk)

        thrSb = slider(root, "সাদা-কালো সীমা (ছবি অনুযায়ী ঠিক করুন)", 30, 230, 128, null)

        root.addView(text("আঁকার ধরন", 15f, true))
        rgMode = RadioGroup(this)
        m0 = radio("অটো (সেরা) — মোটা অংশ ভরাট, সরু অংশ রেখা ধরে")
        m1 = radio("শুধু রেখা ধরে (সরু লাইনের ছবির জন্য)")
        m2 = radio("শুধু ভরাট (থ্রিডি প্রিন্টের মতো)")
        rgMode.addView(m0)
        rgMode.addView(m1)
        rgMode.addView(m2)
        rgMode.check(m0.id)
        root.addView(rgMode)

        gridSb = slider(root, "ডিটেইল (বেশি = বেশি নিখুঁত, বেশি সময়)", 100, 700, 420, null)
        gapSb = slider(root, "ভরাটের ফাঁক (১ = ঘন; ড্রয়িং অ্যাপের তুলি মোটা হলে বাড়ান)", 1, 6, 2, null)
        thickSb = slider(root, "মোটা অংশের সীমা (ছোট = বেশি অংশ ভরাট হবে)", 1, 6, 2, null)
        minSb = slider(root, "ছোট দাগ বাদ দেওয়া (বেশি = বেশি দাগ বাদ)", 0, 40, 6, null)
        slider(root, "আঁকার গতি (কম = ধীর ও নিরাপদ)", 1, 100, Shared.speed) {
            Shared.speed = it
        }

        root.addView(button("৩. প্রসেস / প্রিভিউ দেখুন") { process() })
        status = text("")
        root.addView(status)
        root.addView(button("▶ ৪. ভাসমান আইকন চালু করুন") {
            if (Shared.strokes.isEmpty() && !Shared.load(applicationContext)) {
                toast("আগে ছবি বাছাই করে প্রসেস করুন")
            } else {
                val s = DrawService.instance
                if (s == null) {
                    toast("আগে Accessibility চালু করুন")
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    s.showOverlay()
                    moveTaskToBack(true)
                }
            }
        })
        root.addView(text(
            "ব্যবহার: ড্রয়িং অ্যাপ খুলে সাদা বা কালো ক্যানভাস নিন, ইচ্ছামতো রঙের কালি/তুলি বেছে নিন। " +
                "নীল ফ্রেমটা ক্যানভাসের ওপর টেনে বসান (কোণা ধরে ছোট-বড়) → ▶ চাপুন।\n" +
                "থামাতে: ■ বাটন বা ভলিউম ডাউন। ☰ ধরে বারটা সরাতে পারবেন। ▣ ফ্রেম লুকায়/দেখায়। ✕ বন্ধ।\n" +
                "টিপ: কন্ট্রোল বারটা ড্রয়িং এরিয়ার বাইরে রাখুন। আঁকার সময় স্ক্রিনে হাত দেবেন না। " +
                "রিসেন্ট অ্যাপ থেকে এই অ্যাপ লক করে রাখলে ও ব্যাটারি সীমা বন্ধ করলে আঁকা মাঝপথে থামবে না।", 13f
        ))
    }

    override fun onResume() {
        super.onResume()
        acc.text = if (DrawService.instance != null) "✔ Accessibility চালু আছে" else "✖ Accessibility বন্ধ — নিচের বাটনে চালু করুন"
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun slider(parent: LinearLayout, title: String, min: Int, max: Int, init: Int, cb: ((Int) -> Unit)?): SeekBar {
        val tv = TextView(this)
        tv.text = "$title: $init"
        tv.setPadding(0, 16, 0, 0)
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = init - min
        sb.tag = min
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                tv.text = "$title: ${p + min}"
                cb?.invoke(p + min)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        parent.addView(tv)
        parent.addView(sb)
        return sb
    }

    private fun process() {
        val s = src
        if (s == null) {
            toast("আগে ছবি বাছাই করুন")
            return
        }
        val drawWhite = rgInk.checkedRadioButtonId == rWhite.id
        val mode = when (rgMode.checkedRadioButtonId) { m0.id -> 0; m1.id -> 1; else -> 2 }
        val thr = thrSb.progress + 30
        val grid = gridSb.progress + 100
        val gap = gapSb.progress + 1
        val thick = thickSb.progress + 1
        val minA = minSb.progress
        status.text = "প্রসেস হচ্ছে… (ডিটেইল বেশি হলে একটু সময় লাগবে)"
        Thread {
            var r: Tracer.Result? = null
            var err = ""
            try {
                r = Tracer.trace(s, grid, drawWhite, thr, mode, thick, gap, minA)
            } catch (e: Throwable) {
                err = e.toString()
            }
            val res = r
            if (res != null && res.strokes.isNotEmpty()) {
                try {
                    val sc = max(1, 900 / max(res.w, res.h))
                    val pv = Tracer.preview(res, sc, false)
                    val ov = Tracer.preview(res, if (max(res.w, res.h) > 450) 1 else 2, true)
                    Shared.strokes = res.strokes
                    Shared.gridW = res.w
                    Shared.gridH = res.h
                    Shared.fw = 0
                    Shared.preview = pv
                    Shared.overlayPreview = ov
                    Shared.save(applicationContext)
                    runOnUiThread {
                        img.setImageBitmap(pv)
                        status.text = "প্রস্তুত ✔ — মোট স্ট্রোক: ${res.strokes.size}"
                    }
                } catch (e: Throwable) {
                    runOnUiThread { status.text = "প্রিভিউ বানাতে সমস্যা: $e" }
                }
            } else {
                runOnUiThread {
                    status.text = if (err.isNotEmpty()) "সমস্যা: $err" else "কিছু পাওয়া যায়নি — সাদা/কালো বদলান বা সীমা ঠিক করুন"
                }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) {
            data?.data?.let { load(it) }
        }
    }

    private fun load(uri: Uri) {
        try {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o) }
            var ss = 1
            while (max(o.outWidth, o.outHeight) / ss > 1600) ss *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = ss
            var bm = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o2) }
            if (bm == null) {
                toast("ছবি খোলা যায়নি")
                return
            }
            try {
                val ori = contentResolver.openInputStream(uri).use {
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
            src = bm
            img.setImageBitmap(bm)
            status.text = "ছবি নেওয়া হয়েছে — রঙ ঠিক করে ‘প্রসেস’ চাপুন"
        } catch (e: Throwable) {
            toast("ত্রুটি: ${e.message}")
        }
    }
}
