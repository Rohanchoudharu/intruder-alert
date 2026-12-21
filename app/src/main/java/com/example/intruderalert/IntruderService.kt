package com.example.intruderalert

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.*
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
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
    private val prefs by lazy { getSharedPreferences("settings", Context.MODE_PRIVATE) }

    // email report state (all touched on the main thread)
    private var cycleActive = false
    private var locDone = false
    private var photoDone = false
    private var sentFlag = false
    private var foundLoc: Location? = null
    private var foundLocIsLast = false
    private var photoFile: File? = null

    private val rampRunnable = object : Runnable {
        override fun run() {
            val p = player ?: return
            val elapsed = (SystemClock.elapsedRealtime() - rampBegin) / 1000.0
            val v = START_VOLUME + (1f - START_VOLUME) * min(elapsed / RAMP_SECONDS, 1.0).toFloat()
            try { p.setVolume(v, v) } catch (e: IllegalStateException) { return }
            handler.postDelayed(this, 200)
        }
    }

    private fun granted(perm: String) =
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (intent?.action == ACTION_STOP) {
            stopAlarm(); stopSelf(); return START_NOT_STICKY
        }

        createChannel()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        startForeground(NOTIF_ID, buildNotification("Wrong password entered!", null), type)

        if (!sirenRunning && player == null) startAlarm()
        handler.postDelayed({ capturePhoto() }, 600)
        if (!cycleActive) beginEmailCycle()
        handler.postDelayed({ stopAlarm(); stopSelf() }, AUTO_STOP_MS)
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------------ photo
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
                        if (!photoDone) { photoFile = file; photoDone = true }
                        maybeSend()
                    }
                    override fun onError(e: ImageCaptureException) {
                        provider.unbindAll()
                        if (!photoDone) photoDone = true
                        maybeSend()
                    }
                }
            )
        }, ContextCompat.getMainExecutor(this))
    }

    // ------------------------------------------------------------------ location + email
    private fun beginEmailCycle() {
        val user = prefs.getString("email_user", "") ?: ""
        val pass = prefs.getString("email_pass", "") ?: ""
        val to = prefs.getString("email_to", "") ?: ""
        if (user.isBlank() || pass.isBlank() || to.isBlank()) return

        val now = System.currentTimeMillis()
        if (now - prefs.getLong("email_last_ms", 0L) < EMAIL_COOLDOWN_MS) return // avoid spamming
        prefs.edit().putLong("email_last_ms", now).apply()

        cycleActive = true
        locDone = false; photoDone = false; sentFlag = false
        foundLoc = null; photoFile = null

        fetchLocation { loc, isLast ->
            foundLoc = loc; foundLocIsLast = isLast; locDone = true
            maybeSend()
        }
        // failsafe: send whatever we have after 25 seconds
        handler.postDelayed({
            if (cycleActive && !sentFlag) { locDone = true; photoDone = true; maybeSend() }
        }, 25_000)
    }

    private fun fetchLocation(onResult: (Location?, Boolean) -> Unit) {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
            !granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            onResult(null, false); return
        }
        val lm = getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            try { lm.isProviderEnabled(it) } catch (e: Exception) { false }
        }
        var finished = false
        var listener: LocationListener? = null

        fun finish(l: Location?, last: Boolean) {
            if (finished) return
            finished = true
            listener?.let { try { lm.removeUpdates(it) } catch (e: Exception) {} }
            if (l != null) { onResult(l, last); return }
            var best: Location? = null
            for (p in providers + LocationManager.PASSIVE_PROVIDER) {
                val c = try { lm.getLastKnownLocation(p) } catch (e: Exception) { null }
                val b = best
                if (c != null && (b == null || c.time > b.time)) best = c
            }
            onResult(best, true)
        }

        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) { finish(location, false) }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        listener = l

        if (providers.isEmpty()) { finish(null, true); return }
        for (p in providers) {
            try { lm.requestLocationUpdates(p, 0L, 0f, l, Looper.getMainLooper()) } catch (e: Exception) {}
        }
        handler.postDelayed({ finish(null, true) }, 20_000)
    }

    private fun maybeSend() {
        if (!cycleActive || sentFlag || !locDone || !photoDone) return
        sentFlag = true

        val user = prefs.getString("email_user", "") ?: ""
        val pass = prefs.getString("email_pass", "") ?: ""
        val to = prefs.getString("email_to", "") ?: ""
        val body = buildBody(foundLoc, foundLocIsLast, photoFile != null)
        val photo = photoFile

        Thread {
            var err: String? = "unknown"
            for (i in 1..3) {
                try {
                    GmailSender.send(user, pass, to, "Intruder Alert: wrong password entered", body, photo)
                    err = null
                    break
                } catch (e: Exception) {
                    err = e.message ?: e.javaClass.simpleName
                    if (i < 3) try { Thread.sleep(8000) } catch (_: InterruptedException) {}
                }
            }
            val status = if (err == null)
                "Sent " + SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date())
            else "Failed: $err"
            prefs.edit().putString("email_status", status).apply()
            handler.post { cycleActive = false }
        }.start()
    }

    private fun buildBody(loc: Location?, isLast: Boolean, hasPhoto: Boolean): String {
        val sb = StringBuilder("Someone entered a wrong password on your phone.\n\n")
        sb.append("Time: ")
            .append(SimpleDateFormat("EEEE, d MMM yyyy HH:mm:ss", Locale.getDefault()).format(Date()))
            .append("\n")
        if (loc != null) {
            sb.append("Location: https://maps.google.com/?q=")
                .append(loc.latitude).append(",").append(loc.longitude).append("\n")
            sb.append("Accuracy: about ").append(loc.accuracy.toInt()).append(" m\n")
            if (isLast) {
                val mins = (System.currentTimeMillis() - loc.time) / 60000
                sb.append("Note: this is the last known location, about ").append(mins).append(" min old.\n")
            }
        } else {
            sb.append("Location: unavailable (turn on location and allow it \"all the time\").\n")
        }
        sb.append(if (hasPhoto) "A photo of the person is attached.\n" else "No photo could be taken.\n")
        return sb.toString()
    }

    // ------------------------------------------------------------------ sound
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

    // ------------------------------------------------------------------ notification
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
        private const val EMAIL_COOLDOWN_MS = 120_000L // at most one email every 2 minutes
    }
}

