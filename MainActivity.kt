package com.nur.inkdraw

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.math.max

class MainActivity : Activity() {

    private var src: Bitmap? = null
    private lateinit var img: ImageView
    private lateinit var status: TextView
    private lateinit var estTv: TextView
    private lateinit var acc: TextView
    private lateinit var crashTv: TextView
    private lateinit var layerBox: LinearLayout
    private lateinit var rgType: RadioGroup
    private lateinit var rBw: RadioButton
    private lateinit var rCol: RadioButton
    private lateinit var bwBox: LinearLayout
    private lateinit var colBox: LinearLayout
    private lateinit var rgInk: RadioGroup
    private lateinit var rBlack: RadioButton
    private lateinit var rWhite: RadioButton
    private lateinit var rgMode: RadioGroup
    private lateinit var m0: RadioButton
    private lateinit var m1: RadioButton
    private lateinit var m2: RadioButton
    private lateinit var thrSb: SeekBar
    private lateinit var gridSb: SeekBar
    private lateinit var minSb: SeekBar
    private lateinit var colSb: SeekBar
    private lateinit var skipCb: CheckBox
    private lateinit var autoCb: CheckBox

    // শেষ প্রসেসের ফল
    private var lastLayers: Layers? = null
    private var lastLists: List<List<FloatArray>> = emptyList()
    private var estScl = 1f
    private var include = BooleanArray(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.load(applicationContext)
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

        fun vbox(): LinearLayout {
            val l = LinearLayout(this)
            l.orientation = LinearLayout.VERTICAL
            return l
        }

        root.addView(text("নূরের আঁকা — অটো ড্রয়িং", 22f, true))
        crashTv = text("", 11f)
        crashTv.setTextColor(0xFFCC0000.toInt())
        crashTv.visibility = View.GONE
        crashTv.setOnClickListener {
            try {
                File(filesDir, "crash.txt").delete()
            } catch (e: Throwable) {
            }
            crashTv.visibility = View.GONE
        }
        root.addView(crashTv)
        acc = text("")
        root.addView(acc)
        root.addView(button("১. Accessibility চালু করুন") {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("ব্যাটারি সীমা বন্ধ করুন (বন্ধ হওয়া কমায়)") {
            try {
                startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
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

        // ---- ছবির ধরন ----
        root.addView(text("ছবির ধরন", 15f, true))
        rgType = RadioGroup(this)
        rBw = radio("⚫⚪ সাদা-কালো ছবি (একটা রঙের অংশ আঁকবে)")
        rCol = radio("🎨 রঙিন ছবি (রঙ ভাগ করে ধাপে ধাপে আঁকবে)")
        rgType.addView(rBw)
        rgType.addView(rCol)
        rgType.check(if (Settings.bw) rBw.id else rCol.id)
        root.addView(rgType)

        // সাদা-কালো অপশন
        bwBox = vbox()
        bwBox.addView(text("কোন রঙের অংশ আঁকবেন?", 15f, true))
        rgInk = RadioGroup(this)
        rBlack = radio("⚫ ছবির কালো অংশ (সাদা অংশে কিছু আঁকবে না)")
        rWhite = radio("⚪ ছবির সাদা অংশ (কালো অংশে কিছু আঁকবে না)")
        rgInk.addView(rBlack)
        rgInk.addView(rWhite)
        rgInk.check(if (Settings.white) rWhite.id else rBlack.id)
        bwBox.addView(rgInk)
        thrSb = slider(bwBox, "সাদা-কালো সীমা (ছবি অনুযায়ী ঠিক করুন)", 30, 230, Settings.thr, null)
        root.addView(bwBox)

        // রঙিন অপশন
        colBox = vbox()
        colSb = slider(colBox, "রঙের সংখ্যা (বেশি রঙ = বেশি ধাপ)", 2, 8, Settings.colors, null)
        skipCb = CheckBox(this)
        skipCb.text = "সবচেয়ে বড় রঙ (সাধারণত ব্যাকগ্রাউন্ড) আঁকবেন না"
        skipCb.isChecked = Settings.skipBiggest
        colBox.addView(skipCb)
        root.addView(colBox)

        bwBox.visibility = if (Settings.bw) View.VISIBLE else View.GONE
        colBox.visibility = if (Settings.bw) View.GONE else View.VISIBLE
        rgType.setOnCheckedChangeListener { _, id ->
            val bw = id == rBw.id
            bwBox.visibility = if (bw) View.VISIBLE else View.GONE
            colBox.visibility = if (bw) View.GONE else View.VISIBLE
        }

        // ---- আঁকার ধরন ----
        root.addView(text("আঁকার ধরন", 15f, true))
        rgMode = RadioGroup(this)
        m0 = radio("অটো (সেরা) — তুলির চেয়ে সরু অংশ একটানা দাগ, মোটা অংশ ভরাট")
        m1 = radio("শুধু রেখা ধরে (সরু লাইন আর্টের জন্য)")
        m2 = radio("শুধু ভরাট (থ্রিডি প্রিন্টের মতো)")
        rgMode.addView(m0)
        rgMode.addView(m1)
        rgMode.addView(m2)
        rgMode.check(when (Settings.mode) { 1 -> m1.id; 2 -> m2.id; else -> m0.id })
        root.addView(rgMode)

        slider(root, "তুলির সাইজ (px) — ড্রয়িং অ্যাপে যে সাইজ ব্যবহার করছেন (বদলালে আবার প্রসেস চাপুন)", 1, 80, Settings.brushPx) {
            Settings.brushPx = it
            Settings.save(applicationContext)
        }
        gridSb = slider(root, "ডিটেইল (বেশি = বেশি নিখুঁত, বেশি সময়)", 100, 700, Settings.grid, null)
        minSb = slider(root, "ছোট দাগ বাদ দেওয়া (বেশি = বেশি দাগ বাদ)", 0, 40, Settings.minArea, null)
        slider(root, "আঁকার গতি (কম = ধীর ও নিরাপদ)", 1, 100, Shared.speed) {
            Shared.speed = it
            Settings.save(applicationContext)
            refreshEstimate()
        }

        autoCb = CheckBox(this)
        autoCb.text = "নোটিফিকেশন বা অন্য অ্যাপ এলে অটো পজ"
        autoCb.isChecked = Settings.autoPause
        autoCb.setOnCheckedChangeListener { _, c ->
            Settings.autoPause = c
            Settings.save(applicationContext)
        }
        root.addView(autoCb)

        root.addView(button("৩. প্রসেস / প্রিভিউ দেখুন") { process() })
        status = text("")
        root.addView(status)
        estTv = text("", 15f, true)
        root.addView(estTv)
        layerBox = vbox()
        layerBox.visibility = View.GONE
        root.addView(layerBox)

        root.addView(button("▶ ৪. ভাসমান বার চালু করুন") {
            val s = DrawService.instance
            if (s == null) {
                toast("আগে Accessibility চালু করুন")
                startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
            } else {
                s.showOverlay()
                moveTaskToBack(true)
            }
        })
        root.addView(text(
            "ব্যবহার: ড্রয়িং অ্যাপ খুলে ক্যানভাস নিন। ভাসমান বারে:\n" +
                "• ▣ ফ্রেম — ফ্রেম আসবে; টেনে বসান, কোণা ধরে ছোট-বড় করুন, তারপর ✔ ঠিক আছে চাপুন (জায়গা মনে থাকবে)।\n" +
                "• ছবি — অ্যাপে না ঢুকে এখান থেকেই নতুন ছবি বাছুন (এই পাতার পছন্দ অনুযায়ী প্রসেস হবে)।\n" +
                "• ▶ — আঁকা শুরু। রঙিন ছবিতে বারের গোল রঙটা দেখে ড্রয়িং অ্যাপে ওই রঙ বেছে নিন, তারপর ▶ চাপুন।\n" +
                "• ❚❚ পজ (নোটিফিকেশন এলে নিজেই পজ হয়), ×১/×২/×৩ স্পিড বুস্ট, ■ বন্ধ। ভলিউম ডাউনেও পজ হয়।\n" +
                "টিপ: বারটা (☰ ধরে সরান) ড্রয়িং এরিয়ার বাইরে রাখুন। আঁকার সময় স্ক্রিনে হাত দেবেন না। " +
                "এই অ্যাপ রিসেন্ট থেকে লক করে রাখুন ও ব্যাটারি সীমা বন্ধ করুন — তাহলে মাঝপথে থামবে না।", 13f
        ))
    }

    override fun onResume() {
        super.onResume()
        acc.text = if (DrawService.instance != null) "✔ Accessibility চালু আছে" else "✖ Accessibility বন্ধ — নিচের বাটনে চালু করুন"
        try {
            val f = File(filesDir, "crash.txt")
            if (f.exists()) {
                crashTv.text = "⚠ আগের বার অ্যাপ বন্ধ হয়েছিল। এই লেখার স্ক্রিনশট পাঠান (মুছতে লেখাটায় চাপুন):\n" + f.readText().take(900)
                crashTv.visibility = View.VISIBLE
            }
        } catch (e: Throwable) {
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            readUi()
            Settings.save(applicationContext)
        } catch (e: Throwable) {
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun slider(parent: LinearLayout, title: String, min: Int, max: Int, init: Int, cb: ((Int) -> Unit)?): SeekBar {
        val tv = TextView(this)
        tv.text = "$title: $init"
        tv.setPadding(0, 16, 0, 0)
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = init - min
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

    /** পর্দার পছন্দগুলো Settings-এ তোলে */
    private fun readUi() {
        Settings.bw = rgType.checkedRadioButtonId == rBw.id
        Settings.white = rgInk.checkedRadioButtonId == rWhite.id
        Settings.thr = thrSb.progress + 30
        Settings.mode = when (rgMode.checkedRadioButtonId) { m0.id -> 0; m1.id -> 1; else -> 2 }
        Settings.grid = gridSb.progress + 100
        Settings.minArea = minSb.progress
        Settings.colors = colSb.progress + 2
        Settings.skipBiggest = skipCb.isChecked
        Settings.autoPause = autoCb.isChecked
    }

    private fun fmt(ms: Long): String {
        val sec = ms / 1000
        val m = sec / 60
        val s = sec % 60
        return if (m == 0L) "$s সেকেন্ড" else "$m মিনিট $s সেকেন্ড"
    }

    private fun process() {
        val s = src
        if (s == null) {
            toast("আগে ছবি বাছাই করুন")
            return
        }
        readUi()
        Settings.save(applicationContext)
        status.text = "প্রসেস হচ্ছে… (ডিটেইল বেশি হলে একটু সময় লাগবে)"
        estTv.text = ""
        val grid = Settings.grid
        val bw = Settings.bw
        val white = Settings.white
        val thr = Settings.thr
        val colors = Settings.colors
        val minA = Settings.minArea
        val skip = Settings.skipBiggest
        val mode = Settings.mode
        val brush = Settings.brushPx
        val dm = resources.displayMetrics
        val scrW = dm.widthPixels.toFloat()
        val scrH = dm.heightPixels.toFloat()
        Thread {
            try {
                val layers = Tracer.buildLayers(s, grid, bw, white, thr, colors, minA, skip)
                if (layers.items.isEmpty()) {
                    runOnUiThread { status.text = "কিছু পাওয়া যায়নি — রঙ বদলান বা সাদা-কালো সীমা ঠিক করুন" }
                } else {
                    // ফ্রেমের আনুমানিক মাপ (পর্দার ৮০%) ধরে তুলির মাপ ও সময় হিসাব
                    val asp = layers.h.toFloat() / layers.w
                    var fw = scrW * 0.8f
                    if (fw * asp > scrH * 0.7f) fw = scrH * 0.7f / asp
                    val sc = fw / layers.w
                    val brushGrid = brush / sc
                    val lists = ArrayList<List<FloatArray>>()
                    val cols = IntArray(layers.items.size)
                    for (i in layers.items.indices) {
                        val ly = layers.items[i]
                        cols[i] = ly.color
                        lists.add(Tracer.strokes(ly.mask, layers.w, layers.h, mode, brushGrid, 150f))
                    }
                    val ps = max(1, 900 / max(layers.w, layers.h))
                    val pv = Tracer.preview(layers.w, layers.h, lists, cols, ps, brushGrid)
                    runOnUiThread {
                        lastLayers = layers
                        lastLists = lists
                        estScl = sc
                        include = BooleanArray(layers.items.size) { true }
                        img.setImageBitmap(pv)
                        status.text = "প্রস্তুত ✔ — রঙের ধাপ: ${layers.items.size}টি"
                        buildLayerList()
                        applySelection()
                    }
                }
            } catch (e: Throwable) {
                runOnUiThread { status.text = "সমস্যা: $e" }
            }
        }.start()
    }

    /** রঙের তালিকা — টিক তুললে ওই রঙ বাদ যাবে */
    private fun buildLayerList() {
        layerBox.removeAllViews()
        val l = lastLayers
        if (l == null || l.items.size < 2) {
            layerBox.visibility = View.GONE
            return
        }
        layerBox.visibility = View.VISIBLE
        val t = TextView(this)
        t.text = "আঁকার ক্রম (বড় রঙ আগে). যে রঙ আঁকবেন না তার টিক তুলে দিন:"
        t.textSize = 14f
        layerBox.addView(t)
        val d = resources.displayMetrics.density
        val total = l.w * l.h
        for (i in l.items.indices) {
            val ly = l.items[i]
            var cnt = 0
            for (v in ly.mask) if (v) cnt++
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val sw = View(this)
            val g = GradientDrawable()
            g.setColor(ly.color)
            g.setStroke((2 * d).toInt(), 0xFF888888.toInt())
            sw.background = g
            row.addView(sw, LinearLayout.LayoutParams((28 * d).toInt(), (28 * d).toInt()))
            val cb = CheckBox(this)
            cb.text = "রঙ ${i + 1} • ${cnt * 100 / total}% জায়গা"
            cb.isChecked = true
            cb.setOnCheckedChangeListener { _, c ->
                include[i] = c
                applySelection()
            }
            row.addView(cb)
            layerBox.addView(row)
        }
    }

    /** টিক দেওয়া রঙগুলো আঁকার জন্য সেট করে ও সময় হিসাব করে */
    private fun applySelection() {
        val l = lastLayers ?: return
        val sel = ArrayList<Layer>()
        for (i in l.items.indices) if (include[i]) sel.add(l.items[i])
        if (sel.isEmpty()) {
            estTv.text = "অন্তত একটা রঙ বেছে রাখুন"
            return
        }
        val nl = Layers(l.w, l.h, sel)
        Shared.applyLayers(nl)
        try {
            Shared.overlayPreview = Tracer.maskPreview(nl)
        } catch (e: Throwable) {
        }
        Shared.clearFrame(applicationContext)
        val ctx = applicationContext
        Thread { Shared.saveLayers(ctx) }.start()
        refreshEstimate()
    }

    private fun refreshEstimate() {
        val l = lastLayers ?: return
        var t1 = 0L
        var t3 = 0L
        for (i in l.items.indices) {
            if (i >= include.size || !include[i]) continue
            t1 += Tracer.totalMs(lastLists[i], estScl, Shared.speed, 1)
            t3 += Tracer.totalMs(lastLists[i], estScl, Shared.speed, 3)
        }
        if (t1 == 0L) return
        estTv.text = "⏱ আনুমানিক সময়: ${fmt(t1)}\n(×৩ বুস্টে: ${fmt(t3)}) — ফ্রেমের মাপ ও গতি অনুযায়ী কমবেশি হতে পারে"
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) {
            data?.data?.let { load(it) }
        }
    }

    private fun load(uri: Uri) {
        val bm = Pipeline.loadBitmap(applicationContext, uri)
        if (bm == null) {
            toast("ছবি খোলা যায়নি")
            return
        }
        src = bm
        img.setImageBitmap(bm)
        status.text = "ছবি নেওয়া হয়েছে — পছন্দ ঠিক করে ‘প্রসেস’ চাপুন"
        estTv.text = ""
    }
}
