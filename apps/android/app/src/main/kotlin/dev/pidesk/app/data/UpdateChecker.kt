package dev.pidesk.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AvailableUpdate(
    val version: String,
    val url: String
)

object UpdateChecker {
    private const val LATEST_API = "https://api.github.com/repos/alxndrbauer/pi-desk/releases/latest"
    private const val ALLOWED_PREFIX = "https://github.com/alxndrbauer/pi-desk/releases/"

    fun isNewer(remote: String, current: String): Boolean {
        fun parse(raw: String): List<Int> =
            raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('-')
                .split('.')
                .map { it.toIntOrNull() ?: 0 }

        val r = parse(remote)
        val c = parse(current)
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    suspend fun checkLatest(currentVersion: String): AvailableUpdate? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Pi-Desk-Android/$currentVersion")
            }
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                    return@runCatching null
                }
                val tag = json.optString("tag_name", "").trim()
                val htmlUrl = json.optString("html_url", "").trim()
                if (tag.isEmpty() || !htmlUrl.startsWith(ALLOWED_PREFIX)) {
                    return@runCatching null
                }
                val normalized = tag.removePrefix("v").removePrefix("V")
                if (isNewer(normalized, currentVersion)) {
                    AvailableUpdate(version = normalized, url = htmlUrl)
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
