package app.roadtrip.grid

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.util.Log
import app.roadtrip.engine.Fix

/**
 * Foreground service that feeds GPS fixes to the trip while a trip is running, so tracking continues when the app is
 * in the background (for example while Android Auto is in front). Uses the platform LocationManager: many head units
 * have no Google Play services.
 */
class LocationService : Service(), LocationListener {
    private var listening = false

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Trip tracking", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Roadtrip//Grid")
            .setContentText("Tracking your trip")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(1, n)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // After the system restarts us the process is fresh: load the stored trip so fixes have somewhere to go.
        TripRepository.ensureLoaded(this)
        if (!listening) {
            try {
                val lm = getSystemService(LocationManager::class.java)
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
                listening = true
            } catch (e: SecurityException) {
                Log.w(TAG, "no location permission", e); stopSelf()
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "no GPS provider on this device", e); stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onLocationChanged(loc: Location) {
        TripRepository.onFix(
            Fix(
                timeMs = System.currentTimeMillis(), // one clock for every event; head-unit clocks can disagree with GPS time
                lat = loc.latitude, lon = loc.longitude,
                speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else null,
                accuracyM = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
            ),
        )
    }

    @Deprecated("Required on API < 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    override fun onDestroy() {
        try { getSystemService(LocationManager::class.java).removeUpdates(this) } catch (_: SecurityException) {}
        listening = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "RoadtripGrid"
        private const val CHANNEL = "tracking"

        /** Safe to call anywhere: on Android 12+ a background start can be refused, which is logged, not fatal. */
        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, LocationService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (e: Exception) {
                Log.w(TAG, "cannot start location service now", e)
            }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LocationService::class.java)) }
    }
}
