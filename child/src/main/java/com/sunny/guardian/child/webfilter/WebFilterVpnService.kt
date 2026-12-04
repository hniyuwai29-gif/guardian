package com.sunny.guardian.child.webfilter

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sunny.guardian.child.R
import com.sunny.guardian.child.polish.ChildSetupActivity
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class WebFilterVpnService : VpnService() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — WebFilterVpnService")
    }

    private var tunnel: ParcelFileDescriptor? = null
    private var reader: Thread? = null
    private val upstream = ThreadPoolExecutor(
        4, 4, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32),
        ThreadPoolExecutor.DiscardPolicy()
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISMISSED) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.web_filter_title), NotificationManager.IMPORTANCE_LOW)
        )
        val openSetup = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, ChildSetupActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val dismiss = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, WebFilterVpnService::class.java).setAction(ACTION_DISMISSED),
            PendingIntent.FLAG_IMMUTABLE
        )
        startForeground(NOTIFICATION_ID, NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(getString(R.string.web_filter_title))
            .setContentText(getString(R.string.web_filter_running))
            .setContentIntent(openSetup)
            .setDeleteIntent(dismiss)
            .setOngoing(true)
            .build())

        if (WebFilterMonitor.settings?.enabled != true || prepare(this) != null || !notificationsAvailable(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (tunnel != null) return START_NOT_STICKY

        try {
            // DNS only. Inspecting HTTPS page content requires breaking TLS. Custom DNS,
            // DoH, direct IP connections and another VPN can bypass this split tunnel.
            val descriptor = Builder()
                .setSession(getString(R.string.web_filter_title))
                .setConfigureIntent(openSetup)
                .setMtu(DnsPacket.MTU)
                .addAddress("192.0.2.1", 32)
                .addDnsServer(DnsPacket.RESOLVER)
                .addRoute(DnsPacket.RESOLVER, 32)
                .allowFamily(OsConstants.AF_INET6)
                // Keep pairing and Firestore reachable even if their domains are blocked.
                .addDisallowedApplication(packageName)
                .establish()
            if (descriptor == null) {
                stopSelf()
            } else {
                tunnel = descriptor
                DomainHistoryRecorder.start(this)
                reader = thread(name = "Guardian DNS tunnel") { readQueries(descriptor) }
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not establish DNS VPN", error)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun readQueries(descriptor: ParcelFileDescriptor) {
        val fd = descriptor.fileDescriptor
        val buffer = ByteArray(DnsPacket.MTU)
        val poll = StructPollfd().apply {
            this.fd = fd
            events = OsConstants.POLLIN.toShort()
        }
        try {
            while (!Thread.currentThread().isInterrupted) {
                if (Os.poll(arrayOf(poll), 500) == 0) continue
                if (poll.revents.toInt() and OsConstants.POLLIN == 0) break
                val size = Os.read(fd, buffer, 0, buffer.size)
                if (size <= 0) break
                val packet = DnsPacket.parse(buffer, size) ?: continue
                val settings = WebFilterMonitor.settings ?: continue
                if (!settings.enabled) continue
                if (settings.blocks(packet.domain)) {
                    DomainHistoryRecorder.record(packet.domain, true)
                    writeReply(descriptor, packet, packet.errorResponse(3))
                    continue
                }
                upstream.execute {
                    val latest = WebFilterMonitor.settings
                    if (latest?.enabled != true) return@execute
                    val blocked = latest.blocks(packet.domain)
                    val payload = if (blocked) packet.errorResponse(3)
                        else forward(packet.query) ?: packet.errorResponse(2)

                    val current = WebFilterMonitor.settings
                    if (current?.enabled == true) {
                        val finalBlocked = blocked || current.blocks(packet.domain)
                        DomainHistoryRecorder.record(packet.domain, finalBlocked)
                        writeReply(descriptor, packet, if (current.blocks(packet.domain)) packet.errorResponse(3) else payload)
                    }
                }
            }
        } catch (error: Exception) {
            if (fd.valid()) Log.w(TAG, "DNS VPN reader stopped", error)
        } finally {
            ContextCompat.getMainExecutor(this).execute { if (tunnel === descriptor) stopSelf() }
        }
    }

    private fun writeReply(descriptor: ParcelFileDescriptor, packet: DnsPacket, payload: ByteArray) {
        val reply = packet.response(payload)
        try {
            Os.write(descriptor.fileDescriptor, reply, 0, reply.size)
        } catch (_: android.system.ErrnoException) {
            // The nonblocking tunnel can be full or closed. The resolver can retry.
        } catch (_: java.io.InterruptedIOException) {
            Thread.currentThread().interrupt()
        }
    }

    @Suppress("DEPRECATION")
    private fun forward(query: ByteArray): ByteArray? {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val active = connectivity.activeNetwork
        val candidates = (listOfNotNull(active) + connectivity.allNetworks)
            .distinct()
            .mapNotNull { network ->
                val capabilities = connectivity.getNetworkCapabilities(network) ?: return@mapNotNull null
                if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                    !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                ) return@mapNotNull null
                network to (network == active || capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            }
            .sortedByDescending { it.second }

        // Forward only to DNS servers advertised by the underlying network; bind and
        // protect the socket so these packets cannot loop into the VPN.
        val (network, _) = candidates.firstOrNull { (candidate, _) ->
            connectivity.getLinkProperties(candidate)?.dnsServers?.isNotEmpty() == true
        } ?: return null
        val servers = connectivity.getLinkProperties(network)?.dnsServers.orEmpty()
        for (server in servers.take(2)) {
            try {
                DatagramSocket().use { socket ->
                    if (!protect(socket)) return null
                    network.bindSocket(socket)
                    socket.connect(InetSocketAddress(server, 53))
                    socket.soTimeout = 1500
                    socket.send(DatagramPacket(query, query.size))
                    val response = ByteArray(DnsPacket.MTU - 28)
                    val reply = DatagramPacket(response, response.size)
                    socket.receive(reply)
                    if (reply.length >= 12 && response[0] == query[0] && response[1] == query[1] &&
                        response[2].toInt() and 0x80 != 0
                    ) return response.copyOf(reply.length)
                }
            } catch (_: IOException) {
                // Try the next configured server.
            } catch (_: SecurityException) {
                return null
            }
        }
        return null
    }

    override fun onRevoke() {
        stopSelf()
    }

    override fun onDestroy() {
        DomainHistoryRecorder.stop()
        reader?.interrupt()
        upstream.shutdownNow()
        runCatching { tunnel?.close() }
        tunnel = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — WebFilterVpnService")
    }

    companion object {
        const val CHANNEL_ID = "guardian_web_filter"
        private const val NOTIFICATION_ID = 1801
        private const val ACTION_DISMISSED = "com.sunny.guardian.child.WEB_FILTER_DISMISSED"
        private const val TAG = "GuardianWebFilter"

        fun notificationsAvailable(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
}
