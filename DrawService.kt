package com.nur.inkdraw

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class DrawService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: DrawService? = null
        const val IDLE = 0
        const val RUNNING = 1
        const val PAUSED = 2
        const val COLORWAIT = 3
    }

    private val wm: WindowManager by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private val ui = Handler(Looper.getMainLooper())
    private val hb = Handler(Looper.getMainLooper())

    private var bar: LinearLayout? = null
    private var barLp: WindowManager.LayoutParams? = null
    private var frame: FrameView? = null
    private var vHandle: TextView? = null
    private var vSwatch: View? = null
    private var swatchBg: GradientDrawable? = null
    private var vPlay: TextView? = null
    private var vFrame: TextView? = null
    private var vPick: TextView? = null
    private var vClose: TextView? = null
    private var vPause: TextView? = null
    private var vBoost: TextView? = null
    private var vProg: TextView? = null
    private var vStop: TextView? = null

    private var state = IDLE
    private val drawing: Boolean get() = state == RUNNING
    private var wantBar = false
    private var wantFrame = false
    private var layerIdx = 0
    private var layerToken = 0
    private var ready = false
    private var curStrokes: List<FloatArray> = emptyList()
    private var cumMs = DoubleArray(1)
    private var idx = 0
    private var batchStart = 0
    private var batchId = 0
    private var fails = 0
    private var boost = 1
    private var scl = 1f
    private var ox = 0f
    private var oy = 0f
    private var sw = 1080
    private var sh = 1920
    private var barX = -1
    private var barY = -1
    private var fgPkg: String? = null
    private var drawPkg: String? = null

    // কোনো ত্রুটি হলেও যেন সার্ভিস ক্র্যাশ না করে
    private inline fun safe(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        safe {
            if (!Settings.loaded) Settings.load(applicationContext)
            val on = getSharedPreferences("ink", Context.MODE_PRIVATE).getBoolean("overlay", false)
            if (on) ui.postDelayed({ safe { showOverlay() } }, 1200)
        }
    }

    // নোটিফিকেশন বা অন্য অ্যাপ সামনে এলে অটো পজ
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (event == null) return
            val pkg = event.packageName?.toString()
            if (pkg == null || pkg == packageName) return
            val type = event.eventType
            if (state == RUNNING && Settings.autoPause) {
                if (type == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
                    pause("নোটিফিকেশন এসেছে — পজ হয়েছে")
                    return
                }
                if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                    val dp0 = drawPkg
                    if (dp0 != null && pkg != dp0) {
                        pause("অন্য অ্যাপ সামনে এসেছে — পজ হয়েছে")
                        return
                    }
                }
            }
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && state == IDLE) fgPkg = pkg
        } catch (e: Throwable) {
        }
    }

    override fun onInterrupt() {
        safe { pause("পজ হয়েছে") }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        safe {
            state = IDLE
            ui.removeCallbacksAndMessages(null)
            hb.removeCallbacksAndMessages(null)
            removeOverlayViews()
        }
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        safe {
            state = IDLE
            ui.removeCallbacksAndMessages(null)
            hb.removeCallbacksAndMessages(null)
            removeOverlayViews()
        }
        instance = null
        super.onDestroy()
    }

    // ভলিউম ডাউন চাপলে পজ হবে
    override fun onKeyEvent(event: KeyEvent): Boolean {
        try {
            if (state == RUNNING && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (event.action == KeyEvent.ACTION_DOWN) pause("পজ হয়েছে")
                return true
            }
        } catch (e: Throwable) {
        }
        return false
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) {
        safe { Toast.makeText(this, s, Toast.LENGTH_SHORT).show() }
    }

    private fun buzz() {
        safe {
            val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            v.vibrate(VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    private fun savePref(on: Boolean) {
        safe { getSharedPreferences("ink", Context.MODE_PRIVATE).edit().putBoolean("overlay", on).apply() }
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(m)
            Pair(m.widthPixels, m.heightPixels)
        }
    }

    private fun ensureData(): Boolean {
        if (!Settings.loaded) safe { Settings.load(applicationContext) }
        if (!Shared.hasData()) safe { Shared.loadLayers(applicationContext) }
        return Shared.hasData()
    }

    /** ফ্রেমের জায়গা: আগে সেভ করা থাকলে সেটা, না থাকলে পর্দার মাঝখানে */
    private fun ensureFrameDefaults() {
        if (!Shared.hasData()) return
        val (w, hh) = screenSize()
        sw = w
        sh = hh
        val aspect = Shared.gridH.toFloat() / max(1, Shared.gridW)
        if (Shared.fw <= 0 || Shared.fh <= 0) {
            safe { Shared.loadFrame(applicationContext) }
        }
        var ok = Shared.fw > 0 && Shared.fh > 0
        if (ok) {
            val a2 = Shared.fh.toFloat() / Shared.fw
            if (abs(a2 - aspect) > 0.06f * aspect) ok = false     // অন্য ছবির মাপ
            if (Shared.fw > sw || Shared.fh > sh) ok = false
        }
        if (!ok) {
            var fw = (sw * 0.8f).toInt()
            var fh = (fw * aspect).toInt()
            if (fh > sh * 0.7f) {
                fh = (sh * 0.7f).toInt()
                fw = (fh / aspect).toInt()
            }
            Shared.fw = max(150, fw)
            Shared.fh = max(150, fh)
            Shared.fx = (sw - Shared.fw) / 2
            Shared.fy = (sh - Shared.fh) / 2
        }
    }

    private fun fullLp(touchable: Boolean): WindowManager.LayoutParams {
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        return lp
    }

    // ---------------- ওভারলে ----------------
    fun showOverlay() {
        safe {
            ensureData()
            removeOverlayViews()
            ensureFrameDefaults()
            wantBar = true
            wantFrame = false
            savePref(true)
            buildBar()
            startHeartbeat()
            toast(if (Shared.hasData()) "▣ ফ্রেম চেপে জায়গা ঠিক করুন, তারপর ▶" else "‘ছবি’ চেপে ছবি বাছুন")
        }
    }

    /** ✕ চাপলে — ব্যবহারকারী নিজে বন্ধ করছে */
    fun removeOverlay() {
        wantBar = false
        wantFrame = false
        hb.removeCallbacksAndMessages(null)
        savePref(false)
        safe { removeOverlayViews() }
    }

    private fun removeOverlayViews() {
        removeFrame()
        val b = bar
        bar = null
        if (b != null) {
            try {
                wm.removeView(b)
            } catch (e: Throwable) {
            }
        }
    }

    // ওভারলে কোনোভাবে হারিয়ে গেলে নিজে ফিরিয়ে আনে
    private val heartbeat = object : Runnable {
        override fun run() {
            safe {
                if (wantBar) {
                    var rebuild = false
                    val f = frame
                    if (wantFrame && state == IDLE && (f == null || !f.isAttachedToWindow)) {
                        removeFrame()
                        addFrame()
                        rebuild = true
                    }
                    val b = bar
                    if (rebuild || b == null || !b.isAttachedToWindow) buildBar()
                }
            }
            if (wantBar) hb.postDelayed(this, 2500)
        }
    }

    private fun startHeartbeat() {
        hb.removeCallbacksAndMessages(null)
        hb.postDelayed(heartbeat, 2500)
    }

    // ---------------- ফ্রেম (পুরো স্ক্রিনজোড়া হালকা স্তর; ভেতরে শুধু আয়তক্ষেত্র আঁকা হয়) ----------------
    private fun addFrame() {
        if (frame != null || !Shared.hasData()) return
        ensureFrameDefaults()
        safe {
            val v = FrameView(this) { safe { Shared.saveFrame(applicationContext) } }
            wm.addView(v, fullLp(true))
            frame = v
        }
    }

    private fun removeFrame() {
        val f = frame
        frame = null
        if (f != null) {
            try {
                wm.removeView(f)
            } catch (e: Throwable) {
            }
        }
    }

    private fun showFrame() {
        if (!Shared.hasData()) {
            toast("আগে ‘ছবি’ চেপে ছবি বাছুন")
            return
        }
        wantFrame = true
        addFrame()
        buildBar()          // বারটা আবার যোগ করি, যাতে ফ্রেমের ওপরে থাকে
    }

    private fun hideFrame() {
        wantFrame = false
        safe { Shared.saveFrame(applicationContext) }
        removeFrame()
        updateFrameBtn()
    }

    private fun updateFrameBtn() {
        vFrame?.text = if (frame != null) "✔ ঠিক আছে" else "▣ ফ্রেম"
    }

    /** পর্দার সঠিক অবস্থান (স্ট্যাটাস বার/নচ থাকলে সরণ) মাপে */
    private fun measureOrigin(next: () -> Unit) {
        var probe: View? = null
        try {
            val v = View(this)
            wm.addView(v, fullLp(false))
            probe = v
        } catch (e: Throwable) {
        }
        ui.postDelayed({
            safe {
                val v = probe
                if (v != null) {
                    if (v.isAttachedToWindow) {
                        val loc = IntArray(2)
                        v.getLocationOnScreen(loc)
                        Shared.offX = loc[0]
                        Shared.offY = loc[1]
                    }
                    try {
                        wm.removeView(v)
                    } catch (e: Throwable) {
                    }
                }
            }
            safe { next() }
        }, 300)
    }

    // ---------------- ভাসমান বার ----------------
    private fun tv(t: String, sp: Float = 20f): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = sp
        v.setTextColor(0xFFFFFFFF.toInt())
        v.gravity = Gravity.CENTER
        v.setPadding(dp(9), dp(6), dp(9), dp(6))
        return v
    }

    private fun buildBar() {
        val old = bar
        bar = null
        if (old != null) {
            try {
                wm.removeView(old)
            } catch (e: Throwable) {
            }
        }
        safe {
            val ll = LinearLayout(this)
            ll.orientation = LinearLayout.HORIZONTAL
            ll.gravity = Gravity.CENTER_VERTICAL
            val bg = GradientDrawable()
            bg.setColor(0xE6222222.toInt())
            bg.cornerRadius = dp(28).toFloat()
            ll.background = bg
            ll.setPadding(dp(6), dp(2), dp(6), dp(2))

            val handle = tv("☰")
            val sw0 = View(this)
            val sbg = GradientDrawable()
            sbg.shape = GradientDrawable.OVAL
            sbg.setColor(0xFF888888.toInt())
            sbg.setStroke(dp(2), 0xFFFFFFFF.toInt())
            sw0.background = sbg
            val play = tv("▶")
            val fr = tv("▣ ফ্রেম", 14f)
            val pick = tv("ছবি", 14f)
            val close = tv("✕")
            val pauseV = tv("❚❚")
            val boostV = tv("×1", 15f)
            val prog = tv("", 12f)
            val stop = tv("■")

            ll.addView(handle)
            ll.addView(sw0, LinearLayout.LayoutParams(dp(26), dp(26)))
            ll.addView(play)
            ll.addView(fr)
            ll.addView(pick)
            ll.addView(close)
            ll.addView(pauseV)
            ll.addView(boostV)
            ll.addView(prog)
            ll.addView(stop)
            vHandle = handle; vSwatch = sw0; swatchBg = sbg; vPlay = play; vFrame = fr; vPick = pick
            vClose = close; vPause = pauseV; vBoost = boostV; vProg = prog; vStop = stop

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.TOP or Gravity.START
            if (barX < 0 || barY < 0) {
                barX = dp(8)
                barY = dp(120)
            }
            lp.x = barX
            lp.y = barY
            barLp = lp

            handle.setOnTouchListener(object : View.OnTouchListener {
                var dx = 0f
                var dy = 0f
                var sx = 0
                var sy = 0
                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    try {
                        when (e.actionMasked) {
                            MotionEvent.ACTION_DOWN -> { dx = e.rawX; dy = e.rawY; sx = lp.x; sy = lp.y }
                            MotionEvent.ACTION_MOVE -> {
                                lp.x = max(0, sx + (e.rawX - dx).toInt())
                                lp.y = max(0, sy + (e.rawY - dy).toInt())
                                barX = lp.x
                                barY = lp.y
                                wm.updateViewLayout(ll, lp)
                            }
                        }
                    } catch (ex: Throwable) {
                    }
                    return true
                }
            })
            play.setOnClickListener { safe { onPlay() } }
            fr.setOnClickListener {
                safe {
                    if (frame != null) hideFrame() else showFrame()
                }
            }
            pick.setOnClickListener { safe { pickImage() } }
            close.setOnClickListener { safe { removeOverlay() } }
            pauseV.setOnClickListener { safe { pause("পজ হয়েছে") } }
            boostV.setOnClickListener {
                safe {
                    boost = boost % 3 + 1
                    updateUi()
                    updateProg()
                }
            }
            stop.setOnClickListener { safe { stopSession() } }

            wm.addView(ll, lp)
            bar = ll
            updateFrameBtn()
            updateUi()
            updateProg()
        }
    }

    /** অবস্থা অনুযায়ী বারের বাটনগুলো দেখায়/লুকায় */
    private fun updateUi() {
        safe {
            val st = state
            val idle = st == IDLE
            val running = st == RUNNING
            val l = Shared.layers
            val multi = l != null && l.items.size > 1
            vHandle?.visibility = if (running) View.GONE else View.VISIBLE
            vSwatch?.visibility = if ((idle && multi) || st == COLORWAIT) View.VISIBLE else View.GONE
            if (l != null && layerIdx < l.items.size) swatchBg?.setColor(l.items[layerIdx].color)
            vPlay?.visibility = if (running) View.GONE else View.VISIBLE
            vPlay?.text = if (idle) "▶" else "▶ চালু"
            vFrame?.visibility = if (idle) View.VISIBLE else View.GONE
            vPick?.visibility = if (idle) View.VISIBLE else View.GONE
            vClose?.visibility = if (idle) View.VISIBLE else View.GONE
            vPause?.visibility = if (running) View.VISIBLE else View.GONE
            vBoost?.visibility = if (running) View.VISIBLE else View.GONE
            vBoost?.text = "×$boost"
            vProg?.visibility = if (idle) View.GONE else View.VISIBLE
            vStop?.visibility = if (idle) View.GONE else View.VISIBLE

            // আঁকার সময় স্ক্রিন জাগিয়ে রাখে
            val lp = barLp
            val b = bar
            if (lp != null && b != null) {
                val want = st != IDLE
                val has = (lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
                if (want != has) {
                    lp.flags = if (want) lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    else lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                    wm.updateViewLayout(b, lp)
                }
            }
        }
    }

    private fun updateProg() {
        val l = Shared.layers ?: return
        if (state == IDLE) return
        if (state == COLORWAIT) {
            vProg?.text = "রঙ ${layerIdx + 1}/${l.items.size} — এই রঙ বেছে ▶ চাপুন"
            return
        }
        val total = curStrokes.size
        val pct = if (total > 0) idx * 100 / total else 0
        var remMs = 0.0
        if (total > 0 && cumMs.size == total + 1) remMs = (cumMs[total] - cumMs[min(idx, total)]) / boost
        val mins = ceil(remMs / 60000.0).toInt()
        val tag = if (state == PAUSED) "পজ • " else ""
        vProg?.text = "${tag}রঙ ${layerIdx + 1}/${l.items.size} • $pct% • ~$mins মি"
    }

    // ---------------- বাইরে থেকে ছবি বাছা ----------------
    private fun pickImage() {
        if (state != IDLE) return
        if (frame != null) hideFrame()
        safe {
            val i = Intent(this, PickActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        }
    }

    /** PickActivity বা অ্যাপ থেকে নতুন ছবি তৈরি হলে ডাকা হয় */
    fun onImageReady() {
        safe {
            layerIdx = 0
            ensureFrameDefaults()
            updateUi()
            toast("ছবি প্রস্তুত ✔ — ▣ ফ্রেম ঠিক করে ▶ চাপুন")
        }
    }

    // ---------------- ড্রয়িং ----------------
    private fun onPlay() {
        if (state == IDLE) startDrawing() else resume()
    }

    private fun startDrawing() {
        if (!ensureData()) {
            toast("আগে ছবি বাছুন")
            pickImage()
            return
        }
        ensureFrameDefaults()
        if (frame != null) hideFrame()          // ফ্রেম লুকিয়ে জায়গা সেভ
        layerIdx = 0
        fails = 0
        state = RUNNING
        updateUi()
        vProg?.text = "প্রস্তুত হচ্ছে…"
        drawPkg = fgPkg
        measureOrigin { safe { beginSession() } }
    }

    private fun beginSession() {
        if (state == IDLE) return
        val (w, hh) = screenSize()
        sw = w
        sh = hh
        val rl = (Shared.fx + Shared.offX).toFloat()
        val rt = (Shared.fy + Shared.offY).toFloat()
        scl = min(Shared.fw.toFloat() / Shared.gridW, Shared.fh.toFloat() / Shared.gridH)
        ox = rl + (Shared.fw - Shared.gridW * scl) / 2f
        oy = rt + (Shared.fh - Shared.gridH * scl) / 2f
        startLayer(0)
    }

    /** একটা রঙের স্তর: স্ট্রোক বানিয়ে (পেছনের থ্রেডে) আঁকা শুরু */
    private fun startLayer(i: Int) {
        val l = Shared.layers
        if (l == null || i >= l.items.size) {
            finishSession("ড্রয়িং শেষ ✔")
            return
        }
        layerIdx = i
        state = RUNNING
        ready = false
        curStrokes = emptyList()
        fails = 0
        layerToken++
        val token = layerToken
        updateUi()
        vProg?.text = "রঙ ${i + 1}/${l.items.size} • প্রস্তুত হচ্ছে…"
        val mask = l.items[i].mask
        val w = l.w
        val h = l.h
        val brushGrid = Settings.brushPx / scl
        val maxLen = max(20f, min(150f, 450f / scl))
        val mode = Settings.mode
        Thread {
            var res: List<FloatArray>? = null
            try {
                res = Tracer.strokes(mask, w, h, mode, brushGrid, maxLen)
            } catch (e: Throwable) {
            }
            val out: List<FloatArray> = res ?: emptyList()
            ui.post { safe { onStrokesReady(token, out) } }
        }.start()
    }

    private fun onStrokesReady(token: Int, st: List<FloatArray>) {
        if (token != layerToken || state == IDLE) return
        curStrokes = st
        idx = 0
        batchStart = 0
        ready = true
        val arr = DoubleArray(st.size + 1)
        for (k in st.indices) arr[k + 1] = arr[k] + Tracer.strokeMs(st[k], scl, Shared.speed, 1)
        cumMs = arr
        updateProg()
        if (st.isEmpty()) {
            layerDone()
        } else if (state == RUNNING) {
            ui.postDelayed({ safe { nextBatch() } }, 400)
        }
    }

    /** এক রঙ শেষ — পরের রঙ বেছে নিতে বলে পজ হয় */
    private fun layerDone() {
        val l = Shared.layers
        if (l != null && layerIdx + 1 < l.items.size) {
            layerIdx++
            state = COLORWAIT
            batchId++
            updateUi()
            updateProg()
            buzz()
            toast("পরের রঙ বেছে নিন, তারপর ▶ চাপুন")
        } else {
            finishSession("ড্রয়িং শেষ ✔")
        }
    }

    private fun pause(reason: String) {
        if (state != RUNNING) return
        state = PAUSED
        batchId++
        updateUi()
        updateProg()
        buzz()
        toast(reason)
    }

    private fun resume() {
        if (state == PAUSED) {
            state = RUNNING
            fails = 0
            idx = batchStart
            updateUi()
            updateProg()
            // আগের গেসচার শেষ হওয়ার সময় দিই
            if (ready) ui.postDelayed({ safe { nextBatch() } }, 1500)
        } else if (state == COLORWAIT) {
            startLayer(layerIdx)
        }
    }

    private fun finishSession(msg: String) {
        state = IDLE
        batchId++
        layerToken++
        ready = false
        curStrokes = emptyList()
        layerIdx = 0
        ui.removeCallbacksAndMessages(null)
        updateUi()
        toast(msg)
    }

    fun stopSession() {
        if (state == IDLE) return
        finishSession("থামানো হয়েছে")
    }

    // গেসচার বাতিল হলে বা সাড়া না এলে একই ব্যাচ আবার পাঠায় (ধীরে ও নিরাপদে)
    private fun retryBatch() {
        if (state != RUNNING) return
        fails++
        batchId++
        if (fails > 40) {
            pause("গেসচার বারবার বাতিল হচ্ছে — পজ করা হলো")
        } else {
            idx = batchStart
            ui.postDelayed({ safe { nextBatch() } }, 600)
        }
    }

    private fun nextBatch() {
        if (state != RUNNING || !ready) return
        val list = curStrokes
        val total = list.size
        if (idx >= total) {
            layerDone()
            return
        }
        updateProg()
        batchStart = idx
        batchId++
        val myId = batchId
        try {
            val maxS = min(GestureDescription.getMaxStrokeCount(), 6)
            val maxDur = min(GestureDescription.getMaxGestureDuration(), 3000L)
            val msPerPx = Tracer.msPerPx(Shared.speed, boost)
            val minDur = Tracer.minDur(boost)
            val b = GestureDescription.Builder()
            var t = 0L
            var n = 0
            while (idx < total && n < maxS) {
                val pts = list[idx]
                val cnt = pts.size / 2
                val p = Path()
                var len = 0f
                var px = 0f
                var py = 0f
                for (k in 0 until cnt) {
                    val x = (ox + pts[2 * k] * scl).coerceIn(0f, sw - 1f)
                    val y = (oy + pts[2 * k + 1] * scl).coerceIn(0f, sh - 1f)
                    if (k == 0) p.moveTo(x, y) else { p.lineTo(x, y); len += hypot(x - px, y - py) }
                    px = x
                    py = y
                }
                if (len < 1f) {
                    p.lineTo(if (px < sw - 2f) px + 1f else px - 1f, py)
                    len = 1f
                }
                val d = max(minDur, (len * msPerPx).toLong()).coerceAtMost(maxDur)
                if (n > 0 && t + d > maxDur) break
                b.addStroke(GestureDescription.StrokeDescription(p, t, d))
                t += d + 10
                n++
                idx++
            }
            val pause0 = max(10L, 40L / boost)
            val ok = dispatchGesture(b.build(), object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    safe {
                        if (state == RUNNING && myId == batchId) {
                            fails = 0
                            ui.postDelayed({ safe { nextBatch() } }, pause0)
                        }
                    }
                }

                override fun onCancelled(g: GestureDescription?) {
                    safe {
                        if (state == RUNNING && myId == batchId) retryBatch()
                    }
                }
            }, null)
            if (!ok) {
                retryBatch()
            } else {
                // সাড়া না এলে (আটকে গেলে) নিজে থেকে আবার চেষ্টা
                ui.postDelayed({
                    safe {
                        if (state == RUNNING && myId == batchId) retryBatch()
                    }
                }, t + 5000L)
            }
        } catch (e: Throwable) {
            retryBatch()
        }
    }
}

