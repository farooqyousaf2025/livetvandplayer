package com.tvlive.tv

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.leanback.app.BrowseFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsBrowseFragment : BrowseFragment() {
    private data class PendingCleanup(
        val playlists: List<Playlist>,
        val result: RecheckResult,
        val allPlaylists: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val actionRowPresenter = ActionRowPresenter()
    private var playlists = emptyList<Playlist>()
    private var builtVersion = -1
    private var loadJob: Job? = null
    private var validationJob: Job? = null
    private var progressDialog: ProgressDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        context?.let { RemotePlaylistScheduler.schedule(it) }
        setOnItemViewClickedListener(OnItemViewClickedListener { _, item, _, _ -> onItemViewClicked(item) })
        reloadPlaylists()
    }

    override fun onResume() {
        super.onResume()
        if (builtVersion != PlaylistStore.version) reloadPlaylists()
    }

    override fun onDestroy() {
        scope.cancel()
        progressDialog?.dismiss()
        super.onDestroy()
    }

    private fun reloadPlaylists() {
        val context = context ?: return
        loadJob?.cancel()
        loadJob = scope.launch {
            val loaded = withContext(Dispatchers.IO) { PlaylistStore.loadAll(context) }
            playlists = loaded
            builtVersion = PlaylistStore.version
            updateAdapter()
        }
    }

    private fun updateAdapter() {
        val context = context ?: return
        val rowsAdapter = ArrayObjectAdapter(ListRowPresenter())
        val autoLogos = LogoSearcher.autoDownloadEnabled(context)
        val profile = PlaybackSettings.profile(context)
        val audioOnly = PlaybackSettings.audioOnly(context)
        val autoLogoLabel = when {
            profile == PlaybackProfile.DATA_SAVER -> R.string.settings_auto_logos_data_saver
            autoLogos -> R.string.settings_auto_logos
            else -> R.string.settings_auto_logos_off
        }
        val settings = ArrayObjectAdapter(actionRowPresenter).apply {
            add(SettingsActionItem(TYPE_IMPORT, context.getString(R.string.settings_import)))
            add(SettingsActionItem(TYPE_CHECK_ALL, context.getString(R.string.settings_check_all)))
            add(SettingsActionItem(TYPE_DOWNLOAD_LOGOS, context.getString(R.string.logo_download_title)))
            add(SettingsActionItem(TYPE_PLAYBACK_PROFILE, context.getString(R.string.settings_playback_profile_current, context.getString(profile.labelRes))))
            add(SettingsActionItem(TYPE_AUDIO_ONLY, context.getString(if (audioOnly) R.string.settings_audio_only_on else R.string.settings_audio_only_off)))
            add(SettingsActionItem(TYPE_AUTO_LOGOS, context.getString(autoLogoLabel)))
            add(SettingsActionItem(TYPE_REMOTE, context.getString(R.string.settings_remote_playlists)))
            add(SettingsActionItem(TYPE_BACKUP, context.getString(R.string.settings_backup_create)))
            add(SettingsActionItem(TYPE_RESTORE, context.getString(R.string.settings_backup_restore)))
            add(SettingsActionItem(TYPE_EXPORT, context.getString(R.string.settings_backup_export)))
            add(SettingsActionItem(TYPE_MY_CATEGORIES, context.getString(R.string.nav_my_categories)))
            add(SettingsActionItem(TYPE_LOCAL_FILES, context.getString(R.string.local_files)))
            add(SettingsActionItem(TYPE_ABOUT, context.getString(R.string.settings_about)))
            add(SettingsActionItem(TYPE_DISCLAIMER, context.getString(R.string.disclaimer_title)))
            add(SettingsActionItem(TYPE_BACK, context.getString(R.string.settings_back)))
        }
        rowsAdapter.add(ListRow(HeaderItem(context.getString(R.string.settings_title)), settings))

        val playlistsRow = ArrayObjectAdapter(actionRowPresenter).apply {
            playlists.forEach { playlist ->
                val userOwned = PlaylistStore.userPlaylistFile(context, playlist.name).exists()
                val tag = context.getString(
                    if (userOwned) R.string.settings_imported_tag else R.string.settings_builtin_tag
                )
                add(
                    SettingsActionItem(
                        TYPE_PLAYLIST,
                        context.getString(R.string.settings_playlist_row, playlist.name, playlist.size, tag),
                        playlistName = playlist.name,
                        userPlaylist = userOwned
                    )
                )
            }
            if (playlists.isEmpty()) {
                add(SettingsActionItem(TYPE_NONE, context.getString(R.string.settings_no_playlists)))
            }
        }
        rowsAdapter.add(ListRow(HeaderItem(context.getString(R.string.settings_playlists)), playlistsRow))
        setAdapter(rowsAdapter)
    }

    private fun onItemViewClicked(item: Any?) {
        val context = context ?: return
        val action = item as? SettingsActionItem ?: return
        when (action.type) {
            TYPE_IMPORT -> startActivityForResult(pickPlaylistIntent(), REQUEST_IMPORT_PLAYLIST)
            TYPE_CHECK_ALL -> confirmValidation(playlists, allPlaylists = true)
            TYPE_DOWNLOAD_LOGOS -> LogoDownloadActivity.startActivity(context)
            TYPE_PLAYBACK_PROFILE -> showPlaybackProfileDialog()
            TYPE_AUDIO_ONLY -> toggleAudioOnly()
            TYPE_AUTO_LOGOS -> toggleAutoLogos()
            TYPE_REMOTE -> showRemoteManager()
            TYPE_BACKUP -> createBackup()
            TYPE_RESTORE -> confirmRestore()
            TYPE_EXPORT -> exportBackup()
            TYPE_MY_CATEGORIES -> startActivity(Intent(context, CustomCategoriesActivity::class.java))
            TYPE_LOCAL_FILES -> startActivity(Intent(context, LocalFilesActivity::class.java))
            TYPE_ABOUT -> showAbout(context)
            TYPE_DISCLAIMER -> showDisclaimer(context)
            TYPE_BACK -> activity?.finish()
            TYPE_PLAYLIST -> showPlaylistMenu(action.playlistName, action.userPlaylist)
        }
    }

    private fun showAbout(context: android.content.Context) {
        AlertDialog.Builder(context)
            .setTitle(R.string.app_name)
            .setMessage(getString(R.string.about_message))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showDisclaimer(context: android.content.Context) {
        AlertDialog.Builder(context)
            .setTitle(R.string.disclaimer_title)
            .setMessage(R.string.disclaimer_message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showPlaybackProfileDialog() {
        val context = context ?: return
        val current = PlaybackSettings.profile(context)
        val profiles = PlaybackProfile.entries
        val labels = profiles.map { context.getString(it.labelRes) }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle(R.string.settings_playback_profile)
            .setSingleChoiceItems(labels, current.ordinal) { dialog, which ->
                dialog.dismiss()
                val selected = profiles[which]
                if (selected != current) {
                    PlaybackSettings.setProfile(context, selected)
                    updateAdapter()
                    val applied = context.getString(
                        R.string.player_improve_profile_applied,
                        context.getString(selected.labelRes)
                    )
                    Toast.makeText(
                        context,
                        "$applied. ${context.getString(selected.summaryRes)}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun toggleAudioOnly() {
        val context = context ?: return
        val enabled = !PlaybackSettings.audioOnly(context)
        PlaybackSettings.setAudioOnly(context, enabled)
        updateAdapter()
        Toast.makeText(
            context,
            if (enabled) R.string.settings_audio_only_enabled else R.string.settings_audio_only_disabled,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleAutoLogos() {
        val context = context ?: return
        if (PlaybackSettings.profile(context) == PlaybackProfile.DATA_SAVER) {
            Toast.makeText(context, R.string.settings_data_saver_logo_notice, Toast.LENGTH_LONG).show()
            return
        }
        val enabled = !LogoSearcher.autoDownloadEnabled(context)
        LogoSearcher.setAutoDownload(context, enabled)
        Toast.makeText(
            context,
            if (enabled) R.string.settings_auto_logos_enabled else R.string.settings_auto_logos_disabled,
            Toast.LENGTH_SHORT
        ).show()
        updateAdapter()
    }

    private fun pickPlaylistIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(
            Intent.EXTRA_MIME_TYPES,
            arrayOf(
                "audio/x-mpegurl",
                "application/x-mpegurl",
                "application/vnd.apple.mpegurl",
                "text/plain",
                "application/octet-stream"
            )
        )
    }

    private fun queryDisplayName(uri: android.net.Uri): String? {
        val resolver = activity?.contentResolver ?: return null
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } catch (_: Exception) {
            null
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        val context = context ?: return
        if (requestCode != REQUEST_IMPORT_PLAYLIST || resultCode != Activity.RESULT_OK || uri == null) return
        val displayName = queryDisplayName(uri)
        scope.launch {
            val playlist = withContext(Dispatchers.IO) { PlaylistStore.importFile(context, uri, displayName) }
            if (!isAdded) return@launch
            if (playlist != null) {
                Toast.makeText(context, getString(R.string.uploaded_playlist, playlist.name, playlist.size), Toast.LENGTH_LONG).show()
                reloadPlaylists()
            } else {
                Toast.makeText(context, R.string.bad_playlist, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmValidation(selected: List<Playlist>, allPlaylists: Boolean) {
        val context = context ?: return
        if (selected.isEmpty()) {
            Toast.makeText(context, R.string.no_channels_found, Toast.LENGTH_SHORT).show()
            return
        }
        val title = if (allPlaylists) getString(R.string.settings_check_all) else selected.first().name
        val message = if (allPlaylists) {
            getString(R.string.settings_validation_all_message)
        } else {
            getString(R.string.settings_validation_playlist_message, selected.first().name)
        }
        AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.settings_check_start) { _, _ -> runValidation(selected, allPlaylists) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runValidation(selected: List<Playlist>, allPlaylists: Boolean) {
        if (validationJob?.isActive == true) return
        val context = context ?: return
        val channels = selected.flatMap { it.channels }
        if (channels.isEmpty()) return
        val dialog = ProgressDialog(context).apply {
            setTitle(getString(R.string.settings_check_all))
            setMessage(getString(R.string.settings_check_progress, 0, channels.size))
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = channels.size
            progress = 0
            setCancelable(true)
            setOnCancelListener {
                validationJob?.cancel()
                progressDialog = null
            }
            show()
        }
        progressDialog = dialog
        validationJob = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    ChannelValidator.recheck(channels) { checked, total ->
                        if (checked % 5 == 0 || checked == total) {
                            scope.launch {
                                if (dialog.isShowing) {
                                    dialog.progress = checked
                                    dialog.setMessage(getString(R.string.settings_check_progress, checked, total))
                                }
                            }
                        }
                    }
                }
                if (isAdded) showValidationPreview(PendingCleanup(selected, result, allPlaylists))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (isAdded) Toast.makeText(context, R.string.settings_validation_failed, Toast.LENGTH_LONG).show()
            } finally {
                if (dialog.isShowing) dialog.dismiss()
                progressDialog = null
            }
        }
    }

    private fun showValidationPreview(pending: PendingCleanup) {
        val context = context ?: return
        val result = pending.result
        val summary = getString(
            R.string.settings_validation_preview_message,
            result.active,
            result.dead,
            result.unknown,
            result.duplicatesRemoved
        )
        val deadNames = result.deadChannels.take(12).joinToString("\n") { "• ${it.name}" }
        val message = if (deadNames.isEmpty()) summary else "$summary\n\n${getString(R.string.settings_validation_dead_names, deadNames)}"
        AlertDialog.Builder(context)
            .setTitle(R.string.settings_validation_preview_title)
            .setMessage(message)
            .setPositiveButton(R.string.settings_validation_apply) { _, _ -> applyCleanup(pending) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyCleanup(pending: PendingCleanup) {
        val context = context ?: return
        validationJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val keptUrls = pending.result.kept.map { Channel.normalizeUrl(it.url) }.toSet()
                    val cleaned = pending.playlists.map { playlist ->
                        playlist.copy(channels = ChannelValidator.dedupe(playlist.channels.filter { Channel.normalizeUrl(it.url) in keptUrls }))
                    }
                    if (pending.allPlaylists) {
                        PlaylistStore.replaceAllUserPlaylists(context, cleaned)
                    } else {
                        cleaned.firstOrNull()?.let { PlaylistStore.saveOneUserPlaylist(context, it) }
                    }
                }
                if (!isAdded) return@launch
                Toast.makeText(
                    context,
                    getString(
                        R.string.settings_validation_done,
                        pending.result.kept.size,
                        pending.result.dead,
                        pending.result.unknown,
                        pending.result.duplicatesRemoved
                    ),
                    Toast.LENGTH_LONG
                ).show()
                reloadPlaylists()
            } catch (_: Exception) {
                if (isAdded) Toast.makeText(context, R.string.settings_backup_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showPlaylistMenu(name: String?, userOwned: Boolean) {
        val context = context ?: return
        if (name == null) return
        val options = if (userOwned) {
            arrayOf(getString(R.string.settings_playlist_check), getString(R.string.settings_playlist_delete), getString(android.R.string.cancel))
        } else {
            arrayOf(getString(R.string.settings_playlist_check), getString(android.R.string.cancel))
        }
        AlertDialog.Builder(context)
            .setTitle(name)
            .setItems(options) { _, which ->
                when {
                    which == 0 -> confirmValidation(playlists.filter { it.name == name }, allPlaylists = false)
                    userOwned && which == 1 -> confirmDeletePlaylist(name)
                }
            }
            .show()
    }

    private fun confirmDeletePlaylist(name: String) {
        val context = context ?: return
        AlertDialog.Builder(context)
            .setTitle(R.string.settings_playlist_delete)
            .setMessage(getString(R.string.settings_delete_message, name))
            .setPositiveButton(R.string.settings_delete_confirm) { _, _ ->
                scope.launch {
                    val deleted = withContext(Dispatchers.IO) {
                        runCatching {
                            if (PlaylistStore.userPlaylistFile(context, name).exists()) {
                                PlaylistStore.deleteUserPlaylist(context, name)
                            } else {
                                PlaylistStore.saveOneUserPlaylist(context, Playlist(name, emptyList()))
                            }
                        }.isSuccess
                    }
                    if (!isAdded) return@launch
                    Toast.makeText(context, if (deleted) getString(R.string.settings_deleted, name) else getString(R.string.settings_backup_failed), Toast.LENGTH_SHORT).show()
                    if (deleted) reloadPlaylists()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun createBackup() {
        val context = context ?: return
        scope.launch {
            val success = withContext(Dispatchers.IO) { runCatching { PlaylistBackupStore.createBackup(context) }.isSuccess }
            if (isAdded) Toast.makeText(context, if (success) R.string.settings_backup_created else R.string.settings_backup_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmRestore() {
        val context = context ?: return
        scope.launch {
            val backup = withContext(Dispatchers.IO) { PlaylistBackupStore.latestBackup(context) }
            if (!isAdded) return@launch
            if (backup == null) {
                Toast.makeText(context, R.string.settings_backup_missing, Toast.LENGTH_SHORT).show()
                return@launch
            }
            AlertDialog.Builder(context)
                .setTitle(R.string.settings_backup_restore)
                .setMessage(R.string.settings_backup_restore_message)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    scope.launch {
                        val success = withContext(Dispatchers.IO) { runCatching { PlaylistBackupStore.restore(context, backup) }.isSuccess }
                        if (!isAdded) return@launch
                        Toast.makeText(context, if (success) R.string.settings_backup_restored else R.string.settings_backup_failed, Toast.LENGTH_LONG).show()
                        if (success) reloadPlaylists()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun exportBackup() {
        val context = context ?: return
        scope.launch {
            val backup = withContext(Dispatchers.IO) {
                runCatching { PlaylistBackupStore.latestBackup(context) ?: PlaylistBackupStore.createBackup(context) }.getOrNull()
            }
            if (!isAdded) return@launch
            if (backup == null) {
                Toast.makeText(context, R.string.settings_backup_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", backup)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.settings_backup_export)))
        }
    }

    private fun showRemoteManager() {
        val context = context ?: return
        val remotes = RemotePlaylistStore.load(context)
        val labels = mutableListOf(getString(R.string.settings_remote_add))
        remotes.forEach { labels.add(it.name) }
        labels.add(getString(android.R.string.cancel))
        AlertDialog.Builder(context)
            .setTitle(R.string.settings_remote_playlists)
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which == 0 -> showAddRemoteDialog()
                    which <= remotes.size -> showRemoteMenu(remotes[which - 1])
                }
            }
            .show()
    }

    private fun showAddRemoteDialog() {
        val context = context ?: return
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 16)
        }
        val name = EditText(context).apply { hint = getString(R.string.settings_remote_name_hint) }
        val url = EditText(context).apply {
            hint = getString(R.string.settings_remote_url_hint)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val hours = EditText(context).apply {
            hint = getString(R.string.settings_remote_hours_hint)
            setText(getString(R.string.settings_remote_default_hours))
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val automatic = CheckBox(context).apply {
            text = getString(R.string.settings_remote_auto)
            isChecked = true
        }
        layout.addView(name)
        layout.addView(url)
        layout.addView(hours)
        layout.addView(automatic)
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.settings_remote_add)
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val refreshHours = hours.text.toString().toIntOrNull() ?: 24
                val added = RemotePlaylistStore.add(
                    context,
                    name.text.toString(),
                    url.text.toString(),
                    null,
                    null,
                    automatic.isChecked,
                    refreshHours
                )
                if (added == null) {
                    Toast.makeText(context, R.string.settings_remote_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    RemotePlaylistScheduler.schedule(context)
                    dialog.dismiss()
                    Toast.makeText(context, R.string.settings_remote_added, Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun showRemoteMenu(remote: RemotePlaylist) {
        val context = context ?: return
        val options = arrayOf(
            getString(R.string.settings_remote_refresh),
            getString(if (remote.autoRefresh) R.string.settings_remote_auto_on else R.string.settings_remote_auto_off),
            getString(R.string.settings_remote_delete),
            getString(android.R.string.cancel)
        )
        AlertDialog.Builder(context)
            .setTitle(remote.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> refreshRemote(remote)
                    1 -> {
                        RemotePlaylistStore.save(context, RemotePlaylistStore.load(context).map {
                            if (it.id == remote.id) it.copy(autoRefresh = !it.autoRefresh) else it
                        })
                    }
                    2 -> confirmDeleteRemote(remote)
                }
            }
            .show()
    }

    private fun refreshRemote(remote: RemotePlaylist) {
        val context = context ?: return
        scope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching { PlaylistStore.refreshRemotePlaylist(context, remote) }.isSuccess
            }
            if (!isAdded) return@launch
            Toast.makeText(context, if (success) R.string.settings_remote_refreshed else R.string.settings_remote_refresh_failed, Toast.LENGTH_LONG).show()
            if (success) reloadPlaylists()
        }
    }

    private fun confirmDeleteRemote(remote: RemotePlaylist) {
        val context = context ?: return
        AlertDialog.Builder(context)
            .setTitle(remote.name)
            .setMessage(getString(R.string.settings_remote_delete_message, remote.name))
            .setPositiveButton(R.string.settings_delete_confirm) { _, _ ->
                RemotePlaylistStore.delete(context, remote.id)
                Toast.makeText(context, R.string.settings_remote_deleted, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    class SettingsActionItem(
        val type: String,
        override val title: String,
        val playlistName: String? = null,
        val userPlaylist: Boolean = false
    ) : TitledItem

    companion object {
        private const val TYPE_IMPORT = "settings_import"
        private const val TYPE_CHECK_ALL = "settings_check_all"
        private const val TYPE_DOWNLOAD_LOGOS = "settings_download_logos"
        private const val TYPE_PLAYBACK_PROFILE = "settings_playback_profile"
        private const val TYPE_AUDIO_ONLY = "settings_audio_only"
        private const val TYPE_AUTO_LOGOS = "settings_auto_logos"
        private const val TYPE_REMOTE = "settings_remote"
        private const val TYPE_BACKUP = "settings_backup"
        private const val TYPE_RESTORE = "settings_restore"
        private const val TYPE_EXPORT = "settings_export"
        private const val TYPE_MY_CATEGORIES = "settings_my_categories"
        private const val TYPE_LOCAL_FILES = "settings_local_files"
        private const val TYPE_PLAYLIST = "settings_playlist"
        private const val TYPE_ABOUT = "settings_about"
        private const val TYPE_DISCLAIMER = "settings_disclaimer"
        private const val TYPE_BACK = "settings_back"
        private const val TYPE_NONE = "settings_none"
        private const val REQUEST_IMPORT_PLAYLIST = 2001
    }
}
