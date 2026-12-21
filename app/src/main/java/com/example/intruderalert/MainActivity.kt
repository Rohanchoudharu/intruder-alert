package com.example.intruderalert

import android.Manifest
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val cBg = Color.parseColor("#070B08")
    private val cCard = Color.parseColor("#101A14")
    private val cMuted = Color.parseColor("#A9B8AE")
    private val cGreen = Color.parseColor("#22C55E")
    private val cRed = Color.parseColor("#EF4444")
    private val cAccent = Color.parseColor("#1E8E5A")
    private val cGold = Color.parseColor("#D4AF37")

    private lateinit var screen: FrameLayout
    private lateinit var banner: TextView
    private lateinit var permStatus: TextView
    private lateinit var permBtn: Button
    private lateinit var adminStatus: TextView
    private lateinit var adminBtn: Button
    private lateinit var photos: LinearLayout
    private lateinit var soundName: TextView

    private var homeView: FrameLayout? = null
    private var homeWeb: WebView? = null
    private var tts: TextToSpeech? = null
    private val uiHandler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

    private val pickAudio =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importSound(uri)
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int, radius: Int = 16) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun text(t: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(this).apply {
            text = t; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = bg(cCard).apply { setStroke(dp(1), Color.parseColor("#1F4D33")) }
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) }
    }

    private fun button(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f
        setTextColor(Color.WHITE); background = bg(color, 12)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ).apply { topMargin = dp(10) }
        setOnClickListener { onClick() }
    }

    private fun row(label: String, status: TextView): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(text(label, 16f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(status)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(48), dp(20), dp(32))
        }

        root.addView(text("Intruder Alert", 30f, cGold, true))
        root.addView(text("Photo + loud alarm on every wrong unlock attempt", 14f, cMuted))

        banner = text("", 16f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        root.addView(banner)
        root.addView(button("Open 3D home", Color.parseColor("#2B3A32")) { showHome() })

        // Setup card
        val setup = card()
        setup.addView(text("Setup", 18f, cGold, true))
        permStatus = text("", 14f, bold = true)
        adminStatus = text("", 14f, bold = true)
        setup.addView(row("Camera & notifications", permStatus).apply { setPadding(0, dp(12), 0, 0) })
        permBtn = button("Grant permissions", cAccent) {
            val perms = mutableListOf(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            permLauncher.launch(perms.toTypedArray())
        }
        setup.addView(permBtn)
        setup.addView(row("Device admin", adminStatus).apply { setPadding(0, dp(16), 0, 0) })
        adminBtn = button("Enable device admin", cAccent) {
            startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this@MainActivity, AdminReceiver::class.java))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Needed to detect wrong unlock attempts.")
            })
        }
        setup.addView(adminBtn)
        root.addView(setup)

        // Alarm sound card
        val sound = card()
        sound.addView(text("Alarm sound", 18f, cGold, true))
        soundName = text("", 14f, cMuted).apply { setPadding(0, dp(8), 0, 0) }
        sound.addView(soundName)
        sound.addView(button("Choose audio from phone", cAccent) {
            pickAudio.launch(arrayOf("audio/*"))
        })
        sound.addView(button("Use default siren", Color.parseColor("#2B3A32")) {
            File(filesDir, IntruderService.CUSTOM_FILE).delete()
            prefs.edit().remove("sound_name").apply()
            refresh()
        })
        root.addView(sound)

        // Test card
        val test = card()
        test.addView(text("Test", 18f, cGold, true))
        test.addView(button("Test alarm + photo", cGreen) {
            ContextCompat.startForegroundService(this, Intent(this, IntruderService::class.java))
        })
        test.addView(button("Stop alarm", cRed) {
            startService(Intent(this, IntruderService::class.java).setAction(IntruderService.ACTION_STOP))
        })
        root.addView(test)

        // Photos card
        val gallery = card()
        gallery.addView(text("Captured intruder photos", 18f, cGold, true))
        photos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gallery.addView(photos)
        root.addView(gallery)

        screen = FrameLayout(this)
        screen.addView(ScrollView(this).apply {
            setBackgroundColor(cBg)
            isFillViewport = true
            addView(root)
        })
        setContentView(screen)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (homeView != null) closeHome() else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState == null) showHome()
    }

    // ---------- 3D home page (assets/welcome.html shown in a WebView) ----------
    @SuppressLint("SetJavaScriptEnabled")
    private fun showHome() {
        if (homeView != null) return

        val web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#020503"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            webViewClient = object : WebViewClient() {
                override fun onReceivedError(
                    view: WebView?, request: WebResourceRequest?, error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        uiHandler.post {
                            Toast.makeText(
                                this@MainActivity,
                                "3D home page could not load (is assets/welcome.html added?)",
                                Toast.LENGTH_LONG
                            ).show()
                            closeHome()
                        }
                    }
                }
            }
            loadUrl("file:///android_asset/welcome.html")
        }

        val enter = Button(this).apply {
            text = "Control panel  \u203A"
            isAllCaps = false; textSize = 13f
            setTextColor(cGold)
            background = bg(Color.parseColor("#CC101A14"), 20).apply { setStroke(dp(1), cGold) }
            setPadding(dp(16), 0, dp(16), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), Gravity.TOP or Gravity.END
            ).apply { topMargin = dp(68); marginEnd = dp(16) }
            setOnClickListener { closeHome() }
        }

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#020503"))
            isClickable = true
            addView(web, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(enter)
        }
        homeWeb = web
        homeView = overlay
        screen.addView(overlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS && homeView != null) {
                tts?.language = Locale.US
                tts?.speak("Hello Master! Welcome to the security system.", TextToSpeech.QUEUE_FLUSH, null, "greet")
            }
        }
    }

    private fun closeHome() {
        val v = homeView ?: return
        val w = homeWeb
        homeView = null
        homeWeb = null
        tts?.stop()
        v.animate().alpha(0f).setDuration(400).withEndAction {
            (v.parent as? ViewGroup)?.removeView(v)
            w?.destroy()
        }.start()
    }

    // ---------- custom alarm sound ----------
    private fun queryName(uri: Uri): String? =
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && i >= 0) c.getString(i) else null
        }

    private fun importSound(uri: Uri) {
        val name = queryName(uri) ?: "Custom sound"
        Thread {
            var ok = true
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    File(filesDir, IntruderService.CUSTOM_FILE).outputStream().use { input.copyTo(it) }
                }
                prefs.edit().putString("sound_name", name).apply()
            } catch (e: Exception) {
                ok = false
            }
            runOnUiThread {
                if (!ok) Toast.makeText(this, "Could not load that audio file", Toast.LENGTH_LONG).show()
                refresh()
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        homeWeb?.onResume()
        refresh()
    }

    override fun onPause() {
        homeWeb?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        homeWeb?.destroy(); homeWeb = null
        tts?.stop(); tts?.shutdown(); tts = null
        super.onDestroy()
    }

    private fun permsGranted(): Boolean {
        val cam = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val notif = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return cam && notif
    }

    private fun adminActive(): Boolean {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        return dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))
    }

    private fun refresh() {
        val p = permsGranted()
        val a = adminActive()

        permStatus.text = if (p) "Done" else "Needed"
        permStatus.setTextColor(if (p) cGreen else cRed)
        permBtn.visibility = if (p) View.GONE else View.VISIBLE

        adminStatus.text = if (a) "Done" else "Needed"
        adminStatus.setTextColor(if (a) cGreen else cRed)
        adminBtn.visibility = if (a) View.GONE else View.VISIBLE

        val ok = p && a
        banner.text = if (ok) "PROTECTION ACTIVE" else "SETUP NEEDED"
        banner.background = bg(if (ok) Color.parseColor("#0B3D24") else Color.parseColor("#7F1D1D"))
        banner.setTextColor(if (ok) cGreen else Color.parseColor("#FCA5A5"))

        val hasCustom = File(filesDir, IntruderService.CUSTOM_FILE).exists()
        soundName.text = if (hasCustom)
            "Current: " + (prefs.getString("sound_name", null) ?: "Custom sound")
        else
            "Current: Siren (default, gets louder)"

        showPhotos()
    }

    private fun showPhotos() {
        photos.removeAllViews()
        val files = getExternalFilesDir("intruders")
            ?.listFiles { f -> f.extension == "jpg" }
            ?.sortedByDescending { it.lastModified() }
            ?.take(10) ?: emptyList<File>()

        if (files.isEmpty()) {
            photos.addView(text("No photos yet. They appear here after a wrong password.", 14f, cMuted)
                .apply { setPadding(0, dp(12), 0, 0) })
            return
        }

        val fmt = SimpleDateFormat("d MMM yyyy, HH:mm:ss", Locale.getDefault())
        for (f in files) {
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bmp = BitmapFactory.decodeFile(f.path, opts) ?: continue
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
            }
            item.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
            })
            item.addView(text(fmt.format(Date(f.lastModified())), 14f).apply {
                setPadding(dp(14), 0, 0, 0)
            })
            photos.addView(item)
        }

        photos.addView(button("Delete all photos", Color.parseColor("#2B3A32")) {
            getExternalFilesDir("intruders")?.listFiles()?.forEach { it.delete() }
            refresh()
        })
    }
}
