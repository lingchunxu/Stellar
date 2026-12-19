package roro.stellar.manager.util.update

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import roro.stellar.manager.nativecore.StellarNative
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

            val parsed = StellarNative.parseReleaseJson(responseBody)
            if (parsed == null || parsed.size < 4) {
                Log.e(TAG, "解析更新信息失败")
                return null
            }
            val versionCode = parsed[1].toIntOrNull() ?: 0
            if (versionCode <= 0) {
                Log.e(TAG, "解析 versionCode 失败")
                return null
            }
            return AppUpdate(parsed[0], versionCode, parsed[2], parsed[3])
        } catch (e: Exception) {
            Log.e(TAG, "$sourceName 检查更新失败: ${e.message}", e)
            return null
        }
    }

}
