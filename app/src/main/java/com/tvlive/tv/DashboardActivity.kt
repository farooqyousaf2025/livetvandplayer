package com.tvlive.tv

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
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
 * Cinematic dashboard matching the reference design:
 *  - left sidebar with logo + working navigation,
 *  - hero with a 3x2 featured thumbnail grid,
 *  - horizontal rows of channel logo tiles grouped by real categories.
 */
class DashboardActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private data class DashboardSnapshot(
        val channels: List<Channel>,
        val sections: List<Section>,
        val featured: List<Channel>
    )

    private lateinit var navContainer: LinearLayout
    private lateinit var featuredGrid: LinearLayout
    private lateinit var rowsContainer: LinearLayout
    private lateinit var emptyState: TextView
    private lateinit var mainScroll: ScrollView

    private var builtVersion = -1
    private var builtCustomVersion = -1
    private var rebuildJob: Job? = null
    private var dashboardChannels = emptyList<Channel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        navContainer = findViewById(R.id.nav_items)
        featuredGrid = findViewById(R.id.featured_grid)
        rowsContainer = findViewById(R.id.channel_rows)
        emptyState = findViewById(R.id.empty_state)
        mainScroll = findViewById(R.id.main_scroll)

        RemotePlaylistScheduler.schedule(this)
        findViewById<Button>(R.id.watch_live_btn).setOnClickListener {
            val first = dashboardChannels.firstOrNull()
            if (first != null) {
                ChannelPlayerActivity.startActivity(this, first)
            } else {
                Toast.makeText(this, R.string.no_channels_found, Toast.LENGTH_SHORT).show()
            }
        }

        rebuild()

        showDisclaimerIfNeeded()
    }

    private fun showDisclaimerIfNeeded() {
        val prefs = getSharedPreferences("app_prefs", android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean("disclaimer_shown", false)) return
        AlertDialog.Builder(this)
            .setTitle(R.string.disclaimer_title)
            .setMessage(R.string.disclaimer_message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                prefs.edit().putBoolean("disclaimer_shown", true).apply()
            }
            .setCancelable(false)
            .show()
    }

    override fun onResume() {
        super.onResume()
        // Reload if Settings changed playlists (import / clean / delete) or custom categories changed.
        if (builtVersion != PlaylistStore.version || builtCustomVersion != CustomCategoryStore.version) {
            rebuild()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun rebuild() {
        rebuildJob?.cancel()
        val appContext = applicationContext
        val previousScroll = mainScroll.scrollY
        val previousFocus = currentFocus?.tag
        rebuildJob = scope.launch {
            val snapshot = withContext(Dispatchers.IO) { loadSnapshot(appContext) }
            builtVersion = PlaylistStore.version
            builtCustomVersion = CustomCategoryStore.version
            dashboardChannels = snapshot.channels

            buildSidebar()
            buildFeaturedGrid(snapshot.featured)
            buildCarouselDots()
            buildRows(snapshot.sections)

            emptyState.visibility = if (snapshot.channels.isEmpty()) View.VISIBLE else View.GONE
            rowsContainer.visibility = if (snapshot.channels.isEmpty()) View.GONE else View.VISIBLE
            featuredGrid.visibility = if (snapshot.channels.isEmpty()) View.INVISIBLE else View.VISIBLE

            mainScroll.post {
                mainScroll.scrollTo(0, previousScroll)
                val restored = previousFocus?.let { key -> findViewById<View>(android.R.id.content).findViewWithTag<View>(key) }
                if (restored?.isFocusable == true) restored.requestFocus()
                else navContainer.getChildAt(0)?.requestFocus()
            }
        }
    }

    private fun loadSnapshot(context: android.content.Context): DashboardSnapshot {
        val channels = PlaylistStore.loadAll(context)
            .flatMap { it.channels }
            .distinctBy { Channel.normalizeUrl(it.url) }
        val sections = mutableListOf(
            Section(getString(R.string.section_live_channels), channels.take(20), key = "all")
        )

        val byUrl = channels.associateBy { Channel.normalizeUrl(it.url) }
        CustomCategoryStore.load(context).forEach { category ->
            val list = category.channelUrls.mapNotNull { byUrl[Channel.normalizeUrl(it)] }
            if (list.isNotEmpty()) {
                sections.add(
                    Section(
                        getString(R.string.custom_section, category.name),
                        list.take(20),
                        customId = category.id,
                        key = "custom:${category.id}"
                    )
                )
            }
        }

        ChannelCategories.group(channels).forEach { (category, list) ->
            sections.add(Section(category, list.take(20), category = category, key = "category:$category"))
        }

        val indian = channels.filter { it.source.contains("indian", ignoreCase = true) }.take(20)
        if (indian.isNotEmpty()) {
            sections.add(Section(
                getString(R.string.section_indian),
                indian,
                sourceContains = "indian",
                key = "source:indian"
            ))
        }
        val pakistani = channels.filter { it.source.contains("pakistani", ignoreCase = true) }.take(20)
        if (pakistani.isNotEmpty()) {
            sections.add(Section(
                getString(R.string.section_pakistani),
                pakistani,
                sourceContains = "pakistani",
                key = "source:pakistani"
            ))
        }

        val cached = channels.filter { LogoSearcher.resolveCachedLogo(context, it) != null }
        val withLogo = channels.filter { !it.tvgLogo.isNullOrBlank() }
        val featured = (cached + withLogo + channels)
            .distinctBy { Channel.normalizeUrl(it.url) }
            .take(6)
        return DashboardSnapshot(channels, sections, featured)
    }

    // ------------------------------------------------------------------ sidebar

    private fun buildSidebar() {
        navContainer.removeAllViews()
        val entries = listOf(
            NavEntry(getString(R.string.nav_home)) { mainScroll.smoothScrollTo(0, 0) },
            NavEntry(getString(R.string.nav_live_tv)) { openCategories(showAll = true) },
            NavEntry(getString(R.string.nav_categories)) { openCategories() },
            NavEntry(getString(R.string.nav_my_categories)) {
                startActivity(Intent(this, CustomCategoriesActivity::class.java))
            },
            NavEntry(getString(R.string.local_files)) {
                startActivity(Intent(this, LocalFilesActivity::class.java))
            },
            NavEntry(getString(R.string.nav_settings)) {
                startActivity(Intent(this, SettingsActivity::class.java))
            },
            NavEntry(getString(R.string.nav_about)) { showAbout() }
        )

        entries.forEach { entry ->
            val item = TextView(this).apply {
                text = entry.label
                tag = "nav:${entry.label}"
                textSize = 16f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(12), dp(10))
                isFocusable = true
                isClickable = true
                background = ContextCompat.getDrawable(this@DashboardActivity, R.drawable.nav_item_bg)
                setTextColor(ContextCompat.getColorStateList(this@DashboardActivity, R.color.nav_text_color))
                setOnClickListener { entry.action() }
            }
            navContainer.addView(item, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) })
        }
    }

    private inner class NavEntry(val label: String, val action: () -> Unit)

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.app_name)
            .setMessage(getString(R.string.about_message))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    // ------------------------------------------------------------------ hero grid

    private fun buildFeaturedGrid(picks: List<Channel>) {
        featuredGrid.removeAllViews()

        for (rowIndex in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
            }
            for (colIndex in 0 until 3) {
                val index = rowIndex * 3 + colIndex
                val cellParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    .apply { setMargins(dp(4), 0, dp(4), 0) }

                if (index < picks.size) {
                    val channel = picks[index]
                    val cell = LayoutInflater.from(this)
                        .inflate(R.layout.item_featured, row, false)
                    cell.layoutParams = cellParams
                    cell.findViewById<TextView>(R.id.featured_label).text = channel.name
                    cell.contentDescription = channel.name
                    cell.tag = "channel:${Channel.normalizeUrl(channel.url)}"
                    loadLogoInto(channel, cell.findViewById(R.id.featured_image))
                    attachFocusScale(cell)
                    cell.setOnClickListener { ChannelPlayerActivity.startActivity(this, channel) }
                    row.addView(cell)
                } else {
                    row.addView(Space(this), cellParams)
                }
            }
            featuredGrid.addView(row)
        }
    }

    private fun buildCarouselDots() {
        val dots = findViewById<LinearLayout>(R.id.carousel_dots)
        dots.removeAllViews()
        for (i in 0 until 5) {
            dots.addView(View(this).apply {
                setBackgroundResource(if (i == 0) R.drawable.dot_active else R.drawable.dot_inactive)
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { setMargins(dp(3), 0, dp(3), 0) }
            })
        }
    }

    // ------------------------------------------------------------------ rows

    private data class Section(
        val title: String,
        val channels: List<Channel>,
        val customId: String? = null,
        val category: String? = null,
        val sourceContains: String? = null,
        val key: String
    )

    private fun buildRows(sections: List<Section>) {
        rowsContainer.removeAllViews()
        sections.forEach { section ->
            if (section.channels.isNotEmpty()) rowsContainer.addView(buildSection(section))
        }
    }

    private fun buildSection(section: Section): View {
        val sectionView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        header.addView(View(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@DashboardActivity, R.color.live_red))
            layoutParams = LinearLayout.LayoutParams(dp(5), dp(24))
        })
        header.addView(TextView(this).apply {
            text = section.title
            textSize = 18f
            setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_primary))
            setPadding(dp(10), 0, 0, 0)
        })
        header.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        header.addView(TextView(this).apply {
            text = getString(R.string.view_all)
            textSize = 13f
            isFocusable = true
            isClickable = true
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = ContextCompat.getDrawable(this@DashboardActivity, R.drawable.nav_item_bg)
            setTextColor(ContextCompat.getColorStateList(this@DashboardActivity, R.color.nav_text_color))
            tag = "view:${section.key}"
            setOnClickListener {
                val customId = section.customId
                if (customId != null) {
                    CategoriesActivity.startActivity(this@DashboardActivity, null, customId)
                } else {
                    openCategories(section.category, sourceContains = section.sourceContains, showAll = section.key == "all")
                }
            }
        })
        sectionView.addView(header)

        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(4))
        }
        section.channels.forEach { channel ->
            val tile = LayoutInflater.from(this).inflate(R.layout.item_channel_tile, row, false)
            tile.findViewById<TextView>(R.id.channel_name).text = channel.name
            tile.contentDescription = channel.name
            tile.tag = "channel:${Channel.normalizeUrl(channel.url)}"
            loadLogoInto(channel, tile.findViewById(R.id.channel_logo))
            attachFocusScale(tile)
            tile.setOnClickListener { ChannelPlayerActivity.startActivity(this, channel) }
            row.addView(tile)
        }
        scroller.addView(row)
        sectionView.addView(scroller)
        return sectionView
    }

    private fun openCategories(
        category: String? = null,
        sourceContains: String? = null,
        showAll: Boolean = false
    ) {
        startActivity(Intent(this, CategoriesActivity::class.java).apply {
            if (category != null) putExtra(CategoriesActivity.EXTRA_CATEGORY, category)
            if (sourceContains != null) putExtra(CategoriesActivity.EXTRA_SOURCE, sourceContains)
            putExtra(CategoriesActivity.EXTRA_SHOW_ALL, showAll)
        })
    }

    // ------------------------------------------------------------------ images

    private fun loadLogoInto(channel: Channel, iv: ImageView) {
        LogoRenderer.loadInto(iv, channel)
    }

    private fun attachFocusScale(view: View) {
        view.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.08f else 1.0f
            ObjectAnimator.ofFloat(v, "scaleX", scale).apply {
                duration = 150; interpolator = AccelerateDecelerateInterpolator(); start()
            }
            ObjectAnimator.ofFloat(v, "scaleY", scale).apply {
                duration = 150; interpolator = AccelerateDecelerateInterpolator(); start()
            }
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    companion object {
        fun startActivity(context: android.content.Context) {
            context.startActivity(Intent(context, DashboardActivity::class.java))
        }
    }
}
