package com.tvlive.tv

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class RemotePlaylist(
    val id: String,
    val name: String,
    val url: String,
    val userAgent: String? = null,
    val referrer: String? = null,
    val autoRefresh: Boolean = true,
    val refreshHours: Int = 24,
    val lastUpdated: Long = 0
)

object RemotePlaylistStore {
    private const val FILE_NAME = "remote_playlists.json"
    @Volatile var version: Int = 0
        private set

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun load(context: Context): List<RemotePlaylist> {
        val source = file(context)
        if (!source.exists()) return emptyList()
        return try {
            val array = JSONArray(source.readText())
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val url = obj.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                RemotePlaylist(
                    id = id,
                    name = name,
                    url = url,
                    userAgent = obj.optString("userAgent").takeIf { it.isNotBlank() },
                    referrer = obj.optString("referrer").takeIf { it.isNotBlank() },
                    autoRefresh = obj.optBoolean("autoRefresh", true),
                    refreshHours = obj.optInt("refreshHours", 24).coerceIn(1, 168),
                    lastUpdated = obj.optLong("lastUpdated", 0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(context: Context, playlists: List<RemotePlaylist>): Boolean {
        return try {
            val array = JSONArray()
            playlists.forEach { playlist ->
                array.put(JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("url", playlist.url)
                    put("userAgent", playlist.userAgent ?: "")
                    put("referrer", playlist.referrer ?: "")
                    put("autoRefresh", playlist.autoRefresh)
                    put("refreshHours", playlist.refreshHours)
                    put("lastUpdated", playlist.lastUpdated)
                })
            }
            AtomicFiles.writeText(file(context), array.toString())
            version++
            true
        } catch (_: Exception) {
            false
        }
    }

    fun add(
        context: Context,
        name: String,
        url: String,
        userAgent: String?,
        referrer: String?,
        autoRefresh: Boolean,
        refreshHours: Int
    ): RemotePlaylist? {
        if (name.isBlank() || url.toHttpUrlOrNull() == null) return null
        val playlist = RemotePlaylist(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            url = url.trim(),
            userAgent = userAgent?.trim()?.takeIf { it.isNotEmpty() },
            referrer = referrer?.trim()?.takeIf { it.isNotEmpty() },
            autoRefresh = autoRefresh,
            refreshHours = refreshHours.coerceIn(1, 168)
        )
        return if (save(context, load(context) + playlist)) playlist else null
    }

    fun delete(context: Context, id: String): Boolean =
        save(context, load(context).filterNot { it.id == id })

    fun markUpdated(context: Context, id: String): Boolean {
        val updated = load(context).map {
            if (it.id == id) it.copy(lastUpdated = System.currentTimeMillis()) else it
        }
        return save(context, updated)
    }

    fun due(context: Context): List<RemotePlaylist> {
        val now = System.currentTimeMillis()
        return load(context).filter { playlist ->
            playlist.autoRefresh && now - playlist.lastUpdated >=
                TimeUnit.HOURS.toMillis(playlist.refreshHours.toLong())
        }
    }

    fun notifyChanged() {
        version++
    }
}
