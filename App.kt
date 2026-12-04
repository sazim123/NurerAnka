package com.nur.inkdraw

import android.app.Application
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/** ক্র্যাশ হলে কারণটা ফাইলে লিখে রাখে, যাতে পরের বার অ্যাপ খুললে দেখা যায় */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                try {
                    val sw = StringWriter()
                    e.printStackTrace(PrintWriter(sw))
                    File(filesDir, "crash.txt").writeText(sw.toString().take(3000))
                } catch (x: Throwable) {
                }
                if (prev != null) prev.uncaughtException(t, e)
            }
        } catch (e: Throwable) {
        }
    }
}
