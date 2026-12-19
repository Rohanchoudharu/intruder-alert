package com.example.intruderalert

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private val cBg = Color.parseColor("#070B08")
    private val cCard = Color.parseColor("#101A14")
    private val cMuted = Color.parseColor("#A9B8AE")
    private val cGreen = Color.parseColor("#22C55E")
    private val cRed = Color.parseColor("#EF4444")
    private val cAccent = Color.parseColor("#1E8E5A")
    private val cGold = Color.parseColor("#D4AF37")

    private lateinit var banner: TextView
    private lateinit var permStatus: TextView
    private lateinit var permBtn: Button
    private lateinit var adminStatus: TextView
    private lateinit var adminBtn: Button
    private lateinit var photos: LinearLayout
    private lateinit var soundName: TextView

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

        val screen = FrameLayout(this)
        screen.addView(ScrollView(this).apply {
            setBackgroundColor(cBg)
            isFillViewport = true
            addView(root)
        })
        if (savedInstanceState == null) screen.addView(buildWelcome())
        setContentView(screen)
    }

    // ---------- 3D welcome screen ----------
    private fun buildWelcome(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(cBg)
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(48), dp(24), dp(48))
        }
        col.addView(ShieldView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        })
        val hello = text("Hello, Master!", 34f, cGold, true).apply { gravity = Gravity.CENTER; alpha = 0f }
        val sub = text("Welcome to the security system", 17f, cMuted).apply {
            gravity = Gravity.CENTER; alpha = 0f; setPadding(0, dp(8), 0, 0)
        }
        val hint = text("Tap to continue", 12f, cMuted).apply {
            gravity = Gravity.CENTER; alpha = 0f; setPadding(0, dp(32), 0, 0)
        }
        col.addView(hello); col.addView(sub); col.addView(hint)
        overlay.addView(col)

        hello.animate().alpha(1f).setStartDelay(1200).setDuration(700).start()
        sub.animate().alpha(1f).setStartDelay(1900).setDuration(700).start()
        hint.animate().alpha(1f).setStartDelay(3000).setDuration(700).start()

        var closed = false
        val close = Runnable {
            if (!closed) {
                closed = true
                tts?.stop()
                overlay.animate().alpha(0f).setDuration(500).withEndAction {
                    (overlay.parent as? ViewGroup)?.removeView(overlay)
                }.start()
            }
        }
        overlay.setOnClickListener { close.run() }
        uiHandler.postDelayed(close, 6000)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS && !closed) {
                tts?.language = Locale.US
                tts?.speak("Hello Master! Welcome to the security system.", TextToSpeech.QUEUE_FLUSH, null, "greet")
            }
        }
        return overlay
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
        refresh()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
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

/**
 * A spinning 3D shield with a lock, drawn with simple 3D maths (no libraries).
 * The shield is a stack of layers, so it has real thickness when it turns.
 */
class ShieldView(context: Context) : View(context) {

