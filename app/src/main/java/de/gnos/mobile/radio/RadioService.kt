package de.gnos.mobile.radio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import de.gnos.mobile.BuildConfig
import de.gnos.mobile.MainActivity

/**
 * Vordergrunddienst: haelt die App bei offener Schnittstelle am Leben und wach.
 * Die Funkstrecke selbst gehoert dem Kern (GnosCore).
 */
class RadioService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val microphone = intent?.getBooleanExtra(EXTRA_MICROPHONE, false) ?: false
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: "Schnittstelle offen"
        createChannel(this)
        val types = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && microphone ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            else -> 0
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(this, text), types)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Vordergrunddienst nicht moeglich: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "gnosm:funk")
                .apply { acquire() }
        }
        // Neustart im Hintergrund darf das Mikrofon nicht oeffnen
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "gnosm"
        private const val CHANNEL_ID = "gnos_radio_channel"
        private const val POST_CHANNEL_ID = "gnos_post_channel"
        private const val NOTIFICATION_ID = 1001
        private const val POST_NOTIFICATION_BASE_ID = 2000
        private const val EXTRA_MICROPHONE = "microphone"
        private const val EXTRA_TEXT = "text"
        private var nextPostNotificationId = POST_NOTIFICATION_BASE_ID

        /** Nur aus dem Vordergrund aufrufen (Nutzer hat "Verbinden" gedrueckt). */
        fun start(context: Context, microphone: Boolean, text: String) {
            val intent = Intent(context, RadioService::class.java)
                .putExtra(EXTRA_MICROPHONE, microphone)
                .putExtra(EXTRA_TEXT, text)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: RuntimeException) {
                Log.e(TAG, "Dienststart nicht moeglich: ${e.message}")
            }
        }

        /** Text der Benachrichtigung aendern, auch im Hintergrund erlaubt. */
        fun update(context: Context, text: String) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, notification(context, text))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RadioService::class.java))
        }

        private fun createChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, "Funkstrecke", NotificationManager.IMPORTANCE_LOW)
            channel.description = "Dauerhafte Benachrichtigung bei offener Schnittstelle"
            manager.createNotificationChannel(channel)
        }

        private fun createPostChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                POST_CHANNEL_ID,
                "Neue Post",
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            channel.description = "Eingehende Mails, Chat-, Rundruf- und Convers-Nachrichten " +
                "(Anzeige und Vibration; die Hinweistoene spielt die App)"
            // Kanal bleibt ohne Systemton; die App spielt eigene, dezente Toene
            channel.setSound(null, null)
            channel.enableVibration(true)
            manager.createNotificationChannel(channel)
        }

        /** Zeigt eine Benachrichtigung ohne Systemton (Anzeige und Vibration; Ton spielt die App). */
        fun notifyPost(context: Context, title: String, text: String) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            createPostChannel(context)
            val open = PendingIntent.getActivity(
                context,
                1,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = NotificationCompat.Builder(context, POST_CHANNEL_ID)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setSound(null)
                .setDefaults(NotificationCompat.DEFAULT_VIBRATE)
                .build()
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val id = POST_NOTIFICATION_BASE_ID + ((nextPostNotificationId++ - POST_NOTIFICATION_BASE_ID) and 0x3F)
            manager.notify(id, notification)
        }

        private fun notification(context: Context, text: String): Notification {
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle("gnos mobile")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }

        /** Oeffnet den Systemdialog zum Ausschalten der Akku-Optimierung fuer diese App. */
        fun openBatteryOptimizationDialog(context: Context) {
            // Play-Fassung hat kein Sonderrecht; dort nur die allgemeine Liste oeffnen.
            if (BuildConfig.PLAY_BUILD) {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: ActivityNotFoundException) {
                    // Einstellungen nicht erreichbar
                }
                return
            }
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
            }
        }
    }
}
