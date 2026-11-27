package com.tvlive.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.regex.Pattern

data class LogoDownloadResult(val saved: Int, val skipped: Int)

object LogoSearcher {
    private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
    private const val MAX_HTML_BYTES = 1024 * 1024
    private const val MAX_DECODE_BYTES = 32L * 1024L * 1024L
    private const val PREFS = "logo_settings"
    private const val AUTO_DOWNLOAD = "auto_download"

    private val client: OkHttpClient = NetworkSecurity.clientBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(4)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val inFlightLock = Any()

    fun logosDir(context: Context): File =
        File(context.filesDir, "logos").apply { if (!exists()) mkdirs() }

    fun autoDownloadEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(AUTO_DOWNLOAD, true)

    fun automaticDownloadsAllowed(context: Context): Boolean =
        autoDownloadEnabled(context) && PlaybackSettings.profile(context) != PlaybackProfile.DATA_SAVER

    fun setAutoDownload(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(AUTO_DOWNLOAD, enabled).apply()
    }

    fun resolveCachedLogo(context: Context, channelName: String): String? {
        val legacy = File(logosDir(context), "${safeFileName(channelName)}.png")
        return legacy.takeIf { it.isFile && it.length() > 0 }?.absolutePath
    }

    fun resolveCachedLogo(context: Context, channel: Channel): String? {
        channel.localLogoPath?.let { path ->
            val file = File(path)
            if (file.isFile && file.length() > 0) return path
        }
        val current = logoFile(context, channel)
        if (current.isFile && current.length() > 0) return current.absolutePath
        return resolveCachedLogo(context, channel.name)
    }

    fun cachedLogoCount(context: Context): Int =
        logosDir(context).listFiles()?.count { it.extension.equals("png", true) && it.length() > 0 } ?: 0

    suspend fun ensureLogo(context: Context, channel: Channel): String? {
        val appContext = context.applicationContext
        resolveCachedLogo(appContext, channel)?.let { return it }
        if (!automaticDownloadsAllowed(appContext)) return null

        val key = Channel.identityKey(channel)
        val (deferred, isNew) = synchronized(inFlightLock) {
            val existing = inFlight[key]
            if (existing != null) {
                existing to false
            } else {
                CompletableDeferred<String?>().also { inFlight[key] = it } to true
            }
        }
        if (!isNew) return deferred.await()
        scope.launch {
            val result = semaphore.withPermit {
                runCatching { resolveAndCacheBlocking(appContext, channel) }.getOrNull()
            }
            deferred.complete(result)
            synchronized(inFlightLock) {
                if (inFlight[key] === deferred) inFlight.remove(key)
            }
        }
        return deferred.await()
    }

    fun ensureLogoAsync(context: Context, channel: Channel) {
        if (!automaticDownloadsAllowed(context)) return
        scope.launch { ensureLogo(context, channel) }
    }

    suspend fun downloadAllLogos(
        context: Context,
        channels: List<Channel>,
        onProgress: (current: Int, total: Int, name: String, success: Boolean) -> Unit
    ): LogoDownloadResult = coroutineScope {
        val appContext = context.applicationContext
        val next = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val saved = AtomicInteger(0)
        val workers = (1..minOf(4, channels.size.coerceAtLeast(1))).map {
            async(Dispatchers.IO) {
                while (true) {
                    val index = next.getAndIncrement()
                    if (index >= channels.size) break
                    val channel = channels[index]
                    val path = runCatching { resolveAndCacheBlocking(appContext, channel) }.getOrNull()
                    if (path != null) saved.incrementAndGet()
                    val current = completed.incrementAndGet()
                    withContext(Dispatchers.Main) {
                        onProgress(current, channels.size, channel.name, path != null)
                    }
                }
            }
        }
        workers.awaitAll()
        LogoDownloadResult(saved.get(), channels.size - saved.get())
    }

