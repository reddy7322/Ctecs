package com.example.network

import android.content.ComponentCallbacks2
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client & connection pool for CTECS.
 * Reusing a single ConnectionPool and Dispatcher across KML/KMZ import, Weather,
 * Offline Map Tiles, Chat, Admin Dashboard, Telemetry, and App Updates eliminates
 * duplicate thread pools, socket leaks, and TLS handshake overhead.
 */
object CtecsHttpClient {

    private val sharedConnectionPool = ConnectionPool(
        maxIdleConnections = 8,
        keepAliveDuration = 5L,
        timeUnit = TimeUnit.MINUTES
    )

    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 8
    }

    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun newBuilder(): OkHttpClient.Builder = shared.newBuilder()

    fun trimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            evictIdleConnections()
        }
    }

    fun evictIdleConnections() {
        try {
            sharedConnectionPool.evictAll()
        } catch (_: Throwable) {}
    }

    internal fun connectionPool(): ConnectionPool = sharedConnectionPool
}
