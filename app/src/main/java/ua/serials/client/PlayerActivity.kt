package ua.serials.client

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.*
import android.webkit.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.core.view.*

class PlayerActivity : ComponentActivity() {
    private lateinit var root: FrameLayout
    private lateinit var browser: WebView
    private lateinit var progress: ProgressBar
    private lateinit var retry: Button
    private var pointer: RemotePointer? = null
    private var fullscreen: View? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var failed = false
    private val tv by lazy { isTv() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra("url")?.takeIf(::isSite) ?: return finish()
        root = object : FrameLayout(this) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (!failed && pointer?.handle(event, fullscreen ?: browser) == true) return true
                return super.dispatchKeyEvent(event)
            }
        }.apply { setBackgroundColor(Color.BLACK) }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        browser = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowContentAccess = false
                allowFileAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportMultipleWindows(true)
            }
            webViewClient = SiteClient()
            webChromeClient = VideoChrome()
        }
        root.addView(browser)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        root.addView(progress, FrameLayout.LayoutParams(-1, (3 * resources.displayMetrics.density).toInt()))
        retry = Button(this).apply {
            text = "Не вдалося відкрити сторінку. Повторити"
            visibility = View.GONE
            setOnClickListener { browser.loadUrl(url) }
        }
        root.addView(retry, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        if (tv) {
            pointer = RemotePointer(root, browser)
            Toast.makeText(this, "Стрілки — курсор і прокручування    •    OK — натиснути", Toast.LENGTH_LONG).show()
        }
        onBackPressedDispatcher.addCallback(this) {
            when {
                fullscreen != null -> leaveFullscreen()
                browser.canGoBack() && !failed -> browser.goBack()
                else -> finish()
            }
        }
        if (savedInstanceState == null || browser.restoreState(savedInstanceState) == null) browser.loadUrl(url)
    }

    private inner class SiteClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame && !isSite(request.url.toString())

        @Deprecated("Android 6")
        override fun shouldOverrideUrlLoading(view: WebView, url: String) = !isSite(url)

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            failed = false
            retry.isVisible = false
            view.isVisible = true
            progress.isVisible = true
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) showRetry()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            if (request.isForMainFrame && errorResponse.statusCode >= 500) showRetry()
        }

        override fun onPageFinished(view: WebView, url: String) {
            progress.isVisible = false
            if (failed || !isSite(url) || url != intent.getStringExtra("url") || url == SITE) return
            // Keep the site's own season selector, player, and account controls intact.
            view.evaluateJavascript("""
                (() => {
                    const player = document.querySelector('player-control') || document.getElementById('player');
                    if (!player || scrollY >= 10) return;
                    // The web component mounts its iframe after the initial document load.
                    let attempts = 0;
                    function center() {
                        if (scrollY >= 10) return;
                        if (player.getBoundingClientRect().height >= 180 || ++attempts >= 32) {
                            player.scrollIntoView({block:'center'});
                        } else setTimeout(center, 250);
                    }
                    center();
                })()
            """.trimIndent(), null)
        }
    }

    private fun showRetry() {
        failed = true
        browser.isVisible = false
        progress.isVisible = false
        retry.isVisible = true
        retry.requestFocus()
    }

    private inner class VideoChrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { progress.progress = newProgress }

        override fun onShowCustomView(view: View, cb: CustomViewCallback) {
            if (fullscreen != null) return cb.onCustomViewHidden()
            fullscreen = view
            callback = cb
            root.addView(view, FrameLayout.LayoutParams(-1, -1))
            pointer?.reset()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.getInsetsController(window, root).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
            if (!tv) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }

        override fun onHideCustomView() = leaveFullscreen()
    }

    private fun leaveFullscreen() {
        val view = fullscreen ?: return
        fullscreen = null
        root.removeView(view)
        val cb = callback
        callback = null
        cb?.onCustomViewHidden()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, root).show(WindowInsetsCompat.Type.systemBars())
        if (!tv) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        pointer?.reset()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::browser.isInitialized) browser.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        if (::browser.isInitialized) browser.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (::browser.isInitialized) browser.onResume()
    }

    override fun onDestroy() {
        leaveFullscreen()
        if (::browser.isInitialized) {
            root.removeAllViews()
            browser.destroy()
        }
        super.onDestroy()
    }
}
