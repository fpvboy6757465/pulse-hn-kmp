package com.fpvboy.pulse

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object AndroidApp {
    lateinit var context: Context
}

actual fun platformName(): String = "Android"

actual fun nowMs(): Long = System.currentTimeMillis()

actual fun openUrl(url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        AndroidApp.context.startActivity(intent)
    }
}

actual fun platformStore(): KeyValueStore = object : KeyValueStore {
    private val prefs by lazy {
        AndroidApp.context.getSharedPreferences("pulse_hn_kmp", Context.MODE_PRIVATE)
    }

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(key: String, value: String?) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }
}

actual fun platformFetcher(): HttpFetcher = object : HttpFetcher {
    override suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Pulse-KMP/1.0")
            }
            val code = connection.responseCode
            if (code !in 200..299) throw HnApiException("Hacker News ответил кодом $code")
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (error: HnApiException) {
            throw error
        } catch (error: Exception) {
            throw HnApiException("Не удалось связаться с Hacker News")
        } finally {
            connection?.disconnect()
        }
    }
}
