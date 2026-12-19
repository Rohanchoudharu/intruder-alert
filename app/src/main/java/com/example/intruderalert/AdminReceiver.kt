package com.example.intruderalert

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Android calls onPasswordFailed() every time a wrong PIN/pattern/password is entered on the lock screen. */
class AdminReceiver : DeviceAdminReceiver() {
    override fun onPasswordFailed(context: Context, intent: Intent) {
        ContextCompat.startForegroundService(
            context, Intent(context, IntruderService::class.java)
        )
    }
}
