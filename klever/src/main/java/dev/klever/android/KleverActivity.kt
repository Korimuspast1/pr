package dev.klever.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import android.webkit.JavascriptInterface
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Клевер для телефона: оболочка на HTML/CSS/JS из настольной версии плюс
 * системный WebView для сайтов. Оболочка занимает весь экран, активная
 * вкладка рисуется поверх неё в области, которую сообщает layout().
 */
class KleverActivity : Activity() {

    companion object {
        private const val TAG = "Klever"
        private const val REQUEST_WALLPAPER = 31
        private const val REQUEST_FILES = 32
        private const val SAVE_DELAY = 650L
        private const val SLEEP_PERIOD = 15_000L
        private val COMMANDS = setOf(
            "about", "welcome", "painted", "shield", "layout", "options", "clearHistory", "forget",
            "transfer", "clearData", "pickWallpaper", "resetWallpaper", "new", "open", "newUrl",
            "select", "keep", "close", "mute", "move", "restore", "back", "forward", "reload",
            "archive", "zoom", "min", "max", "quit", "full", "focus"
        )
    }

    lateinit var prefs: Prefs
        private set
    lateinit var shell: WebView
        private set
    lateinit var content: FrameLayout
        private set
    lateinit var tabs: TabManager
        private set
    lateinit var downloads: Downloads
        private set
    lateinit var shield: Shield
        private set

    val ui = Handler(Looper.getMainLooper())
    val closed = ArrayDeque<String>()

    var ready = false
        private set
    var finishing = false
        private set
    var full = false
        private set

    private lateinit var root: FrameLayout
    private lateinit var profile: File
    private lateinit var document: String

    private var left = 0
    private var top = 0
    private var right = 0
    private var bottom = 0

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingUrl: String? = null
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    val wallpaper: File
        get() = File(profile, "wallpaper.jpg")

    val downloadDir: File
        get() = File(getExternalFilesDir(null) ?: filesDir, "Downloads").apply { mkdirs() }

    private val saveTask = Runnable { saveNow() }

