package com.tvlive.tv

import android.content.Context
import androidx.annotation.StringRes

enum class PlaybackProfile(
    @StringRes val labelRes: Int,
    @StringRes val summaryRes: Int,
    val maxVideoBitrate: Int,
    val maxAudioBitrate: Int,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForRebufferMs: Int
) {
    DATA_SAVER(
        R.string.player_improve_profile_data_saver,
        R.string.player_improve_profile_data_saver_summary,
        600_000, 96_000, 15_000, 30_000, 2_000, 5_000
    ),
    BALANCED(
        R.string.player_improve_profile_balanced,
        R.string.player_improve_profile_balanced_summary,
        2_500_000, 160_000, 30_000, 60_000, 5_000, 10_000
    ),
    HIGH_QUALITY(
        R.string.player_improve_profile_high_quality,
        R.string.player_improve_profile_high_quality_summary,
        Int.MAX_VALUE, Int.MAX_VALUE, 60_000, 120_000, 10_000, 20_000
    );

    companion object {
        fun fromName(name: String?): PlaybackProfile =
            entries.firstOrNull { it.name == name } ?: BALANCED
    }
}

object PlaybackSettings {
    private const val PREFS = "playback_preferences"
    private const val KEY_PROFILE = "profile"
    private const val KEY_AUDIO_ONLY = "audio_only"

    fun profile(context: Context): PlaybackProfile {
        val stored = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PROFILE, PlaybackProfile.BALANCED.name)
        return PlaybackProfile.fromName(stored)
    }

    fun setProfile(context: Context, profile: PlaybackProfile) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILE, profile.name)
            .apply()
    }

    fun audioOnly(context: Context): Boolean = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean(KEY_AUDIO_ONLY, false)

    fun setAudioOnly(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUDIO_ONLY, enabled)
            .apply()
    }
}
