package com.vvpen.androidvpn

import android.app.Activity
import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private val vpnPermissionRequest = 1001
    private val repository by lazy { ServerRepository(this) }
    private var servers: List<VpnServer> = emptyList()
    private var isConnected = false

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == VpnClientService.ACTION_VPN_STATE) {
                updateConnectionUi(intent.getBooleanExtra(VpnClientService.EXTRA_CONNECTED, false))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                1002
            )
        }

        val connectButton = findViewById<Button>(R.id.connectButton)
        val serverSpinner = findViewById<Spinner>(R.id.serverSpinner)
        val loading = findViewById<ProgressBar>(R.id.loading)
        val statusText = findViewById<TextView>(R.id.statusText)

        connectButton.setOnClickListener {
            if (isConnected) {
                stopVpn()
            } else {
                requestVpnPermission {
                    val selected = serverSpinner.selectedItemPosition
                    if (servers.isNotEmpty() && selected in servers.indices) {
                        startVpn(servers[selected])
                    } else {
                        statusText.text = getString(R.string.status_no_servers)
                    }
                }
            }
        }

        CoroutineScope(Dispatchers.Main).launch {
            loading.visibility = View.VISIBLE
            val loaded = withContext(Dispatchers.IO) { repository.loadServers() }
            servers = loaded
            val names = loaded.map { it.name }
            serverSpinner.adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                names
            )
            loading.visibility = View.GONE
            statusText.text = if (loaded.isEmpty()) {
                getString(R.string.status_no_servers)
            } else {
                getString(R.string.status_ready)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        updateConnectionUi(VpnClientService.isRunning())
        val filter = IntentFilter(VpnClientService.ACTION_VPN_STATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(stateReceiver, filter)
        }
    }

    override fun onStop() {
        super.onStop()
        unregisterReceiver(stateReceiver)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == vpnPermissionRequest && resultCode == Activity.RESULT_OK) {
            pendingVpnAction?.invoke()
        } else if (requestCode == vpnPermissionRequest) {
            findViewById<TextView>(R.id.statusText).text =
                getString(R.string.status_permission_denied)
        }
        pendingVpnAction = null
    }

    private var pendingVpnAction: (() -> Unit)? = null

    private fun requestVpnPermission(action: () -> Unit) {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent == null) {
            action()
        } else {
            pendingVpnAction = action
            startActivityForResult(prepareIntent, vpnPermissionRequest)
        }
    }

    private fun startVpn(server: VpnServer) {
        val intent = Intent(this, VpnClientService::class.java).apply {
            action = VpnClientService.ACTION_CONNECT
            putExtra(VpnClientService.EXTRA_SERVER_HOST, server.host)
            putExtra(VpnClientService.EXTRA_SERVER_PORT, server.port)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun stopVpn() {
        startService(Intent(this, VpnClientService::class.java).apply {
            action = VpnClientService.ACTION_DISCONNECT
        })
    }

    private fun updateConnectionUi(connected: Boolean) {
        isConnected = connected
        val button = findViewById<Button>(R.id.connectButton)
        val statusText = findViewById<TextView>(R.id.statusText)
        val indicator = findViewById<View>(R.id.statusIndicator)

        button.text = getString(
            if (connected) R.string.disconnect else R.string.connect
        )
        statusText.text = getString(
            if (connected) R.string.status_connected else R.string.status_disconnected
        )
        indicator.setBackgroundResource(
            if (connected) R.drawable.status_connected else R.drawable.status_disconnected
        )
    }
}
