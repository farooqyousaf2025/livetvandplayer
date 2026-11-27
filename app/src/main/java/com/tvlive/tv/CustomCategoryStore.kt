package com.tvlive.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class CustomCategory(
    val id: String,
    val name: String,
    val channelUrls: List<String>
)

object CustomCategoryStore {
    @Volatile
    var version: Int = 0
        private set

    private const val FILE_NAME = "custom_categories.json"

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun load(context: Context): List<CustomCategory> {
        val source = file(context)
        if (!source.exists()) return emptyList()
        return try {
            val array = JSONArray(source.readText())
            (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = obj.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val channels = obj.optJSONArray("channels") ?: JSONArray()
                val urls = (0 until channels.length()).mapNotNull { channelIndex ->
                    channels.optString(channelIndex).takeIf { it.isNotBlank() }
                }
                CustomCategory(id, name, urls)
            }
        } catch (_: Exception) {
            android.util.Log.e("TVLive", "Could not read custom categories", null)
            emptyList()
        }
    }

    @Synchronized
    fun save(context: Context, categories: List<CustomCategory>): Boolean {
        return try {
            val array = JSONArray()
            categories.forEach { category ->
                array.put(JSONObject().apply {
                    put("id", category.id)
                    put("name", category.name)
                    put("channels", JSONArray(category.channelUrls))
                })
            }
            AtomicFiles.writeText(file(context), array.toString())
            version++
            true
        } catch (_: Exception) {
            false
        }
    }

    fun create(context: Context, name: String): CustomCategory? {
        if (name.isBlank()) return null
        val category = CustomCategory(UUID.randomUUID().toString(), name.trim(), emptyList())
        return if (save(context, load(context) + category)) category else null
    }

    fun delete(context: Context, id: String): Boolean {
        val categories = load(context)
        if (categories.none { it.id == id }) return false
        return save(context, categories.filterNot { it.id == id })
    }

    fun rename(context: Context, id: String, name: String): Boolean {
        if (name.isBlank()) return false
        val categories = load(context)
        if (categories.none { it.id == id }) return false
        return save(context, categories.map {
            if (it.id == id) it.copy(name = name.trim()) else it
        })
    }

    fun addChannel(context: Context, id: String, url: String): Boolean {
        val categories = load(context).toMutableList()
        val index = categories.indexOfFirst { it.id == id }
        if (index < 0) return false
        val category = categories[index]
        val key = Channel.normalizeUrl(url)
        if (category.channelUrls.any { Channel.normalizeUrl(it) == key }) return false
        categories[index] = category.copy(channelUrls = category.channelUrls + url)
        return save(context, categories)
    }

    fun removeChannel(context: Context, id: String, url: String): Boolean {
        val categories = load(context)
        if (categories.none { it.id == id }) return false
        val key = Channel.normalizeUrl(url)
        return save(context, categories.map { category ->
            if (category.id == id) {
                category.copy(channelUrls = category.channelUrls.filterNot { Channel.normalizeUrl(it) == key })
            } else {
                category
            }
        })
    }

    fun moveResolvedChannel(context: Context, id: String, url: String, delta: Int): Boolean {
        val categories = load(context).toMutableList()
        val index = categories.indexOfFirst { it.id == id }
        if (index < 0) return false
        val category = categories[index]
        val resolved = resolveChannels(context, category)
        val resolvedIndex = resolved.indexOfFirst { Channel.normalizeUrl(it.url) == Channel.normalizeUrl(url) }
        if (resolvedIndex < 0) return false
        val targetResolved = resolvedIndex + delta
        if (targetResolved !in resolved.indices) return false
        val targetUrl = resolved[targetResolved].url
        val urls = category.channelUrls.toMutableList()
        val position = urls.indexOfFirst { Channel.normalizeUrl(it) == Channel.normalizeUrl(url) }
        val targetPosition = urls.indexOfFirst { Channel.normalizeUrl(it) == Channel.normalizeUrl(targetUrl) }
        if (position < 0 || targetPosition < 0) return false
        val moved = urls[position]
        urls[position] = urls[targetPosition]
        urls[targetPosition] = moved
        categories[index] = category.copy(channelUrls = urls)
        return save(context, categories)
    }

    fun categoryById(context: Context, id: String): CustomCategory? =
        load(context).firstOrNull { it.id == id }

    fun resolveChannels(context: Context, category: CustomCategory): List<Channel> {
        val byUrl = PlaylistStore.loadAll(context).flatMap { it.channels }
            .associateBy { Channel.normalizeUrl(it.url) }
        return category.channelUrls.mapNotNull { byUrl[Channel.normalizeUrl(it)] }
    }

    fun notifyChanged() {
        version++
    }
}
