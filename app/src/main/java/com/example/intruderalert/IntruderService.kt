package com.example.intruderalert

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.*
import android.os.Handler
import android.os.Looper
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.File

class IntruderService : LifecycleService() {

    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopAlarm(); stopSelf(); return START_NOT_STICKY
        }

        createChannel()
        startForeground(
            NOTIF_ID, buildNotification("Wrong password entered!", null),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        )
        startAlarm()
        handler.postDelayed({ capturePhoto() }, 600)       // short delay lets camera exposure settle
        handler.postDelayed({ stopAlarm(); stopSelf() }, 60_000) // auto-stop after 60 s
        return START_NOT_STICKY
    }

    private fun capturePhoto() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val capture = ImageCapture.Builder().build()
            provider.unbindAll()
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, capture)

            val dir = getExternalFilesDir("intruders")!!.apply { mkdirs() }
            val file = File(dir, "intruder_${System.currentTimeMillis()}.jpg")

            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                        provider.unbindAll()
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        val bmp = BitmapFactory.decodeFile(file.path, opts)
                        getSystemService(NotificationManager::class.java)
                            .notify(NOTIF_ID, buildNotification("Photo of intruder captured", bmp))
                    }
                    override fun onError(e: ImageCaptureException) { provider.unbindAll() }
                }
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun startAlarm() {
        val am = getSystemService(AudioManager::class.java)
        am.setStreamVolume(
            AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0
        )
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        player = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            setDataSource(this@IntruderService, uri)
            isLooping = true
            prepare(); start()
        }
    }

    private fun stopAlarm() {
        player?.run { if (isPlaying) stop(); release() }
        player = null
    }

    private fun buildNotification(text: String, photo: android.graphics.Bitmap?): Notification {
        val stop = PendingIntent.getService(
            this, 0, Intent(this, IntruderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Security alert")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_pause, "Stop alarm", stop)
            .apply { photo?.let { setLargeIcon(it); setStyle(NotificationCompat.BigPictureStyle().bigPicture(it)) } }
            .build()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Intruder alerts", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    override fun onDestroy() { stopAlarm(); handler.removeCallbacksAndMessages(null); super.onDestroy() }

    companion object {
        const val ACTION_STOP = "com.example.intruderalert.STOP"
        private const val CHANNEL = "intruder"
        private const val NOTIF_ID = 42
    }
}
