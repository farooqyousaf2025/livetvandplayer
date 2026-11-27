package com.tvlive.tv

import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.Interceptor
import java.io.IOException
import java.util.concurrent.TimeUnit

object NetworkSecurity {
    val rejectHttpsDowngrade = Interceptor { chain ->
        val request = chain.request()
        val response: Response = chain.proceed(request)
        if (request.url.isHttps && !response.request.url.isHttps) {
            response.close()
            throw IOException("HTTPS to HTTP redirect blocked")
        }
        response
    }

    fun clientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor(rejectHttpsDowngrade)
}
