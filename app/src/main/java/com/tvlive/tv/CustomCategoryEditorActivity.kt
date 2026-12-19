package com.tvlive.tv

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Editor for a single custom category.
 *
 *  - "Add Channels" opens the picker (all channels grouped by category, toggle to add/remove),
 *  - every row has ▲ / ▼ / ✕ buttons to re-order or remove that channel,
 *  - OK on a row plays the channel,
 *  - Rename / Delete Category / Done in the toolbar.
 */
class CustomCategoryEditorActivity : Activity() {

    private lateinit var categoryId: String
    private lateinit var titleView: TextView
    private lateinit var countView: TextView
    private lateinit var channelsContainer: LinearLayout
    private lateinit var emptyView: TextView

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var buildJob: Job? = null
    private var builtVersion = -1
    private var builtPlaylistVersion = -1
    private var focusUrl: String? = null
    private var focusAction = ACTION_ROW

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        categoryId = intent?.getStringExtra(EXTRA_ID) ?: run {
            finish()
            return
        }
        setContentView(R.layout.activity_custom_editor)

        titleView = findViewById(R.id.editor_title)
        countView = findViewById(R.id.editor_count)
        channelsContainer = findViewById(R.id.editor_channels)
        emptyView = findViewById(R.id.editor_empty)

        findViewById<Button>(R.id.editor_add).setOnClickListener {
            ChannelPickerActivity.startActivity(
                this,
                categoryId,
                CustomCategoryStore.categoryById(this, categoryId)?.name
            )
        }
        findViewById<Button>(R.id.editor_rename).setOnClickListener { showRenameDialog() }
        findViewById<Button>(R.id.editor_delete).setOnClickListener { confirmDelete() }
        findViewById<Button>(R.id.editor_done).setOnClickListener { finish() }