    private val sleeper = object : Runnable {
        override fun run() {
            if (ready && !finishing) tabs.sleepScan()
            ui.postDelayed(this, SLEEP_PERIOD)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashCatcher()
        super.onCreate(savedInstanceState)
        lastCrash()?.let { report ->
            showCrashReport(report)
            return
        }
        try {
            start()
        } catch (error: Throwable) {
            // Запуск развалился: показать причину вместо белого экрана и закрытия.
            Log.e(TAG, "запуск не удался", error)
            val text = describe(error)
            runCatching { crashFile().writeText(text) }
            showCrashReport(text)
        }
    }

    private fun start() {
        profile = File(filesDir, "profile").apply { mkdirs() }
        prefs = Prefs(File(profile, "browser.json")).also { it.load() }
        document = ShellDocument.build(this)
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(14, 23, 30)) }
        setupWindow()
        shell = buildShell()
        root.addView(shell, FrameLayout.LayoutParams(-1, -1))
        content = FrameLayout(this).apply { setBackgroundColor(Color.rgb(14, 23, 30)) }
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        barAppearance()
        tabs = TabManager(this)
        downloads = Downloads(this)
        shield = Shield(this)
        shield.start()
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
        ui.postDelayed(sleeper, SLEEP_PERIOD)
        intent?.data?.let { openFromIntent(it) }
        shell.loadUrl(ShellDocument.HOME)
    }

    // — отчёт о сбое —

    private fun crashFile(): File = File(File(filesDir, "profile").apply { mkdirs() }, "last-crash.txt")

    private fun lastCrash(): String? = try {
        val file = crashFile()
        if (file.exists() && file.length() > 0) file.readText() else null
    } catch (_: Throwable) {
        null
    }

    private fun installCrashCatcher() {
        val fallback = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            Log.e(TAG, "сбой в потоке ${thread.name}", error)
            runCatching { crashFile().writeText(describe(error, thread.name)) }
            fallback?.uncaughtException(thread, error)
        }
    }

    private fun describe(error: Throwable, thread: String = Thread.currentThread().name): String {
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val version = runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
            else info.versionCode.toLong()
            "${info.versionName} ($code)"
        }.getOrDefault("?")
        val webview = runCatching {
            val info = packageManager.getPackageInfo("com.google.android.webview", 0)
            info.versionName ?: "?"
        }.getOrDefault("?")
        val trace = error.stackTraceToString()
        return buildString {
            append("Когда: ").append(now).append('\n')
            append("Устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("WebView: ").append(webview).append('\n')
            append("Клевер: ").append(version).append('\n')
            append("Поток: ").append(thread).append('\n')
            append("Ошибка: ").append(error.javaClass.name)
            error.message?.let { append(": ").append(it) }
            append("\n\n").append(trace)
        }
    }

    private fun showCrashReport(text: String) {
        val dark = Color.rgb(14, 23, 30)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(dark)
            setPadding(dp(18), dp(28), dp(18), dp(18))
        }
        column.addView(TextView(this).apply {
            this.text = "Клевер не запустился"
            setTextColor(Color.WHITE)
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            this.text = "Причина внизу. Отправьте этот текст, чтобы её исправить."
            setTextColor(Color.parseColor("#9FB6CC"))
            textSize = 13f
            setPadding(0, dp(6), 0, dp(10))
        })
        column.addView(ScrollView(this).apply {
            addView(TextView(this@KleverActivity).apply {
                this.text = text
                setTextColor(Color.parseColor("#D7E5F2"))
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(0, dp(8), 0, dp(8))
            })
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        fun action(label: String, run: () -> Unit) {
            row.addView(Button(this).apply {
                this.text = label
                textSize = 13f
                isAllCaps = false
                setOnClickListener { run() }
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) }
            })
        }
        action("Поделиться") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            runCatching { startActivity(Intent.createChooser(send, "Отправить отчёт")) }
        }
        action("Копировать") {
            val clip = getSystemService(ClipboardManager::class.java)
            clip?.setPrimaryClip(ClipData.newPlainText("Клевер", text))
            android.widget.Toast.makeText(this, "Текст скопирован", android.widget.Toast.LENGTH_SHORT).show()
        }
        action("Запустить снова") {
            runCatching { crashFile().delete() }
            recreate()
        }
        column.addView(row)
        setContentView(column)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun openFromIntent(uri: Uri) {
        if (!TabManager.isWeb(uri)) return
        val url = uri.toString()
        if (ready) tabs.newTab(url) else pendingUrl = url
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { openFromIntent(it) }
    }

    // — окно и оболочка —

    private fun setupWindow() {
        val dark = Color.rgb(14, 23, 30)
        window.setBackgroundDrawable(ColorDrawable(dark))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(0, bars.top, 0, maxOf(bars.bottom, ime.bottom))
                insets
            }
        } else {
            window.statusBarColor = dark
            window.navigationBarColor = dark
        }
    }

    /** Тёмный фон под светлые значки строки состояния. Только после setContentView:
     *  до этого у окна ещё нет DecorView и getInsetsController падает. */
    private fun barAppearance() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
    }

    private fun buildShell(): WebView {
        val view = WebView(this)
        view.setBackgroundColor(Color.rgb(14, 23, 30))
        val settings = view.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        view.addJavascriptInterface(Bridge(), "KleverNative")
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean = true

            override fun shouldInterceptRequest(
                view: WebView,
                request: android.webkit.WebResourceRequest
            ): android.webkit.WebResourceResponse? =
                ShellDocument.respond(this@KleverActivity, request.url, document, wallpaper)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                Log.i(TAG, "оболочка грузится: $url")
            }

            override fun onPageFinished(view: WebView, url: String) {
                Log.i(TAG, "оболочка загружена: $url")
                view.evaluateJavascript("document.documentElement.outerHTML.length") { value ->
                    Log.i(TAG, "длина документа: $value")
                }
                view.evaluateJavascript("typeof chrome") { value ->
                    Log.i(TAG, "chrome: $value")
                }
                view.evaluateJavascript("String(typeof window.KleverNative)") { value ->
                    Log.i(TAG, "мост: $value")
                }
                view.evaluateJavascript("document.scripts.length") { value ->
                    Log.i(TAG, "скриптов: $value")
                }
                view.evaluateJavascript(
                    "(function(){var r=function(s){var e=document.querySelector(s);" +
                        "if(!e)return null;var b=e.getBoundingClientRect();" +
                        "return [Math.round(b.left),Math.round(b.top),Math.round(b.width),Math.round(b.height)]};" +
                        "return JSON.stringify({vw:innerWidth,vh:innerHeight,header:r('header')," +
                        "rail:r('#rail'),main:r('main'),center:r('#center'),search:r('#searchForm')," +
                        "tiles:document.querySelectorAll('.tile').length,cls:document.body.className})})()"
                ) { value -> Log.i(TAG, "вид: $value") }
            }

            override fun onReceivedError(
                view: WebView,
                request: android.webkit.WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                Log.e(TAG, "оболочка: ${error.description} ${request.url}")
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // Оболочка перезапускается сама, чтобы интерфейс не оставался пустым.
                ui.postDelayed({ if (!finishing) shell.loadUrl(ShellDocument.HOME) }, 400)
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                Log.i(
                    TAG,
                    "оболочка: ${message.message()} (${message.sourceId()}:${message.lineNumber()})"
                )
                return true
            }
        }
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable) WebView.setWebContentsDebuggingEnabled(true)
        return view
    }

    fun place() {
        if (!::content.isInitialized) return
        val density = resources.displayMetrics.density
        val params = if (full) {
            FrameLayout.LayoutParams(-1, -1)
        } else {
            val spaceLeft = (left * density).toInt()
            val spaceTop = (top * density).toInt()
            val spaceRight = (right * density).toInt()
            val spaceBottom = (bottom * density).toInt()
            val width = (root.width - root.paddingLeft - root.paddingRight - spaceLeft - spaceRight).coerceAtLeast(0)
            val height = (root.height - root.paddingTop - root.paddingBottom - spaceTop - spaceBottom).coerceAtLeast(0)
            FrameLayout.LayoutParams(width, height).apply {
                leftMargin = spaceLeft
                topMargin = spaceTop
            }
        }
        content.layoutParams = params
        val empty = params.width <= 0 || params.height <= 0
        content.visibility = if (empty) View.GONE else View.VISIBLE
    }

    fun setFullscreen(on: Boolean) {
        if (on == full) return
        full = on
        place()
        send(JSONObject().put("full", on))
    }

    /** Полноэкранное видео со страницы: тот же приём, что у WebView2. */
    fun showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (customView != null) {
            callback.onCustomViewHidden()
            return
        }
        customView = view
        customCallback = callback
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        content.visibility = View.GONE
        shell.visibility = View.GONE
        immersive(true)
    }

    fun hideCustomView() {
        val view = customView ?: return
        root.removeView(view)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        content.visibility = View.VISIBLE
        shell.visibility = View.VISIBLE
        immersive(false)
    }

    private fun immersive(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (on) controller.hide(WindowInsetsCompat.Type.systemBars())
            else controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
        }
    }

    // — мост оболочки —

    inner class Bridge {
        @JavascriptInterface
        fun postMessage(json: String) {
            Log.i(TAG, "из оболочки: " + json.take(90))
            ui.post { receive(json) }
        }
    }

    fun send(message: JSONObject) {
        if (!ready || finishing) return
        val payload = message.toString()
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")
        shell.evaluateJavascript("window.__kleverDispatch($payload)", null)
    }

    /** Заставка «Клевер» из настольной версии. */
    fun showGreeting(preview: Boolean) {
        if (!ready || finishing) return
        shell.evaluateJavascript(
            "window.__kleverGreeting&&window.__kleverGreeting($preview)", null
        )
    }

    fun toast(text: String) {
        send(JSONObject().put("toast", text))
    }

    fun dirty() {
        ui.removeCallbacks(saveTask)
        ui.postDelayed(saveTask, SAVE_DELAY)
    }

    fun saveNow() {
        ui.removeCallbacks(saveTask)
        if (!::tabs.isInitialized) return
        tabs.saveState()
        prefs.save()
    }

    private fun receive(json: String) {
        val message = try {
            JSONObject(json)
        } catch (_: Exception) {
            return
        }
        when (message.optString("cmd")) {
            "ready" -> onReady()
            "" -> Unit
            in COMMANDS -> if (ready) execute(message)
        }
    }

    private fun onReady() {
        if (finishing) return
        val first = !ready
        ready = true
        send(
            JSONObject()
                .put("init", true)
                .put("options", prefs.options ?: JSONObject.NULL)
                .put("history", historyArray())
                .put("wallpaper", wallpaper.exists())
                .put("maximized", false)
        )
        sendShieldState()
        downloads.publish()
        if (first) tabs.initial()
        tabs.flush()
        if (first && prefs.on("welcome", true)) {
            ui.postDelayed({ showGreeting(preview = false) }, 420)
        }
        pendingUrl?.let { url ->
            pendingUrl = null
            tabs.newTab(url)
        }
    }

    fun sendShieldState() {
        if (!ready || finishing) return
        send(JSONObject().put("shield", shield.state()))
    }

    private fun historyArray(): JSONArray {
        val list = JSONArray()
        for (visit in prefs.history) {
            list.put(
                JSONObject()
                    .put("url", visit.url)
                    .put("title", visit.title)
                    .put("date", visit.date)
            )
        }
        return list
    }

    fun rememberVisit(url: String, title: String) {
        if (url.isEmpty()) return
        val visit = Prefs.Visit(url, title.take(200), Prefs.stamp())
        prefs.history.removeAll { it.url == url }
        prefs.history.add(0, visit)
        while (prefs.history.size > 400) prefs.history.removeAt(prefs.history.size - 1)
        dirty()
        send(
            JSONObject().put(
                "visit",
                JSONObject().put("url", visit.url).put("title", visit.title).put("date", visit.date)
            )
        )
    }

    // — команды интерфейса —

    private fun execute(message: JSONObject) {
        val command = message.optString("cmd")
        val arg = message.opt("arg")
        val selected = tabs.selected
        when (command) {
            "about" -> sendAbout()
            "welcome" -> showGreeting(preview = true)
            "painted" -> Unit
            "shield" -> if (arg is String) configureShield(arg)
            "layout" -> if (arg is JSONArray) {
                left = arg.optInt(0)
                top = arg.optInt(1)
                right = arg.optInt(2)
                bottom = arg.optInt(3)
                place()
            }
            "options" -> if (arg is JSONObject) {
                prefs.options = arg
                dirty()
            }
            "clearHistory" -> {
                prefs.history.clear()
                dirty()
                send(JSONObject().put("history", historyArray()))
            }
            "forget" -> if (arg is String) {
                prefs.history.removeAll { it.url == arg }
                dirty()
                send(JSONObject().put("history", historyArray()))
            }
            "transfer" -> if (arg is JSONObject) downloads.action(arg)
            "clearData" -> clearData()
            "pickWallpaper" -> pickWallpaper()
            "resetWallpaper" -> {
                wallpaper.delete()
                send(JSONObject().put("wallpaper", false))
            }
            "new" -> tabs.newTab()
            "open" -> if (arg is String && selected != null) tabs.navigate(selected, arg)
            "newUrl" -> if (arg is String && TabManager.isWeb(Uri.parse(arg))) tabs.newTab(arg)
            "select" -> if (arg is Number) tabs.find(arg.toInt())?.let { tabs.select(it) }
            "keep" -> tabs.toggleKeep()
            "close" -> if (arg is Number) tabs.find(arg.toInt())?.let { tabs.close(it) }
            "mute" -> if (arg is Number) {
                tabs.find(arg.toInt())?.let { if (it === selected) tabs.toggleMute() }
            }
            "move" -> if (arg is JSONArray) tabs.move(arg.optInt(0), arg.optInt(1))
            "restore" -> tabs.reopen()
            "back" -> selected?.let { tabs.goBack(it) }
            "forward" -> selected?.let { tabs.goForward(it) }
            "reload" -> selected?.let { tabs.reload(it) }
            "archive" -> {
                send(JSONObject().put("action", "downloads"))
                toast("Загрузки Клевера")
            }
            "zoom" -> if (arg is Number && selected != null) tabs.zoom(selected, arg.toDouble())
            "min" -> moveTaskToBack(true)
            "max" -> setFullscreen(!full)
            "quit" -> finish()
            "full" -> setFullscreen(!full)
            "focus" -> selected?.view?.requestFocus()
        }
    }

    private fun configureShield(action: String) {
        when (action) {
            "global" -> prefs.blockAds = !prefs.blockAds
            "site" -> {
                val host = tabs.selected?.let {
                    try {
                        Uri.parse(it.url).host?.lowercase()
                    } catch (_: Exception) {
                        null
                    }
                } ?: return
                if (host.isEmpty() || host.contains(':') || Regex("^[\\d.]+$").matches(host)) return
                val match = prefs.allowedSites.firstOrNull { host == it || host.endsWith(".$it") }
                if (match != null) prefs.allowedSites.remove(match) else prefs.allowedSites.add(host)
            }
            "reset" -> prefs.allowedSites.clear()
            "retry" -> Unit
        }
        dirty()
        sendShieldState()
        toast(if (prefs.blockAds) "Настройки применены. Обновите открытую страницу." else "Блокировка рекламы выключена")
    }

    private fun sendAbout() {
        val packageInfo = try {
            packageManager.getPackageInfo(packageName, 0)
        } catch (_: Exception) {
            null
        }
        val webView = WebView.getCurrentWebViewPackage()
        val notices = JSONObject()
        notices.put("Правила блокировки", ShellDocument.read(this, "filters/NOTICE.md") ?: "")
        notices.put("Manrope", ShellDocument.read(this, "ui/OFL.txt") ?: "")
        notices.put("Клевер для телефона", ShellDocument.read(this, "licenses/NOTICE.txt") ?: "")
        send(
            JSONObject()
                .put("about", packageInfo?.versionName ?: "1.0.0")
                .put("runtime", webView?.versionName ?: "Android System WebView")
                .put("notices", notices)
        )
    }

    // — данные и обои —

    private fun clearData() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        try {
            WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
            WebViewDatabase.getInstance(this).clearFormData()
        } catch (_: Exception) {
        }
        shell.clearCache(true)
        for (tab in tabs.items) {
            tab.view?.clearCache(true)
            tab.view?.clearHistory()
        }
        prefs.history.clear()
        dirty()
        send(JSONObject().put("history", historyArray()))
        toast("Данные сайтов и история очищены")
    }

    private fun pickWallpaper() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        try {
            startActivityForResult(intent, REQUEST_WALLPAPER)
        } catch (_: ActivityNotFoundException) {
            toast("Не удалось открыть выбор файла")
        }
    }

    private fun importWallpaper(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Файл не читается")
            val scale = minOf(1.0, 3200.0 / maxOf(bounds.outWidth, bounds.outHeight))
            val sample = if (scale < 1) Integer.highestOneBit((1 / scale).toInt().coerceAtLeast(1)) else 1
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                ?: throw IllegalArgumentException("Файл не читается")
            val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
            FileOutputStream(wallpaper).use { scaled.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            send(JSONObject().put("wallpaper", true))
        } catch (error: Exception) {
            toast("Не удалось открыть обои. " + (error.message ?: ""))
        }
    }

    // — загрузка файлов со страниц —

    fun openFileChooser(callback: ValueCallback<Array<Uri>>): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        return try {
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            startActivityForResult(Intent.createChooser(intent, "Файл"), REQUEST_FILES)
            true
        } catch (_: Exception) {
            fileCallback = null
            false
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_WALLPAPER -> if (resultCode == RESULT_OK && data?.data != null) importWallpaper(data.data!!)
            REQUEST_FILES -> {
                val callback = fileCallback
                fileCallback = null
                if (callback == null) return
                if (resultCode != RESULT_OK) {
                    callback.onReceiveValue(null)
                    return
                }
                val uris = mutableListOf<Uri>()
                val clip = data?.clipData
                if (clip != null) {
                    for (index in 0 until clip.itemCount) clip.getItemAt(index)?.uri?.let { uris.add(it) }
                } else data?.data?.let { uris.add(it) }
                callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
            }
        }
    }

    // — системная кнопка «Назад» —

    override fun onBackPressed() {
        if (customView != null) {
            hideCustomView()
            return
        }
        if (full) {
            setFullscreen(false)
            return
        }
        shell.evaluateJavascript("window.__kleverBack?window.__kleverBack():false") { result ->
            if (result != null && result.contains("true")) return@evaluateJavascript
            val view = tabs.selected?.view
            if (view != null && view.canGoBack()) view.goBack() else moveTaskToBack(true)
        }
    }

    // — жизненный цикл —

    override fun onPause() {
        saveNow()
        super.onPause()
    }

    override fun onStop() {
        saveNow()
        super.onStop()
    }

    override fun onDestroy() {
        finishing = true
        ui.removeCallbacksAndMessages(null)
        saveNow()
        if (::downloads.isInitialized) downloads.shutdown()
        if (::tabs.isInitialized) tabs.destroyAll()
        if (::shell.isInitialized) {
            if (::root.isInitialized) root.removeAllViews()
            shell.destroy()
        }
        super.onDestroy()
    }
}