    private val startTime = System.currentTimeMillis()
    private val layers = 18
    private val depth = 0.30f

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val smokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(26, 34, 197, 94) }
    private val whiteFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D4AF37") }
    private val lockStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = Color.parseColor("#D4AF37")
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val keyhole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B3D24") }
    private val path = Path()
    private val pt = FloatArray(3)
    private var ry = 0.0
    private var rx = 0.0
    private var unit = 1f

    private val outline = floatArrayOf(
        0f, -1f, 0.85f, -0.75f, 0.85f, 0.05f, 0.6f, 0.55f,
        0f, 1f, -0.6f, 0.55f, -0.85f, 0.05f, -0.85f, -0.75f
    )

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        unit = min(w, h) * 0.34f
        facePaint.pathEffect = CornerPathEffect(unit * 0.05f)
        edgePaint.pathEffect = CornerPathEffect(unit * 0.05f)
        edgePaint.strokeWidth = unit * 0.045f
        lockStroke.strokeWidth = unit * 0.07f
        glowPaint.shader = RadialGradient(
            w / 2f, h / 2f, unit * 1.8f, 0x6622C55E, 0x00000000, Shader.TileMode.CLAMP
        )
    }

    /** Rotates a point and puts it on screen. pt = (screenX, screenY, depth); bigger depth = farther. */
    private fun project(x: Float, y: Float, z: Float) {
        val px = x * unit; val py = y * unit; val pz = z * unit
        val cy = cos(ry).toFloat(); val sy = sin(ry).toFloat()
        val x1 = px * cy + pz * sy
        val z1 = -px * sy + pz * cy
        val cx = cos(rx).toFloat(); val sx = sin(rx).toFloat()
        val y2 = py * cx - z1 * sx
        val z2 = py * sx + z1 * cx
        val f = unit * 5f
        val s = f / (f + z2)
        pt[0] = width / 2f + x1 * s
        pt[1] = height / 2f + y2 * s
        pt[2] = z2
    }

    private fun layerZ(i: Int) = -depth / 2f + depth * i / (layers - 1f) // 0 = front face

    private fun layerDepth(i: Int): Float { project(0f, 0f, layerZ(i)); return pt[2] }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val r = Color.red(a) + ((Color.red(b) - Color.red(a)) * t).toInt()
        val g = Color.green(a) + ((Color.green(b) - Color.green(a)) * t).toInt()
        val bl = Color.blue(a) + ((Color.blue(b) - Color.blue(a)) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    private fun poly(c: Canvas, pts: FloatArray, z: Float, paint: Paint, close: Boolean) {
        path.reset()
        var k = 0
        while (k < pts.size) {
            project(pts[k], pts[k + 1], z)
            if (k == 0) path.moveTo(pt[0], pt[1]) else path.lineTo(pt[0], pt[1])
            k += 2
        }
        if (close) path.close()
        c.drawPath(path, paint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val t = (System.currentTimeMillis() - startTime) / 1000.0
        val intro = 2.2
        ry = if (t < intro) {
            val p = t / intro
            val e = 1 - (1 - p) * (1 - p) * (1 - p)
            -2 * PI * (1 - e)                       // spins in, then settles facing you
        } else 0.6 * sin((t - intro) * 1.3)         // then gently sways
        rx = 0.16 * sin(t * 0.8)

        canvas.drawCircle(width / 2f, height / 2f, unit * 1.8f, glowPaint)

        // drifting green smoke behind the shield
        for (n in 0 until 7) {
            val cx = width / 2f + (sin(t * 0.4 + n * 1.7) * unit * 1.2).toFloat()
            val cy = height / 2f + (cos(t * 0.3 + n * 2.1) * unit * 0.9).toFloat()
            val r = unit * (0.7f + 0.2f * sin(t * 0.7 + n).toFloat())
            canvas.drawCircle(cx, cy, r, smokePaint)
        }

        val order = (0 until layers).sortedByDescending { layerDepth(it) } // far to near
        val bright = Color.parseColor("#3DDC84")
        val dark = Color.parseColor("#0B3D24")

        for (i in order) {
            path.reset()
            var k = 0
            while (k < outline.size) {
                project(outline[k], outline[k + 1], layerZ(i))
                if (k == 0) path.moveTo(pt[0], pt[1]) else path.lineTo(pt[0], pt[1])
                k += 2
            }
            path.close()
            val f = i / (layers - 1f)
            val col = mix(bright, dark, min(1f, min(f, 1f - f) * 2f * 3f))
            facePaint.color = col; edgePaint.color = col
            canvas.drawPath(path, facePaint)
            canvas.drawPath(path, edgePaint)
        }

        // Lock on whichever face is nearest to you
        val nearest = order.last()
        val z = layerZ(nearest) + if (nearest == 0) -0.01f else 0.01f
        poly(canvas, floatArrayOf(-0.28f, -0.02f, 0.28f, -0.02f, 0.28f, 0.46f, -0.28f, 0.46f), z, whiteFill, true)

        val arc = FloatArray(30)
        for (n in 0 until 15) {
            val a = PI * n / 14.0
            arc[n * 2] = (0.18 * cos(a)).toFloat()
            arc[n * 2 + 1] = (-0.02 - 0.20 * sin(a)).toFloat()
        }
        poly(canvas, arc, z, lockStroke, false)

        val hole = FloatArray(24)
        for (n in 0 until 12) {
            val a = 2 * PI * n / 12.0
            hole[n * 2] = (0.06 * cos(a)).toFloat()
            hole[n * 2 + 1] = (0.20 + 0.06 * sin(a)).toFloat()
        }
        poly(canvas, hole, z, keyhole, true)

        postInvalidateOnAnimation()
    }
}
