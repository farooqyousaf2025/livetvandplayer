package com.tvlive.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.leanback.app.BrowseFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Alternative Leanback browser (kept for the non-launcher MainActivity).
 * Rows: actions + one row per playlist, grouped by M3U8 group-title.
 */
class MainBrowseFragment : BrowseFragment() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var builtVersion = -1
    private var playlists = emptyList<Playlist>()
    private val channelRowPresenter = ChannelRowPresenter()
    private val actionRowPresenter = ActionRowPresenter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setOnItemViewClickedListener(OnItemViewClickedListener { _, item, _, _ -> onItemViewClicked(item) })
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (builtVersion != PlaylistStore.version) reload()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun reload() {
        val context = context ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            playlists = withContext(Dispatchers.IO) { PlaylistStore.loadAll(context) }
            builtVersion = PlaylistStore.version
            updateAdapter()
        }
    }

    private fun onItemViewClicked(item: Any?) {
        val context = context ?: return
        when (item) {
            is ChannelItem -> ChannelPlayerActivity.startActivity(context, item.channel)
            is ActionItem -> when (item.type) {
                ActionItem.TYPE_RECHECK -> startActivity(Intent(context, SettingsActivity::class.java))
                ActionItem.TYPE_UPLOAD -> startActivityForResult(pickPlaylistIntent(), REQUEST_PICK_PLAYLIST)
                ActionItem.TYPE_SETTINGS -> startActivity(Intent(context, SettingsActivity::class.java))
                ActionItem.TYPE_CATEGORIES -> startActivity(Intent(context, CategoriesActivity::class.java))
                ActionItem.TYPE_LOCAL_FILES -> startActivity(Intent(context, LocalFilesActivity::class.java))
            }
        }
    }

    private fun pickPlaylistIntent(): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
    }

    private fun updateAdapter() {
        val context = context ?: return
        val rowsAdapter = ArrayObjectAdapter(ListRowPresenter())

        val actions = ArrayObjectAdapter(actionRowPresenter).apply {
            add(ActionItem(ActionItem.TYPE_RECHECK, context.getString(R.string.settings_check_all)))
            add(ActionItem(ActionItem.TYPE_UPLOAD, context.getString(R.string.playlist_upload)))
            add(ActionItem(ActionItem.TYPE_LOCAL_FILES, context.getString(R.string.local_files)))
            add(ActionItem(ActionItem.TYPE_CATEGORIES, context.getString(R.string.playlist_categories)))
            add(ActionItem(ActionItem.TYPE_SETTINGS, context.getString(R.string.playlist_settings)))
        }
        rowsAdapter.add(ListRow(HeaderItem(context.getString(R.string.playlist_all)), actions))

        for (playlist in playlists) {
            val groups = LinkedHashMap<String, MutableList<Channel>>()
            playlist.channels.forEach { ch ->
                groups.getOrPut(ch.groupTitle ?: context.getString(R.string.playlist_all)) { mutableListOf() }.add(ch)
            }
            groups.forEach { (group, channels) ->
                val groupAdapter = ArrayObjectAdapter(channelRowPresenter).apply {
                    channels.forEach { add(ChannelItem(it)) }
                }
                rowsAdapter.add(ListRow(HeaderItem("${playlist.name} • $group"), groupAdapter))
            }
        }

        setAdapter(rowsAdapter)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        val context = context ?: return
        if (requestCode != REQUEST_PICK_PLAYLIST || resultCode != Activity.RESULT_OK || uri == null) return

        scope.launch {
            val playlist = withContext(Dispatchers.IO) { PlaylistStore.importFile(context, uri, null) }
            if (!isAdded) return@launch
            if (playlist != null) {
                Toast.makeText(
                    context,
                    getString(R.string.uploaded_playlist, playlist.name, playlist.size),
                    Toast.LENGTH_LONG
                ).show()
                reload()
            } else {
                Toast.makeText(context, R.string.bad_playlist, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val REQUEST_PICK_PLAYLIST = 1001
    }
}
