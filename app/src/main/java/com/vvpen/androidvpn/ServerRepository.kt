package com.vvpen.androidvpn

import android.content.Context
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

data class VpnServer(
    val name: String,
    val host: String,
    val port: Int
)

class ServerRepository(private val context: Context) {
    companion object {
        // Replace this URL with a JSON endpoint containing name, host, and port fields.
        private const val REMOTE_SERVER_URL =
            "https://raw.githubusercontent.com/nicehash82-del/VVPEN/main/servers.json"
    }

    fun loadServers(): List<VpnServer> {
        return loadRemoteServers() ?: loadBundledServers()
    }

    private fun loadRemoteServers(): List<VpnServer>? {
        return try {
            val connection = (URL(REMOTE_SERVER_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                null
            } else {
                val text = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                parseServers(text).takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadBundledServers(): List<VpnServer> {
        val text = context.assets.open("servers.json").bufferedReader().use { it.readText() }
        return parseServers(text)
    }

    private fun parseServers(text: String): List<VpnServer> {
        val result = mutableListOf<VpnServer>()
        val array = JSONArray(text)
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val host = item.optString("host").trim()
            val port = item.optInt("port", 1194)
            val name = item.optString("name").ifBlank { "$host:$port" }
            if (host.isNotBlank() && port in 1..65535) {
                result += VpnServer(name, host, port)
            }
        }
        return result
    }
}
