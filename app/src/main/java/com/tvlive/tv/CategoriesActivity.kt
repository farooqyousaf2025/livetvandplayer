package com.tvlive.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.animation.ObjectAnimator
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CategoriesActivity : Activity() {
    private data class CategoryEntry(val name: String, val channels: List<Channel>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var categoryList: ListView
    private lateinit var channelList: GridView
    private lateinit var titleView: TextView
    private lateinit var emptyView: TextView
    private lateinit var categoryAdapter: CategoryAdapter
    private lateinit var channelAdapter: ChannelAdapter

    private var categories = emptyList<CategoryEntry>()
    private var visibleChannels = emptyList<Channel>()
    private var selectedPosition = 0
    private var loadJob: Job? = null
    private var builtPlaylistVersion = -1
    private var builtCustomVersion = -1
    private var restoredPosition = -1
    private var restoredCategoryScroll = 0
    private var restoredChannelScroll = 0
    private var pendingChannelFocus = -1
    private var gridFocusActive = false

    private val requestedCategory: String? by lazy { intent?.getStringExtra(EXTRA_CATEGORY) }
    private val requestedCustomId: String? by lazy { intent?.getStringExtra(EXTRA_CUSTOM_ID) }
    private val requestedSource: String? by lazy { intent?.getStringExtra(EXTRA_SOURCE) }
    private val showAll: Boolean by lazy { intent?.getBooleanExtra(EXTRA_SHOW_ALL, false) == true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_categories)

        categoryList = findViewById(R.id.category_list)
        channelList = findViewById(R.id.category_channels)
        titleView = findViewById(R.id.category_title)
        emptyView = findViewById(R.id.categories_empty)
        categoryAdapter = CategoryAdapter()
        channelAdapter = ChannelAdapter()
        categoryList.adapter = categoryAdapter
        channelList.adapter = channelAdapter
        categoryList.setBackgroundResource(R.drawable.nav_item_bg)
        channelList.setBackgroundResource(R.drawable.nav_item_bg)
        categoryList.choiceMode = ListView.CHOICE_MODE_SINGLE
        categoryList.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position in categories.indices && position != selectedPosition) showCategory(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        categoryList.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            if (position in categories.indices) showCategory(position)
        }
        restoredPosition = savedInstanceState?.getInt(STATE_CATEGORY, -1) ?: -1
        restoredCategoryScroll = savedInstanceState?.getInt(STATE_CATEGORY_SCROLL, 0) ?: 0
        restoredChannelScroll = savedInstanceState?.getInt(STATE_CHANNEL_SCROLL, 0) ?: 0
    }

    override fun onResume() {
        super.onResume()
        if (builtPlaylistVersion != PlaylistStore.version || builtCustomVersion != CustomCategoryStore.version) {
            reload()
        }
    }

    override fun onDestroy() {
        loadJob?.cancel()
        scope.cancel()
        if (::channelList.isInitialized) {
            for (index in 0 until channelList.childCount) {
                channelList.getChildAt(index)
                    .findViewById<ImageView>(R.id.category_channel_logo)
                    ?.let(LogoRenderer::clear)
            }
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_CATEGORY, selectedPosition)
        outState.putInt(STATE_CATEGORY_SCROLL, categoryList.firstVisiblePosition)
        outState.putInt(STATE_CHANNEL_SCROLL, channelList.firstVisiblePosition)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (
            event.action == KeyEvent.ACTION_DOWN &&
            ::channelList.isInitialized &&
            (gridFocusActive || channelList.hasFocus() || pendingChannelFocus in visibleChannels.indices)
        ) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    moveChannelFocus(channelList.numColumns.coerceAtLeast(1))
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    moveChannelFocus(-channelList.numColumns.coerceAtLeast(1))
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> when {
                categoryList.hasFocus() -> {
                    if (visibleChannels.isNotEmpty()) {
                        gridFocusActive = true
                        val selected = channelList.selectedItemPosition
                            .takeIf { it in visibleChannels.indices } ?: 0
                        pendingChannelFocus = selected
                        channelList.requestFocus()
                        channelList.post {
                            if (pendingChannelFocus == selected) {
                                val childIndex = (selected - channelList.firstVisiblePosition)
                                    .coerceAtLeast(0)
                                channelList.getChildAt(childIndex)?.requestFocus()
                                pendingChannelFocus = -1
                            }
                        }
                    }
                    return true
                }
                gridFocusActive || channelList.hasFocus() -> {
                    moveChannelFocusHorizontally(1)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (gridFocusActive || channelList.hasFocus()) {
                    val current = focusedChannelPosition()
                    val columns = channelList.numColumns.coerceAtLeast(1)
                    if (current !in visibleChannels.indices || current % columns == 0) {
                        gridFocusActive = false
                        pendingChannelFocus = -1
                        categoryList.requestFocus()
                        return true
                    }
                    moveChannelFocusHorizontally(-1)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun focusedChannelPosition(): Int {
        val focusedPosition = channelList.getPositionForView(channelList.findFocus())
        return pendingChannelFocus.takeIf { it in visibleChannels.indices }
            ?: focusedPosition.takeIf { it in visibleChannels.indices }
            ?: channelList.selectedItemPosition.takeIf { it in visibleChannels.indices }
            ?: 0
    }

    private fun moveChannelFocusHorizontally(offset: Int) {
        if (visibleChannels.isEmpty()) return
        val current = focusedChannelPosition()
        if (current !in visibleChannels.indices) return
        val columns = channelList.numColumns.coerceAtLeast(1)
        val target = current + offset
        if (target !in visibleChannels.indices || target / columns != current / columns) return
        pendingChannelFocus = target
        channelList.setSelection(target)
        channelList.post {
            if (pendingChannelFocus == target) {
                val childIndex = (target - channelList.firstVisiblePosition).coerceAtLeast(0)
                channelList.getChildAt(childIndex)?.requestFocus()
                pendingChannelFocus = -1
            }
        }
    }

    private fun moveChannelFocus(offset: Int) {
        if (visibleChannels.isEmpty()) return
        val current = focusedChannelPosition()
        if (current !in visibleChannels.indices) return
        val target = current + offset
        if (target !in visibleChannels.indices || target == current) return
        pendingChannelFocus = target
        val itemHeight = channelList.getChildAt(0)?.height ?: 0
        val targetTop = if (offset > 0 && itemHeight > 0) {
            (channelList.height - itemHeight).coerceAtLeast(0)
        } else {
            0
        }
        channelList.setSelectionFromTop(target, targetTop)
        channelList.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                view: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ) {
                channelList.removeOnLayoutChangeListener(this)
                if (pendingChannelFocus == target) {
                    val childIndex = (target - channelList.firstVisiblePosition).coerceAtLeast(0)
                    channelList.getChildAt(childIndex)?.requestFocus()
                    pendingChannelFocus = -1
                }
            }
        })
    }

    private fun reload() {
        val appContext = applicationContext
        loadJob?.cancel()
        loadJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) { loadCategories(appContext) }
            builtPlaylistVersion = PlaylistStore.version
            builtCustomVersion = CustomCategoryStore.version
            categories = loaded
            categoryAdapter.notifyDataSetChanged()
            val restored = restoredPosition
            val hasSavedState = restored in loaded.indices
            val initial = when {
                hasSavedState -> restored
                requestedCategory != null -> loaded.indexOfFirst { it.name.equals(requestedCategory, true) }
                else -> 0
            }.coerceAtLeast(0)
            restoredPosition = -1
            if (loaded.isEmpty()) {
                selectedPosition = 0
                visibleChannels = emptyList()
                titleView.text = getString(R.string.nav_categories)
                emptyView.visibility = View.VISIBLE
                channelList.visibility = View.GONE
                channelAdapter.notifyDataSetChanged()
                categoryList.post { categoryList.requestFocus() }
            } else {
                val selection = initial.coerceAtMost(loaded.lastIndex)
                showCategory(selection)
                if (hasSavedState) {
                    categoryList.setSelectionFromTop(restoredCategoryScroll, 0)
                    categoryList.setSelection(selection)
                    channelList.setSelectionFromTop(restoredChannelScroll, 0)
                }
                restoredCategoryScroll = 0
                restoredChannelScroll = 0
                categoryList.post { categoryList.requestFocus() }
            }
        }
    }

    private fun loadCategories(context: Context): List<CategoryEntry> {
        val customId = requestedCustomId
        if (customId != null) {
            val category = CustomCategoryStore.categoryById(context, customId)
                ?: return emptyList()
            return listOf(CategoryEntry(category.name, CustomCategoryStore.resolveChannels(context, category)))
        }

        val all = PlaylistStore.loadAll(context)
            .flatMap { it.channels }
            .distinctBy { Channel.normalizeUrl(it.url) }
        val source = requestedSource?.takeIf { it.isNotBlank() }
        val filtered = if (source == null) all else all.filter { it.source.contains(source, true) }
        val grouped = ChannelCategories.group(filtered)
        val result = grouped.map { (name, channels) -> CategoryEntry(name, channels) }.toMutableList()
        if (showAll) result.add(0, CategoryEntry(getString(R.string.playlist_all), filtered))
        return result
    }

    private fun showCategory(position: Int) {
        val category = categories.getOrNull(position) ?: return
        selectedPosition = position
        visibleChannels = category.channels
        pendingChannelFocus = -1
        gridFocusActive = false
        categoryList.setItemChecked(position, true)
        titleView.text = resources.getQuantityString(
            R.plurals.category_channel_title,
            category.channels.size,
            category.name,
            category.channels.size
        )
        channelAdapter.notifyDataSetChanged()
        emptyView.visibility = if (category.channels.isEmpty()) View.VISIBLE else View.GONE
        channelList.visibility = if (category.channels.isEmpty()) View.GONE else View.VISIBLE
        channelList.setSelection(0)
    }

    private inner class CategoryAdapter : BaseAdapter() {
        override fun getCount(): Int = categories.size
        override fun getItem(position: Int): Any = categories[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView as? TextView ?: LayoutInflater.from(this@CategoriesActivity)
                .inflate(android.R.layout.simple_list_item_1, parent, false) as TextView
            val category = categories[position]
            view.text = getString(R.string.category_row_title, category.name, category.channels.size)
            view.setTextColor(ContextCompat.getColor(this@CategoriesActivity, R.color.text_primary))
            view.textSize = 16f
            view.gravity = android.view.Gravity.CENTER_VERTICAL
            view.setPadding(36, 22, 20, 22)
            view.isFocusable = true
            view.isClickable = true
            view.background = ContextCompat.getDrawable(this@CategoriesActivity, R.drawable.nav_item_bg)
            view.contentDescription = view.text
            return view
        }
    }

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleChannels.size
        override fun getItem(position: Int): Any = visibleChannels[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@CategoriesActivity)
                .inflate(R.layout.item_category_channel, parent, false)
            val channel = visibleChannels[position]
            view.findViewById<TextView>(R.id.category_channel_name).text = channel.name
            view.contentDescription = channel.name
            view.setOnClickListener {
                visibleChannels.getOrNull(position)?.let { channel ->
                    ChannelPlayerActivity.startActivity(this@CategoriesActivity, channel)
                }
            }
            attachFocusScale(view)
            LogoRenderer.loadInto(
                view.findViewById(R.id.category_channel_logo),
                channel,
                LogoSearcher.autoDownloadEnabled(applicationContext)
            )
            return view
        }
    }

    private fun attachFocusScale(view: View) {
        view.setOnFocusChangeListener { focusedView, hasFocus ->
            val scale = if (hasFocus) 1.06f else 1.0f
            ObjectAnimator.ofFloat(focusedView, "scaleX", scale).apply {
                duration = 130
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            ObjectAnimator.ofFloat(focusedView, "scaleY", scale).apply {
                duration = 130
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
    }

    companion object {
        const val EXTRA_CATEGORY = "extra_category"
        const val EXTRA_CUSTOM_ID = "extra_custom_category_id"
        const val EXTRA_SOURCE = "extra_source"
        const val EXTRA_SHOW_ALL = "extra_show_all"
        private const val STATE_CATEGORY = "state_category"
        private const val STATE_CATEGORY_SCROLL = "state_category_scroll"
        private const val STATE_CHANNEL_SCROLL = "state_channel_scroll"

        fun startActivity(
            context: Context,
            category: String? = null,
            customCategoryId: String? = null,
            source: String? = null,
            showAll: Boolean = false
        ) {
            val intent = Intent(context, CategoriesActivity::class.java)
            if (category != null) intent.putExtra(EXTRA_CATEGORY, category)
            if (customCategoryId != null) intent.putExtra(EXTRA_CUSTOM_ID, customCategoryId)
            if (source != null) intent.putExtra(EXTRA_SOURCE, source)
            intent.putExtra(EXTRA_SHOW_ALL, showAll)
            context.startActivity(intent)
        }
    }
}
