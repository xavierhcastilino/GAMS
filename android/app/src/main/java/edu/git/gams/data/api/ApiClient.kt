package edu.git.gams.data.api

import edu.git.gams.BuildConfig
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object ApiClient {
    private const val BASE_URL = "https://gams-backend-keso.onrender.com/"
    private val lastWarmAtMs = AtomicLong(0L)

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        level = if (BuildConfig.DEBUG) {
            HttpLoggingInterceptor.Level.BODY
        } else {
            HttpLoggingInterceptor.Level.NONE
        }
    }

    private val okHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
        .retryOnConnectionFailure(true)
        .connectTimeout(40, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .writeTimeout(75, TimeUnit.SECONDS)
        .build()

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl(BASE_URL)
        .client(okHttpClient)
        .addConverterFactory(GsonConverterFactory.create())
        .build()

    val service: ApiService = retrofit.create(ApiService::class.java)

    /**
     * Silently wakes up the cloud backend (and asynchronously triggers face-service warmup)
     * without delaying user interaction. Throttled to at most once per [minIntervalMs].
     */
    suspend fun warmUpServices(minIntervalMs: Long = 3 * 60 * 1000L) {
        val now = System.currentTimeMillis()
        val prev = lastWarmAtMs.get()
        if (prev > 0L && now - prev < minIntervalMs) return
        if (!lastWarmAtMs.compareAndSet(prev, now)) return
        try {
            val res = service.getHealth()
            if (!res.isSuccessful) {
                lastWarmAtMs.set(0L)
            }
        } catch (_: Exception) {
            lastWarmAtMs.set(0L)
        }
    }
}
