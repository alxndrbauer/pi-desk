package dev.pidesk.app.data

import android.content.Context
import dev.pidesk.app.model.AuthKind
import dev.pidesk.app.model.ConnectionMode
import dev.pidesk.app.model.HostProfile
import org.json.JSONArray
import org.json.JSONObject

class HostStore(context: Context) {
    private val prefs = context.getSharedPreferences("pidesk_hosts", Context.MODE_PRIVATE)
    private val key = "hosts_json"

    val defaultDemoHost = HostProfile(
        id = "demo-pi5",
        name = "Demo Pi 5 (Homelab)",
        hostname = "pi5-homelab.local",
        mode = ConnectionMode.DEMO
    )

    fun loadHosts(): List<HostProfile> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val list = mutableListOf<HostProfile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val mode = runCatching { ConnectionMode.valueOf(obj.optString("mode", "SSH")) }
                .getOrDefault(ConnectionMode.SSH)
            val authKind = runCatching { AuthKind.valueOf(obj.optString("authKind", "SSH_KEY")) }
                .getOrDefault(AuthKind.SSH_KEY)
            val id = obj.optString("id", "").takeIf { it.isNotEmpty() } ?: continue
            val hostname = obj.optString("hostname", "").takeIf { it.isNotEmpty() } ?: continue
            val name = obj.optString("name", hostname).ifEmpty { hostname }
            list += HostProfile(
                id = id,
                name = name,
                hostname = hostname,
                port = obj.optInt("port", 22).takeIf { it in 1..65535 } ?: 22,
                username = obj.optString("username", "pi"),
                mode = mode,
                authKind = authKind,
                saveSudoPassword = obj.optBoolean("saveSudoPassword", false)
            )
        }
        if (!prefs.getBoolean("migrated_demo_removal", false)) {
            val removed = list.removeAll { it.id == defaultDemoHost.id }
            if (removed) {
                saveHosts(list)
            }
            prefs.edit().putBoolean("migrated_demo_removal", true).apply()
        }
        return list
    }

    fun saveHosts(hosts: List<HostProfile>) {
        val arr = JSONArray()
        hosts.forEach { h ->
            arr.put(
                JSONObject().apply {
                    put("id", h.id)
                    put("name", h.name)
                    put("hostname", h.hostname)
                    put("port", h.port)
                    put("username", h.username)
                    put("mode", h.mode.name)
                    put("authKind", h.authKind.name)
                    put("saveSudoPassword", h.saveSudoPassword)
                }
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
