package com.example.intruderalert

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val cBg = Color.parseColor("#0F172A")
    private val cCard = Color.parseColor("#1E293B")
    private val cMuted = Color.parseColor("#94A3B8")
    private val cGreen = Color.parseColor("#22C55E")
    private val cRed = Color.parseColor("#EF4444")
    private val cBlue = Color.parseColor("#3B82F6")

    private lateinit var banner: TextView
    private lateinit var permStatus: TextView
    private lateinit var permBtn: Button
    private lateinit var adminStatus: TextView
    private lateinit var adminBtn: Button
    private lateinit var photos: LinearLayout

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }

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
        background = bg(cCard)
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

        root.addView(text("Intruder Alert", 30f, bold = true))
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
        setup.addView(text("Setup", 18f, bold = true))
        permStatus = text("", 14f, bold = true)
        adminStatus = text("", 14f, bold = true)
        setup.addView(row("Camera & notifications", permStatus).apply { setPadding(0, dp(12), 0, 0) })
        permBtn = button("Grant permissions", cBlue) {
            val perms = mutableListOf(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            permLauncher.launch(perms.toTypedArray())
        }
        setup.addView(permBtn)
        setup.addView(row("Device admin", adminStatus).apply { setPadding(0, dp(16), 0, 0) })
        adminBtn = button("Enable device admin", cBlue) {
            startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, ComponentName(this@MainActivity, AdminReceiver::class.java))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Needed to detect wrong unlock attempts.")
            })
        }
        setup.addView(adminBtn)
        root.addView(setup)

        // Test card
        val test = card()
        test.addView(text("Test", 18f, bold = true))
        test.addView(button("Test alarm + photo", cGreen) {
            ContextCompat.startForegroundService(this, Intent(this, IntruderService::class.java))
        })
        test.addView(button("Stop alarm", cRed) {
            startService(Intent(this, IntruderService::class.java).setAction(IntruderService.ACTION_STOP))
        })
        root.addView(test)

        // Photos card
        val gallery = card()
        gallery.addView(text("Captured intruder photos", 18f, bold = true))
        photos = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gallery.addView(photos)
        root.addView(gallery)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(cBg)
            isFillViewport = true
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        refresh()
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
        permBtn.visibility = if (p) android.view.View.GONE else android.view.View.VISIBLE

        adminStatus.text = if (a) "Done" else "Needed"
        adminStatus.setTextColor(if (a) cGreen else cRed)
        adminBtn.visibility = if (a) android.view.View.GONE else android.view.View.VISIBLE

        val ok = p && a
        banner.text = if (ok) "PROTECTION ACTIVE" else "SETUP NEEDED"
        banner.background = bg(if (ok) Color.parseColor("#14532D") else Color.parseColor("#7F1D1D"))
        banner.setTextColor(if (ok) cGreen else Color.parseColor("#FCA5A5"))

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

        photos.addView(button("Delete all photos", Color.parseColor("#475569")) {
            getExternalFilesDir("intruders")?.listFiles()?.forEach { it.delete() }
            refresh()
        })
    }
}
