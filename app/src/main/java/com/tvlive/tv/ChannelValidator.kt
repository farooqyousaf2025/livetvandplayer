package com.tvlive.tv

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class ValidationStatus { ACTIVE, DEAD, UNKNOWN }

data class RecheckResult(
    val total: Int,
    val active: Int,
    val dead: Int,
    val unknown: Int,
    val duplicatesRemoved: Int,
    val kept: List<Channel>,
    val deadChannels: List<Channel>,
    val unknownChannels: List<Channel>
) {
    val remaining: List<Channel> get() = kept
}

object ChannelValidator {
    private val client: OkHttpClient = NetworkSecurity.clientBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun isActive(url: String): Boolean = validate(Channel("", "", url)) == ValidationStatus.ACTIVE

    fun validate(channel: Channel): ValidationStatus {
        val url = channel.url.trim().toHttpUrlOrNull() ?: return ValidationStatus.DEAD
        val request = Request.Builder().url(url)
        channel.userAgent?.takeIf { it.isNotBlank() }?.let { request.header("User-Agent", it) }
        channel.referrer?.takeIf { it.isNotBlank() }?.let { request.header("Referer", it) }

        return try {
            client.newCall(request.head().build()).execute().use { response ->
                when {
                    response.code in 200..399 -> ValidationStatus.ACTIVE
                    response.code in 401..418 || response.code == 501 -> getStatus(channel)
                    response.code == 429 || response.code in 500..599 -> ValidationStatus.UNKNOWN
                    else -> ValidationStatus.DEAD
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ValidationStatus.UNKNOWN
        } catch (_: Exception) {
            ValidationStatus.UNKNOWN
        }
    }

    private fun getStatus(channel: Channel): ValidationStatus {
        val url = channel.url.trim().toHttpUrlOrNull() ?: return ValidationStatus.DEAD
        val request = Request.Builder().url(url)
            .header("Range", "bytes=0-0")
        channel.userAgent?.takeIf { it.isNotBlank() }?.let { request.header("User-Agent", it) }
        channel.referrer?.takeIf { it.isNotBlank() }?.let { request.header("Referer", it) }
        return try {
            client.newCall(request.build()).execute().use { response ->
                when {
                    response.code in 200..299 || response.code == 206 || response.code == 416 ->
                        ValidationStatus.ACTIVE
                    response.code == 429 || response.code in 500..599 -> ValidationStatus.UNKNOWN
                    else -> ValidationStatus.DEAD
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ValidationStatus.UNKNOWN
        } catch (_: Exception) {
            ValidationStatus.UNKNOWN
        }
    }

    fun dedupe(channels: List<Channel>): List<Channel> {
        val seen = HashSet<String>()
        return channels.filter { seen.add(Channel.normalizeUrl(it.url)) }
    }

    fun recheck(
        channels: List<Channel>,
        onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> }
    ): RecheckResult {
        if (channels.isEmpty()) return RecheckResult(0, 0, 0, 0, 0, emptyList(), emptyList(), emptyList())

        val seen = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val statuses = ConcurrentHashMap<String, ValidationStatus>()
        val checked = AtomicInteger(0)
        val duplicates = AtomicInteger(0)
        val workers = minOf(12, channels.size)
        val pool = Executors.newFixedThreadPool(workers)
        val completion = ExecutorCompletionService<Unit>(pool)
        var nextIndex = 0

        try {
            while (nextIndex < minOf(workers, channels.size)) {
                val channel = channels[nextIndex++]
                completion.submit(Callable {
                    val key = Channel.normalizeUrl(channel.url)
                    if (seen.add(key)) {
                        statuses[key] = validate(channel)
                    } else {
                        duplicates.incrementAndGet()
                    }
                    onProgress(checked.incrementAndGet(), channels.size)
                })
            }

            while (nextIndex < channels.size || checked.get() < channels.size) {
                val completed = completion.take().get()
                if (nextIndex < channels.size) {
                    val channel = channels[nextIndex++]
                    completion.submit(Callable {
                        val key = Channel.normalizeUrl(channel.url)
                        if (seen.add(key)) {
                            statuses[key] = validate(channel)
                        } else {
                            duplicates.incrementAndGet()
                        }
                        onProgress(checked.incrementAndGet(), channels.size)
                    })
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            pool.shutdownNow()
            throw InterruptedException()
        } catch (error: Exception) {
            pool.shutdownNow()
            throw error
        } finally {
            pool.shutdown()
        }

        val unique = dedupe(channels)
        val kept = unique.filter { statuses[Channel.normalizeUrl(it.url)] != ValidationStatus.DEAD }
        val deadChannels = unique.filter { statuses[Channel.normalizeUrl(it.url)] == ValidationStatus.DEAD }
        val unknownChannels = unique.filter { statuses[Channel.normalizeUrl(it.url)] == ValidationStatus.UNKNOWN }
        return RecheckResult(
            total = channels.size,
            active = unique.count { statuses[Channel.normalizeUrl(it.url)] == ValidationStatus.ACTIVE },
            dead = deadChannels.size,
            unknown = unknownChannels.size,
            duplicatesRemoved = duplicates.get(),
            kept = kept,
            deadChannels = deadChannels,
            unknownChannels = unknownChannels
        )
    }
}