/** Sends an email through Gmail's SMTP server (smtp.gmail.com:465) using a Gmail App Password. */
object GmailSender {

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun wrap(s: String) = s.chunked(76).joinToString("\r\n")

    fun send(user: String, appPassword: String, to: String, subject: String, body: String, attachment: File?) {
        val socket = SSLSocketFactory.getDefault().createSocket("smtp.gmail.com", 465) as SSLSocket
        socket.soTimeout = 25_000
        socket.use { s ->
            s.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify("smtp.gmail.com", s.session)) {
                throw SSLPeerUnverifiedException("Could not verify smtp.gmail.com")
            }
            val reader = BufferedReader(InputStreamReader(s.inputStream, Charsets.US_ASCII))
            val writer = BufferedWriter(OutputStreamWriter(s.outputStream, Charsets.US_ASCII))

            fun read(expect: String) {
                var line: String
                while (true) {
                    line = reader.readLine() ?: throw IOException("Connection closed")
                    if (line.length < 4 || line[3] != '-') break
                }
                if (!line.startsWith(expect)) throw IOException("Gmail said: $line")
            }
            fun cmd(c: String, expect: String) {
                writer.write(c + "\r\n"); writer.flush(); read(expect)
            }

            read("220")
            cmd("EHLO localhost", "250")
            cmd("AUTH LOGIN", "334")
            cmd(b64(user.toByteArray()), "334")
            cmd(b64(appPassword.toByteArray()), "235")
            cmd("MAIL FROM:<$user>", "250")
            cmd("RCPT TO:<$to>", "250")
            cmd("DATA", "354")
            writer.write(buildMessage(user, to, subject, body, attachment))
            writer.write("\r\n.\r\n")
            writer.flush()
            read("250")
            try { cmd("QUIT", "221") } catch (_: Exception) {}
        }
    }

    private fun buildMessage(user: String, to: String, subject: String, body: String, attachment: File?): String {
        val boundary = "----IntruderAlert" + System.currentTimeMillis()
        val sb = StringBuilder()
        sb.append("From: Intruder Alert <").append(user).append(">\r\n")
        sb.append("To: <").append(to).append(">\r\n")
        sb.append("Subject: ").append(subject).append("\r\n")
        sb.append("Date: ").append(SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).format(Date())).append("\r\n")
        sb.append("MIME-Version: 1.0\r\n")
        sb.append("Content-Type: multipart/mixed; boundary=\"").append(boundary).append("\"\r\n\r\n")

        sb.append("--").append(boundary).append("\r\n")
        sb.append("Content-Type: text/plain; charset=UTF-8\r\n")
        sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
        sb.append(wrap(b64(body.toByteArray(Charsets.UTF_8)))).append("\r\n")

        if (attachment != null && attachment.exists()) {
            sb.append("--").append(boundary).append("\r\n")
            sb.append("Content-Type: image/jpeg; name=\"intruder.jpg\"\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n")
            sb.append("Content-Disposition: attachment; filename=\"intruder.jpg\"\r\n\r\n")
            sb.append(wrap(b64(attachment.readBytes()))).append("\r\n")
        }
        sb.append("--").append(boundary).append("--\r\n")
        return sb.toString()
    }
}
