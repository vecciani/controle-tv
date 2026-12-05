package com.controletv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import fi.iki.elonen.NanoHTTPD

/**
 * Keeps the server running in the background, even while another app is on screen.
 * Also brings our screen back whenever the Fire TV wakes up.
 */
class ControlService : Service() {
    private var server: ControlServer? = null
    private var airMouse: AirMouseReceiver? = null

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            MainActivity.open(context)
            Updater.checkSoon(context)
        }
    }

    override fun onCreate() {
        super.onCreate()
        RemoteImages.init(this)
        GooglePhotos.init(this)
        ScreenSaver.init(this)
        startForeground(NOTIFICATION_ID, notification())
        server = ControlServer(this, Pairing(this)).also {
            it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false)
        }
        airMouse = AirMouseReceiver(this, Pairing(this)).also { it.start() }
        // Generating the ADB key takes a moment the first time: keep it off the main thread
        Thread { Adb.init(this) }.start()
        Updater.startPeriodicChecks(this)
        startScreensaverTimer()
        startGuestQueue()
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    /** The visitors' song requests: each second, whether the current one ended and the next can start. */
    private fun startGuestQueue() {
        Thread {
            while (true) {
                Thread.sleep(1_000)
                runCatching { Guests.tick(this) }
            }
        }.apply { isDaemon = true; name = "guests" }.start()
    }

    /** Checks every 10 s whether the TV has been idle long enough for the screensaver. */
    private fun startScreensaverTimer() {
        Thread {
            var askedService = false
            var askedPhotos = false
            var askedAudio = false
            var askedHome = false
            var loops = 0
            while (true) {
                Thread.sleep(10_000)
                try {
                    // Once a minute: this week's AI suggestions, if they're due (in its own thread: it takes a while)
                    if (loops++ % 6 == 0 && !AiWeekly.generating) Thread { AiWeekly.tick(this) }.start()
                    // And the shared Google Photos album, every few hours
                    if (loops % 6 == 1 && !GooglePhotos.syncing) Thread { GooglePhotos.tick(this) }.start()
                    // Projector / TV box: make ours the default home screen once ADB is there
                    if (!askedHome && Adb.state == Adb.State.OK) { askedHome = true; HomeWatcher.ensureRealHome(this, withAdb = true) }
                    // "Bloqueio total" on, but Fire OS brought its home back: out again
                    if (loops % 6 == 3 && Adb.state == Adb.State.OK && HomeWatcher.fullLock(this)) HomeWatcher.keepLocked(this)
                    // Ours is the home screen but the service went off (an update, a crash): back on
                    if (!HomeWatcher.running && !askedService && Adb.state == Adb.State.OK &&
                        getSharedPreferences("home", MODE_PRIVATE).getBoolean("redirect", false)) {
                        askedService = true
                        HomeWatcher.setEnabled(true)
                    }
                    if (ScreenSaver.enabled(this) && Adb.state == Adb.State.OK) {
                        // The idle detection needs the accessibility service; photos need storage access
                        if (!HomeWatcher.running && !askedService) { askedService = true; HomeWatcher.enableForScreensaver(this) }
                        if (!askedPhotos && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            askedPhotos = true
                            Adb.shell("pm grant $packageName android.permission.READ_EXTERNAL_STORAGE")
                        }
                        // Following the beat of the music reads the sound output, which needs this permission
                        if (!askedAudio && ScreenSaver.followMusic(this) &&
                            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            askedAudio = true
                            Adb.shell("pm grant $packageName android.permission.RECORD_AUDIO")
                        }
                    }
                    // Without the service we can't tell a film from an idle TV: better not start
                    if (HomeWatcher.running) ScreenSaver.check(this)
                } catch (e: Exception) {
                    android.util.Log.w("ScreenSaver", "check failed", e)
                }
            }
        }.apply { name = "screensaver"; isDaemon = true; start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        unregisterReceiver(screenOn)
        server?.stop()
        airMouse?.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Controle TV", NotificationManager.IMPORTANCE_MIN)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Controle TV ativo")
            .setSmallIcon(R.drawable.ic_app)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "controle"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            val intent = Intent(context, ControlService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
