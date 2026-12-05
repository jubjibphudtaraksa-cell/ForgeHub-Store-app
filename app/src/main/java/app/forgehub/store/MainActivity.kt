package app.forgehub.store

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val STORE_URL = "https://forgehub-store.lovable.app"
private const val STORE_HOST = "forgehub-store.lovable.app"

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var bar: ProgressBar
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooser = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = if (result.resultCode == Activity.RESULT_OK)
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        else null
        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        web = WebView(this)
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; visibility = android.view.View.GONE
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        root.addView(bar, FrameLayout.LayoutParams(-1, 12))
        setContentView(root)

        val barColor = Color.parseColor("#2563EB")
        window.statusBarColor = barColor
        window.navigationBarColor = barColor
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowContentAccess = true
        web.addJavascriptInterface(Bridge(), "ForgeHubAndroid")
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    fileChooser.launch(params.createIntent())
                    true
                } catch (e: Exception) {
                    filePathCallback = null
                    Toast.makeText(this@MainActivity, "เปิดตัวเลือกไฟล์ไม่ได้", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: android.webkit.WebResourceRequest): Boolean {
                val u = r.url
                if (u.host == STORE_HOST) return false
                startActivity(Intent(Intent.ACTION_VIEW, u))
                return true
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })

        val deep = intent?.data
        if (deep != null && deep.scheme == "forgehub") {
            handleDeepLink(deep)
        } else if (savedInstanceState == null) {
            web.loadUrl(STORE_URL)
        } else {
            web.restoreState(savedInstanceState)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val deep = intent.data
        if (deep != null && deep.scheme == "forgehub") handleDeepLink(deep)
    }

    private fun handleDeepLink(uri: Uri) {
        val frag = uri.encodedFragment ?: return
        web.loadUrl("$STORE_URL/app-login#$frag")
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); web.saveState(out) }

    inner class Bridge {
        @JavascriptInterface
        fun install(url: String, fileName: String, appName: String) {
            runOnUiThread { startInstall(url, fileName, appName) }
        }

        @JavascriptInterface
        fun openExternal(url: String) {
            val u = Uri.parse(url)
            if (u.scheme == "https" && u.host == STORE_HOST) {
                runOnUiThread { startActivity(Intent(Intent.ACTION_VIEW, u)) }
            }
        }
    }

    private fun startInstall(url: String, fileName: String, appName: String) {
        if (!url.startsWith("https://")) return
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("อนุญาตการติดตั้ง")
                .setMessage("ต้องอนุญาตให้ ForgeHub ติดตั้งแอป (ทำครั้งเดียว) แล้วกดดาวน์โหลดอีกครั้ง")
                .setPositiveButton("ไปตั้งค่า") { _, _ ->
                    startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")))
                }
                .setNegativeButton("ยกเลิก", null).show()
            return
        }
        val dir = File(cacheDir, "apk").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val safe = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "app.apk" }
        val out = File(dir, if (safe.endsWith(".apk")) safe else "$safe.apk")
        bar.progress = 0; bar.visibility = android.view.View.VISIBLE
        Toast.makeText(this, "กำลังโหลด $appName…", Toast.LENGTH_SHORT).show()

        thread {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000
                val total = c.contentLengthLong
                c.inputStream.use { i ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024); var done = 0L; var n: Int
                        while (i.read(buf).also { n = it } > 0) {
                            o.write(buf, 0, n); done += n
                            if (total > 0) runOnUiThread { bar.progress = (done * 100 / total).toInt() }
                        }
                    }
                }
                runOnUiThread { bar.visibility = android.view.View.GONE; launchInstaller(out) }
            } catch (e: Exception) {
                runOnUiThread {
                    bar.visibility = android.view.View.GONE
                    Toast.makeText(this, "โหลดไม่สำเร็จ: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun launchInstaller(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val i = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(i)
    }
}
