package com.tvlive.tv

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import android.widget.ImageView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference

object LogoRenderer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val memoryCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()) {}

    fun loadInto(view: ImageView, channel: Channel, autoDownload: Boolean = true) {
        val context = view.context.applicationContext
        val key = Channel.identityKey(channel)
        val viewRef = WeakReference(view)
        view.tag = key
        view.setImageResource(R.drawable.ic_channel)
        scope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                val file = if (autoDownload) {
                    LogoSearcher.ensureLogo(context, channel)
                } else {
                    LogoSearcher.resolveCachedLogo(context, channel)
                }?.let(::File)
                file?.let { path ->
                    memoryCache.get(path.absolutePath) ?: LogoSearcher.decodeLogoFile(path)?.also {
                        memoryCache.put(path.absolutePath, it)
                    }
                }
            }
            val target = viewRef.get()
            if (target?.tag == key) {
                if (bitmap != null) target.setImageBitmap(bitmap) else target.setImageResource(R.drawable.ic_channel)
            }
        }
    }

    fun clear(view: ImageView) {
        view.tag = null
        view.setImageDrawable(ContextCompat.getDrawable(view.context, R.drawable.ic_channel))
    }
}
