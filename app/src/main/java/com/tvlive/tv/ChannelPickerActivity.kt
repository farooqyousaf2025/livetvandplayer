package com.tvlive.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen channel picker used by the custom category editor.
 *
 * Shows every channel grouped by its real category. OK on a channel toggles it in the
 * current custom category (ADD ↔ ADDED). BACK returns to the editor.
 */
class ChannelPickerActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var subtitle: TextView

    private var categoryId: String? = null
    private var categoryName: String = ""
    private var entries: List<Entry> = emptyList()
    private var counts: Map<String, Int> = emptyMap()
    private val added = HashSet<String>()
    private lateinit var adapter: PickerAdapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var builtPlaylistVersion = -1
    private var pendingListState: ListState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channel_picker)

        categoryId = intent?.getStringExtra(EXTRA_ID) ?: run {
            finish()
            return
        }
        categoryName = intent?.getStringExtra(EXTRA_NAME) ?: ""
        pendingListState = savedInstanceState?.let(::restoreListState)

        listView = findViewById(R.id.picker_list)
        subtitle = findViewById(R.id.picker_subtitle)

        adapter = PickerAdapter()
        listView.adapter = adapter
        listView.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            toggle(position)
        }
        updateSubtitle()
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (loadJob?.isActive != true && builtPlaylistVersion != PlaylistStore.version) reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val state = captureListState()
        outState.putString(STATE_SELECTED_KEY, state.selectedKey)
        outState.putInt(STATE_SELECTED_POSITION, state.selectedPosition)
        outState.putInt(STATE_ANCHOR_POSITION, state.anchorPosition)
        outState.putInt(STATE_ANCHOR_TOP, state.anchorTop)
        outState.putBoolean(STATE_LIST_FOCUSED, state.listFocused)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        loadJob?.cancel()
        scope.cancel()
        if (::listView.isInitialized) {
            clearVisibleLogos()
            listView.adapter = null
        }
        super.onDestroy()
    }

    private fun reload() {
        pendingListState = if (entries.isNotEmpty()) captureListState() else pendingListState
        loadJob?.cancel()
        val context = applicationContext
        loadJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) { loadEntries(context) }
            if (loaded.category == null) {
                finish()
                return@launch
            }
            val available = loaded.entries
                .filterIsInstance<Entry.Item>()
                .mapTo(HashSet()) { Channel.normalizeUrl(it.channel.url) }
            added.clear()
            loaded.category.channelUrls
                .asSequence()
                .map(Channel::normalizeUrl)
                .filter { it in available }
                .forEach(added::add)
            categoryName = loaded.category.name
            entries = loaded.entries
            counts = loaded.counts
            builtPlaylistVersion = loaded.playlistVersion
            adapter.notifyDataSetChanged()
            updateSubtitle()
            restorePendingListState()
        }
    }

    private fun loadEntries(context: android.content.Context): LoadedEntries {
        val playlistVersion = PlaylistStore.version
        val category = categoryId?.let { CustomCategoryStore.categoryById(context, it) }
        val all = PlaylistStore.loadAll(context)
            .flatMap { it.channels }
            .distinctBy { Channel.normalizeUrl(it.url) }
        val grouped = ChannelCategories.group(all)

        val list = ArrayList<Entry>()
        val countMap = HashMap<String, Int>()
        grouped.forEach { (group, channels) ->
            countMap[group] = channels.size
            list.add(Entry.Header(group))
            channels.forEach { list.add(Entry.Item(it)) }
        }
        return LoadedEntries(category, list, countMap, playlistVersion)
    }

    private fun toggle(position: Int) {
        val item = entries.getOrNull(position) as? Entry.Item ?: return
        val id = categoryId ?: return
        val key = Channel.normalizeUrl(item.channel.url)

        if (key in added) {
            if (CustomCategoryStore.removeChannel(this, id, item.channel.url)) {
                added.remove(key)
                Toast.makeText(this, getString(R.string.custom_removed, item.channel.name), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
            }
        } else if (CustomCategoryStore.addChannel(this, id, item.channel.url)) {
            added.add(key)
            Toast.makeText(this, getString(R.string.custom_added, item.channel.name), Toast.LENGTH_SHORT).show()
        } else {
            val alreadyStored = CustomCategoryStore.categoryById(this, id)
                ?.channelUrls
                ?.any { Channel.normalizeUrl(it) == key } == true
            if (alreadyStored) {
                added.add(key)
                Toast.makeText(this, R.string.custom_already_added, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
            }
        }

        adapter.notifyDataSetChanged()
        updateSubtitle()
    }

    private fun updateSubtitle() {
        subtitle.text = resources.getQuantityString(
            R.plurals.custom_picker_subtitle,
            added.size,
            categoryName,
            added.size
        )
    }

    private fun captureListState(): ListState {
        val selectedPosition = listView.selectedItemPosition
        val selectedKey = (entries.getOrNull(selectedPosition) as? Entry.Item)
            ?.let { Channel.normalizeUrl(it.channel.url) }
        val firstVisible = listView.firstVisiblePosition
        val anchorTop = listView.getChildAt(0)?.top ?: 0
        return ListState(
            selectedKey = selectedKey,
            selectedPosition = selectedPosition,
            anchorPosition = firstVisible,
            anchorTop = anchorTop,
            listFocused = listView.hasFocus()
        )
    }

    private fun restoreListState(savedInstanceState: Bundle): ListState = ListState(
        selectedKey = savedInstanceState.getString(STATE_SELECTED_KEY),
        selectedPosition = savedInstanceState.getInt(STATE_SELECTED_POSITION, -1),
        anchorPosition = savedInstanceState.getInt(STATE_ANCHOR_POSITION, 0),
        anchorTop = savedInstanceState.getInt(STATE_ANCHOR_TOP, 0),
        listFocused = savedInstanceState.getBoolean(STATE_LIST_FOCUSED, true)
    )

    private fun restorePendingListState() {
        val state = pendingListState ?: run {
            listView.post { listView.requestFocus() }
            return
        }
        pendingListState = null
        listView.post {
            if (entries.isEmpty()) {
                if (state.listFocused) listView.requestFocus()
                return@post
            }
            val selectedPosition = state.selectedKey?.let { key ->
                entries.indexOfFirst { it is Entry.Item && Channel.normalizeUrl(it.channel.url) == key }
            }?.takeIf { it >= 0 } ?: state.selectedPosition.coerceIn(entries.indices)
            val firstEnabled = entries.indexOfFirst { it is Entry.Item }
            val selection = if (entries[selectedPosition] is Entry.Item) {
                selectedPosition
            } else {
                firstEnabled.coerceAtLeast(0)
            }
            listView.setSelectionFromTop(state.anchorPosition.coerceIn(entries.indices), state.anchorTop)
            if (selection >= 0) listView.setSelection(selection)
            if (state.listFocused) listView.requestFocus()
        }
    }

    private fun clearVisibleLogos() {
        for (index in 0 until listView.childCount) {
            listView.getChildAt(index).findViewById<ImageView>(R.id.picker_logo)?.let(LogoRenderer::clear)
        }
    }

    private data class ListState(
        val selectedKey: String?,
        val selectedPosition: Int,
        val anchorPosition: Int,
        val anchorTop: Int,
        val listFocused: Boolean
    )

    private data class LoadedEntries(
        val category: CustomCategory?,
        val entries: List<Entry>,
        val counts: Map<String, Int>,
        val playlistVersion: Int
    )

    private sealed class Entry {
        class Header(val title: String) : Entry()
        class Item(val channel: Channel) : Entry()
    }

    private inner class LogoAttachmentListener(
        private val logo: ImageView
    ) : View.OnAttachStateChangeListener {
        var channel: Channel? = null

        override fun onViewAttachedToWindow(view: View) {
            if (logo.tag == null) {
                channel?.let { current ->
                    LogoRenderer.loadInto(
                        logo,
                        current,
                        LogoSearcher.autoDownloadEnabled(applicationContext)
                    )
                }
            }
        }

        override fun onViewDetachedFromWindow(view: View) {
            LogoRenderer.clear(logo)
        }
    }

    private inner class PickerAdapter : BaseAdapter() {

        override fun getCount(): Int = entries.size

        override fun getItem(position: Int): Any? = entries.getOrNull(position)

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getViewTypeCount(): Int = 2

        override fun getItemViewType(position: Int): Int =
            if (entries[position] is Entry.Header) TYPE_HEADER else TYPE_CHANNEL

        override fun areAllItemsEnabled(): Boolean = false

        override fun isEnabled(position: Int): Boolean = entries[position] is Entry.Item

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return when (val entry = entries[position]) {
                is Entry.Header -> bindHeader(entry, convertView, parent)
                is Entry.Item -> bindChannel(entry, convertView, parent)
            }
        }

        private fun bindHeader(entry: Entry.Header, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@ChannelPickerActivity)
                .inflate(R.layout.item_picker_header, parent, false)
            val text = view as TextView
            val count = counts[entry.title] ?: 0
            text.text = getString(R.string.picker_header_count, entry.title, count)
            return text
        }

        private fun bindChannel(entry: Entry.Item, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@ChannelPickerActivity)
                .inflate(R.layout.item_picker_channel, parent, false)

            val channel = entry.channel
            view.findViewById<TextView>(R.id.picker_name).text = channel.name

            val logo = view.findViewById<ImageView>(R.id.picker_logo)
            val attachmentListener = view.tag as? LogoAttachmentListener
                ?: LogoAttachmentListener(logo).also {
                    view.tag = it
                    view.addOnAttachStateChangeListener(it)
                }
            attachmentListener.channel = channel
            LogoRenderer.clear(logo)
            LogoRenderer.loadInto(
                logo,
                channel,
                LogoSearcher.autoDownloadEnabled(applicationContext)
            )

            val isAdded = Channel.normalizeUrl(channel.url) in added
            val status = view.findViewById<TextView>(R.id.picker_status)
            status.text = getString(if (isAdded) R.string.custom_added_tag else R.string.custom_add_tag)
            status.setTextColor(
                ContextCompat.getColor(
                    this@ChannelPickerActivity,
                    if (isAdded) R.color.accent_teal else R.color.accent_yellow
                )
            )
            return view
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_CHANNEL = 1
        private const val EXTRA_ID = "extra_custom_category_id"
        private const val EXTRA_NAME = "extra_custom_category_name"
        private const val STATE_SELECTED_KEY = "state_selected_key"
        private const val STATE_SELECTED_POSITION = "state_selected_position"
        private const val STATE_ANCHOR_POSITION = "state_anchor_position"
        private const val STATE_ANCHOR_TOP = "state_anchor_top"
        private const val STATE_LIST_FOCUSED = "state_list_focused"

        fun startActivity(context: android.content.Context, id: String, name: String?) {
            context.startActivity(
                Intent(context, ChannelPickerActivity::class.java)
                    .putExtra(EXTRA_ID, id)
                    .putExtra(EXTRA_NAME, name)
            )
        }
    }
}
