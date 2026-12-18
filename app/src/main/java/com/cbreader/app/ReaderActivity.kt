package com.cbreader.app

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

class ReaderActivity : Activity() {
    private lateinit var pages: PageCurlView
    private lateinit var bars: View
    private lateinit var seek: SeekBar
    private lateinit var counter: TextView
    private var count = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reader)
        val uri = intent.data ?: return finish()
        val key = uri.toString()
        val prefs = prefs(this)
        prefs.edit().putLong("last:$key", System.currentTimeMillis()).apply()

        pages = findViewById(R.id.pages)
        bars = findViewById(R.id.bars)
        seek = findViewById(R.id.seek)
        counter = findViewById(R.id.counter)
        findViewById<TextView>(R.id.title).text = displayName(this, uri)
        findViewById<View>(R.id.back).setOnClickListener { finish() }

        val modeButton = findViewById<Button>(R.id.mode)
        val labels = mapOf(PageCurlView.Mode.AUTO to "Auto", PageCurlView.Mode.SINGLE to "1 page", PageCurlView.Mode.DOUBLE to "2 pages")
        pages.mode = PageCurlView.Mode.valueOf(prefs.getString("mode", "AUTO")!!)
        modeButton.text = labels[pages.mode]
        modeButton.setOnClickListener {
            val next = PageCurlView.Mode.entries[(pages.mode.ordinal + 1) % 3]
            pages.mode = next
            modeButton.text = labels[next]
            prefs.edit().putString("mode", next.name).apply()
        }

        pages.onCenterTap = { setUiVisible(bars.visibility != View.VISIBLE) }
        pages.onPageChanged = { p ->
            seek.progress = p
            counter.text = "${p + 1} / $count"
            prefs.edit().putInt("page:$key", p).apply()
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) counter.text = "${p + 1} / $count" }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) = pages.goTo(s.progress)
        })
        setUiVisible(false)

        thread {
            val src = runCatching { openPageSource(this, uri) }
            runOnUiThread {
                val s = src.getOrNull()
                when {
                    isDestroyed -> s?.close()
                    s == null || s.count == 0 -> {
                        s?.close()
                        Toast.makeText(this, if (s == null) "Can't open this file" else "No pages found in this file", Toast.LENGTH_LONG).show()
                        finish()
                    }
                    else -> {
                        count = s.count
                        seek.max = count - 1
                        prefs.edit().putInt("count:$key", count).apply()
                        findViewById<View>(R.id.spinner).visibility = View.GONE
                        pages.setSource(s, prefs.getInt("page:$key", 0))
                    }
                }
            }
        }
    }

    private fun setUiVisible(visible: Boolean) {
        bars.visibility = if (visible) View.VISIBLE else View.GONE
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (visible) show(WindowInsets.Type.systemBars()) else hide(WindowInsets.Type.systemBars())
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::pages.isInitialized) pages.release()
    }
}
