package com.tvlive.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Downloads logos for ALL channels from the internet and saves them into the app's private
 * program storage (filesDir/logos). Shows a live progress bar and a final result.
 */
class LogoDownloadActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var counterText: TextView
    private lateinit var resultText: TextView
    private lateinit var startButton: Button

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var total = 0
    private var downloadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_logo_download)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        statusText = findViewById(R.id.logo_status)
        progressBar = findViewById(R.id.logo_progress)
        counterText = findViewById(R.id.logo_counter)
        resultText = findViewById(R.id.logo_result)
        startButton = findViewById(R.id.logo_start_btn)

        total = PlaylistStore.totalChannelCount(this)
        val cached = LogoSearcher.cachedLogoCount(this)
        counterText.text = getString(R.string.logo_counter, cached, total)
        resultText.text = getString(R.string.logo_result_text, cached, 0)
        progressBar.progress = 0
        startButton.requestFocus()

        startButton.setOnClickListener { startDownload() }
    }

    private fun startDownload() {
        if (downloadJob?.isActive == true) return
        val channels = PlaylistStore.loadAll(this)
            .flatMap { it.channels }
            .distinctBy { Channel.normalizeUrl(it.url) }

        if (channels.isEmpty()) {
            Toast.makeText(this, R.string.no_channels_found, Toast.LENGTH_SHORT).show()
            return
        }

        total = channels.size
        statusText.text = getString(R.string.logo_status_downloading)
        resultText.text = ""
        progressBar.max = total
        progressBar.progress = 0
        counterText.text = getString(R.string.logo_counter, 0, total)
        startButton.isEnabled = false

        downloadJob = scope.launch {
            try {
                val result = LogoSearcher.downloadAllLogos(this@LogoDownloadActivity, channels) { current, all, name, ok ->
                    progressBar.progress = current
                    counterText.text = getString(R.string.logo_counter, current, all)
                    statusText.text = getString(if (ok) R.string.logo_saved_one else R.string.logo_missing_one, name)
                }
                val stored = LogoSearcher.cachedLogoCount(this@LogoDownloadActivity)
                statusText.text = getString(R.string.logo_status_done)
                progressBar.progress = total
                resultText.text = getString(R.string.logo_result_text, stored, result.skipped)
                PlaylistStore.notifyChanged()
                Toast.makeText(
                    this@LogoDownloadActivity,
                    getString(R.string.logo_result_text, stored, result.skipped),
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                startButton.isEnabled = true
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun startActivity(context: android.content.Context) {
            context.startActivity(Intent(context, LogoDownloadActivity::class.java))
        }
    }
}
