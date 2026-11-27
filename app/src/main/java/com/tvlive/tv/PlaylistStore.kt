package com.tvlive.tv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException

object PlaylistStore {
    private val BUNDLED_PLAYLISTS = listOf(
        "Animation Working List",
        "Documentary Working",
        "Education Working",
        "Indian Working",
        "Pakistani Working"
    )
    private const val USER_PLAYLISTS_DIR = "playlists"
    private const val MAX_REMOTE_BYTES = 25L * 1024L * 1024L

    @Volatile
    var version: Int = 0
        private set

    private var cachedVersion = -1
    private var cachedPlaylists: List<Playlist> = emptyList()

    private fun bump() {
        version++
    }

    fun notifyChanged() {
        bump()
    }

    @Synchronized
    fun loadAll(context: Context): List<Playlist> {
        if (cachedVersion == version) return cachedPlaylists
        val appContext = context.applicationContext
        val user = loadUserPlaylists(appContext)
        val overridden = user.map { it.name.lowercase() }.toSet()
        val bundled = loadBundled(appContext).filter { it.name.lowercase() !in overridden }
        cachedPlaylists = bundled + user
        cachedVersion = version
        return cachedPlaylists
    }

    fun loadBundled(context: Context): List<Playlist> {
        val result = mutableListOf<Playlist>()
        for (name in BUNDLED_PLAYLISTS) {
            runCatching {
                context.assets.open("playlists/$name.m3u8").use { input ->
                    val channels = M3U8Parser.parseStream(input, name)
                    if (channels.isNotEmpty()) result.add(Playlist(name, channels))
                }
            }.onFailure {
                android.util.Log.e("TVLive", "Failed to load bundled playlist $name", it)
            }
        }
        return result
    }

    fun loadUserPlaylists(context: Context): List<Playlist> {
        val dir = userPlaylistsDir(context)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.extension.equals("m3u8", true) }
            ?.map { file ->
                val channels = M3U8Parser.parseFile(file, file.nameWithoutExtension)
                    .map { channel -> channel.copy(localLogoPath = LogoSearcher.resolveCachedLogo(context, channel)) }
                Playlist(file.nameWithoutExtension, channels)
            }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    fun saveUserPlaylist(context: Context, name: String, channels: List<Channel>): Playlist {
        val safeName = safeName(name)
        val file = File(userPlaylistsDir(context), "$safeName.m3u8")
        val text = buildString {
            append("#EXTM3U\n")
            channels.forEach { channel ->
                append("#EXTINF:-1")
                channel.tvgId?.takeIf { it.isNotBlank() }?.let { append(" tvg-id=\"${attribute(it)}\"") }
                channel.tvgLogo?.takeIf { it.isNotBlank() }?.let { append(" tvg-logo=\"${attribute(it)}\"") }
                channel.groupTitle?.takeIf { it.isNotBlank() }?.let { append(" group-title=\"${attribute(it)}\"") }
                channel.userAgent?.takeIf { it.isNotBlank() }?.let { append(" http-user-agent=\"${attribute(it)}\"") }
                channel.referrer?.takeIf { it.isNotBlank() }?.let { append(" http-referrer=\"${attribute(it)}\"") }
                append(",").append(channel.name.replace('\n', ' ').replace('\r', ' ')).append('\n')
                append(channel.url.trim().replace('\n', ' ').replace('\r', ' ')).append('\n')
            }
        }
        AtomicFiles.writeText(file, text)
        bump()
        return Playlist(safeName, channels)
    }

    fun replaceAllUserPlaylists(context: Context, playlists: List<Playlist>) {
        if (playlists.isNotEmpty()) PlaylistBackupStore.createBackup(context)
        val keep = playlists.map { safeName(it.name) }.toSet()
        playlists.forEach { saveUserPlaylist(context, it.name, it.channels) }
        userPlaylistsDir(context).listFiles()
            ?.filter { it.extension.equals("m3u8", true) && it.nameWithoutExtension !in keep }
            ?.forEach { it.delete() }
        bump()
    }

    fun saveOneUserPlaylist(context: Context, playlist: Playlist) {
        PlaylistBackupStore.createBackup(context)
        saveUserPlaylist(context, playlist.name, playlist.channels)
    }

    fun deleteUserPlaylist(context: Context, name: String) {
        PlaylistBackupStore.createBackup(context)
        val file = userPlaylistFile(context, name)
        if (!file.delete() && file.exists()) throw IOException("Could not delete playlist")
        bump()
    }

    fun importFile(context: Context, uri: android.net.Uri, displayName: String?): Playlist? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val channels = M3U8Parser.parseStream(input, displayName ?: "user")
                if (channels.isEmpty()) return null
                val baseName = displayName?.substringBeforeLast('.')?.trim()?.ifEmpty { null }
                    ?: "Imported playlist"
                val playlist = saveUserPlaylist(context, uniquePlaylistName(context, baseName), channels)
                downloadLogosForPlaylist(context, playlist)
                playlist
            }
        } catch (error: Exception) {
            android.util.Log.e("TVLive", "Failed to import playlist", error)
            null
        }
    }

    fun downloadLogosForPlaylist(context: Context, playlist: Playlist) {
        if (!LogoSearcher.autoDownloadEnabled(context)) return
        playlist.channels.take(32).forEach { channel -> LogoSearcher.ensureLogoAsync(context, channel) }
    }

    suspend fun refreshRemotePlaylist(context: Context, remote: RemotePlaylist) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(remote.url)
        remote.userAgent?.takeIf { it.isNotBlank() }?.let { request.header("User-Agent", it) }
        remote.referrer?.takeIf { it.isNotBlank() }?.let { request.header("Referer", it) }
        val response = NetworkSecurity.clientBuilder().build().newCall(request.build()).execute()
        response.use { body ->
            if (!body.isSuccessful) throw IOException("Remote playlist returned ${body.code}")
            val source = body.body ?: throw IOException("Remote playlist has no content")
            if (source.contentLength() > MAX_REMOTE_BYTES) throw IOException("Remote playlist is too large")
            val channels = M3U8Parser.parseStream(source.byteStream(), remote.name)
            if (channels.isEmpty()) throw IOException("Remote playlist has no channels")
            if (userPlaylistFile(context, remote.name).exists()) PlaylistBackupStore.createBackup(context)
            val playlist = saveUserPlaylist(context, remote.name, channels)
            downloadLogosForPlaylist(context, playlist)
            RemotePlaylistStore.markUpdated(context, remote.id)
        }
    }

    fun totalChannelCount(context: Context): Int =
        loadAll(context).flatMap { it.channels }.distinctBy { Channel.normalizeUrl(it.url) }.size

    fun uniquePlaylistName(context: Context, base: String): String {
        val existing = userPlaylistsDir(context).listFiles()?.map { it.nameWithoutExtension }?.toSet() ?: emptySet()
        if (safeName(base) !in existing) return base
        var index = 2
        while (safeName("$base ($index)") in existing) index++
        return "$base ($index)"
    }

    fun safeName(name: String): String =
        name.replace(Regex("[/\\\\?%*:|\"<>]"), "_").trim().ifEmpty { "Playlist" }

    private fun attribute(value: String): String =
        value.replace("\"", "'").replace('\n', ' ').replace('\r', ' ')

    fun userPlaylistsDir(context: Context): File = File(context.filesDir, USER_PLAYLISTS_DIR)

    fun userPlaylistFile(context: Context, name: String): File =
        File(userPlaylistsDir(context), "${safeName(name)}.m3u8")
}
