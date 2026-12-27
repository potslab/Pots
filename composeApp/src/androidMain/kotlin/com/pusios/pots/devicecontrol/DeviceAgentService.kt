package com.pusios.pots.devicecontrol

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import com.pusios.pots.shared.R
import java.io.File
import java.net.BindException
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Foreground service that keeps the Pots Device Agent reachable on the LAN.
 *
 * The agent is opt-in: it only starts from an enrolled, enabled identity ([AndroidDeviceAgent]).
 * The notification is permanent while the agent serves (Android requires it for a foreground
 * service) and opens the app; stopping the service closes the port and the mDNS responder.
 *
 * Re-enrolment (another controller, fresh identity) rewrites `agent-identity.json` while this
 * service may already be running, so every start command compares the enrolment on disk with the
 * one being served ([agentServingNeedsRestart]) and rebuilds the socket server, trust anchor and
 * mDNS responder when it changed.
 */
class DeviceAgentService : Service() {

    private val lock = Any()
    private var destroyed = false
    private var foregroundStarted = false

    /** Bumped on every launch and on destroy; a worker only installs its server if still current. */
    private var generation = 0
    private var served: EnrolledAgent? = null
    private var server: DeviceAgentSocketServer? = null
    private var responder: DeviceMdnsResponder? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var worker: Thread? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val foreground =
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIFICATION_ID, buildNotification())
                }
            }.isSuccess
        if (!foreground) {
            stopSelf()
            return
        }
        foregroundStarted = true
        val enrolled = AndroidDeviceAgent.enrollment(this)
        if (enrolled == null) {
            AndroidDeviceAgent.markRunning(null)
            stopSelf()
            return
        }
        launch(enrolled)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!foregroundStarted) {
            // onCreate could not go foreground or had nothing to serve: never start a server
            // without the permanent notification, even if this command arrives while stopping.
            stopSelf()
            return START_NOT_STICKY
        }
        val stored = AndroidDeviceAgent.enrollment(this)
        if (stored == null) {
            AndroidDeviceAgent.markRunning(null)
            stopSelf()
            return START_NOT_STICKY
        }
        val restart = synchronized(lock) { agentServingNeedsRestart(served?.servingKey, stored.servingKey) }
        if (restart) launch(stored)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val lockToRelease: WifiManager.MulticastLock?
        synchronized(lock) {
            // The start thread may still be binding the socket or registering the responder:
            // `destroyed` plus the bumped generation make it close whatever it creates after
            // this point.
            destroyed = true
            generation += 1
            served = null
            responder?.stop()
            responder = null
            server?.stop()
            server = null
            lockToRelease = multicastLock
            multicastLock = null
        }
        lockToRelease?.let { lock -> runCatching { lock.release() } }
        AndroidDeviceAgent.markRunning(null)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    /**
     * Tears down whatever the previous identity was serving and starts a worker for [enrolled].
     * Safe to call from [onCreate] and from a re-enrolment start command.
     */
    private fun launch(enrolled: EnrolledAgent) {
        val previousLock: WifiManager.MulticastLock?
        val launchedGeneration: Int
        synchronized(lock) {
            if (destroyed) return
            responder?.stop()
            responder = null
            server?.stop()
            server = null
            previousLock = multicastLock
            multicastLock = null
            served = enrolled
            generation += 1
            launchedGeneration = generation
        }
        previousLock?.let { lock -> runCatching { lock.release() } }
        AndroidDeviceAgent.markRunning(null)
        val thread =
            Thread({ startAgent(enrolled, launchedGeneration) }, "pots-agent-service").apply {
                isDaemon = true
                start()
            }
        synchronized(lock) {
            if (!destroyed && generation == launchedGeneration) worker = thread
        }
    }

    private fun startAgent(
        enrolled: EnrolledAgent,
        launchedGeneration: Int,
    ) {
        try {
            val dataDir = AndroidDeviceAgent.dataDir(this).also { it.mkdirs() }
            val tools = AndroidDeviceAgent.tools(this, enrolled)
            val audit = DeviceAuditLog(File(dataDir, AndroidDeviceAgent.AUDIT_FILE))
            val created = DeviceAgentSocketServer(
                identity = enrolled.identity,
                provisioning = enrolled.provisioning,
                announcement = enrolled.announcement,
                tools = tools,
                audit = audit,
                host = "0.0.0.0",
                port = DeviceControlProtocol.DEFAULT_PORT,
            )
            val started =
                try {
                    created.start()
                    created
                } catch (_: BindException) {
                    // Someone else holds the default port: fall back to an ephemeral one. mDNS
                    // carries the actual port in its SRV record, and discovery scans this port
                    // only through that announcement.
                    val fallback = DeviceAgentSocketServer(
                        identity = enrolled.identity,
                        provisioning = enrolled.provisioning,
                        announcement = enrolled.announcement,
                        tools = tools,
                        audit = audit,
                        host = "0.0.0.0",
                        port = 0,
                    )
                    fallback.start()
                    fallback
                }
            val stale =
                synchronized(lock) {
                    if (destroyed || generation != launchedGeneration) {
                        true
                    } else {
                        server = started
                        false
                    }
                }
            if (stale) {
                // Destroyed or superseded by a newer identity while the socket was being bound:
                // close it instead of leaving a bound port and an mDNS responder running for an
                // identity the service no longer serves.
                started.stop()
                return
            }
            AndroidDeviceAgent.markRunning(started.boundPort)
            AndroidDeviceAgent.recordError(this, null)
            startMdns(enrolled, started.boundPort, launchedGeneration)
        } catch (e: Exception) {
            val stale = synchronized(lock) { destroyed || generation != launchedGeneration }
            if (stale) return
            AndroidDeviceAgent.recordError(this, e.message ?: "device agent failed to start")
            AndroidDeviceAgent.markRunning(null)
            stopSelf()
        }
    }

    private fun startMdns(
        enrolled: EnrolledAgent,
        boundPort: Int,
        launchedGeneration: Int,
    ) {
        if (synchronized(lock) { destroyed || generation != launchedGeneration }) return
        val ipv4 = lanIpv4() ?: return
        acquireMulticastLock(launchedGeneration)
        val created =
            DeviceMdnsResponder(
                announcement = enrolled.announcement,
                port = boundPort,
                ipv4 = ipv4.address,
                hostName = "${enrolled.name.lowercase().replace(Regex("[^a-z0-9-]"), "-")}.local",
            )
        try {
            created.start()
        } catch (_: Exception) {
            // No multicast on this network: the controller's address scan still finds us.
            return
        }
        val stale =
            synchronized(lock) {
                if (destroyed || generation != launchedGeneration) {
                    true
                } else {
                    responder = created
                    false
                }
            }
        if (stale) created.stop()
    }

    private fun acquireMulticastLock(launchedGeneration: Int) {
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        val acquired =
            runCatching {
                wifi.createMulticastLock(MULTICAST_LOCK_TAG).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull() ?: return
        val stale =
            synchronized(lock) {
                if (destroyed || generation != launchedGeneration) {
                    true
                } else {
                    multicastLock = acquired
                    false
                }
            }
        if (stale) runCatching { acquired.release() }
    }

    private fun lanIpv4(): Inet4Address? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { DeviceLanGuard.isLanOrLoopback(it) && !it.isLoopbackAddress }
    } catch (_: Exception) {
        null
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.device_agent_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.device_agent_channel_description)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val intent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // The consents the agent needs (Accessibility service, MediaProjection) can only be
        // given by the owner on the device: the notification opens the agent setup screen.
        val setupIntent = PendingIntent.getActivity(
            this,
            1,
            deviceAgentSetupIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val setupAction = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_manage),
            getString(R.string.device_agent_open_setup),
            setupIntent,
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.device_agent_notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentIntent(pendingIntent)
            .addAction(setupAction)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "pots_device_agent"
        const val NOTIFICATION_ID = 9003
        private const val MULTICAST_LOCK_TAG = "pots-device-agent-mdns"
    }
}
