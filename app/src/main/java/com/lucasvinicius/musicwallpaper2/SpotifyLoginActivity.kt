package com.lucasvinicius.musicwallpaper2

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

class SpotifyLoginActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private var progressBar: ProgressBar? = null
    private var hasDeliveredResult = false

    private val allowedHosts = listOf(
        "spotify.com",
        "scdn.co",
        "google.com",
        "gstatic.com",
        "facebook.com",
        "apple.com"
    )

    private fun isAllowedHost(host: String?): Boolean {
        val h = host?.lowercase()?.trim() ?: return false
        return allowedHosts.any { allowed -> h == allowed || h.endsWith(".$allowed") }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar?.hide()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.parseColor("#121212")
        window.navigationBarColor = Color.parseColor("#121212")
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#181818"))
            setPadding(dp(8), dp(8), dp(16), dp(8))
        }

        val btnBack = TextView(this).apply {
            text = "←"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }

        val titleTv = TextView(this).apply {
            text = getString(R.string.spotify_login_activity_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        }

        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            visibility = View.VISIBLE
        }
        progressBar = spinner

        topBar.addView(btnBack)
        topBar.addView(titleTv)
        topBar.addView(spinner)

        val wv = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        webView = wv

        root.addView(topBar)
        root.addView(wv)

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            topBar.setPadding(dp(8), sysBars.top + dp(8), dp(16), dp(8))
            root.setPadding(sysBars.left, 0, sysBars.right, sysBars.bottom)
            insets
        }

        setContentView(root)
        configureSpotifyWebView(wv)
        wv.loadUrl(LOGIN_URL)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureSpotifyWebView(wv: WebView) {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        val settings = wv.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        // 1. Remover "; wv" do User-Agent para manter identidade de Chrome mobile
        val cleanUa = settings.userAgentString.replace(Regex(""";\s*wv"""), "")
        settings.userAgentString = cleanUa

        // 2. Client Hints via androidx.webkit:webkit (USER_AGENT_METADATA)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            try {
                val chromeMatch = Regex("""Chrome/(\d+)(\.[\d.]+)?""").find(cleanUa)
                val major = chromeMatch?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: "122"
                val fullVer = if (chromeMatch != null) {
                    major + chromeMatch.groupValues[2]
                } else {
                    "122.0.0.0"
                }
                val brands = listOf(
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Google Chrome")
                        .setMajorVersion(major)
                        .setFullVersion(fullVer)
                        .build(),
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Chromium")
                        .setMajorVersion(major)
                        .setFullVersion(fullVer)
                        .build(),
                    UserAgentMetadata.BrandVersion.Builder()
                        .setBrand("Not_A Brand")
                        .setMajorVersion("24")
                        .setFullVersion("24.0.0.0")
                        .build()
                )
                val uaMeta = UserAgentMetadata.Builder()
                    .setBrandVersionList(brands)
                    .setPlatform("Android")
                    .setPlatformVersion(Build.VERSION.RELEASE ?: "14")
                    .setModel(Build.MODEL ?: "")
                    .setMobile(true)
                    .build()
                WebSettingsCompat.setUserAgentMetadata(settings, uaMeta)
            } catch (_: Throwable) {}
        }

        // 3. Suprimir X-Requested-With do pacote do app via REQUESTED_WITH_HEADER_ALLOW_LIST
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            try {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
            } catch (_: Throwable) {}
        }

        // 4. Injetar X-Requested-With: XMLHttpRequest em fetch/XHR same-origin para accounts/challenge.spotify.com
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    SAME_ORIGIN_XHR_HEADER_SCRIPT,
                    setOf("https://accounts.spotify.com", "https://challenge.spotify.com")
                )
            } catch (_: Throwable) {}
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return true
                val scheme = uri.scheme?.lowercase() ?: ""
                if (scheme != "https") return true
                return !isAllowedHost(uri.host)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                progressBar?.visibility = View.VISIBLE
                tryExtractAndFinishIfLoggedIn(url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                progressBar?.visibility = View.GONE
                tryExtractAndFinishIfLoggedIn(url)
            }
        }
    }

    private fun tryExtractAndFinishIfLoggedIn(url: String?) {
        if (hasDeliveredResult) return
        val u = url ?: return
        if (!u.startsWith("https://open.spotify.com", ignoreCase = true)) return

        val cookieStr = try {
            CookieManager.getInstance().getCookie("https://open.spotify.com")
        } catch (_: Throwable) {
            null
        } ?: return

        val spDc = SpotifyPreferences.sanitizeSpDcCookie(cookieStr)
        if (spDc.isEmpty()) return

        hasDeliveredResult = true
        webView?.visibility = View.INVISIBLE
        val data = Intent().putExtra(EXTRA_SP_DC, spDc)
        setResult(Activity.RESULT_OK, data)
        finish()
    }

    override fun onDestroy() {
        try {
            webView?.apply {
                stopLoading()
                webViewClient = WebViewClient()
                loadUrl("about:blank")
                destroy()
            }
        } catch (_: Throwable) {}
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SP_DC = "extra_spotify_sp_dc"
        private const val LOGIN_URL =
            "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

        private const val SAME_ORIGIN_XHR_HEADER_SCRIPT = """
            (function() {
                if (window.__mwSameOriginXhrHooked) return;
                window.__mwSameOriginXhrHooked = true;
                function isSameOrigin(targetUrl) {
                    try {
                        var resolved = new URL(targetUrl, window.location.href);
                        return resolved.origin === window.location.origin;
                    } catch (e) {
                        return false;
                    }
                }
                if (window.fetch) {
                    var origFetch = window.fetch;
                    window.fetch = function(input, init) {
                        try {
                            var urlStr = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                            if (isSameOrigin(urlStr)) {
                                var nextInit = init ? Object.assign({}, init) : {};
                                var headers = new Headers(nextInit.headers || (typeof input !== 'string' && input && input.headers ? input.headers : undefined));
                                if (!headers.has('X-Requested-With')) {
                                    headers.set('X-Requested-With', 'XMLHttpRequest');
                                }
                                nextInit.headers = headers;
                                return origFetch.call(this, input, nextInit);
                            }
                        } catch (e) {}
                        return origFetch.apply(this, arguments);
                    };
                }
                if (window.XMLHttpRequest) {
                    var origOpen = XMLHttpRequest.prototype.open;
                    var origSetHeader = XMLHttpRequest.prototype.setRequestHeader;
                    var origSend = XMLHttpRequest.prototype.send;
                    XMLHttpRequest.prototype.open = function(method, url) {
                        this.__mwSameOrigin = isSameOrigin(url);
                        this.__mwHasXrw = false;
                        return origOpen.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
                        if (name && String(name).toLowerCase() === 'x-requested-with') {
                            this.__mwHasXrw = true;
                        }
                        return origSetHeader.apply(this, arguments);
                    };
                    XMLHttpRequest.prototype.send = function() {
                        try {
                            if (this.__mwSameOrigin && !this.__mwHasXrw) {
                                origSetHeader.call(this, 'X-Requested-With', 'XMLHttpRequest');
                            }
                        } catch (e) {}
                        return origSend.apply(this, arguments);
                    };
                }
            })();
        """
    }
}
