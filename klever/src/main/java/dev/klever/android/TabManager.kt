package dev.klever.android

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Вкладки Клевера. Каждая вкладка — отдельный WebView, как отдельный
 * контрол WebView2 на компьютере. Активная вкладка лежит поверх оболочки
 * в области, которую сообщает layout() из интерфейса.
 */
class TabManager(private val app: KleverActivity) {

    inner class Tab(val id: Int) {
        var url = ""
        var title = ""
        var view: WebView? = null
        var busy = false
        var audio = false
        var muted = false
        var asleep = false
        var keep = false
        var back = false
        var forward = false
        var zoom = 1.0
        var lastActive = System.currentTimeMillis()
        var pageHost: String? = null
    }

    val items = mutableListOf<Tab>()
    var selected: Tab? = null
    private var nextId = 0
    private var syncQueued = false
    private var focusNew = false

    fun find(id: Int): Tab? = items.firstOrNull { it.id == id }

    fun initial() {
        if (app.prefs.on("restore")) {
            for (url in app.prefs.session) {
                if (isWeb(Uri.parse(url))) items.add(Tab(++nextId).also { it.url = url })
            }
        }
        if (items.isEmpty()) items.add(Tab(++nextId))
        val index = app.prefs.active.coerceIn(0, items.size - 1)
        select(items[index])
    }

    fun newTab(url: String = "", background: Boolean = false): Tab {
        val tab = Tab(++nextId)
        tab.url = url
        items.add(tab)
        if (background) {
            sync()
            app.dirty()
        } else {
            if (url.isEmpty()) focusNew = true
            select(tab)
        }
        return tab
    }

    fun select(tab: Tab) {
        val previous = selected
        if (previous != null && previous !== tab) {
            if (app.full) app.setFullscreen(false)
            detach(previous)
            previous.lastActive = System.currentTimeMillis()
        }
        selected = tab
        tab.lastActive = System.currentTimeMillis()
        tab.asleep = false
        if (tab.view == null && tab.url.isNotEmpty()) {
            navigate(tab, tab.url)
        } else if (tab.view != null) {
            attach(tab)
        }
        sync()
        app.dirty()
    }

    fun close(tab: Tab) {
        val index = items.indexOf(tab)
        if (index < 0) return
        if (tab.url.isNotEmpty()) {
            app.closed.addLast(tab.url)
            while (app.closed.size > 30) app.closed.removeFirst()
        }
        items.removeAt(index)
        if (items.isEmpty()) newTab()
        else if (selected === tab) select(items[minOf(index, items.size - 1)])
        destroy(tab)
        sync()
        app.dirty()
    }

    fun reopen() {
        if (app.closed.isEmpty()) return
        newTab(app.closed.removeLast())
    }

    fun move(fromId: Int, toId: Int) {
        val source = find(fromId) ?: return
        val target = find(toId) ?: return
        val index = items.indexOf(target)
        items.remove(source)
        items.add(index, source)
        sync()
        app.dirty()
    }

    fun toggleKeep() {
        val tab = selected ?: return
        tab.keep = !tab.keep
        sync()
    }

    fun toggleMute() {
        val tab = selected ?: return
        val view = tab.view ?: return
        tab.muted = !tab.muted
        val muted = if (tab.muted) "true" else "false"
        view.evaluateJavascript(
            "(function(){document.querySelectorAll('audio,video').forEach(function(m){m.muted=$muted})})()",
            null
        )
        sync()
    }

    fun navigate(tab: Tab, url: String) {
        if (!isWeb(Uri.parse(url))) {
            app.toast("Введите адрес сайта с http или https")
            return
        }
        tab.url = url
        tab.busy = true
        tab.asleep = false
        sync()
        val view = tab.view
        if (view != null) {
            view.loadUrl(url)
            if (tab === selected) {
                attach(tab)
                view.requestFocus()
            }
            return
        }
        val fresh = createView(tab)
        tab.view = fresh
        if (tab === selected) attach(tab)
        fresh.loadUrl(url)
        if (tab === selected) fresh.requestFocus()
    }

    fun reload(tab: Tab) {
        val view = tab.view ?: return
        if (tab.busy) view.stopLoading() else view.reload()
    }

    fun goBack(tab: Tab) {
        val view = tab.view ?: return
        if (view.canGoBack()) view.goBack()
    }

    fun goForward(tab: Tab) {
        val view = tab.view ?: return
        if (view.canGoForward()) view.goForward()
    }

    fun zoom(tab: Tab, value: Double) {
        tab.zoom = value.coerceIn(0.25, 4.0)
        applyZoom(tab)
        sync()
    }

