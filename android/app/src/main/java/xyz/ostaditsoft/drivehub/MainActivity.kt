package xyz.ostaditsoft.drivehub

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.InputType
import android.view.View
import android.webkit.*
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import java.net.URLDecoder

/**
 * Ostad Drive Hub — Android অ্যাপ (WebView)
 * Developed by: Ostad IT SOFT — https://ostaditsoft.xyz
 */
class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var progress: ProgressBar
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    private val prefs by lazy { getSharedPreferences("drivehub", Context.MODE_PRIVATE) }

    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val uris: Array<Uri>? = when {
            res.resultCode != RESULT_OK || data == null -> null
            data.clipData != null -> Array(data.clipData!!.itemCount) { i -> data.clipData!!.getItemAt(i).uri }
            data.data != null -> arrayOf(data.data!!)
            else -> null
        }
        fileCallback?.onReceiveValue(uris)
        fileCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        web = findViewById(R.id.web)
        swipe = findViewById(R.id.swipe)
        progress = findViewById(R.id.progress)

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = "$userAgentString OstadDriveHubApp/1.0"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val serverHost = Uri.parse(serverUrl() ?: "").host
                // নিজের সার্ভার WebView এ, বাকিগুলো (Drive/Gmail লিংক) বাইরের অ্যাপে।
                // Google লগইন WebView এর ভেতরে নিষিদ্ধ, তাই অ্যাকাউন্ট যোগ করা Chrome থেকে করতে হবে।
                if (url.host == serverHost) return false
                if (url.host == "accounts.google.com") {
                    Toast.makeText(this@MainActivity, "নতুন Google অ্যাকাউন্ট যোগ করতে Chrome এ সাইটটি খুলুন", Toast.LENGTH_LONG).show()
                    return true
                }
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, url)); true
                } catch (e: Exception) { false }
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String) {
                progress.visibility = View.GONE
                swipe.isRefreshing = false
                CookieManager.getInstance().flush()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    swipe.isRefreshing = false
                    Toast.makeText(this@MainActivity, "সংযোগ ব্যর্থ: ${error.description}", Toast.LENGTH_LONG).show()
                }
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                }
                return try {
                    pickFiles.launch(Intent.createChooser(intent, "ফাইল বেছে নিন")); true
                } catch (e: Exception) {
                    fileCallback = null; false
                }
            }
        }

        // ডাউনলোড — ফোনের Download ফোল্ডারে সেভ হবে
        web.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val name = fileNameFrom(contentDisposition) ?: URLUtil.guessFileName(url, contentDisposition, mimeType)
                val req = DownloadManager.Request(Uri.parse(url)).apply {
                    setMimeType(mimeType)
                    addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url) ?: "")
                    addRequestHeader("User-Agent", userAgent)
                    setTitle(name)
                    setDescription("Drive Hub থেকে ডাউনলোড")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                }
                (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                Toast.makeText(this, "ডাউনলোড শুরু: $name", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "ডাউনলোড ব্যর্থ: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        swipe.setOnRefreshListener { web.reload() }
        swipe.setColorSchemeColors(0xFF1A56DB.toInt())
        // পেজ উপরে না থাকলে টেনে রিফ্রেশ বন্ধ
        swipe.setOnChildScrollUpCallback { _, _ -> web.scrollY > 0 }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else exitDialog()
            }
        })

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState)
        } else {
            val url = serverUrl()
            if (url == null) askServerUrl() else web.loadUrl(url)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    private fun serverUrl(): String? = prefs.getString("server", null)

    private fun askServerUrl() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            hint = "https://drive.yourdomain.com"
            setText(serverUrl() ?: "https://")
            setPadding(50, 40, 50, 40)
        }
        AlertDialog.Builder(this)
            .setTitle("সার্ভারের ঠিকানা দিন")
            .setMessage("যেখানে Ostad Drive Hub ইনস্টল করেছেন সেই URL")
            .setView(input)
            .setCancelable(serverUrl() != null)
            .setPositiveButton("সেভ") { _, _ ->
                var u = input.text.toString().trim().trimEnd('/')
                if (!u.startsWith("https://")) u = "https://" + u.removePrefix("http://")
                prefs.edit().putString("server", u).apply()
                web.loadUrl("$u/index.php")
            }
            .show()
    }

    private fun exitDialog() {
        AlertDialog.Builder(this)
            .setTitle("Drive Hub")
            .setItems(arrayOf("অ্যাপ বন্ধ করুন", "সার্ভারের ঠিকানা পরিবর্তন", "বাতিল")) { _, which ->
                when (which) {
                    0 -> finish()
                    1 -> askServerUrl()
                }
            }
            .show()
    }

    /** Content-Disposition এর filename*=UTF-8''… (বাংলা নাম সহ) পড়া */
    private fun fileNameFrom(cd: String?): String? {
        if (cd.isNullOrBlank()) return null
        Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE).find(cd)?.let {
            return try { URLDecoder.decode(it.groupValues[1], "UTF-8") } catch (e: Exception) { null }
        }
        Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(cd)?.let { return it.groupValues[1] }
        return null
    }
}
