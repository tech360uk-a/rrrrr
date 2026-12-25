package com.example.gateway.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

class AloNetworkClient {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val loggingInterceptor = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        // Security: never log sensitive auth or signature headers
        redactHeader("Authorization")
        redactHeader("X-API-Key")
        redactHeader("X-ALO-Auth-Token")
        redactHeader("X-ALO-Signature")
        redactHeader("Cookie")
    }

    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(loggingInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false) // Never replay bearer tokens or signatures to a redirected origin.
        .followSslRedirects(false)
        .build()

    /** Executes a hardened HTTP request without redirects or credential logging. */
    fun newCall(request: okhttp3.Request): okhttp3.Call = okHttpClient.newCall(request)

    /** A separate client for absolute third-party URLs: no CRM interceptor or redirects. */
    fun newExternalClient(): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun normalizedCrmUrl(url: String): String {
        val parsed = (url.trim().trimEnd('/') + "/").toHttpUrlOrNull()
        require(parsed != null && parsed.scheme == "https" && parsed.username.isEmpty() &&
            parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null) {
            "CRM base URL must be HTTPS without credentials or query parameters"
        }
        return parsed.toString()
    }

    private fun createRetrofit(baseUrl: String): Retrofit = Retrofit.Builder()
        .baseUrl(normalizedCrmUrl(baseUrl))
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    /** Immutable Retrofit service bound to this request's CRM URL snapshot. */
    fun apiFor(baseUrl: String): AloGatewayApiService =
        createRetrofit(baseUrl).create(AloGatewayApiService::class.java)

    fun callingApiFor(baseUrl: String): com.example.gateway.calling.remote.AloCallingApiService =
        createRetrofit(baseUrl).create(com.example.gateway.calling.remote.AloCallingApiService::class.java)
}
