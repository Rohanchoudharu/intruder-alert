package com.example.intruderalert

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.media.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.File
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

class IntruderService : LifecycleService() {

    private var sirenThread: Thread? = null
    @Volatile private var sirenRunning = false
    private var player: MediaPlayer? = null
    private var rampBegin = 0L
    private val handler = Handler(Looper.getMainLooper())

    private val rampRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            val elapsed = (SystemClock.elapsedRealtime() - rampBegin) / 1000.0
            val v = START_VOLUME + (1f - START_VOLUME) * min(elapsed / RAMP_SECONDS, 1.0).toFloat()
            try { p.setVolume(v, v) } catch (e: IllegalStateException) { return }
            handler.postDelayed(this, 200)
        }
    }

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
        handler.postDelayed({ capturePhoto() }, 600)
        handler.postDelayed({ stopAlarm(); stopSelf() }, AUTO_STOP_MS)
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

    /** Uses the audio file the person picked; falls back to the generated siren if none is set. */
    private fun startAlarm() {
        val am = getSystemService(AudioManager::class.java)
        am.setStreamVolume(
            AudioManager.STREAM_ALARM, am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0
        )
        if (!startCustomSound()) startSiren()
    }

    private fun startCustomSound(): Boolean {
        val f = File(filesDir, CUSTOM_FILE)
        if (!f.exists() || f.length() == 0L) return false
        return try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
                )
                setDataSource(f.path)
                isLooping = true
                setVolume(START_VOLUME, START_VOLUME)
                prepare()
                start()
            }
            rampBegin = SystemClock.elapsedRealtime()
            handler.post(rampRunnable)
            true
        } catch (e: Exception) {
            try { player?.release() } catch (_: Exception) {}
            player = null
            false
        }
    }

    /** Generated siren: pitch wails up and down while the volume rises. */
    private fun startSiren() {
        sirenRunning = true
        sirenThread = Thread {
            val sampleRate = 22050
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()

            val chunk = ShortArray(1024)
            var phase = 0.0
            var t = 0.0
            val startMs = System.currentTimeMillis()

            while (sirenRunning) {
                val elapsed = (System.currentTimeMillis() - startMs) / 1000.0
                val vol = START_VOLUME + (1f - START_VOLUME) * min(elapsed / RAMP_SECONDS, 1.0).toFloat()
                track.setVolume(vol)

                for (i in chunk.indices) {
                    val sweep = 0.5 + 0.5 * sin(2 * PI * t / SWEEP_SECONDS - PI / 2)
                    val freq = LOW_HZ + (HIGH_HZ - LOW_HZ) * sweep
                    phase += 2 * PI * freq / sampleRate
                    if (phase > 2 * PI) phase -= 2 * PI
                    val sample = tanh(2.5 * sin(phase))
                    chunk[i] = (sample * 0.9 * Short.MAX_VALUE).toInt().toShort()
                    t += 1.0 / sampleRate
                }
                track.write(chunk, 0, chunk.size)
            }
            track.stop()
            track.release()
        }.also { it.start() }
    }

    private fun stopAlarm() {
        sirenRunning = false
        sirenThread = null
        handler.removeCallbacks(rampRunnable)
        player?.let {
            try { if (it.isPlaying) it.stop() } catch (_: Exception) {}
            try { it.release() } catch (_: Exception) {}
        }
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

    override fun onDestroy() {
        stopAlarm(); handler.removeCallbacksAndMessages(null); super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.intruderalert.STOP"
        const val CUSTOM_FILE = "custom_alarm"
        private const val CHANNEL = "intruder"
        private const val NOTIF_ID = 42

        private const val LOW_HZ = 700.0
        private const val HIGH_HZ = 1600.0
        private const val SWEEP_SECONDS = 1.6
        private const val START_VOLUME = 0.08f
        private const val RAMP_SECONDS = 20.0
        private const val AUTO_STOP_MS = 90_000L
    }
}
