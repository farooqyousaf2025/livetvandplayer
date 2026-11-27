package com.tvlive.tv

import android.animation.ObjectAnimator
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.Presenter

/**
 * Action card used by the Settings and browser rows.
 *
 * Accepts a plain [String], an [ActionItem] or any [TitledItem], so the card never renders
 * blank (a previous bug: only String items were bound).
 */
class ActionRowPresenter : Presenter() {

    private class ActionHolder(
        root: View,
        val card: LinearLayout,
        val accent: View,
        val titleView: TextView
    ) : Presenter.ViewHolder(root)

    private fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    override fun onCreateViewHolder(parent: ViewGroup): Presenter.ViewHolder {
        val context = parent.context
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setBackgroundResource(R.drawable.channel_card_bg)
            layoutParams = android.widget.FrameLayout.LayoutParams(dp(context, 220), dp(context, 130))
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
        }

        val accent = View(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.accent_yellow))
            layoutParams = LinearLayout.LayoutParams(dp(context, 34), dp(context, 4)).apply {
                bottomMargin = dp(context, 12)
            }
        }

        val title = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        card.addView(accent)
        card.addView(title)

        card.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.08f else 1.0f
            ObjectAnimator.ofFloat(v, "scaleX", scale).apply {
                duration = 150; interpolator = AccelerateDecelerateInterpolator(); start()
            }
            ObjectAnimator.ofFloat(v, "scaleY", scale).apply {
                duration = 150; interpolator = AccelerateDecelerateInterpolator(); start()
            }
            title.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (hasFocus) R.color.text_primary else R.color.text_secondary
                )
            )
        }

        return ActionHolder(card, card, accent, title)
    }

    override fun onBindViewHolder(vh: Presenter.ViewHolder, item: Any?) {
        val holder = vh as? ActionHolder ?: return
        holder.titleView.text = when (item) {
            is TitledItem -> item.title
            is String -> item
            else -> ""
        }
    }

    override fun onUnbindViewHolder(vh: Presenter.ViewHolder) {
        (vh as? ActionHolder)?.titleView?.text = ""
    }
}
