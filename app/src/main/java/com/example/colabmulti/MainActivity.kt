package com.example.colabmulti

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlin.math.max

class Win(var collapsed: Boolean = false, var fullH: Int = 0, val web: WebView)

class MainActivity : AppCompatActivity() {

    companion object {
        const val COUNT = 8                       // number of account windows
        const val HOME = "https://colab.research.google.com"
        // Desktop Chrome user agent: gives the desktop Colab site and lets Google sign-in load.
        const val UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }

    private lateinit var desk: FrameLayout
    private val wins = mutableListOf<FrameLayout>()
    private val popups = mutableMapOf<WebView, View>()
    private var profilesOk = false
    private var activeWebView: WebView? = null
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    private val filePicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        pendingFileCallback?.onReceiveValue(uris.map { it }.toTypedArray())
        pendingFileCallback = null
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val notifPerm = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { startKeepAlive() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        profilesOk = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        if (!profilesOk) {
            Toast.makeText(
                this,
                "WebView पुराना है, अकाउंट अलग-अलग नहीं रहेंगे। Android System WebView अपडेट करो।",
                Toast.LENGTH_LONG
            ).show()
        }

        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF202124.toInt())
        }
        desk = FrameLayout(this)
        rootCol.addView(desk, LinearLayout.LayoutParams(MATCH, 0, 1f))
        rootCol.addView(buildToolbar(), LinearLayout.LayoutParams(MATCH, dp(44)))
        setContentView(rootCol)

        for (i in 1..COUNT) {
            val wv = makeWebView("acc$i")
            val box = buildWindow("Account $i", wv, false)
            desk.addView(box, FrameLayout.LayoutParams(dp(300), dp(300)))
            wins.add(box)
            // load one by one so the phone is not hit by 8 pages at the same moment
            desk.postDelayed({ wv.loadUrl(HOME) }, (i - 1) * 1500L)
        }
        desk.post { tile() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val popup = popups.keys.lastOrNull()
                when {
                    popup != null -> closePopup(popup)
                    activeWebView?.canGoBack() == true -> activeWebView?.goBack()
                    else -> {
                        isEnabled = false
                        finish()
                    }
                }
            }
        })

        askBatteryExemption()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS) else startKeepAlive()
    }

    private fun startKeepAlive() {
        ContextCompat.startForegroundService(this, Intent(this, KeepAliveService::class.java))
    }

    private fun askBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName"))
                )
            } catch (_: Exception) { }
        }
    }

    // ---------- WebView (one isolated profile per account) ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun makeWebView(profile: String): WebView {
        val wv = WebView(this)
        if (profilesOk) {
            ProfileStore.getInstance().getOrCreateProfile(profile)
            WebViewCompat.setProfile(wv, profile)     // must be called before anything else
            ProfileStore.getInstance().getProfile(profile)
                ?.cookieManager?.setAcceptThirdPartyCookies(wv, true)
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(true)           // Drive "connect" opens a popup window
            javaScriptCanOpenWindowsAutomatically = true
            userAgentString = UA
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
        }
        wv.webViewClient = WebViewClient()
        wv.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                return try {
                    filePicker.launch("*/*")
                    true
                } catch (_: Exception) {
                    pendingFileCallback = null
                    filePathCallback.onReceiveValue(null)
                    false
                }
            }

            override fun onCreateWindow(
                view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message
            ): Boolean {
                val popup = makeWebView(profile)      // same profile = same account
                openPopup(popup)
                (resultMsg.obj as WebView.WebViewTransport).webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                desk.post { closePopup(window) }
            }
        }
        return wv
    }

    // ---------- floating window ----------
    @SuppressLint("ClickableViewAccessibility")
    private fun buildWindow(name: String, wv: WebView, popup: Boolean): FrameLayout {
        val box = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            elevation = dp(4).toFloat()
        }
        box.tag = Win(web = wv)

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF3C4043.toInt())
        }
        bar.addView(
            TextView(this).apply {
                text = name
                setTextColor(Color.WHITE)
                maxLines = 1
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, MATCH, 1f)
        )
        fun btn(label: String, f: () -> Unit) {
            bar.addView(
                TextView(this).apply {
                    text = label
                    textSize = 18f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setOnClickListener { f() }
                },
                LinearLayout.LayoutParams(dp(44), MATCH)
            )
        }
        btn("⟳") { wv.reload() }
        if (popup) btn("×") { closePopup(wv) } else btn("–") { toggleCollapse(box) }
        bar.setOnTouchListener(dragListener(box))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(bar, LinearLayout.LayoutParams(MATCH, dp(40)))
        col.addView(wv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        box.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        val handle = TextView(this).apply {
            text = "◢"
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setBackgroundColor(0x66000000)
        }
        handle.setOnTouchListener(resizeListener(box))
        box.addView(handle, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM or Gravity.END))

        wv.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                activeWebView = wv
                if (desk.getChildAt(desk.childCount - 1) !== box) box.post { box.bringToFront() }
            }
            false
        }
        return box
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun dragListener(box: View) = object : View.OnTouchListener {
        var dx = 0f
        var dy = 0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    box.bringToFront()
                    dx = box.x - e.rawX
                    dy = box.y - e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    box.x = e.rawX + dx
                    box.y = e.rawY + dy
                }
            }
            return true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun resizeListener(box: View) = object : View.OnTouchListener {
        var w0 = 0
        var h0 = 0
        var x0 = 0f
        var y0 = 0f
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    box.bringToFront()
                    w0 = box.width; h0 = box.height
                    x0 = e.rawX; y0 = e.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    val lp = box.layoutParams
                    lp.width = max(dp(160), (w0 + e.rawX - x0).toInt())
                    lp.height = max(dp(120), (h0 + e.rawY - y0).toInt())
                    (box.tag as Win).apply { fullH = lp.height; collapsed = false }
                    box.layoutParams = lp
                }
            }
            return true
        }
    }

    private fun toggleCollapse(box: View) {
        val w = box.tag as Win
        val lp = box.layoutParams
        if (!w.collapsed) { w.fullH = lp.height; lp.height = dp(40) } else lp.height = w.fullH
        w.collapsed = !w.collapsed
        box.layoutParams = lp
    }

    // ---------- popups (Google sign-in, Drive connect) ----------
    private fun openPopup(wv: WebView) {
        val box = buildWindow("Google – sign in / connect", wv, true)
        val w = (desk.width * 0.94f).toInt()
        val h = (desk.height * 0.8f).toInt()
        desk.addView(box, FrameLayout.LayoutParams(w, h))
        box.x = (desk.width - w) / 2f
        box.y = desk.height * 0.05f
        (box.tag as Win).fullH = h
        popups[wv] = box
    }

    private fun closePopup(wv: WebView) {
        val box = popups.remove(wv) ?: return
        desk.removeView(box)
        wv.destroy()
    }

    // ---------- layout helpers ----------
    private fun buildToolbar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF303134.toInt())
        }
        fun add(label: String, f: () -> Unit) {
            bar.addView(
                TextView(this).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setOnClickListener { f() }
                },
                LinearLayout.LayoutParams(0, MATCH, 1f)
            )
        }
        add("Tile") { tile() }
        add("Chrome") { openInBrowser() }
        for (i in 1..COUNT) add("$i") { maximize(wins[i - 1]) }
        return bar
    }

    // Google blocks OAuth sign-in inside embedded WebViews. Opening Colab in the
    // system browser is the supported fallback; browser cookies are not shared back
    // into these isolated app profiles.
    private fun openInBrowser() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(HOME)))
        } catch (_: Exception) {
            Toast.makeText(this, "कोई supported browser नहीं मिला।", Toast.LENGTH_LONG).show()
        }
    }

    private fun tile() {
        val n = wins.size
        val cols = if (desk.width > desk.height) 4 else 2
        val rows = (n + cols - 1) / cols
        val w = desk.width / cols
        val h = desk.height / rows
        wins.forEachIndexed { i, box ->
            val lp = box.layoutParams
            lp.width = w; lp.height = h
            box.layoutParams = lp
            box.x = (i % cols) * w.toFloat()
            box.y = (i / cols) * h.toFloat()
            (box.tag as Win).apply { collapsed = false; fullH = h }
        }
    }

    private fun maximize(box: FrameLayout) {
        val lp = box.layoutParams
        lp.width = desk.width; lp.height = desk.height
        box.layoutParams = lp
        box.x = 0f; box.y = 0f
        (box.tag as Win).apply { collapsed = false; fullH = desk.height }
        box.bringToFront()
    }

    override fun onDestroy() {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        stopService(Intent(this, KeepAliveService::class.java))
        super.onDestroy()
    }
}
