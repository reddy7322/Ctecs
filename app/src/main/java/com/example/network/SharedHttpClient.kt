package com.example.network

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Process-wide shared OkHttp foundation so weather, map tiles, update checks,
 * guide fetches, and KML/KMZ URL imports reuse one ConnectionPool, TLS session cache,
 * and Dispatcher thread pool instead of spawning redundant clients and threads.
 */
object SharedHttpClient {

    private val sharedDispatcher: Dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 6
        }
    }

    private val sharedConnectionPool: ConnectionPool by lazy {
        ConnectionPool(8, 5, TimeUnit.MINUTES)
    }

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(sharedDispatcher)
            .connectionPool(sharedConnectionPool)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun newClientBuilder(): OkHttpClient.Builder = baseClient.newBuilder()
}
