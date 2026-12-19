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
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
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
 * "My Categories" screen: lists the user's own channel line-ups and lets them create a new
 * category. Selecting a category opens the editor where channels can be added, removed and
 * re-ordered.
 */
class CustomCategoriesActivity : Activity() {

    private lateinit var listContainer: LinearLayout
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var buildJob: Job? = null
    private var builtVersion = -1
    private var builtPlaylistVersion = -1
    private var lastOpenedId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_custom_categories)
        listContainer = findViewById(R.id.custom_list)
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
            val target = lastOpenedId?.let { listContainer.findViewWithTag<View>(it) }
                ?: listContainer.getChildAt(0)
            target?.requestFocus()
        }
    }

    override fun onDestroy() {
        buildJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun build() {
        val focusedTag = currentFocus?.tag as? String
        val requestedVersion = CustomCategoryStore.version
        val requestedPlaylistVersion = PlaylistStore.version
        builtVersion = requestedVersion
        builtPlaylistVersion = requestedPlaylistVersion
        buildJob?.cancel()
        val context = applicationContext
        val activity = this
        buildJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val categories = CustomCategoryStore.load(context)
                val counts = categories.associate { category ->
                    category.id to CustomCategoryStore.resolveChannels(context, category).size
                }
                categories to counts
            }
            if (CustomCategoryStore.version != requestedVersion ||
                PlaylistStore.version != requestedPlaylistVersion
            ) {
                build()
                return@launch
            }

            listContainer.removeAllViews()
            val (categories, counts) = loaded

            // Create action card (always first).
            val create = TextView(activity).apply {
                tag = "create"
                text = getString(R.string.custom_create_action)
                textSize = 17f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(16))
                isFocusable = true
                isClickable = true
                background = ContextCompat.getDrawable(context, R.drawable.chip_button_bg)
                setTextColor(ContextCompat.getColorStateList(context, R.color.chip_text_color))
                setOnClickListener { showNameDialog(null) }
            }
            listContainer.addView(create, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })

            if (categories.isEmpty()) {
                listContainer.addView(TextView(activity).apply {
                    text = getString(R.string.custom_empty)
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(40), dp(12), dp(12))
                })
            } else {
                categories.forEach { category ->
                    val count = counts[category.id] ?: 0
                    val row = LayoutInflater.from(activity)
                        .inflate(R.layout.item_custom_category, listContainer, false)
                    row.tag = category.id
                    row.findViewById<TextView>(R.id.custom_name).text = category.name
                    row.findViewById<TextView>(R.id.custom_meta).text =
                        resources.getQuantityString(
                            R.plurals.custom_channel_count,
                            count,
                            count
                        )
                    row.contentDescription = category.name
                    row.setOnClickListener { openEditor(category.id) }
                    attachFocusScale(row)
                    listContainer.addView(row)
                }
            }

            listContainer.post {
                val target = focusedTag?.let { listContainer.findViewWithTag<View>(it) }
                    ?: listContainer.getChildAt(0)
                target?.requestFocus()
            }
        }
    }

    /**
     * Creates a category when [existingId] is null, otherwise renames that category.
     */
    private fun showNameDialog(existingId: String?) {
        val input = EditText(this).apply {
            hint = getString(R.string.custom_name_hint)
            setSingleLine()
            setText(if (existingId != null) {
                CustomCategoryStore.categoryById(applicationContext, existingId)?.name ?: ""
            } else {
                ""
            })
        }
        val wrapper = FrameLayout(this).apply {
            setPadding(dp(24), dp(6), dp(24), 0)
            addView(input, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        val isRename = existingId != null
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (isRename) R.string.custom_rename else R.string.custom_create)
            .setView(wrapper)
            .setPositiveButton(if (isRename) R.string.custom_rename else R.string.custom_create, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                val duplicate = CustomCategoryStore.load(this).any {
                    it.id != existingId && it.name.equals(name, ignoreCase = true)
                }
                when {
                    name.isEmpty() ->
                        Toast.makeText(this, R.string.custom_name_required, Toast.LENGTH_SHORT).show()
                    duplicate ->
                        Toast.makeText(this, R.string.custom_name_exists, Toast.LENGTH_SHORT).show()
                    isRename -> {
                        if (CustomCategoryStore.rename(this, existingId, name)) {
                            dialog.dismiss()
                            Toast.makeText(this, getString(R.string.custom_renamed, name), Toast.LENGTH_SHORT).show()
                            build()
                        } else {
                            Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
                        }
                    }
                    else -> {
                        val category = CustomCategoryStore.create(this, name)
                        if (category == null) {
                            Toast.makeText(this, R.string.custom_save_failed, Toast.LENGTH_SHORT).show()
                        } else {
                            dialog.dismiss()
                            Toast.makeText(this, getString(R.string.custom_created, category.name), Toast.LENGTH_SHORT).show()
                            build()
                            openEditor(category.id)
                        }
                    }
                }
            }
            input.requestFocus()
        }
        dialog.show()
    }

    private fun openEditor(id: String) {
        lastOpenedId = id
        startActivity(
            Intent(this, CustomCategoryEditorActivity::class.java)
                .putExtra(CustomCategoryEditorActivity.EXTRA_ID, id)
        )
    }

    private fun attachFocusScale(view: View) {
        view.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.03f else 1.0f
            ObjectAnimator.ofFloat(v, "scaleX", scale).apply {
                duration = 150
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
            ObjectAnimator.ofFloat(v, "scaleY", scale).apply {
                duration = 150
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
