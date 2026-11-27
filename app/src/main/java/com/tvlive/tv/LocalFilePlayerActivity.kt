package com.tvlive.tv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.util.Random

enum class LocalPlaybackMode { OFF, REPEAT_ONE, REPEAT_ALL, SHUFFLE }

class LocalFilePlayerActivity : Activity() {
    private lateinit var playerView: PlayerView
    private lateinit var spinner: ProgressBar
    private lateinit var errorContainer: View
    private lateinit var errorText: TextView
    private lateinit var boostButton: Button
    private lateinit var titleView: TextView
    private lateinit var previousButton: Button
    private lateinit var nextButton: Button
    private lateinit var modeButton: Button

    private var player: ExoPlayer? = null
    private var queueUris: ArrayList<Uri> = arrayListOf()
    private var queueNames: ArrayList<String> = arrayListOf()
    private var currentIndex = 0
    private var playbackMode = LocalPlaybackMode.OFF
    private var boost = false
    private var previousVolume: Int? = null
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_player)

        playerView = findViewById(R.id.local_player_view)
        spinner = findViewById(R.id.local_spinner)
        errorContainer = findViewById(R.id.local_error)
        errorText = findViewById(R.id.local_error_text)
        boostButton = findViewById(R.id.local_boost_button)
        titleView = findViewById(R.id.local_file_title)
        previousButton = findViewById(R.id.local_queue_prev)
        nextButton = findViewById(R.id.local_queue_next)
        modeButton = findViewById(R.id.local_queue_mode)

        queueUris = savedInstanceState?.getParcelableArrayList(STATE_URIS)
            ?: intent.getParcelableArrayListExtra(EXTRA_URIS)
            ?: arrayListOf(intent.data ?: Uri.EMPTY)
        queueNames = savedInstanceState?.getStringArrayList(STATE_NAMES)
            ?: intent.getStringArrayListExtra(EXTRA_NAMES)
            ?: arrayListOf(intent.getStringExtra(EXTRA_NAME) ?: getString(R.string.local_badge))
        currentIndex = savedInstanceState?.getInt(STATE_INDEX, 0) ?: 0
        val requestedMode = savedInstanceState?.getInt(STATE_MODE) ?: intent.getIntExtra(EXTRA_MODE, 0)
        playbackMode = LocalPlaybackMode.entries.getOrNull(requestedMode) ?: LocalPlaybackMode.OFF
        updateModeLabel()
        modeButton.setOnClickListener { cycleMode() }

        boost = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_BOOST, false)
        updateBoostLabel()
        boostButton.setOnClickListener { toggleBoost() }
        previousButton.setOnClickListener { skip(-1) }
        nextButton.setOnClickListener { skip(1) }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        playerView.keepScreenOn = true
        playerView.requestFocus()
        playCurrent()
    }

    override fun onStart() {
        super.onStart()
        if (player == null && queueUris.isNotEmpty()) playCurrent()
    }

    private fun playCurrent() {
        val uri = queueUris.getOrNull(currentIndex) ?: return
        releasePlayer()
        errorContainer.visibility = View.GONE
        spinner.visibility = View.VISIBLE
        val position = if (queueUris.size > 1) "${currentIndex + 1}/${queueUris.size} • " else ""
        titleView.text = position + (queueNames.getOrNull(currentIndex) ?: uri.lastPathSegment ?: getString(R.string.local_badge))
        previousButton.visibility = if (queueUris.size > 1) View.VISIBLE else View.GONE
        nextButton.visibility = if (queueUris.size > 1) View.VISIBLE else View.GONE

        val exo = ExoPlayer.Builder(this).build()
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_IDLE -> Unit
                    Player.STATE_BUFFERING -> spinner.visibility = View.VISIBLE
                    Player.STATE_READY -> {
                        spinner.visibility = View.GONE
                        errorContainer.visibility = View.GONE
                    }
                    Player.STATE_ENDED -> {
                        spinner.visibility = View.GONE
                        handleEnded(exo)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                spinner.visibility = View.GONE
                errorText.text = getString(
                    R.string.playback_error,
                    error.localizedMessage ?: error.errorCodeName
                )
                errorContainer.visibility = View.VISIBLE
            }
        })

        playerView.player = exo
        exo.setMediaItem(MediaItem.fromUri(uri))
        exo.prepare()
        exo.playWhenReady = true
        player = exo
        applyBoost()
    }

    private fun skip(delta: Int) {
        if (queueUris.size < 2) return
        val target = (currentIndex + delta).coerceIn(queueUris.indices)
        if (target == currentIndex) return
        currentIndex = target
        playCurrent()
    }

    private fun handleEnded(player: ExoPlayer) {
        when (playbackMode) {
            LocalPlaybackMode.REPEAT_ONE -> {
                player.seekTo(0)
                player.playWhenReady = true
            }
            LocalPlaybackMode.REPEAT_ALL -> {
                if (queueUris.isEmpty()) return
                currentIndex = (currentIndex + 1) % queueUris.size
                playCurrent()
            }
            LocalPlaybackMode.SHUFFLE -> {
                if (queueUris.isEmpty()) return
                currentIndex = if (queueUris.size == 1) 0 else Random().nextInt(queueUris.size - 1).let {
                    if (it >= currentIndex) it + 1 else it
                }
                playCurrent()
            }
            LocalPlaybackMode.OFF -> if (currentIndex < queueUris.lastIndex) skip(1)
        }
    }

    private fun cycleMode() {
        playbackMode = LocalPlaybackMode.entries[(playbackMode.ordinal + 1) % LocalPlaybackMode.entries.size]
        updateModeLabel()
    }

    private fun updateModeLabel() {
        modeButton.setText(
            when (playbackMode) {
                LocalPlaybackMode.OFF -> R.string.local_repeat_off
                LocalPlaybackMode.REPEAT_ONE -> R.string.local_repeat_once
                LocalPlaybackMode.REPEAT_ALL -> R.string.local_repeat_all
                LocalPlaybackMode.SHUFFLE -> R.string.local_shuffle
            }
        )
    }

    private fun toggleBoost() {
        boost = !boost
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_BOOST, boost).apply()
        applyBoost()
        updateBoostLabel()
        Toast.makeText(
            this,
            if (boost) R.string.local_boost_on else R.string.local_boost_off,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun applyBoost() {
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (boost) {
            if (previousVolume == null) previousVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, maxVolume, 0)
        } else {
            previousVolume?.let { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
            previousVolume = null
        }
    }

    private fun updateBoostLabel() {
        boostButton.text = getString(if (boost) R.string.local_boost_on else R.string.local_boost_off)
    }

    private fun releasePlayer() {
        playerView.player = null
        player?.release()
        player = null
    }

    private fun hasControlFocus(): Boolean = when (currentFocus?.id) {
        R.id.local_boost_button, R.id.local_queue_prev, R.id.local_queue_next, R.id.local_queue_mode -> true
        else -> false
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (hasControlFocus()) return super.onKeyDown(keyCode, event)
                val currentPlayer = player
                if (errorContainer.visibility == View.VISIBLE || currentPlayer == null) {
                    playCurrent()
                } else {
                    currentPlayer.playWhenReady = !currentPlayer.playWhenReady
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (hasControlFocus()) return super.onKeyDown(keyCode, event)
                skip(1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (hasControlFocus()) return super.onKeyDown(keyCode, event)
                skip(-1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.playWhenReady = false
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> finish()
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> {
                if (currentFocus == playerView) {
                    val target = if (nextButton.visibility == View.VISIBLE) nextButton else modeButton
                    target.requestFocus()
                    return true
                }
                return super.onKeyDown(keyCode, event)
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (hasControlFocus()) {
                    playerView.requestFocus()
                    return true
                }
                return super.onKeyDown(keyCode, event)
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelableArrayList(STATE_URIS, queueUris)
        outState.putStringArrayList(STATE_NAMES, queueNames)
        outState.putInt(STATE_INDEX, currentIndex)
        outState.putInt(STATE_MODE, playbackMode.ordinal)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        releasePlayer()
        super.onStop()
    }

    override fun onDestroy() {
        releasePlayer()
        if (boost) previousVolume?.let { audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) }
        super.onDestroy()
    }

    companion object {
        private const val PREFS = "local_player"
        private const val KEY_BOOST = "boost"
        private const val EXTRA_NAME = "extra_name"
        private const val EXTRA_URIS = "extra_queue_uris"
        private const val EXTRA_NAMES = "extra_queue_names"
        private const val EXTRA_MODE = "extra_queue_mode"
        private const val STATE_URIS = "state_queue_uris"
        private const val STATE_NAMES = "state_queue_names"
        private const val STATE_INDEX = "state_queue_index"
        private const val STATE_MODE = "state_queue_mode"

        fun startActivity(context: Context, uri: Uri, name: String? = null) {
            context.startActivity(
                Intent(context, LocalFilePlayerActivity::class.java)
                    .setData(uri)
                    .putExtra(EXTRA_NAME, name)
            )
        }

        fun startQueue(
            context: Context,
            uris: List<Uri>,
            names: List<String>,
            mode: LocalPlaybackMode = LocalPlaybackMode.OFF
        ) {
            context.startActivity(
                Intent(context, LocalFilePlayerActivity::class.java)
                    .putParcelableArrayListExtra(EXTRA_URIS, ArrayList(uris))
                    .putStringArrayListExtra(EXTRA_NAMES, ArrayList(names))
                    .putExtra(EXTRA_MODE, mode.ordinal)
            )
        }
    }
}
