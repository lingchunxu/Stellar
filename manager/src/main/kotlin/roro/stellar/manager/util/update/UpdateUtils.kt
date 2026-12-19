package roro.stellar.manager.util.update

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

enum class UpdateSource(val displayName: String) {
    GITHUB("GitHub")
}

object UpdateUtils {

    private const val TAG = "UpdateUtils"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private const val GITHUB_API_URL =
        "https://api.github.com/repos/lingchunxu/Stellar/releases/latest"

    private fun parseVersionCode(tagName: String): Int {
        // 旧格式：v1.0.18(100180)
        Regex("\\((\\d+)\\)").find(tagName)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        // 新格式：v1.4 -> 1.4 (104000)，v1.2.1 -> 1.2.1 (102010)
        val version = tagName.removePrefix("v").substringBefore("-")
        val parts = version.split(".")
        if (parts.size >= 2) {
            val major = parts[0].toIntOrNull() ?: return -1
            val minor = parts[1].toIntOrNull() ?: return -1
            val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
            return major * 100000 + minor * 1000 + patch * 10
        }
        return -1
    }

    private fun parseVersionCodeFromBody(body: String): Int {
        Regex("(?i)versionCode\\s*[=:：]?\\s*(\\d+)").find(body)?.groupValues?.get(1)
            ?.toIntOrNull()?.let { return it }
        Regex("\\((\\d{5,})\\)").find(body)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return -1
    }

    private fun parseVersionName(tagName: String): String {
        return tagName.removePrefix("v").replace(Regex("\\(\\d+\\)"), "")
    }

    suspend fun getPreferredSource(): UpdateSource = UpdateSource.GITHUB

    suspend fun checkUpdate(source: UpdateSource? = null): AppUpdate? = withContext(Dispatchers.IO) {
        val actualSource = source ?: getPreferredSource()
        val url = GITHUB_API_URL
        fetchUpdate(url, actualSource.displayName)
    }

    private fun fetchUpdate(apiUrl: String, sourceName: String): AppUpdate? {
        try {
            val requestBuilder = Request.Builder().url(apiUrl).get()
            if (apiUrl == GITHUB_API_URL) {
                requestBuilder.header("Accept", "application/vnd.github+json")
            }

            val response = client.newCall(requestBuilder.build()).execute()
            if (!response.isSuccessful) {
                Log.e(TAG, "$sourceName 获取更新信息失败，响应码: ${response.code}")
                return null
            }

            val responseBody = response.body?.string()
            if (responseBody.isNullOrEmpty()) {
                Log.e(TAG, "响应内容为空")
                return null
            }

            val json = JSONObject(responseBody)
            val tagName = json.optString("tag_name", "")
            val body = json.optString("body", "")
            val versionCode = parseVersionCodeFromBody(body).takeIf { it > 0 }
                ?: parseVersionCode(tagName)
            val versionName = parseVersionName(tagName)
            val downloadUrl = findApkDownloadUrl(json.optJSONArray("assets"))

            return if (versionCode > 0) {
                AppUpdate(versionName, versionCode, body, downloadUrl)
            } else {
                Log.e(TAG, "解析 versionCode 失败，tag: $tagName")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "$sourceName 检查更新失败: ${e.message}", e)
            return null
        }
    }

    private fun findApkDownloadUrl(assets: org.json.JSONArray?): String {
        if (assets == null || assets.length() == 0) return ""
        var fallback: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name", "")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url", "")
            // 优先使用 release 包，避免把 debug 包推给用户。
            if (name.contains("release", ignoreCase = true)) return url
            if (fallback == null && !name.contains("debug", ignoreCase = true)) fallback = url
        }
        return fallback ?: assets.let { array ->
            for (i in 0 until array.length()) {
                val asset = array.getJSONObject(i)
                if (asset.optString("name", "").endsWith(".apk", ignoreCase = true)) {
                    return asset.optString("browser_download_url", "")
                }
            }
            ""
        }
    }
}
