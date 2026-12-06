package com.aura.blackday

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var web: WebView
    @Volatile private var pendingCmd: Intent? = null

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val capLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val d = r.data
            if (r.resultCode == RESULT_OK && d != null) {
                send(svc(MediaProjectionService.ACTION_INIT)
                    .putExtra("resultCode", r.resultCode).putExtra("data", d))
                pendingCmd?.let { send(it) }
            }
            pendingCmd = null
        }

    private fun svc(action: String) =
        Intent(this, MediaProjectionService::class.java).setAction(action)

    private fun send(i: Intent) = ContextCompat.startForegroundService(this, i)

    private fun askCapture() = runOnUiThread {
        capLauncher.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
    }

    private fun cmd(i: Intent) {
        if (MediaProjectionService.active) send(i)
        else { pendingCmd = i; askCapture() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        permLauncher.launch(perms.toTypedArray())

        web = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                mediaPlaybackRequiresUserGesture = false
            }
            webViewClient = WebViewClient()
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread { request.grant(request.resources) }
                }
            }
            addJavascriptInterface(AuraBridge(), "AuraNative")
            loadUrl("file:///android_asset/index.html")
        }
        setContentView(web)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    inner class AuraBridge {
        @JavascriptInterface
        fun isNative(): Boolean = true

        @JavascriptInterface
        fun getInstalledAppsJson(): String {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val arr = JSONArray()
            val seen = HashSet<String>()
            for (ri in pm.queryIntentActivities(intent, 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg == packageName || !seen.add(pkg)) continue
                val icon = try {
                    val bos = ByteArrayOutputStream()
                    ri.loadIcon(pm).toBitmap(96, 96)
                        .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, bos)
                    Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                } catch (e: Exception) { "" }
                arr.put(JSONObject().apply {
                    put("name", ri.loadLabel(pm).toString())
                    put("pkg", pkg)
                    put("iconBase64", icon)
                })
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun launchApp(pkg: String): Boolean = try {
            packageManager.getLaunchIntentForPackage(pkg)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(it)
                true
            } ?: false
        } catch (e: Exception) { false }

        @JavascriptInterface
        fun openPermissions() {
            val uri = Uri.parse("package:$packageName")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }

        @JavascriptInterface
        fun startOverlay(): Boolean {
            if (!Settings.canDrawOverlays(this@MainActivity)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return false
            }
            ContextCompat.startForegroundService(
                this@MainActivity, Intent(this@MainActivity, OverlayService::class.java))
            return true
        }

        @JavascriptInterface
        fun stopOverlay() {
            stopService(Intent(this@MainActivity, OverlayService::class.java))
        }

        @JavascriptInterface
        fun requestScreenCapture(): Boolean {
            if (MediaProjectionService.active) return true
            pendingCmd = null
            askCapture()
            return false
        }

        @JavascriptInterface
        fun takeScreenshot() { cmd(svc(MediaProjectionService.ACTION_SCREENSHOT)) }

        @JavascriptInterface
        fun toggleRecord(fps: Int): Boolean {
            val on = !MediaProjectionService.recording
            cmd(svc(if (on) MediaProjectionService.ACTION_RECORD_START else MediaProjectionService.ACTION_RECORD_STOP)
                .putExtra("fps", fps))
            return on
        }

        @JavascriptInterface
        fun setLensZoom(zoom: Int) {
            cmd(svc(MediaProjectionService.ACTION_LENS).putExtra("zoom", zoom))
        }
    }
}
