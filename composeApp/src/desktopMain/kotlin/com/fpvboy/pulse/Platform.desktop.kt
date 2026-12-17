package com.fpvboy.pulse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

actual fun platformName(): String = "Desktop JVM"

actual fun nowMs(): Long = System.currentTimeMillis()

actual fun openUrl(url: String) {
    val opened = runCatching {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(URI(url))
            true
        } else false
    }.getOrDefault(false)
    if (!opened) {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        val command = when {
            "win" in os -> listOf("cmd", "/c", "start", "", url)
            "mac" in os -> listOf("open", url)
            else -> listOf("xdg-open", url)
        }
        runCatching { ProcessBuilder(command).start() }
    }
}

actual fun platformStore(): KeyValueStore = object : KeyValueStore {
    private val dir: File by lazy {
        File(System.getProperty("user.home"), ".pulse-hn-kmp").apply { mkdirs() }
    }

    private fun fileFor(key: String): File =
        File(dir, key.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    override fun get(key: String): String? {
        val file = fileFor(key)
        return if (file.isFile) runCatching { file.readText() }.getOrNull() else null
    }

    override fun put(key: String, value: String?) {
        val file = fileFor(key)
        runCatching {
            if (value == null) file.delete() else file.writeText(value)
        }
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
