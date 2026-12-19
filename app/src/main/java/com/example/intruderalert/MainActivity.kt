package com.example.intruderalert

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "Intruder Alert\n\n1) Grant permissions\n2) Enable device admin (needed to detect wrong passwords)\n3) Test the alarm"
            textSize = 16f
        })

        fun button(label: String, action: () -> Unit) =
            layout.addView(Button(this).apply { text = label; setOnClickListener { action() } })

        button("1. Grant camera & notification permission") {
            permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.POST_NOTIFICATIONS))
        }
        button("2. Enable device admin") {
            val admin = ComponentName(this, AdminReceiver::class.java)
            startActivity(Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "Needed to detect wrong unlock attempts.")
            })
        }
        button("3. Test alarm + photo") {
            androidx.core.content.ContextCompat.startForegroundService(
                this, Intent(this, IntruderService::class.java))
        }
        button("Stop alarm") {
            startService(Intent(this, IntruderService::class.java)
                .setAction(IntruderService.ACTION_STOP))
        }
        setContentView(layout)
    }
}
