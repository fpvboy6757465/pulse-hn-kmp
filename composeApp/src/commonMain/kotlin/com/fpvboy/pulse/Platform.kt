package com.fpvboy.pulse

interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

interface HttpFetcher {
    suspend fun get(url: String): String
}

expect fun platformName(): String
expect fun nowMs(): Long
expect fun openUrl(url: String)
expect fun platformStore(): KeyValueStore
expect fun platformFetcher(): HttpFetcher
