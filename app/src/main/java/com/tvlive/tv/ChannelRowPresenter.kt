package com.tvlive.tv

import android.animation.ObjectAnimator
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.Presenter

/**
 * Cinematic TV channel card presenter.
 *
 * Each channel is shown as a rounded card with:
 *  - a logo tile (cached local logo or tvg-logo),
 *  - the channel name in bright white,
 *  - the group/category in muted secondary text.
 *
 * Accepts either a raw [Channel] or a [ChannelItem] wrapper. On focus the card scales up and
 * shows a golden focus ring (TV remote UX).
 */
class ChannelRowPresenter : Presenter() {

    private class ChannelHolder(
        root: View,
        val card: LinearLayout,
        val nameText: TextView,
        val groupText: TextView,
        val logoView: ImageView,
        val context: Context
    ) : Presenter.ViewHolder(root)

    private fun dp(context: Context, value: Int): Int {
        return (value * context.resources.displayMetrics.density).toInt()
    }

    override fun onCreateViewHolder(parent: ViewGroup): Presenter.ViewHolder {
        val context = parent.context

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            isClickable = true
            setBackgroundResource(R.drawable.channel_card_bg)
            layoutParams = android.widget.FrameLayout.LayoutParams(
                dp(context, 200), dp(context, 170)
            )
        }

        val logo = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 84), dp(context, 84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(context, 12)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_channel)
        }

        val name = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(context, 8), dp(context, 8), dp(context, 8), 0)
            }
            gravity = Gravity.CENTER
            textSize = 16f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        val group = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(dp(context, 8), dp(context, 2), dp(context, 8), dp(context, 10))
            }
            gravity = Gravity.CENTER
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.accent_teal))
            maxLines = 1
        }

        card.addView(logo)
        card.addView(name)
        card.addView(group)

        card.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.08f else 1.0f
            ObjectAnimator.ofFloat(v, "scaleX", scale).apply {
                duration = 150; interpolator = AccelerateDecelerateInterpolator(); start()
            }
            ObjectAnimator.ofFloat(v, "scaleY", scale).apply {
                duration = 150; interpolator = AccelerateDecelerateInterpolator(); start()
            }
        }

        return ChannelHolder(card, card, name, group, logo, context)
    }

    override fun onBindViewHolder(vh: Presenter.ViewHolder, item: Any?) {
        val holder = vh as? ChannelHolder ?: return
        val channel = when (item) {
            is Channel -> item
            is ChannelItem -> item.channel
            else -> null
        } ?: return

        holder.nameText.text = channel.name
        val group = channel.groupTitle?.takeIf { it.isNotBlank() }
        if (group != null) {
            holder.groupText.text = group
            holder.groupText.visibility = View.VISIBLE
        } else {
            holder.groupText.visibility = View.GONE
        }
        loadLogo(channel, holder)
    }

    override fun onUnbindViewHolder(vh: Presenter.ViewHolder) {
        val holder = vh as? ChannelHolder ?: return
        holder.nameText.text = ""
        holder.groupText.text = ""
        LogoRenderer.clear(holder.logoView)
    }

    private fun loadLogo(channel: Channel, holder: ChannelHolder) {
        LogoRenderer.loadInto(
            holder.logoView,
            channel,
            LogoSearcher.autoDownloadEnabled(holder.context)
        )
    }
}