    private suspend fun resolveAndCacheBlocking(context: Context, channel: Channel): String? = withContext(Dispatchers.IO) {
        resolveCachedLogo(context, channel)?.let { return@withContext it }
        val localFile = logoFile(context, channel)
        for (url in buildCandidateUrls(channel)) {
            val bytes = downloadImage(url) ?: continue
            val bitmap = decodeBitmap(bytes) ?: continue
            try {
                if (bitmap.width < 16 || bitmap.height < 16) continue
                val output = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                AtomicFiles.writeBytes(localFile, output.toByteArray())
                return@withContext localFile.absolutePath
            } finally {
                bitmap.recycle()
            }
        }
        null
    }

    private fun logoFile(context: Context, channel: Channel): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(Channel.identityKey(channel).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(logosDir(context), "${safeFileName(channel.name).take(48)}_$digest.png")
    }

    private fun buildCandidateUrls(channel: Channel): List<String> {
        val urls = mutableListOf<String>()
        channel.tvgLogo?.toHttpUrlOrNull()?.let { urls.add(it.toString()) }
        channel.tvgId?.split(".")?.takeIf { it.size >= 2 }?.let {
            val domain = it[it.size - 2] + "." + it.last()
            urls.add("https://www.google.com/s2/favicons?domain=$domain&sz=128")
        }
        searchImageUrl(channel.name)?.let { urls.add(it) }
        wikimediaLogoUrl(channel.name)?.let { urls.add(it) }
        return urls.distinct()
    }

    private fun downloadImage(url: String): ByteArray? = runCatching {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body ?: return null
            if (body.contentLength() > MAX_IMAGE_BYTES) return null
            readLimited(body, MAX_IMAGE_BYTES)
        }
    }.getOrNull()

    private fun searchImageUrl(channelName: String): String? = runCatching {
        val query = URLEncoder.encode("$channelName logo", "UTF-8")
        val url = "https://duckduckgo.com/html/?q=$query&iax=images&ia=images"
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            val html = response.body?.let { readLimited(it, MAX_HTML_BYTES) }?.toString(Charsets.UTF_8)
                ?: return null
            val regex = Pattern.compile("(https?://[^\"\\s]+\\.(?:png|jpg|jpeg|webp))", Pattern.CASE_INSENSITIVE)
            regex.matcher(html).takeIf { it.find() }?.group(1)?.replace("\\/", "/")
        }
    }.getOrNull()

    private fun wikimediaLogoUrl(channelName: String): String? = runCatching {
        val query = URLEncoder.encode(channelName, "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query&titles=$query&prop=pageimages&format=json&pithumbsize=200"
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            val json = response.body?.let { readLimited(it, MAX_HTML_BYTES) }?.toString(Charsets.UTF_8)
                ?: return null
            val regex = Pattern.compile("\"thumbnail\":\\{\"source\":\"([^\"]+)\"")
            regex.matcher(json).takeIf { it.find() }?.group(1)?.replace("\\/", "/")
        }
    }.getOrNull()

    private fun readLimited(body: ResponseBody, maxBytes: Int): ByteArray? {
        if (body.contentLength() > maxBytes) return null
        val output = ByteArrayOutputStream()
        body.byteStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (output.size() + read > maxBytes) return null
                output.write(buffer, 0, read)
            }
        }
        return output.toByteArray()
    }

    fun decodeBitmap(bytes: ByteArray, maxWidth: Int = 512, maxHeight: Int = 512): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        if (bounds.outWidth.toLong() * bounds.outHeight.toLong() > MAX_DECODE_BYTES / 4) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth && bounds.outHeight / (sample * 2) >= maxHeight) {
            sample *= 2
        }
        return BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }

    fun decodeLogoFile(file: File, maxWidth: Int = 512, maxHeight: Int = 512): Bitmap? {
        if (!file.isFile || file.length() <= 0 || file.length() > MAX_IMAGE_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        if (bounds.outWidth.toLong() * bounds.outHeight.toLong() > MAX_DECODE_BYTES / 4) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth && bounds.outHeight / (sample * 2) >= maxHeight) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun safeFileName(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(120)
}
