package com.nur.inkdraw

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * ভাসমান বারের ‘ছবি’ বাটন থেকে খোলে: অ্যাপের ভেতরে না ঢুকে সরাসরি গ্যালারি থেকে ছবি বাছা যায়।
 * ছবি প্রসেস হয়ে গেলে নিজে বন্ধ হয়ে আগের অ্যাপে ফিরে যায়।
 */
class PickActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 7)
        } catch (e: Throwable) {
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == 7 && resultCode == RESULT_OK && uri != null) {
            try {
                Toast.makeText(this, "ছবি প্রসেস হচ্ছে…", Toast.LENGTH_LONG).show()
            } catch (e: Throwable) {
            }
            val ctx = applicationContext
            Thread {
                var ok = false
                try {
                    ok = Pipeline.quick(ctx, uri)
                } catch (e: Throwable) {
                }
                runOnUiThread {
                    try {
                        if (ok) {
                            DrawService.instance?.onImageReady()
                        } else {
                            Toast.makeText(this, "ছবি প্রসেস করা যায়নি", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Throwable) {
                    }
                    finish()
                }
            }.start()
        } else {
            finish()
        }
    }
}
