package com.kandel.browser

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class BrowserActivity : Activity() {

    private class Tab(val web: WebView) {
        var title: String = ""
        var desktop: Boolean = false
    }

    private val tabs = ArrayList<Tab>()
    private var current = -1

    private lateinit var prefs: SharedPreferences
    private lateinit var root: LinearLayout
    private lateinit var address: EditText
    private lateinit var progress: ProgressBar
    private lateinit var content: FrameLayout
    private lateinit var tabsButton: TextView
    private lateinit var backButton: TextView
    private lateinit var forwardButton: TextView

    private var night = false
    private var cBg = 0
    private var cBar = 0
    private var cField = 0
    private var cFg = 0
    private var cMuted = 0
    private var cAccent = 0

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("kandel", MODE_PRIVATE)
        night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        pickColors()
        buildUi()
        styleSystemBars()

        val opened = viewedUrl(intent)
        if (opened != null) {
            newTab(opened)
        } else if (!restoreSession()) {
            newTab(home())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val opened = viewedUrl(intent)
        if (opened != null) newTab(opened)
    }

    override fun onPause() {
        saveSession()
        tabs.getOrNull(current)?.web?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        tabs.getOrNull(current)?.web?.onResume()
    }

    override fun onDestroy() {
        for (tab in tabs) {
            content.removeView(tab.web)
            tab.web.destroy()
        }
        tabs.clear()
        super.onDestroy()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (customView != null) {
            hideCustomView()
            return
        }
        val tab = tabs.getOrNull(current)
        if (tab != null && tab.web.canGoBack()) {
            tab.web.goBack()
        } else if (tabs.size > 1) {
            closeTab(current)
        } else {
            super.onBackPressed()
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            fileCallback?.onReceiveValue(
                WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            )
            fileCallback = null
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    private fun viewedUrl(source: Intent?): String? {
        if (source == null || source.action != Intent.ACTION_VIEW) return null
        val value = source.data?.toString() ?: return null
        return if (Urls.isWebUrl(value)) value else null
    }

    // ---------------------------------------------------------------- settings

    private fun serverUrl(): String {
        val saved = prefs.getString("server", null)?.trim().orEmpty()
        val base = if (saved.isNotEmpty()) saved else BuildConfig.DEFAULT_SERVER_URL
        return base.trimEnd('/')
    }

    private fun engine(): String = prefs.getString("engine", "kandel") ?: "kandel"

    private fun home(): String = serverUrl() + "/"

    // ---------------------------------------------------------------- UI

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun pickColors() {
        cBg = if (night) 0xFF12151C.toInt() else 0xFFFFFFFF.toInt()
        cBar = if (night) 0xFF1A1E28.toInt() else 0xFFF6F8FC.toInt()
        cField = if (night) 0xFF262B38.toInt() else 0xFFE8ECF4.toInt()
        cFg = if (night) 0xFFE8EBF2.toInt() else 0xFF1D2330.toInt()
        cMuted = if (night) 0xFF9AA3B8.toInt() else 0xFF6B7385.toInt()
        cAccent = if (night) 0xFF7EA2FF.toInt() else 0xFF2B59D9.toInt()
    }

    private fun rounded(color: Int, radius: Float): GradientDrawable {
        val shape = GradientDrawable()
        shape.setColor(color)
        shape.cornerRadius = radius
        return shape
    }

    private fun barButton(label: String, description: String, onClick: () -> Unit): TextView {
        val button = TextView(this)
        button.text = label
        button.contentDescription = description
        button.textSize = 22f
        button.setTextColor(cFg)
        button.gravity = Gravity.CENTER
        button.isClickable = true
        val value = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
        if (value.resourceId != 0) button.setBackgroundResource(value.resourceId)
        button.setOnClickListener { onClick() }
        return button
    }

    private fun buildUi() {
        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(cBg)

        // Address bar
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.layoutDirection = View.LAYOUT_DIRECTION_LTR
        top.setBackgroundColor(cBar)
        top.setPadding(dp(10), dp(8), dp(10), dp(8))

        address = EditText(this)
        address.setSingleLine(true)
        address.hint = "ابحث أو اكتب عنوان"
        address.textSize = 15f
        address.setTextColor(cFg)
        address.setHintTextColor(cMuted)
        address.background = rounded(cField, dp(22).toFloat())
        address.setPadding(dp(16), dp(10), dp(16), dp(10))
        address.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.setSelectAllOnFocus(true)
        address.textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        address.setOnEditorActionListener { _, actionId, event ->
            val enter = event != null &&
                event.keyCode == KeyEvent.KEYCODE_ENTER &&
                event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || enter) {
                go(address.text.toString())
                true
            } else {
                false
            }
        }
        top.addView(
            address,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(
            top,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Loading bar
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.progressTintList = ColorStateList.valueOf(cAccent)
        progress.visibility = View.GONE
        root.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
        )

        // Page area
        content = FrameLayout(this)
        root.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        // Bottom bar
        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.layoutDirection = View.LAYOUT_DIRECTION_LTR
        bottom.gravity = Gravity.CENTER_VERTICAL
        bottom.setBackgroundColor(cBar)

        backButton = barButton("←", "رجوع") { tabs.getOrNull(current)?.web?.let { if (it.canGoBack()) it.goBack() } }
        forwardButton = barButton("→", "للأمام") { tabs.getOrNull(current)?.web?.let { if (it.canGoForward()) it.goForward() } }
        val homeButton = barButton("⌂", "الرئيسية") { tabs.getOrNull(current)?.web?.loadUrl(home()) }
        val reloadButton = barButton("↻", "تحديث") { tabs.getOrNull(current)?.web?.reload() }
        tabsButton = barButton("1", "التبويبات") { showTabs() }
        tabsButton.textSize = 16f
        val menuButton = barButton("⋮", "القائمة") { showMenu() }

        for (button in listOf(backButton, forwardButton, homeButton, reloadButton, tabsButton, menuButton)) {
            bottom.addView(button, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        root.addView(
            bottom,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        // Android 15+ draws apps edge to edge: keep the bars clear of the system bars and the keyboard
        root.setOnApplyWindowInsetsListener { view, insets ->
            val left: Int
            val topInset: Int
            val right: Int
            val bottomInset: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val keyboard = insets.getInsets(WindowInsets.Type.ime())
                left = bars.left
                topInset = bars.top
                right = bars.right
                bottomInset = maxOf(bars.bottom, keyboard.bottom)
            } else {
                left = insets.systemWindowInsetLeft
                topInset = insets.systemWindowInsetTop
                right = insets.systemWindowInsetRight
                bottomInset = insets.systemWindowInsetBottom
            }
            view.setPadding(left, topInset, right, bottomInset)
            insets
        }

        setContentView(root)
    }

    @Suppress("DEPRECATION")
    private fun styleSystemBars() {
        window.statusBarColor = cBar
        window.navigationBarColor = cBar
        if (Build.VERSION.SDK_INT >= 30) {
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (night) 0 else mask, mask)
        } else if (!night) {
            window.decorView.systemUiVisibility =
                window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    // ---------------------------------------------------------------- tabs

    private fun isCurrent(view: WebView?): Boolean =
        current in tabs.indices && tabs[current].web === view

    private fun newTab(url: String?, select: Boolean = true): Tab {
        val tab = Tab(createWebView())
        tabs.add(tab)
        if (select) switchTo(tabs.size - 1)
        if (url != null) tab.web.loadUrl(url)
        updateTabsButton()
        return tab
    }

    private fun switchTo(index: Int) {
        if (index !in tabs.indices) return
        if (current in tabs.indices) tabs[current].web.onPause()
        current = index
        val web = tabs[index].web
        content.removeAllViews()
        content.addView(
            web,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        web.onResume()
        progress.visibility = View.GONE
        address.setText(web.url ?: "")
        updateNavButtons()
    }

    private fun closeTab(index: Int) {
        if (index !in tabs.indices) return
        if (tabs.size == 1) {
            tabs[0].web.loadUrl(home())
            return
        }
        val tab = tabs.removeAt(index)
        content.removeView(tab.web)
        tab.web.destroy()
        current = -1
        switchTo(if (index >= tabs.size) tabs.size - 1 else index)
        updateTabsButton()
    }

    private fun updateTabsButton() {
        tabsButton.text = tabs.size.toString()
    }

    private fun updateNavButtons() {
        val web = tabs.getOrNull(current)?.web ?: return
        backButton.alpha = if (web.canGoBack()) 1f else 0.35f
        forwardButton.alpha = if (web.canGoForward()) 1f else 0.35f
    }

    private fun showTabs() {
        val names = ArrayList<String>()
        for ((index, tab) in tabs.withIndex()) {
            val label = tab.title.ifEmpty { tab.web.url ?: "تبويب جديد" }
            names.add((if (index == current) "● " else "○ ") + label.take(48))
        }
        names.add("＋ تبويب جديد")
        AlertDialog.Builder(this)
            .setTitle("التبويبات")
            .setItems(names.toTypedArray()) { _, which ->
                if (which < tabs.size) switchTo(which) else newTab(home())
            }
            .show()
    }

    private fun go(input: String) {
        val web = tabs.getOrNull(current)?.web ?: return
        web.loadUrl(Urls.resolve(input, engine(), serverUrl()))
        address.clearFocus()
        val keyboard = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        keyboard.hideSoftInputFromWindow(address.windowToken, 0)
    }

    // ---------------------------------------------------------------- web view

    private fun createWebView(): WebView {
        val web = WebView(this)
        web.setBackgroundColor(cBg)

        val settings = web.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

        CookieManager.getInstance().setAcceptCookie(true)

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (Urls.isWebUrl(url) || url.startsWith("about:") || url.startsWith("blob:")) return false
                // mailto:, tel:, intent:, app links ... only when the person tapped something
                if (request.hasGesture()) openExternal(url)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (isCurrent(view)) {
                    if (!address.hasFocus()) address.setText(url ?: "")
                    progress.progress = 5
                    progress.visibility = View.VISIBLE
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (isCurrent(view)) {
                    if (!address.hasFocus()) address.setText(url ?: "")
                    progress.visibility = View.GONE
                    updateNavButtons()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    showError(view, request.url.toString(), error.description.toString())
                }
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (isCurrent(view)) {
                    progress.progress = newProgress
                    progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
                }
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                tabs.firstOrNull { it.web === view }?.title = title ?: ""
            }

            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                        startActivityForResult(params.createIntent(), REQ_FILE)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                view.setBackgroundColor(Color.BLACK)
                (window.decorView as ViewGroup).addView(
                    view,
                    ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
                setFullscreen(true)
            }

            override fun onHideCustomView() {
                hideCustomView()
            }
        }

        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }

        return web
    }

    private fun hideCustomView() {
        val view = customView ?: return
        (window.decorView as ViewGroup).removeView(view)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        setFullscreen(false)
    }

    @Suppress("DEPRECATION")
    private fun setFullscreen(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 30) {
            val controller = window.insetsController ?: return
            if (on) {
                controller.hide(WindowInsets.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                controller.show(WindowInsets.Type.systemBars())
            }
        } else {
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    private fun openExternal(url: String) {
        try {
            val intent = if (url.startsWith("intent:")) {
                Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            // A web page must not be able to aim at one specific component of an app
            intent.addCategory(Intent.CATEGORY_BROWSABLE)
            intent.component = null
            intent.selector = null
            startActivity(intent)
        } catch (e: Exception) {
            toast("تعذر فتح الرابط")
        }
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;")

    private fun hex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    private fun showError(view: WebView, url: String, reason: String) {
        val hint = if (url.startsWith(serverUrl())) {
            "Kandel مش شغال. شغّله على Termux:<br><code>./scripts/kandel.sh start</code>"
        } else {
            "اتأكد من الاتصال بالإنترنت."
        }
        val html = "<html dir='rtl'><head><meta charset='utf-8'>" +
            "<meta name='viewport' content='width=device-width,initial-scale=1'>" +
            "<style>body{font-family:sans-serif;padding:24px;line-height:1.7;background:" + hex(cBg) +
            ";color:" + hex(cFg) + "}a{color:" + hex(cAccent) + "}code{direction:ltr;display:inline-block}</style>" +
            "</head><body><h2>تعذر فتح الصفحة</h2><p>" + escapeHtml(reason) + "</p><p>" + hint +
            "</p><p><a href='" + escapeHtml(url) + "'>إعادة المحاولة</a></p></body></html>"
        view.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
    }

    private fun startDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            toast("اسمح بالتخزين وجرّب التحميل تاني")
            return
        }
        try {
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url))
            if (!mimeType.isNullOrEmpty()) request.setMimeType(mimeType)
            if (!userAgent.isNullOrEmpty()) request.addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            toast("بدأ التحميل: $name")
        } catch (e: Exception) {
            toast("تعذر بدء التحميل")
        }
    }

    // ---------------------------------------------------------------- menu

    private fun showMenu() {
        val tab = tabs.getOrNull(current) ?: return
        val items = arrayOf(
            "تبويب جديد",
            "إغلاق هذا التبويب",
            "مشاركة الرابط",
            "نسخ الرابط",
            if (tab.desktop) "نسخة الموبايل" else "نسخة سطح المكتب",
            "إضافة هذا الموقع إلى Kandel",
            "بدء الزحف في Kandel",
            "الإعدادات"
        )
        AlertDialog.Builder(this)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> newTab(home())
                    1 -> closeTab(current)
                    2 -> shareUrl(tab)
                    3 -> copyUrl(tab)
                    4 -> toggleDesktop(tab)
                    5 -> addSiteToKandel(tab)
                    6 -> startCrawl()
                    7 -> showSettings()
                    else -> {}
                }
            }
            .show()
    }

    private fun shareUrl(tab: Tab) {
        val url = tab.web.url ?: return
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_TEXT, url)
        startActivity(Intent.createChooser(send, "مشاركة الرابط"))
    }

    private fun copyUrl(tab: Tab) {
        val url = tab.web.url ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("url", url))
        toast("تم نسخ الرابط")
    }

    private fun toggleDesktop(tab: Tab) {
        tab.desktop = !tab.desktop
        val settings = tab.web.settings
        if (tab.desktop) {
            settings.userAgentString = settings.userAgentString
                .replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)")
                .replace(" Mobile", "")
        } else {
            settings.userAgentString = null
        }
        tab.web.reload()
    }

    private fun showSettings() {
        val items = arrayOf("عنوان خادم Kandel", "محرك البحث الافتراضي")
        AlertDialog.Builder(this)
            .setTitle("الإعدادات")
            .setItems(items) { _, which ->
                if (which == 0) editServer() else chooseEngine()
            }
            .show()
    }

    private fun editServer() {
        val input = EditText(this)
        input.setText(serverUrl())
        input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        input.layoutDirection = View.LAYOUT_DIRECTION_LTR
        input.setPadding(dp(20), dp(14), dp(20), dp(14))
        AlertDialog.Builder(this)
            .setTitle("عنوان Kandel")
            .setMessage("مثال: http://127.0.0.1:3180")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                val value = input.text.toString().trim().trimEnd('/')
                if (Urls.isWebUrl(value)) {
                    prefs.edit().putString("server", value).apply()
                    toast("تم الحفظ")
                } else {
                    toast("العنوان لازم يبدأ بـ http:// أو https://")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun chooseEngine() {
        val names = arrayOf("Kandel", "DuckDuckGo", "Google")
        val keys = arrayOf("kandel", "duck", "google")
        AlertDialog.Builder(this)
            .setTitle("محرك البحث")
            .setSingleChoiceItems(names, keys.indexOf(engine())) { dialog, which ->
                prefs.edit().putString("engine", keys[which]).apply()
                dialog.dismiss()
            }
            .show()
    }

    // ---------------------------------------------------------------- Kandel server

    private fun kandelPost(path: String, body: JSONObject, done: (String) -> Unit) {
        thread {
            val reply = try {
                val connection = URL(serverUrl() + path).openConnection() as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 5000
                connection.readTimeout = 10000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
                connection.disconnect()
                text
            } catch (e: Exception) {
                ""
            }
            runOnUiThread { done(reply) }
        }
    }

    private fun addSiteToKandel(tab: Tab) {
        val url = tab.web.url
        if (url == null || !Urls.isWebUrl(url)) {
            toast("افتح صفحة موقع الأول")
            return
        }
        kandelPost("/api/v1/seeds", JSONObject().put("url", url)) { reply ->
            try {
                val seed = JSONObject(reply).getJSONArray("seeds").getJSONObject(0)
                toast(
                    if (seed.optBoolean("queued")) "تمت الإضافة. ابدأ الزحف من القائمة"
                    else "الموقع مضاف قبل كده"
                )
            } catch (e: Exception) {
                toast("تعذر الاتصال بـ Kandel")
            }
        }
    }

    private fun startCrawl() {
        kandelPost("/api/v1/discovery/start", JSONObject()) { reply ->
            try {
                val started = JSONObject(reply).optBoolean("started")
                toast(if (started) "بدأ الزحف" else "الزحف شغال بالفعل")
            } catch (e: Exception) {
                toast("تعذر الاتصال بـ Kandel")
            }
        }
    }

    // ---------------------------------------------------------------- session

    private fun saveSession() {
        val urls = JSONArray()
        for (tab in tabs) {
            val url = tab.web.url
            if (url != null && Urls.isWebUrl(url)) urls.put(url)
        }
        prefs.edit()
            .putString("session", urls.toString())
            .putInt("sessionIndex", if (current < 0) 0 else current)
            .apply()
    }

    private fun restoreSession(): Boolean {
        return try {
            val urls = JSONArray(prefs.getString("session", "[]") ?: "[]")
            if (urls.length() == 0) {
                false
            } else {
                for (i in 0 until urls.length()) newTab(urls.getString(i), select = false)
                switchTo(prefs.getInt("sessionIndex", 0).coerceIn(0, tabs.size - 1))
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private const val REQ_FILE = 1001
        private const val REQ_STORAGE = 1002
    }
}