        build()
    }

    override fun onResume() {
        super.onResume()
        if (builtVersion != CustomCategoryStore.version ||
            builtPlaylistVersion != PlaylistStore.version
        ) build()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && currentFocus == null) {
            restoreFocus(channelsContainer.childCount == 0)
        }
    }

    override fun onDestroy() {
        buildJob?.cancel()
        scope.cancel()
        if (::channelsContainer.isInitialized) clearLogos()
        super.onDestroy()
    }

    /**
     * The row is itself focusable, so the default focus search cannot reach the buttons that
     * sit inside it. Route Right into the row's ▲/▼ buttons and Left back to the row.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val focused = currentFocus
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && focused is LinearLayout && focused.tag is String) {
            val up = focused.findViewById<View>(R.id.editor_up)
            val down = focused.findViewById<View>(R.id.editor_down)
            val target = when {
                up.isEnabled -> up
                down.isEnabled -> down
                else -> focused.findViewById(R.id.editor_remove)
            }
            if (target != null) {
                target.requestFocus()
                return true
            }
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && focused != null) {
            val row = when (focused.id) {
                R.id.editor_up, R.id.editor_down, R.id.editor_remove -> focused.parent as? View
                else -> null
            }
            if (row != null) {
                row.requestFocus()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun build() {
        val requestedVersion = CustomCategoryStore.version
        val requestedPlaylistVersion = PlaylistStore.version
        builtVersion = requestedVersion
        builtPlaylistVersion = requestedPlaylistVersion
        buildJob?.cancel()
        clearLogos()
        val context = applicationContext
        val activity = this
        buildJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val category = CustomCategoryStore.categoryById(context, categoryId)
                category to (category?.let {
                    CustomCategoryStore.resolveChannels(context, it)
                } ?: emptyList())
            }
            if (CustomCategoryStore.version != requestedVersion ||
                PlaylistStore.version != requestedPlaylistVersion
            ) {
                build()
                return@launch
            }
            val (category, channels) = loaded
            if (category == null) {
                finish()
                return@launch
            }

            titleView.text = category.name
            countView.text = resources.getQuantityString(
                R.plurals.custom_channel_count,
                channels.size,
                channels.size
            )

            channelsContainer.removeAllViews()
            emptyView.visibility = if (channels.isEmpty()) View.VISIBLE else View.GONE

            channels.forEachIndexed { index, channel ->
                val row = LayoutInflater.from(activity)
                    .inflate(R.layout.item_editor_channel, channelsContainer, false)

                row.findViewById<TextView>(R.id.editor_index).text = (index + 1).toString()
                row.findViewById<TextView>(R.id.editor_name).text = channel.name
                loadLogo(channel, row.findViewById(R.id.editor_logo))

                val up = row.findViewById<Button>(R.id.editor_up)
                val down = row.findViewById<Button>(R.id.editor_down)
                val remove = row.findViewById<Button>(R.id.editor_remove)

                up.isEnabled = index > 0
                up.alpha = if (up.isEnabled) 1f else 0.3f
                down.isEnabled = index < channels.lastIndex
                down.alpha = if (down.isEnabled) 1f else 0.3f

                up.setOnClickListener { move(channel, -1, ACTION_UP) }
                down.setOnClickListener { move(channel, 1, ACTION_DOWN) }
                remove.setOnClickListener { removeChannel(channel, index) }

                row.contentDescription = channel.name
                row.setOnClickListener { ChannelPlayerActivity.startActivity(activity, channel) }
                row.tag = channel.url
                attachFocusScale(row)
                channelsContainer.addView(row)
            }

            restoreFocus(channels.isEmpty())
        }
    }

    private fun restoreFocus(empty: Boolean) {
        val targetUrl = focusUrl
        if (targetUrl != null) {
            channelsContainer.post {
                val row = channelsContainer.findViewWithTag<View>(targetUrl)
                val target = when (focusAction) {
                    ACTION_UP -> row?.findViewById<View>(R.id.editor_up)
                    ACTION_DOWN -> row?.findViewById<View>(R.id.editor_down)
                    ACTION_REMOVE -> row?.findViewById<View>(R.id.editor_remove)
                    else -> row
                }
                when {
                    target != null && target.isEnabled -> target.requestFocus()
                    row != null -> row.requestFocus()
                    else -> findViewById<View>(R.id.editor_add).requestFocus()
                }
            }
        } else if (!empty) {
            channelsContainer.post { channelsContainer.getChildAt(0)?.requestFocus() }
        } else {
            val add = findViewById<View>(R.id.editor_add)
            add.post { add.requestFocus() }
        }
    }

    private fun move(channel: Channel, delta: Int, action: Int) {
        if (CustomCategoryStore.moveResolvedChannel(this, categoryId, channel.url, delta)) {
            focusUrl = channel.url
            focusAction = action
            build()
        } else {
            Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeChannel(channel: Channel, index: Int) {
        if (!CustomCategoryStore.removeChannel(this, categoryId, channel.url)) {
            Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, getString(R.string.custom_removed, channel.name), Toast.LENGTH_SHORT).show()
        focusUrl = (channelsContainer.getChildAt(index + 1)?.tag as? String)
            ?: (channelsContainer.getChildAt(index - 1)?.tag as? String)
        focusAction = ACTION_ROW
        build()
    }

    private fun showRenameDialog() {
        val category = CustomCategoryStore.categoryById(this, categoryId) ?: return
        val input = EditText(this).apply {
            hint = getString(R.string.custom_name_hint)
            setSingleLine()
            setText(category.name)
            setSelection(text.length)
        }
        val wrapper = FrameLayout(this).apply {
            setPadding(dp(24), dp(6), dp(24), 0)
            addView(input, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.custom_rename)
            .setView(wrapper)
            .setPositiveButton(R.string.custom_rename, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                val duplicate = CustomCategoryStore.load(this).any {
                    it.id != categoryId && it.name.equals(name, ignoreCase = true)
                }
                when {
                    name.isEmpty() ->
                        Toast.makeText(this, R.string.custom_name_required, Toast.LENGTH_SHORT).show()
                    duplicate ->
                        Toast.makeText(this, R.string.custom_name_exists, Toast.LENGTH_SHORT).show()
                    CustomCategoryStore.rename(this, categoryId, name) -> {
                        dialog.dismiss()
                        Toast.makeText(this, getString(R.string.custom_renamed, name), Toast.LENGTH_SHORT).show()
                        build()
                    }
                    else ->
                        Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
            input.requestFocus()
        }
        dialog.show()
    }

    private fun confirmDelete() {
        val category = CustomCategoryStore.categoryById(this, categoryId) ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.custom_delete)
            .setMessage(getString(R.string.custom_delete_message, category.name))
            .setPositiveButton(R.string.custom_delete_confirm) { _, _ ->
                if (CustomCategoryStore.delete(this, categoryId)) {
                    Toast.makeText(this, getString(R.string.custom_deleted, category.name), Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadLogo(channel: Channel, view: ImageView) {
        LogoRenderer.loadInto(
            view,
            channel,
            LogoSearcher.autoDownloadEnabled(applicationContext)
        )
    }

    private fun clearLogos() {
        for (index in 0 until channelsContainer.childCount) {
            channelsContainer.getChildAt(index)
                .findViewById<ImageView>(R.id.editor_logo)
                ?.let(LogoRenderer::clear)
        }
    }

    private fun attachFocusScale(view: View) {
        view.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.02f else 1.0f
            ObjectAnimator.ofFloat(v, "scaleX", scale).apply {
                duration = 130
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            ObjectAnimator.ofFloat(v, "scaleY", scale).apply {
                duration = 130
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_ID = "extra_custom_category_id"
        private const val ACTION_ROW = 0
        private const val ACTION_UP = 1
        private const val ACTION_DOWN = 2
        private const val ACTION_REMOVE = 3

        fun startActivity(context: android.content.Context, id: String) {
            context.startActivity(
                Intent(context, CustomCategoryEditorActivity::class.java)
                    .putExtra(EXTRA_ID, id)
            )
        }
    }
}
