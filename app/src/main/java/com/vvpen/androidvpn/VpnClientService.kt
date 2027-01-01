package com.vvpen.androidvpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class VpnClientService : VpnService() {
    companion object {
        const val ACTION_CONNECT = "com.vvpen.androidvpn.CONNECT"
        const val ACTION_DISCONNECT = "com.vvpen.androidvpn.DISCONNECT"
        const val ACTION_VPN_STATE = "com.vvpen.androidvpn.STATE"
        const val EXTRA_CONNECTED = "connected"
        const val EXTRA_SERVER_HOST = "server_host"
        const val EXTRA_SERVER_PORT = "server_port"
        private const val CHANNEL_ID = "vvpen_vpn"
        private const val NOTIFICATION_ID = 100
        @Volatile
        private var serviceRunning = false

        fun isRunning(): Boolean = serviceRunning
    }

    private var tunInterface: ParcelFileDescriptor? = null
    private var tunnelThread: Thread? = null
    private var tunnelSocket: DatagramSocket? = null
    private var tunnelSessionId = 0L
    private var running = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> stopVpn()
            ACTION_CONNECT -> {
                val host = intent.getStringExtra(EXTRA_SERVER_HOST) ?: return START_NOT_STICKY
                val port = intent.getIntExtra(EXTRA_SERVER_PORT, 1194)
                startVpn(host, port)
            }
            else -> if (!running) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startVpn(host: String, port: Int) {
        stopVpn(sendState = false)

        val builder = Builder()
            .setSession("VVPEN")
            .setMtu(1500)
            .addAddress("10.10.0.2", 32)
            .addDnsServer("1.1.1.1")
            .addDnsServer("1.0.0.1")
            .addRoute("0.0.0.0", 0)

        val interfaceDescriptor = builder.establish() ?: run {
            broadcastState(false)
            stopSelf()
            return
        }
        tunInterface = interfaceDescriptor
        running = true
        tunnelSessionId++
        val sessionId = tunnelSessionId
        serviceRunning = true
        startForeground(NOTIFICATION_ID, createNotification())
        broadcastState(true)

        tunnelThread = Thread {
            try {
                val socket = DatagramSocket()
                tunnelSocket = socket
                protect(socket)
                val serverAddress = InetAddress.getByName(host)

                val tunInput = interfaceDescriptor.fileDescriptor
                val socketBuffer = ByteArray(1500)
                val tunRead = tunInput
                val socketRead = socketBuffer

                val receiveThread = Thread {
                    val packetFromServer = DatagramPacket(socketRead, socketRead.size)
                    try {
                        while (running && tunnelSessionId == sessionId && !socket.isClosed) {
                            socket.receive(packetFromServer)
                            Os.write(tunRead, packetFromServer.data, 0, packetFromServer.length)
                            packetFromServer.length = socketRead.size
                        }
                    } catch (_: Exception) {
                        // Socket is closed during disconnect.
                    }
                }
                receiveThread.start()

                while (running && tunnelSessionId == sessionId) {
                    val data = ByteArray(1500)
                    val read = try {
                        Os.read(tunRead, data, 0, data.size)
                    } catch (_: Exception) {
                        -1
                    }
                    if (read > 0) {
                        val outbound = DatagramPacket(data, read, serverAddress, port)
                        socket.send(outbound)
                    } else if (read < 0) {
                        Thread.sleep(10)
                    }
                }
                receiveThread.interrupt()
            } catch (error: Exception) {
                broadcastState(false)
            } finally {
                if (running && tunnelSessionId == sessionId) stopVpn()
            }
        }.apply {
            name = "VVPEN-Tunnel"
            start()
        }
    }

    private fun stopVpn(sendState: Boolean = true) {
        running = false
        tunnelSessionId++
        serviceRunning = false
        tunnelSocket?.close()
        tunnelSocket = null
        tunnelThread?.interrupt()
        tunnelThread = null
        tunInterface?.close()
        tunInterface = null
        if (sendState) broadcastState(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopVpn()
    }

    override fun onDestroy() {
        stopVpn(sendState = false)
        super.onDestroy()
    }

    private fun broadcastState(connected: Boolean) {
        sendBroadcast(
            Intent(ACTION_VPN_STATE).apply {
                putExtra(EXTRA_CONNECTED, connected)
                setPackage(packageName)
            }
        )
    }

    private fun createNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.status_connected))
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }
}