/**
 * পুরো স্ক্রিনজোড়া স্বচ্ছ স্তর। এর ভেতরে শুধু ফ্রেমের আয়তক্ষেত্র আঁকা হয়।
 * টেনে সরানো ও কোণা ধরে ছোট-বড় করার সময় উইন্ডো নিজে বদলায় না — তাই ক্র্যাশ হয় না।
 */
class FrameView(ctx: Context, private val onEnd: () -> Unit) : View(ctx) {
    private val dens = ctx.resources.displayMetrics.density
    private val hs = 64f * dens
    private val hv = 40f * dens
    private val minW = 80f * dens
    private val fill = Paint().apply { color = 0x1A00AAFF }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00AAFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 3f * dens
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }
    private val hp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00AAFF.toInt() }
    private val bp = Paint().apply { alpha = 110 }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00AAFF.toInt()
        textSize = 13f * dens
    }
    private var rl = 0f
    private var rt = 0f
    private var rw = 0f
    private var rh = 0f
    private var mode = 0
    private var lx = 0f
    private var ly = 0f

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        rl = Shared.fx.toFloat()
        rt = Shared.fy.toFloat()
        rw = Shared.fw.toFloat()
        rh = Shared.fh.toFloat()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        try {
            clampRect()
            push()
        } catch (e: Throwable) {
        }
    }

    private fun aspect(): Float = Shared.gridH.toFloat() / max(1, Shared.gridW)

    private fun clampRect() {
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        val asp = aspect()
        val maxW = min(vw, vh / asp)
        val w0 = rw.coerceIn(min(minW, maxW), maxW)
        rw = w0
        rh = w0 * asp
        rl = rl.coerceIn(0f, max(0f, vw - rw))
        rt = rt.coerceIn(0f, max(0f, vh - rh))
    }

    private fun push() {
        Shared.fx = rl.toInt()
        Shared.fy = rt.toInt()
        Shared.fw = rw.toInt()
        Shared.fh = rh.toInt()
    }

    override fun onDraw(canvas: Canvas) {
        try {
            val r = rl + rw
            val b = rt + rh
            canvas.drawRect(rl, rt, r, b, fill)
            val pv = Shared.overlayPreview
            if (pv != null && !pv.isRecycled) canvas.drawBitmap(pv, null, RectF(rl, rt, r, b), bp)
            canvas.drawRect(rl + 2f, rt + 2f, r - 2f, b - 2f, border)
            val tri = Path()
            tri.moveTo(r, b - hv)
            tri.lineTo(r, b)
            tri.lineTo(r - hv, b)
            tri.close()
            canvas.drawPath(tri, hp)
            canvas.drawText("টেনে বসান, কোণা ধরে ছোট-বড় করুন, তারপর ✔ চাপুন", 16f * dens, height - 90f * dens, txt)
        } catch (e: Throwable) {
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        try {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.x
                    ly = e.y
                    val r = rl + rw
                    val b = rt + rh
                    if (e.x > r - hs && e.y > b - hs && e.x < r + hs && e.y < b + hs) {
                        mode = 2
                    } else if (e.x >= rl && e.x <= r && e.y >= rt && e.y <= b) {
                        mode = 1
                    } else {
                        mode = 0
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - lx
                    val dy = e.y - ly
                    lx = e.x
                    ly = e.y
                    if (mode == 1) {
                        rl += dx
                        rt += dy
                    } else if (mode == 2) {
                        rw += (dx + dy / aspect()) / 2f
                    }
                    if (mode != 0) {
                        clampRect()
                        push()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (mode != 0) onEnd()
                    mode = 0
                }
            }
        } catch (ex: Throwable) {
        }
        return true
    }
}
