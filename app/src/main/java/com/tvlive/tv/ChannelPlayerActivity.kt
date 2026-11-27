package com.tvlive.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Full-screen live channel player.
 *
 * Controls:
 *  - OK / Media Play-Pause : play/pause (or retry after an error)
 *  - D-pad Right / Left    : next / previous channel in the current category
 *  - D-pad Down / Up       : next / previous category (zapping)
 *  - 0-9                   : enter a channel number; it is selected after a short timeout
 *  - Menu                  : show the focusable on-screen controls
 *  - Back                  : hide controls, clear number entry, or exit
 *
 * Playback errors and ended live streams are retried with bounded exponential backoff. The
 * current channel, playback position and sleep-timer deadline are restored after recreation.
 */
@OptIn(UnstableApi::class)
class ChannelPlayerActivity : Activity() {

    private lateinit var playerView: PlayerView
    private lateinit var spinner: ProgressBar
    private lateinit var errorContainer: View
    private lateinit var errorText: TextView
    private lateinit var channelName: TextView
    private lateinit var channelNumberView: TextView
    private lateinit var categoryName: TextView
    private lateinit var playerHint: TextView
    private lateinit var numberEntry: TextView
    private lateinit var controlsPanel: View
    private lateinit var controlStatus: TextView
    private lateinit var sleepRemaining: TextView
    private lateinit var profileView: TextView
    private lateinit var audioOnlyIndicator: TextView
    private lateinit var retryButton: Button
    private lateinit var errorRetryButton: Button
    private lateinit var playPauseButton: Button
    private lateinit var channelsButton: Button
    private lateinit var qualityButton: Button
    private lateinit var profileButton: Button
    private lateinit var audioButton: Button
    private lateinit var audioOnlyButton: Button
    private lateinit var subtitleButton: Button
    private lateinit var sleepButton: Button

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var retryJob: Job? = null
    private var retryResetJob: Job? = null
    private var numberEntryJob: Job? = null
    private var sleepCountdownJob: Job? = null
    private var activeDialog: AlertDialog? = null

    private var player: ExoPlayer? = null
    private var playbackListener: Player.Listener? = null
    private var currentChannel: Channel? = null
    private var categories: LinkedHashMap<String, List<Channel>> = LinkedHashMap()
    private var numberedChannels: List<Channel> = emptyList()
    private val numberInput = StringBuilder()