    fun sleepScan() {
        val minutes = app.prefs.number("sleep", 5)
        if (minutes <= 0) return
        val limit = app.prefs.number("limit", 4)
        val now = System.currentTimeMillis()
        val idle = items.filter {
            it !== selected && it.view != null && it.url.isNotEmpty() && !it.keep && !it.audio
        }
        if (idle.isEmpty()) return
        val aged = idle.filter { now - it.lastActive > minutes * 60_000L }
        val overLimit = if (limit > 0) idle.sortedBy { it.lastActive }.take((idle.size - limit).coerceAtLeast(0)) else emptyList()
        var changed = false
        for (tab in (aged + overLimit).distinct()) {
            if (tab === selected) continue
            destroyView(tab)
            tab.asleep = true
            changed = true
        }
        if (changed) sync()
    }

    // — WebView —

    private fun createView(tab: Tab): WebView {
        @SuppressLint("SetJavaScriptEnabled")
        val view = WebView(app)
        view.setBackgroundColor(Color.rgb(14, 23, 30))
        val settings = view.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        view.addJavascriptInterface(PageBridge(tab), "KleverPage")
        view.webViewClient = PageClient(tab)
        view.webChromeClient = ChromeClient(tab)
        view.setDownloadListener { url, userAgent, contentDisposition, mimeType, contentLength ->
            app.downloads.start(url, userAgent, contentDisposition, mimeType, contentLength, tab.url)
        }
        return view
    }

    private fun attach(tab: Tab) {
        val view = tab.view ?: return
        if (app.content.childCount == 1 && app.content.getChildAt(0) === view) return
        app.content.removeAllViews()
        (view.parent as? ViewGroup)?.removeView(view)
        app.content.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.onResume()
    }

    private fun detach(tab: Tab) {
        val view = tab.view ?: return
        if (app.content.childCount == 1 && app.content.getChildAt(0) === view) app.content.removeAllViews()
    }

    private fun destroyView(tab: Tab) {
        val view = tab.view ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        tab.view = null
        try {
            view.stopLoading()
            view.destroy()
        } catch (_: Exception) {
        }
    }

    private fun destroy(tab: Tab) = destroyView(tab)

    private fun applyZoom(tab: Tab) {
        val view = tab.view ?: return
        if (tab.zoom == 1.0) {
            view.evaluateJavascript("document.documentElement.style.zoom=''", null)
        } else {
            val value = String.format(java.util.Locale.US, "%.2f", tab.zoom)
            view.evaluateJavascript("document.documentElement.style.zoom='$value'", null)
        }
    }

    private fun injectPageScripts(tab: Tab, view: WebView) {
        view.evaluateJavascript(
            "(function(){if(window.__kleverAudio)return;window.__kleverAudio=1;" +
                "function r(){var on=false;document.querySelectorAll('audio,video').forEach(function(m){" +
                "if(!m.paused&&!m.ended&&!m.muted&&m.volume>0)on=true});" +
                "if(window.__kleverAudioState!==on){window.__kleverAudioState=on;try{KleverPage.audio(on)}catch(e){}}}" +
                "setInterval(r,1500);r()})()",
            null
        )
        if (!app.shield.activeFor(tab.url)) return
        val css = app.shield.hideCss()
        if (css.isEmpty()) return
        view.evaluateJavascript(
            "(function(){if(document.getElementById('klever-hide'))return;" +
                "var s=document.createElement('style');s.id='klever-hide';s.textContent=" + JSONObject.quote(css) + ";" +
                "(document.head||document.documentElement).appendChild(s)})()",
            null
        )
    }

