package app.forgehub.store

import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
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
    private lateinit var overlay: LinearLayout
    private lateinit var offline: LinearLayout
    private lateinit var retryBtn: TextView
    private lateinit var dlTitle: TextView
    private lateinit var dlName: TextView
    private lateinit var dlPercent: TextView
    private lateinit var dlSize: TextView
    private lateinit var dlBar: ProgressBar
    private lateinit var installBtn: TextView
    private lateinit var closeBtn: TextView

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var hadError = false
    private var failedUrl: String? = null
    private var lastApk: File? = null

    @Volatile
    private var cancelled = false

    @Volatile
    private var downloading = false

    private val fileChooser = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris =
            if (result.resultCode == Activity.RESULT_OK) {
                WebChromeClient.FileChooserParams.parseResult(
                    result.resultCode,
                    result.data
                )
            } else {
                null
            }

        filePathCallback?.onReceiveValue(uris)
        filePathCallback = null
    }

    private fun dp(v: Int) =
        (v * resources.displayMetrics.density).toInt()

    private fun label(
        text: String,
        size: Float,
        color: String,
        bold: Boolean = false
    ) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.parseColor(color))
        gravity = Gravity.CENTER

        if (bold) {
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
    }

    private fun roundedLogo(sizeDp: Int, radiusDp: Int) = ImageView(this).apply {
        setImageResource(R.drawable.ic_launcher)
        scaleType = ImageView.ScaleType.CENTER_CROP

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) {
                o.setRoundRect(0, 0, v.width, v.height, dp(radiusDp).toFloat())
            }
        }

        clipToOutline = true
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    private fun blueBackground() = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(
            Color.parseColor("#2563EB"),
            Color.parseColor("#1E3A8A")
        )
    )

    private fun whitePill(text: String) =
        label(text, 16f, "#2563EB", true).apply {
            setPadding(dp(48), dp(14), dp(48), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(28).toFloat()
            }
        }

    private fun buildOffline(): LinearLayout {

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = blueBackground()
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
            isClickable = true
        }

        box.addView(roundedLogo(96, 24))

        box.addView(
            label("ไม่มีสัญญาณอินเทอร์เน็ต", 20f, "#FFFFFF", true).apply {
                setPadding(0, dp(28), 0, dp(8))
            }
        )

        box.addView(
            label(
                "ตรวจสอบ Wi-Fi หรืออินเทอร์เน็ตมือถือ\nแล้วลองอีกครั้ง",
                14f,
                "#DBEAFE"
            )
        )

        retryBtn = whitePill("ลองใหม่").apply {
            setOnClickListener {
                text = "กำลังลองใหม่…"
                isEnabled = false
                web.loadUrl(failedUrl ?: STORE_URL)
            }
        }

        box.addView(
            retryBtn,
            LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = dp(32)
            }
        )

        return box
    }

    private fun showOffline() {
        retryBtn.text = "ลองใหม่"
        retryBtn.isEnabled = true
        offline.visibility = View.VISIBLE
    }

    private fun hideOffline() {
        offline.visibility = View.GONE
    }

    private fun buildOverlay(): LinearLayout {

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = blueBackground()
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
            isClickable = true
        }

        box.addView(roundedLogo(120, 28))

        dlTitle = label("กำลังดาวน์โหลด", 14f, "#DBEAFE").apply {
            setPadding(0, dp(28), 0, dp(4))
        }
        box.addView(dlTitle)

        dlName = label("", 20f, "#FFFFFF", true)
        box.addView(dlName)

        dlBar = ProgressBar(
            this,
            null,
            android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100

            progressTintList = ColorStateList.valueOf(
                Color.parseColor("#FFFFFF")
            )

            progressBackgroundTintList = ColorStateList.valueOf(
                Color.parseColor("#40FFFFFF")
            )

            indeterminateTintList = ColorStateList.valueOf(
                Color.parseColor("#FFFFFF")
            )
        }

        box.addView(
            dlBar,
            LinearLayout.LayoutParams(-1, dp(8)).apply {
                topMargin = dp(28)
            }
        )

        dlPercent = label(
            "0%",
            28f,
            "#FFFFFF",
            true
        ).apply {
            setPadding(0, dp(16), 0, 0)
        }

        box.addView(dlPercent)

        dlSize = label("", 13f, "#DBEAFE")
        box.addView(dlSize)

        installBtn = whitePill("ติดตั้ง").apply {
            visibility = View.GONE
            setOnClickListener { requestInstall() }
        }

        box.addView(
            installBtn,
            LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = dp(28)
            }
        )

        closeBtn = label(
            "ยกเลิก",
            15f,
            "#FFFFFF",
            true
        ).apply {
            setPadding(dp(24), dp(14), dp(24), dp(14))
            setOnClickListener {
                cancelDownload()
            }
        }

        box.addView(
            closeBtn,
            LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = dp(20)
            }
        )

        return box
    }

    private fun cancelDownload() {
        if (downloading) cancelled = true
        overlay.visibility = View.GONE
    }

    private fun mb(b: Long) =
        String.format("%.1f MB", b / 1048576.0)

    private fun nameFromUrl(url: String): String {
        val seg = Uri.parse(url).lastPathSegment ?: return "app.apk"
        return if (seg.contains('.')) seg else "app.apk"
    }

    private fun isDownloadUrl(u: Uri): Boolean {
        if (u.scheme != "https") return false
        val path = u.path ?: ""
        val host = u.host ?: ""
        return path.endsWith(".apk", true) ||
            (host.endsWith("supabase.co") && path.contains("/storage/"))
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)

        web = WebView(this)
        offline = buildOffline()
        overlay = buildOverlay()

        root.addView(
            web,
            FrameLayout.LayoutParams(-1, -1)
        )

        root.addView(
            offline,
            FrameLayout.LayoutParams(-1, -1)
        )

        root.addView(
            overlay,
            FrameLayout.LayoutParams(-1, -1)
        )

        setContentView(root)

        // System Bars
        WindowCompat.setDecorFitsSystemWindows(window, false)

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.BLACK

        WindowInsetsControllerCompat(window, root).apply {
            show(WindowInsetsCompat.Type.systemBars())
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // Navigation Bar Insets
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->

            val bottom = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars()
            ).bottom

            view.setPadding(0, 0, 0, bottom)

            insets
        }

        ViewCompat.requestApplyInsets(root)

        // WebView Settings
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowContentAccess = true

        web.addJavascriptInterface(
            Bridge(),
            "ForgeHubAndroid"
        )

        // ดักการดาวน์โหลดทุกแบบ แล้วโหลดในแอปแทน
        web.setDownloadListener { url, _, contentDisposition, mimetype, _ ->
            if (url.startsWith("https://")) {
                val fileName = URLUtil.guessFileName(url, contentDisposition, mimetype)
                startInstall(url, fileName, fileName.removeSuffix(".apk"))
            }
        }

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

                    Toast.makeText(
                        this@MainActivity,
                        "เปิดตัวเลือกไฟล์ไม่ได้",
                        Toast.LENGTH_SHORT
                    ).show()

                    false
                }
            }
        }

        web.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(
                v: WebView,
                r: android.webkit.WebResourceRequest
            ): Boolean {

                val u = r.url

                if (u.host == STORE_HOST) {
                    return false
                }

                // ลิงก์ไฟล์ APK: โหลดในแอป ไม่เด้งออกเบราว์เซอร์
                if (isDownloadUrl(u)) {
                    val name = nameFromUrl(u.toString())
                    startInstall(u.toString(), name, name.removeSuffix(".apk"))
                    return true
                }

                startActivity(
                    Intent(Intent.ACTION_VIEW, u)
                )

                return true
            }

            override fun onPageStarted(
                view: WebView?,
                url: String?,
                favicon: android.graphics.Bitmap?
            ) {
                super.onPageStarted(view, url, favicon)
                hadError = false
            }

            override fun onReceivedError(
                view: WebView?,
                request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                super.onReceivedError(view, request, error)

                if (request?.isForMainFrame == true) {
                    hadError = true
                    failedUrl = request.url.toString()
                    showOffline()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)

                if (!hadError) {
                    hideOffline()
                }
            }
        }

        // Back Button
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {

                override fun handleOnBackPressed() {
                    when {
                        overlay.visibility == View.VISIBLE ->
                            cancelDownload()

                        offline.visibility == View.VISIBLE ->
                            finish()

                        web.canGoBack() ->
                            web.goBack()

                        else ->
                            finish()
                    }
                }
            }
        )

        // Deep Link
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

        setIntent(intent)

        val deep = intent.data

        if (deep != null && deep.scheme == "forgehub") {
            handleDeepLink(deep)
        }
    }

    private fun handleDeepLink(uri: Uri) {
        val frag = uri.encodedFragment ?: return
        web.loadUrl("$STORE_URL/app-login#$frag")
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web.saveState(out)
    }

    inner class Bridge {

        @JavascriptInterface
        fun install(
            url: String,
            fileName: String,
            appName: String
        ) {
            runOnUiThread {
                startInstall(url, fileName, appName)
            }
        }

        @JavascriptInterface
        fun openExternal(url: String) {
            val u = Uri.parse(url)

            if (u.scheme == "https" && u.host == STORE_HOST) {
                runOnUiThread {
                    startActivity(
                        Intent(Intent.ACTION_VIEW, u)
                    )
                }
            }
        }
    }

    private fun startInstall(
        url: String,
        fileName: String,
        appName: String
    ) {

        val parsedUrl = Uri.parse(url)

        if (parsedUrl.scheme != "https" || parsedUrl.host.isNullOrBlank()) {
            Toast.makeText(
                this,
                "URL ดาวน์โหลดไม่ถูกต้อง",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        if (downloading) {
            Toast.makeText(
                this,
                "กำลังดาวน์โหลดอยู่",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        // เก็บไฟล์ไว้ในที่เก็บของแอป
        val dir = File(filesDir, "apks").apply { mkdirs() }

        val safe = fileName
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "app.apk" }

        val out = File(
            dir,
            if (safe.endsWith(".apk")) safe else "$safe.apk"
        )

        out.delete()

        cancelled = false
        downloading = true
        lastApk = null

        dlTitle.text = "กำลังดาวน์โหลด"
        dlName.text = appName
        dlPercent.text = "0%"
        dlSize.text = "กำลังเชื่อมต่อ…"
        dlBar.isIndeterminate = true
        dlBar.progress = 0
        installBtn.visibility = View.GONE
        closeBtn.text = "ยกเลิก"

        overlay.visibility = View.VISIBLE

        thread {

            var connection: HttpURLConnection? = null

            try {

                connection =
                    URL(url).openConnection() as HttpURLConnection

                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = true
                connection.connect()

                if (connection.responseCode !in 200..299) {
                    throw Exception(
                        "HTTP ${connection.responseCode}"
                    )
                }

                val total = connection.contentLengthLong

                runOnUiThread {
                    dlBar.isIndeterminate = total <= 0
                }

                connection.inputStream.use { input ->

                    out.outputStream().use { output ->

                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var n: Int

                        while (
                            input.read(buf).also { n = it } > 0
                        ) {

                            if (cancelled) {
                                out.delete()
                                return@thread
                            }

                            output.write(buf, 0, n)
                            done += n

                            runOnUiThread {

                                if (
                                    !cancelled &&
                                    overlay.visibility == View.VISIBLE
                                ) {

                                    if (total > 0) {

                                        val p =
                                            (done * 100 / total).toInt()

                                        dlBar.progress = p
                                        dlPercent.text = "$p%"

                                        dlSize.text =
                                            "${mb(done)} / ${mb(total)}"

                                    } else {
                                        dlSize.text = mb(done)
                                    }
                                }
                            }
                        }
                    }
                }

                if (cancelled) {
                    out.delete()
                    return@thread
                }

                runOnUiThread {
                    lastApk = out

                    dlTitle.text = "ดาวน์โหลดเสร็จแล้ว"
                    dlBar.isIndeterminate = false
                    dlBar.progress = 100
                    dlPercent.text = "100%"
                    dlSize.text = "บันทึกไว้ในแอปแล้ว (${mb(out.length())})"
                    installBtn.visibility = View.VISIBLE
                    closeBtn.text = "ปิด"
                }

            } catch (e: Exception) {

                out.delete()

                runOnUiThread {

                    overlay.visibility = View.GONE

                    if (!cancelled) {
                        Toast.makeText(
                            this,
                            "โหลดไม่สำเร็จ: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

            } finally {
                downloading = false
                connection?.disconnect()
            }
        }
    }

    private fun requestInstall() {

        val file = lastApk ?: return

        if (
            Build.VERSION.SDK_INT >= 26 &&
            !packageManager.canRequestPackageInstalls()
        ) {

            AlertDialog.Builder(this)
                .setTitle("อนุญาตการติดตั้ง")
                .setMessage(
                    "ต้องอนุญาตให้ ForgeHub ติดตั้งแอป (ทำครั้งเดียว) แล้วกดปุ่ม \"ติดตั้ง\" อีกครั้ง"
                )
                .setPositiveButton("ไปตั้งค่า") { _, _ ->
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
                .setNegativeButton("ยกเลิก", null)
                .show()

            return
        }

        launchInstaller(file)
    }

    private fun launchInstaller(file: File) {

        if (!file.exists() || file.length() == 0L) {
            Toast.makeText(
                this,
                "ไม่พบไฟล์ APK",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        try {

            val uri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                file
            )

            val i = Intent(
                Intent.ACTION_VIEW
            ).apply {

                setDataAndType(
                    uri,
                    "application/vnd.android.package-archive"
                )

                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
                )
            }

            startActivity(i)

        } catch (e: Exception) {

            Toast.makeText(
                this,
                "เปิดตัวติดตั้งไม่ได้: ${e.message}",
                Toast.LENGTH_LONG
            ).show()
        }
    }
}
