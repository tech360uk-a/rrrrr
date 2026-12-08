package com.example.gateway.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Dynamically rewrites host/scheme/port based on the active ALO Labs server URL
 * configured by the operator (defaults to https://alolabs.net).
 */
class DynamicBaseUrlInterceptor(
    @Volatile var baseUrl: String = "https://alolabs.net"
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val original = chain.request()
        val targetBase = baseUrl.trim().trimEnd('/').toHttpUrlOrNull()
        if (targetBase == null) {
            return chain.proceed(original)
        }
        val newUrl = original.url.newBuilder()
            .scheme(targetBase.scheme)
            .host(targetBase.host)
            .port(targetBase.port)
            .build()
        val updatedRequest = original.newBuilder()
            .url(newUrl)
            .header("Accept", "application/json")
            .header("User-Agent", "ALO-Labs-Android-Gateway/1.0")
            .build()
        return chain.proceed(updatedRequest)
    }
}

class AloNetworkClient {
    val baseUrlInterceptor = DynamicBaseUrlInterceptor()

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        // Security: never log sensitive auth or signature headers
        redactHeader("Authorization")
        redactHeader("X-ALO-Signature")
        redactHeader("Cookie")
    }

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(baseUrlInterceptor)
        .addInterceptor(loggingInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val httpClient: OkHttpClient
        get() = okHttpClient

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl("https://alolabs.net/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    val api: AloGatewayApiService = retrofit.create(AloGatewayApiService::class.java)

    val callingApi: com.example.gateway.calling.remote.AloCallingApiService =
        retrofit.create(com.example.gateway.calling.remote.AloCallingApiService::class.java)

    fun updateBaseUrl(url: String) {
        val trimmed = url.trim().trimEnd('/')
        if (trimmed.startsWith("https://")) {
            baseUrlInterceptor.baseUrl = trimmed
        }
    }
}