    private fun publishIcon(tab: Tab, icon: Bitmap?) {
        if (icon == null) {
            app.send(JSONObject().put("favicon", tab.id).put("image", "").put("source", tab.url))
            return
        }
        Thread {
            try {
                val scaled = if (icon.width > 48 || icon.height > 48)
                    Bitmap.createScaledBitmap(icon, 32, 32, true) else icon
                val stream = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.PNG, 100, stream)
                if (stream.size() !in 1..65536) return@Thread
                val data = Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
                app.ui.post {
                    app.send(
                        JSONObject().put("favicon", tab.id).put("image", data).put("source", tab.url)
                    )
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true }.start()
    }

    inner class PageBridge(private val tab: Tab) {
        @JavascriptInterface
        fun audio(playing: Boolean) {
            app.ui.post {
                if (tab.audio == playing) return@post
                tab.audio = playing
                if (selected === tab) sync()
            }
        }
    }

    private inner class PageClient(private val tab: Tab) : WebViewClient() {

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url
            if (!isWeb(url)) {
                if (request.isForMainFrame) app.toast("Этот тип ссылки не поддерживается")
                return true
            }
            return false
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            app.shield.intercept(request, tab.url)

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            tab.busy = true
            if (url != null && isWeb(Uri.parse(url))) {
                tab.url = url
                tab.pageHost = Uri.parse(url).host
            }
            sync()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            tab.busy = false
            tab.back = view.canGoBack()
            tab.forward = view.canGoForward()
            val link = url ?: ""
            if (isWeb(Uri.parse(link))) {
                tab.url = link
                tab.pageHost = Uri.parse(link).host
            }
            injectPageScripts(tab, view)
            applyZoom(tab)
            if (app.prefs.on("remember", true) && isWeb(Uri.parse(tab.url))) {
                app.rememberVisit(tab.url, tab.title.ifEmpty { tab.url })
            }
            sync()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            tab.back = view.canGoBack()
            tab.forward = view.canGoForward()
            if (url != null && isWeb(Uri.parse(url))) {
                tab.url = url
                tab.pageHost = Uri.parse(url).host
            }
            sync()
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            tab.view = null
            tab.busy = false
            (view.parent as? ViewGroup)?.removeView(view)
            try {
                view.destroy()
            } catch (_: Exception) {
            }
            app.toast("Страница остановлена. Откройте вкладку заново.")
            sync()
            return true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            if (request.isForMainFrame) {
                tab.busy = false
                sync()
            }
        }
    }

    private inner class ChromeClient(private val tab: Tab) : WebChromeClient() {

        override fun onReceivedTitle(view: WebView, title: String?) {
            val text = (title ?: "").take(200)
            if (text == tab.title) return
            tab.title = text
            sync()
            app.dirty()
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) = publishIcon(tab, icon)

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (newProgress >= 100 && tab.busy) {
                tab.busy = false
                sync()
            } else if (newProgress in 1..99 && !tab.busy) {
                tab.busy = true
                sync()
            }
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?
        ): Boolean {
            val transport = WebView(app)
            transport.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(inner: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url
                    if (isWeb(url)) app.tabs.newTab(url.toString())
                    transport.destroy()
                    return true
                }
            }
            val target = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            target.webView = transport
            resultMsg.sendToTarget()
            return true
        }

        override fun onShowFileChooser(
            view: WebView,
            callback: android.webkit.ValueCallback<Array<Uri>>,
            params: WebChromeClient.FileChooserParams
        ): Boolean = app.openFileChooser(callback)

        override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
            request.deny()
        }

        override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
            app.showCustomView(view, callback)
        }

        override fun onHideCustomView() {
            app.hideCustomView()
        }
    }

    // — сообщения оболочке —

    fun sync() {
        if (syncQueued) return
        syncQueued = true
        app.ui.post { flush() }
    }

    fun flush() {
        syncQueued = false
        if (!app.ready || app.finishing) return
        val list = JSONArray()
        for (tab in items) {
            list.put(
                JSONObject()
                    .put("id", tab.id)
                    .put("title", tab.title)
                    .put("url", tab.url)
                    .put("busy", tab.busy)
                    .put("audio", tab.audio)
                    .put("muted", tab.muted)
                    .put("asleep", tab.asleep)
                    .put("parked", false)
                    .put("keep", tab.keep)
            )
        }
        val current = selected
        app.send(
            JSONObject()
                .put("tabs", list)
                .put("id", current?.id ?: 0)
                .put("back", current?.back ?: false)
                .put("forward", current?.forward ?: false)
                .put("zoom", current?.zoom ?: 1.0)
                .put("reopen", app.closed.isNotEmpty())
                .put("focusNew", focusNew)
        )
        focusNew = false
    }

    fun saveState() {
        app.prefs.session.clear()
        if (app.prefs.on("restore")) {
            for (tab in items) if (tab.url.isNotEmpty()) app.prefs.session.add(tab.url)
        }
        app.prefs.active = selected?.let { items.indexOf(it) } ?: 0
    }

    fun destroyAll() {
        for (tab in items) destroy(tab)
        items.clear()
        selected = null
    }

    companion object {
        fun isWeb(uri: Uri): Boolean {
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            if (uri.host.isNullOrEmpty()) return false
            if (uri.userInfo != null) return false
            if (uri.host.equals("ui.klever.invalid", ignoreCase = true)) return false
            return true
        }
    }
}