    private var retryAttempts = 0
    private var resumePositionMs = 0L
    private var resumePlayWhenReady = true
    private var sleepDeadlineElapsedMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channel_player)
        bindViews()

        currentChannel = (savedInstanceState?.getParcelable<Channel>(STATE_CHANNEL)
            ?: intent?.getParcelableExtra<Channel>(KEY_CHANNEL))
        val channel = currentChannel
        if (channel == null) {
            finish()
            return
        }

        resumePositionMs = savedInstanceState?.getLong(STATE_POSITION, 0L) ?: 0L
        resumePlayWhenReady = savedInstanceState?.getBoolean(STATE_PLAY_WHEN_READY, true) ?: true
        sleepDeadlineElapsedMs = savedInstanceState?.getLong(STATE_SLEEP_DEADLINE, 0L) ?: 0L

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        playerView.keepScreenOn = true
        playerView.requestFocus()

        buildNavigator()
        setupControls()
        updateChannelLabels(channel)
    }

    private fun bindViews() {
        playerView = findViewById(R.id.player_view)
        spinner = findViewById(R.id.player_spinner)
        errorContainer = findViewById(R.id.player_error)
        errorText = findViewById(R.id.player_error_text)
        channelName = findViewById(R.id.player_channel_name)
        channelNumberView = findViewById(R.id.player_channel_number)
        categoryName = findViewById(R.id.player_category)
        playerHint = findViewById(R.id.player_hint)
        numberEntry = findViewById(R.id.player_number_entry)
        controlsPanel = findViewById(R.id.player_controls)
        controlStatus = findViewById(R.id.player_control_status)
        sleepRemaining = findViewById(R.id.player_sleep_remaining)
        profileView = findViewById(R.id.player_profile)
        audioOnlyIndicator = findViewById(R.id.player_audio_only)
        retryButton = findViewById(R.id.player_retry_button)
        errorRetryButton = findViewById(R.id.player_error_retry)
        playPauseButton = findViewById(R.id.player_play_pause_button)
        channelsButton = findViewById(R.id.player_channels_button)
        qualityButton = findViewById(R.id.player_quality_button)
        profileButton = findViewById(R.id.player_profile_button)
        audioButton = findViewById(R.id.player_audio_button)
        audioOnlyButton = findViewById(R.id.player_audio_only_button)
        subtitleButton = findViewById(R.id.player_subtitle_button)
        sleepButton = findViewById(R.id.player_sleep_button)
    }

    private fun setupControls() {
        retryButton.setOnClickListener { retryNow() }
        errorRetryButton.setOnClickListener { retryNow() }
        playPauseButton.setOnClickListener { togglePlayback() }
        channelsButton.setOnClickListener { showChannelPicker() }
        qualityButton.setOnClickListener { showTrackDialog(C.TRACK_TYPE_VIDEO) }
        profileButton.setOnClickListener { showPlaybackProfileDialog() }
        audioButton.setOnClickListener { showTrackDialog(C.TRACK_TYPE_AUDIO) }
        audioOnlyButton.setOnClickListener { toggleAudioOnly() }
        subtitleButton.setOnClickListener { showTrackDialog(C.TRACK_TYPE_TEXT) }
        sleepButton.setOnClickListener { showSleepTimerDialog() }
        playerView.setOnClickListener { showControls(focusFirst = true) }
        updatePlaybackOptionLabels()
        updatePlayPauseButton()
    }

    // ------------------------------------------------------------------ channel navigation

    /** Builds the ordered category -> channels map used for D-pad and number/name selection. */
    private fun buildNavigator() {
        val current = currentChannel ?: return
        val context = applicationContext
        activityScope.launch {
            val grouped = withContext(Dispatchers.IO) {
                val all = PlaylistStore.loadAll(context)
                    .flatMap { it.channels }
                    .distinctBy { Channel.normalizeUrl(it.url) }
                LinkedHashMap(ChannelCategories.group(all))
            }
            if (isFinishing || isDestroyed) return@launch
            val currentKey = Channel.normalizeUrl(current.url)
            val present = grouped.values.any { list ->
                list.any { Channel.normalizeUrl(it.url) == currentKey }
            }
            if (!present) {
                val category = ChannelCategories.of(current)
                grouped[category] = (grouped[category] ?: emptyList()) + current
            }
            categories = grouped
            numberedChannels = categories.values.flatten()
            currentChannel?.let(::updateChannelLabels)
        }
    }

    private fun categoryOf(channel: Channel): String? {
        val key = Channel.normalizeUrl(channel.url)
        return categories.entries
            .firstOrNull { (_, list) -> list.any { Channel.normalizeUrl(it.url) == key } }
            ?.key
    }

    private fun currentChannelNumber(): Int =
        currentChannel?.let { current ->
            numberedChannels.indexOfFirst {
                Channel.normalizeUrl(it.url) == Channel.normalizeUrl(current.url)
            } + 1
        } ?: 0

    /** D-pad Left/Right: previous/next channel inside the current category. */
    private fun nextChannel(step: Int) {
        val current = currentChannel ?: return
        val category = categoryOf(current) ?: return
        val list = categories[category] ?: return
        if (list.size < 2) {
            nextCategory(step)
            return
        }
        val index = list.indexOfFirst {
            Channel.normalizeUrl(it.url) == Channel.normalizeUrl(current.url)
        }
        if (index < 0) return
        switchTo(list[(index + step + list.size) % list.size])
    }

    /** D-pad Up/Down: previous/next category, keeping the same position where possible. */
    private fun nextCategory(step: Int) {
        val current = currentChannel ?: return
        val keys = categories.keys.toList()
        if (keys.size < 2) return

        val category = categoryOf(current) ?: keys.first()
        val categoryIndex = keys.indexOf(category)
        val nextCategory = keys[(categoryIndex + step + keys.size) % keys.size]
        val nextList = categories[nextCategory] ?: return
        if (nextList.isEmpty()) return

        val currentIndex = categories[category]
            ?.indexOfFirst { Channel.normalizeUrl(it.url) == Channel.normalizeUrl(current.url) }
            ?: 0
        switchTo(nextList.getOrNull(currentIndex) ?: nextList.first())
    }

    private fun switchTo(target: Channel) {
        if (Channel.normalizeUrl(target.url) == currentChannel?.let { Channel.normalizeUrl(it.url) }) {
            return
        }
        clearNumberEntry()
        currentChannel = target
        intent?.putExtra(KEY_CHANNEL, target)
        retryAttempts = 0
        resumePositionMs = 0L
        resumePlayWhenReady = true
        updateChannelLabels(target)
        play(target, startPositionMs = 0L, playWhenReady = true)
    }

    private fun updateChannelLabels(channel: Channel) {
        channelName.text = channel.name
        channelNumberView.text = currentChannelNumber().toString()
        categoryName.text = categoryOf(channel) ?: ChannelCategories.of(channel)
        playerView.contentDescription = getString(R.string.player_improve_now_playing, channel.name)
        showStatus(
            getString(
                R.string.player_improve_channel_position,
                currentChannelNumber(),
                numberedChannels.size
            )
        )
    }

    private fun showChannelPicker() {
        if (numberedChannels.isEmpty()) {
            showTransientMessage(getString(R.string.player_improve_no_channels))
            return
        }
        val labels = numberedChannels.mapIndexed { index, channel ->
            getString(R.string.player_improve_channel_picker_label, index + 1, channel.name)
        }.toTypedArray()
        val selected = currentChannelNumber() - 1
        showDialog(
            AlertDialog.Builder(this)
                .setTitle(R.string.player_improve_channels_title)
                .setSingleChoiceItems(labels, selected) { dialog, which ->
                    dialog.dismiss()
                    numberedChannels.getOrNull(which)?.let { switchTo(it) }
                }
                .setNegativeButton(android.R.string.cancel, null)
        )
    }

    private fun appendChannelNumber(digit: Int) {
        if (numberInput.length >= MAX_CHANNEL_NUMBER_DIGITS) return
        numberEntryJob?.cancel()
        numberInput.append(digit)
        numberEntry.text = getString(R.string.player_improve_number_entry, numberInput.toString())
        numberEntry.visibility = View.VISIBLE
        numberEntryJob = activityScope.launch {
            delay(NUMBER_ENTRY_TIMEOUT_MS)
            submitChannelNumber()
        }
    }

    private fun submitChannelNumber() {
        numberEntryJob?.cancel()
        numberEntryJob = null
        val input = numberInput.toString()
        numberInput.clear()
        if (input.isEmpty()) {
            numberEntry.visibility = View.GONE
            return
        }
        val number = input.toIntOrNull()
        val target = number?.takeIf { it > 0 }?.let { numberedChannels.getOrNull(it - 1) }
        if (target == null) {
            showNumberEntryMessage(getString(R.string.player_improve_number_not_found, input))
            return
        }
        numberEntry.visibility = View.GONE
        switchTo(target)
    }

    private fun showNumberEntryMessage(message: String) {
        numberEntry.text = message
        numberEntry.visibility = View.VISIBLE
        numberEntryJob = activityScope.launch {
            delay(NUMBER_ENTRY_MESSAGE_MS)
            numberEntry.visibility = View.GONE
        }
    }

    private fun clearNumberEntry() {
        numberEntryJob?.cancel()
        numberEntryJob = null
        numberInput.clear()
        numberEntry.visibility = View.GONE
    }

    // ------------------------------------------------------------------ playback and retry

    private fun play(channel: Channel, startPositionMs: Long, playWhenReady: Boolean) {
        cancelRetryJobs()
        releasePlayer()
        errorContainer.visibility = View.GONE
        spinner.visibility = View.VISIBLE

        val headers = HashMap<String, String>()
        channel.userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        channel.referrer?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(false)
            .setUserAgent(headers["User-Agent"] ?: DEFAULT_USER_AGENT)
        if (headers.isNotEmpty()) httpFactory.setDefaultRequestProperties(headers)

        val profile = PlaybackSettings.profile(this)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                profile.minBufferMs,
                profile.maxBufferMs,
                profile.bufferForPlaybackMs,
                profile.bufferForRebufferMs
            )
            .build()
        val exo = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setLoadControl(loadControl)
            .build()

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_IDLE -> Unit
                    Player.STATE_BUFFERING -> {
                        retryResetJob?.cancel()
                        spinner.visibility = View.VISIBLE
                    }
                    Player.STATE_READY -> {
                        spinner.visibility = View.GONE
                        errorContainer.visibility = View.GONE
                        scheduleRetryCounterReset()
                    }
                    Player.STATE_ENDED -> {
                        spinner.visibility = View.GONE
                        showError(getString(R.string.stream_ended))
                        scheduleAutomaticRetry(retryFromCurrentPosition = false)
                    }
                }
                updatePlayPauseButton()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) setScreenAwake(true)
                updatePlayPauseButton()
            }

            override fun onPlayerError(error: PlaybackException) {
                retryResetJob?.cancel()
                spinner.visibility = View.GONE
                val reason = error.localizedMessage ?: error.errorCodeName
                showError(getString(R.string.playback_error, reason))
                scheduleAutomaticRetry(retryFromCurrentPosition = true)
                updatePlayPauseButton()
            }
        }

        playbackListener = listener
        player = exo
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .setMaxVideoBitrate(profile.maxVideoBitrate)
            .setMaxAudioBitrate(profile.maxAudioBitrate)
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, PlaybackSettings.audioOnly(this))
            .build()
        exo.addListener(listener)
        playerView.player = exo
        updatePlaybackOptionLabels()
        exo.setMediaItem(MediaItem.fromUri(channel.url), startPositionMs.coerceAtLeast(0L))
        exo.prepare()
        exo.playWhenReady = playWhenReady
        setScreenAwake(playWhenReady)
        updatePlayPauseButton()
    }

    private fun scheduleAutomaticRetry(retryFromCurrentPosition: Boolean) {
        if (isFinishing || isDestroyed) return
        retryJob?.cancel()
        if (retryAttempts >= MAX_AUTOMATIC_RETRIES) {
            showError(getString(R.string.player_improve_retry_exhausted))
            return
        }

        retryAttempts++
        val delayMs = (INITIAL_RETRY_DELAY_MS shl (retryAttempts - 1))
            .coerceAtMost(MAX_RETRY_DELAY_MS)
        val position = if (retryFromCurrentPosition) {
            player?.currentPosition ?: resumePositionMs
        } else {
            0L
        }

        retryJob = activityScope.launch {
            var remainingSeconds = (delayMs + 999L) / 1000L
            while (isActive && remainingSeconds > 0L) {
                showError(getString(R.string.player_improve_retrying, remainingSeconds))
                delay(1000L)
                remainingSeconds--
            }
            if (isActive) {
                val channel = currentChannel ?: return@launch
                play(channel, position, true)
            }
        }
    }

    private fun scheduleRetryCounterReset() {
        retryResetJob?.cancel()
        retryResetJob = activityScope.launch {
            delay(STABLE_PLAYBACK_RESET_MS)
            retryAttempts = 0
        }
    }

    private fun cancelRetryJobs() {
        retryJob?.cancel()
        retryJob = null
        retryResetJob?.cancel()
        retryResetJob = null
    }

    private fun retryNow() {
        val current = currentChannel ?: return
        val position = player?.takeIf { it.playbackState != Player.STATE_ENDED }?.currentPosition
            ?: resumePositionMs
        retryAttempts = 0
        play(current, position, true)
    }

    private fun togglePlayback() {
        val currentPlayer = player
        if (currentPlayer == null || currentPlayer.playbackState == Player.STATE_IDLE ||
            currentPlayer.playbackState == Player.STATE_ENDED ||
            errorContainer.visibility == View.VISIBLE || retryJob != null
        ) {
            retryNow()
            return
        }
        currentPlayer.playWhenReady = !currentPlayer.playWhenReady
        if (!currentPlayer.playWhenReady) {
            retryJob?.cancel()
            retryJob = null
        }
        updatePlayPauseButton()
    }

    private fun updatePlayPauseButton() {
        val currentPlayer = player
        val activelyPlaying = currentPlayer?.playWhenReady == true &&
            currentPlayer.playbackState != Player.STATE_ENDED &&
            currentPlayer.playbackState != Player.STATE_IDLE
        val label = if (activelyPlaying) {
            getString(R.string.player_improve_pause)
        } else {
            getString(R.string.player_improve_play)
        }
        playPauseButton.setText(label)
        playPauseButton.contentDescription = label
    }

    private fun showError(message: String) {
        errorText.text = message
        errorContainer.visibility = View.VISIBLE
    }

    private fun releasePlayer() {
        cancelRetryJobs()
        val currentPlayer = player
        if (currentPlayer != null) {
            if (currentPlayer.playbackState != Player.STATE_ENDED) {
                resumePositionMs = currentPlayer.currentPosition
            }
            resumePlayWhenReady = currentPlayer.playWhenReady
            playerView.player = null
            playbackListener?.let(currentPlayer::removeListener)
            currentPlayer.release()
        } else {
            playerView.player = null
        }
        playbackListener = null
        player = null
        spinner.visibility = View.GONE
        setScreenAwake(false)
    }

    // ------------------------------------------------------------------ Media3 track selection

    private fun showPlaybackProfileDialog() {
        val current = PlaybackSettings.profile(this)
        val profiles = PlaybackProfile.entries
        val labels = profiles.map { getString(it.labelRes) }.toTypedArray()
        showDialog(
            AlertDialog.Builder(this)
                .setTitle(R.string.player_improve_profile_title)
                .setSingleChoiceItems(labels, current.ordinal) { dialog, which ->
                    dialog.dismiss()
                    val selected = profiles[which]
                    if (selected != current) {
                        PlaybackSettings.setProfile(this, selected)
                        restartPlaybackWithPreferences()
                        val applied = getString(R.string.player_improve_profile_applied, getString(selected.labelRes))
                        showTransientMessage("$applied. ${getString(selected.summaryRes)}")
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
        )
    }

    private fun toggleAudioOnly() {
        val enabled = !PlaybackSettings.audioOnly(this)
        PlaybackSettings.setAudioOnly(this, enabled)
        restartPlaybackWithPreferences()
        showTransientMessage(getString(if (enabled) R.string.player_improve_audio_only_enabled else R.string.player_improve_audio_only_disabled))
    }

    private fun restartPlaybackWithPreferences() {
        val currentPlayer = player
        val position = currentPlayer?.takeIf { it.playbackState != Player.STATE_ENDED }?.currentPosition
            ?: resumePositionMs
        val playWhenReady = currentPlayer?.playWhenReady ?: resumePlayWhenReady
        retryAttempts = 0
        currentChannel?.let { play(it, position, playWhenReady) }
    }

    private fun updatePlaybackOptionLabels() {
        val profile = PlaybackSettings.profile(this)
        val audioOnly = PlaybackSettings.audioOnly(this)
        val profileLabel = getString(profile.labelRes)
        profileView.text = profileLabel
        profileButton.contentDescription = getString(R.string.player_improve_profile_applied, profileLabel) +
            ". " + getString(profile.summaryRes) + " " + getString(R.string.player_improve_profile_limit_note)
        audioOnlyButton.contentDescription = getString(
            if (audioOnly) R.string.player_improve_audio_only_on else R.string.player_improve_audio_only_off
        )
        audioOnlyButton.isSelected = audioOnly
        audioOnlyIndicator.visibility = if (audioOnly) View.VISIBLE else View.GONE
        currentChannel?.let {
            playerView.contentDescription = getString(
                if (audioOnly) R.string.player_improve_audio_only_now_playing else R.string.player_improve_now_playing,
                it.name
            )
        }
    }

    private fun showTrackDialog(type: Int) {
        val currentPlayer = player ?: return
        val groups = currentPlayer.currentTracks.groups.filter { it.type == type }
        if (groups.isEmpty()) {
            val message = when (type) {
                C.TRACK_TYPE_VIDEO -> getString(R.string.player_improve_no_video_tracks)
                C.TRACK_TYPE_AUDIO -> getString(R.string.player_improve_no_audio_tracks)
                else -> getString(R.string.player_improve_no_subtitle_tracks)
            }
            showTransientMessage(message)
            return
        }

        val title = when (type) {
            C.TRACK_TYPE_VIDEO -> R.string.player_improve_quality_title
            C.TRACK_TYPE_AUDIO -> R.string.player_improve_audio_title
            else -> R.string.player_improve_subtitle_title
        }
        val labels = mutableListOf<String>()
        val selectedGroups = mutableListOf<Tracks.Group?>()
        val selectedIndices = mutableListOf<Int>()
        var checkedItem = 0

        if (type == C.TRACK_TYPE_TEXT) {
            labels.add(getString(R.string.player_improve_off))
            selectedGroups.add(null)
            selectedIndices.add(-1)
            if (currentPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                checkedItem = 0
            }
            labels.add(getString(R.string.player_improve_auto))
            selectedGroups.add(null)
            selectedIndices.add(-1)
            if (checkedItem != 0 && !hasSelectedTrack(groups)) checkedItem = 1
        } else {
            labels.add(getString(R.string.player_improve_auto))
            selectedGroups.add(null)
            selectedIndices.add(-1)
            if (!hasSelectedTrack(groups)) checkedItem = 0
        }

        groups.forEach { group ->
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val label = when (type) {
                    C.TRACK_TYPE_VIDEO -> videoTrackLabel(group.getTrackFormat(index))
                    C.TRACK_TYPE_AUDIO -> audioTrackLabel(group.getTrackFormat(index))
                    else -> subtitleTrackLabel(group.getTrackFormat(index))
                }
                labels.add(label)
                selectedGroups.add(group)
                selectedIndices.add(index)
                if (group.isTrackSelected(index)) checkedItem = labels.lastIndex
            }
        }

        showDialog(
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels.toTypedArray(), checkedItem) { dialog, which ->
                    dialog.dismiss()
                    applyTrackSelection(type, selectedGroups[which], selectedIndices[which], which)
                }
                .setNegativeButton(android.R.string.cancel, null)
        )
    }

    private fun hasSelectedTrack(groups: List<Tracks.Group>): Boolean =
        groups.any { group -> (0 until group.length).any { group.isTrackSelected(it) } }

    private fun applyTrackSelection(
        type: Int,
        group: Tracks.Group?,
        trackIndex: Int,
        optionIndex: Int
    ) {
        val currentPlayer = player ?: return
        if (group != null && trackIndex >= 0 && (type == C.TRACK_TYPE_VIDEO || type == C.TRACK_TYPE_AUDIO)) {
            val profile = PlaybackSettings.profile(this)
            val limit = if (type == C.TRACK_TYPE_VIDEO) profile.maxVideoBitrate else profile.maxAudioBitrate
            val bitrate = group.getTrackFormat(trackIndex).bitrate
            if (limit != Int.MAX_VALUE && bitrate > limit) {
                showTransientMessage(
                    getString(R.string.player_improve_track_exceeds_profile, getString(profile.labelRes))
                )
                return
            }
        }
        val builder = currentPlayer.trackSelectionParameters.buildUpon()
        val subtitlesOff = type == C.TRACK_TYPE_TEXT && optionIndex == 0
        if (type == C.TRACK_TYPE_TEXT) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitlesOff)
        }
        builder.clearOverridesOfType(type)
        if (group != null && trackIndex >= 0) {
            builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        }
        currentPlayer.trackSelectionParameters = builder.build()
        val label = when {
            subtitlesOff -> getString(R.string.player_improve_off)
            group == null -> getString(R.string.player_improve_auto)
            type == C.TRACK_TYPE_VIDEO -> videoTrackLabel(group.getTrackFormat(trackIndex))
            type == C.TRACK_TYPE_AUDIO -> audioTrackLabel(group.getTrackFormat(trackIndex))
            else -> subtitleTrackLabel(group.getTrackFormat(trackIndex))
        }
        showStatus(getString(R.string.player_improve_track_selected, label))
    }

    private fun videoTrackLabel(format: Format): String {
        val resolution = when {
            format.height > 0 -> "${format.height}p"
            format.width > 0 -> "${format.width}x${format.height}"
            else -> getString(R.string.player_improve_video_track)
        }
        val bitrate = if (format.bitrate > 0) " · ${format.bitrate / 1000} kbps" else ""
        return resolution + bitrate
    }

    private fun audioTrackLabel(format: Format): String {
        val channels = if (format.channelCount > 0) " · ${format.channelCount} ch" else ""
        val bitrate = if (format.bitrate > 0) " · ${format.bitrate / 1000} kbps" else ""
        return languageLabel(format) + channels + bitrate
    }

    private fun subtitleTrackLabel(format: Format): String =
        languageLabel(format) + (format.codecs?.let { " · $it" } ?: "")

    private fun languageLabel(format: Format): String {
        val language = format.language?.takeIf { it.isNotBlank() }
            ?: return getString(R.string.player_improve_unknown_language)
        return runCatching {
            Locale.forLanguageTag(language).getDisplayLanguage(Locale.getDefault())
        }.getOrDefault(language)
    }

    // ------------------------------------------------------------------ sleep timer

    private fun showSleepTimerDialog() {
        val labels = arrayOf(
            getString(R.string.player_improve_sleep_15),
            getString(R.string.player_improve_sleep_30),
            getString(R.string.player_improve_sleep_60),
            getString(R.string.player_improve_sleep_cancel)
        )
        showDialog(
            AlertDialog.Builder(this)
                .setTitle(R.string.player_improve_sleep_title)
                .setItems(labels) { _, which ->
                    when (which) {
                        0 -> startSleepTimer(15)
                        1 -> startSleepTimer(30)
                        2 -> startSleepTimer(60)
                        else -> cancelSleepTimerWithMessage()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
        )
    }

    private fun startSleepTimer(minutes: Int) {
        cancelSleepTimer()
        sleepDeadlineElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        restoreSleepTimer()
        showStatus(resources.getQuantityString(
            R.plurals.player_improve_sleep_started,
            minutes,
            minutes
        ))
    }

    private fun cancelSleepTimerWithMessage() {
        if (sleepDeadlineElapsedMs == 0L) {
            showTransientMessage(getString(R.string.player_improve_sleep_none))
        } else {
            cancelSleepTimer()
            showStatus(getString(R.string.player_improve_sleep_cancelled))
        }
    }

    private fun restoreSleepTimer() {
        sleepCountdownJob?.cancel()
        sleepCountdownJob = null
        if (sleepDeadlineElapsedMs == 0L) return
        sleepCountdownJob = activityScope.launch {
            while (isActive) {
                val remaining = sleepDeadlineElapsedMs - SystemClock.elapsedRealtime()
                if (remaining <= 0L) break
                updateSleepRemaining(remaining)
                delay(remaining.coerceAtMost(1000L))
            }
            if (isActive) onSleepTimerExpired()
        }
        updateSleepRemaining((sleepDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
    }

    private fun updateSleepRemaining(remainingMs: Long) {
        val totalSeconds = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(0)
        val time = if (totalSeconds >= 3600) {
            String.format(
                Locale.US,
                "%d:%02d:%02d",
                totalSeconds / 3600,
                (totalSeconds % 3600) / 60,
                totalSeconds % 60
            )
        } else {
            String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
        }
        val label = getString(R.string.player_improve_sleep_remaining, time)
        sleepRemaining.text = label
        sleepRemaining.visibility = View.VISIBLE
        sleepButton.contentDescription = label
    }

    private fun onSleepTimerExpired() {
        sleepCountdownJob?.cancel()
        sleepCountdownJob = null
        sleepDeadlineElapsedMs = 0L
        resumePlayWhenReady = false
        player?.pause()
        setScreenAwake(false)
        sleepRemaining.setText(R.string.player_improve_sleep_finished)
        sleepRemaining.visibility = View.VISIBLE
        sleepButton.contentDescription = getString(R.string.player_improve_sleep)
        showStatus(getString(R.string.player_improve_sleep_finished))
    }

    private fun cancelSleepTimer() {
        sleepCountdownJob?.cancel()
        sleepCountdownJob = null
        sleepDeadlineElapsedMs = 0L
        sleepRemaining.visibility = View.GONE
        sleepButton.contentDescription = getString(R.string.player_improve_sleep)
    }

    // ------------------------------------------------------------------ controls and key handling

    private fun showControls(focusFirst: Boolean) {
        controlsPanel.visibility = View.VISIBLE
        playerHint.setText(R.string.player_improve_controls_focus_hint)
        if (focusFirst) retryButton.requestFocus()
    }

    private fun hideControls() {
        controlsPanel.visibility = View.GONE
        playerHint.setText(R.string.player_improve_controls_hint)
        playerView.requestFocus()
    }

    private fun toggleControls() {
        if (controlsPanel.visibility == View.VISIBLE) hideControls() else showControls(focusFirst = true)
    }

    private fun hasButtonFocus(): Boolean = currentFocus is Button

    private fun showStatus(message: String) {
        controlStatus.text = message
        controlStatus.visibility = View.VISIBLE
    }

    private fun showTransientMessage(message: String) {
        showStatus(message)
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun showDialog(builder: AlertDialog.Builder): AlertDialog {
        activeDialog?.dismiss()
        val dialog = builder.create()
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }
        dialog.show()
        return dialog
    }

    private fun dismissDialogs() {
        activeDialog?.dismiss()
        activeDialog = null
    }

    private fun setScreenAwake(awake: Boolean) {
        if (awake) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        playerView.keepScreenOn = awake
    }

    override fun onStart() {
        super.onStart()
        val timerExpired = sleepDeadlineElapsedMs in 1..SystemClock.elapsedRealtime()
        currentChannel?.let {
            play(it, resumePositionMs, resumePlayWhenReady && !timerExpired)
        }
        if (timerExpired) onSleepTimerExpired() else restoreSleepTimer()
        if (controlsPanel.visibility != View.VISIBLE && currentFocus == null) {
            playerView.requestFocus()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val currentPlayer = player
        if (currentPlayer != null && currentPlayer.playbackState != Player.STATE_ENDED) {
            resumePositionMs = currentPlayer.currentPosition
        }
        if (currentPlayer != null) resumePlayWhenReady = currentPlayer.playWhenReady
        outState.putParcelable(STATE_CHANNEL, currentChannel)
        outState.putLong(STATE_POSITION, resumePositionMs)
        outState.putBoolean(STATE_PLAY_WHEN_READY, resumePlayWhenReady)
        outState.putLong(STATE_SLEEP_DEADLINE, sleepDeadlineElapsedMs)
        super.onSaveInstanceState(outState)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            appendChannelNumber(keyCode - KeyEvent.KEYCODE_0)
            return true
        }
        if (keyCode in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) {
            appendChannelNumber(keyCode - KeyEvent.KEYCODE_NUMPAD_0)
            return true
        }

        if (event.repeatCount == 0 && (keyCode == KeyEvent.KEYCODE_MENU ||
                keyCode == KeyEvent.KEYCODE_SETTINGS || keyCode == KeyEvent.KEYCODE_INFO)
        ) {
            toggleControls()
            return true
        }
        if (event.repeatCount == 0 && keyCode == KeyEvent.KEYCODE_SEARCH) {
            showChannelPicker()
            return true
        }

        // Let focused buttons own OK and the D-pad so keyboard/TV focus remains predictable.
        if (hasButtonFocus() && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                keyCode == KeyEvent.KEYCODE_ENTER || keyCode in
                KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            return super.onKeyDown(keyCode, event)
        }

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                togglePlayback()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.playWhenReady = false
                retryJob?.cancel()
                retryJob = null
                updatePlayPauseButton()
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                nextChannel(1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                nextChannel(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                nextCategory(1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                nextCategory(-1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> {
                finish()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            numberEntry.visibility == View.VISIBLE -> clearNumberEntry()
            controlsPanel.visibility == View.VISIBLE -> hideControls()
            else -> super.onBackPressed()
        }
    }

    override fun onStop() {
        super.onStop()
        clearNumberEntry()
        dismissDialogs()
        releasePlayer()
    }

    override fun onDestroy() {
        dismissDialogs()
        activityScope.cancel()
        cancelSleepTimer()
        releasePlayer()
        super.onDestroy()
    }

    companion object {
        private const val KEY_CHANNEL = "channel"
        private const val STATE_CHANNEL = "player_channel"
        private const val STATE_POSITION = "player_position"
        private const val STATE_PLAY_WHEN_READY = "player_play_when_ready"
        private const val STATE_SLEEP_DEADLINE = "player_sleep_deadline"
        private const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
        private const val MAX_AUTOMATIC_RETRIES = 4
        private const val INITIAL_RETRY_DELAY_MS = 1000L
        private const val MAX_RETRY_DELAY_MS = 8000L
        private const val STABLE_PLAYBACK_RESET_MS = 10000L
        private const val NUMBER_ENTRY_TIMEOUT_MS = 3000L
        private const val NUMBER_ENTRY_MESSAGE_MS = 2000L
        private const val MAX_CHANNEL_NUMBER_DIGITS = 5

        fun startActivity(context: android.content.Context, channel: Channel) {
            val intent = Intent(context, ChannelPlayerActivity::class.java)
            intent.putExtra(KEY_CHANNEL, channel)
            context.startActivity(intent)
        }
    }
}
