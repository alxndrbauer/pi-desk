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
        fun splitSemver(raw: String): Pair<List<Int>, String?> {
            val clean = raw.trim().removePrefix("v").removePrefix("V")
            val core = clean.substringBefore('-').substringBefore('+')
            val pre = if ('-' in clean) clean.substringAfter('-').substringBefore('+') else null
            val nums = core.split('.').map { it.toIntOrNull() ?: 0 }
            return nums to pre?.takeIf { it.isNotEmpty() }
        }

        val (rNums, rPre) = splitSemver(remote)
        val (cNums, cPre) = splitSemver(current)
        val maxLen = maxOf(rNums.size, cNums.size)
        for (i in 0 until maxLen) {
            val rv = rNums.getOrElse(i) { 0 }
            val cv = cNums.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        if (rPre == null && cPre != null) return true
        if (rPre != null && cPre == null) return false
        if (rPre != null && cPre != null) {
            val rParts = rPre.split('.')
            val cParts = cPre.split('.')
            val preLen = maxOf(rParts.size, cParts.size)
            for (i in 0 until preLen) {
                val rp = rParts.getOrNull(i) ?: return false
                val cp = cParts.getOrNull(i) ?: return true
                val rInt = rp.toIntOrNull()
                val cInt = cp.toIntOrNull()
                val cmp = when {
                    rInt != null && cInt != null -> rInt.compareTo(cInt)
                    rInt != null -> -1
                    cInt != null -> 1
                    else -> rp.compareTo(cp)
                }
                if (cmp != 0) return cmp > 0
            }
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
