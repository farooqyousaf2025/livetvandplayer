package com.tvlive.tv

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

class LocalFilesActivity : Activity() {
    private lateinit var grid: GridView
    private lateinit var emptyView: TextView
    private lateinit var countView: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var items: List<LocalVideo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_files)

        grid = findViewById(R.id.local_files_grid)
        emptyView = findViewById(R.id.local_empty)
        countView = findViewById(R.id.local_count)
        findViewById<android.widget.Button>(R.id.local_browse_folder).setOnClickListener {
            LocalFolderBrowserActivity.startActivity(this)
        }

        if (hasStoragePermission()) loadFiles() else requestStoragePermission()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun hasStoragePermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestStoragePermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        requestPermissions(arrayOf(permission), REQUEST_STORAGE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_STORAGE) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            loadFiles()
        } else {
            showEmpty(getString(R.string.local_permission_required))
        }
    }

    private fun loadFiles() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { queryFiles() }
            items = loaded
            grid.adapter = LocalFileAdapter(items)
            grid.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            emptyView.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            emptyView.text = getString(R.string.local_no_files)
            countView.text = if (items.isEmpty()) getString(R.string.local_no_files)
            else resources.getQuantityString(R.plurals.local_file_count, items.size, items.size)
            if (items.isNotEmpty()) {
                grid.setSelection(0)
                grid.post { grid.getChildAt(0)?.requestFocus() }
            }
        }
    }

    private fun queryFiles(): List<LocalVideo> {
        val found = mutableListOf<LocalVideo>()
        val seen = HashSet<String>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE
        )
        val volumes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.getExternalVolumeNames(this).distinct()
        } else {
            listOf("external")
        }
        for (volume in (volumes + "external").distinct()) {
            val collection = MediaStore.Video.Media.getContentUri(volume)
            runCatching {
                contentResolver.query(
                    collection,
                    projection,
                    null,
                    null,
                    "${MediaStore.Video.Media.DATE_ADDED} DESC"
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                    val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    while (cursor.moveToNext()) {
                        val uri = ContentUris.withAppendedId(collection, cursor.getLong(idColumn))
                        if (seen.add(uri.toString())) {
                            found.add(
                                LocalVideo(
                                    uri,
                                    cursor.getString(nameColumn) ?: "Video",
                                    cursor.getLong(durationColumn),
                                    cursor.getLong(sizeColumn)
                                )
                            )
                        }
                    }
                }
            }
        }
        getExternalFilesDir(null)?.let { root -> scanAppFiles(root, found, seen, 0) }
        return found.sortedBy { it.name.lowercase() }
    }

    private fun scanAppFiles(dir: File, out: MutableList<LocalVideo>, seen: MutableSet<String>, depth: Int) {
        if (depth > 4) return
        val files = dir.listFiles() ?: return
        for (file in files) {
            if (file.isDirectory) {
                scanAppFiles(file, out, seen, depth + 1)
            } else if (file.isFile && file.extension.lowercase() in LocalMediaTypes.MEDIA_EXTENSIONS + setOf("m3u8", "m3u")) {
                runCatching {
                    val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                    if (seen.add(uri.toString())) out.add(LocalVideo(uri, file.name, 0, file.length()))
                }
            }
        }
    }

    private fun showEmpty(message: String) {
        items = emptyList()
        grid.visibility = View.GONE
        emptyView.visibility = View.VISIBLE
        emptyView.text = message
        countView.text = getString(R.string.local_no_files)
    }

    private data class LocalVideo(
        val uri: Uri,
        val name: String,
        val durationMs: Long,
        val sizeBytes: Long
    )

    private inner class LocalFileAdapter(private val files: List<LocalVideo>) : BaseAdapter() {
        override fun getCount(): Int = files.size
        override fun getItem(position: Int): Any = files[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@LocalFilesActivity)
                .inflate(R.layout.item_local_file, parent, false)
            val item = files[position]
            view.findViewById<TextView>(R.id.file_name).text = item.name.substringBeforeLast('.', item.name)
            view.findViewById<ImageView>(R.id.file_thumb).setImageResource(R.drawable.ic_channel)
            view.findViewById<TextView>(R.id.file_meta).text = buildMeta(item)
            view.contentDescription = item.name
            view.setOnClickListener {
                files.getOrNull(position)?.let { LocalFilePlayerActivity.startActivity(this@LocalFilesActivity, it.uri, it.name) }
            }
            return view
        }

        private fun buildMeta(item: LocalVideo): String {
            val parts = mutableListOf<String>()
            if (item.durationMs > 0) parts.add(formatDuration(item.durationMs))
            if (item.sizeBytes > 0) parts.add(formatSize(item.sizeBytes))
            return parts.joinToString("  •  ")
        }
    }

    private fun formatDuration(ms: Long): String =
        String.format(Locale.getDefault(), "%d:%02d", ms / 60000, ms / 1000 % 60)

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) String.format(Locale.getDefault(), "%.1f GB", mb / 1024)
        else String.format(Locale.getDefault(), "%.1f MB", mb)
    }

    companion object {
        private const val REQUEST_STORAGE = 3001

        fun startActivity(context: android.content.Context) {
            context.startActivity(Intent(context, LocalFilesActivity::class.java))
        }
    }
}
