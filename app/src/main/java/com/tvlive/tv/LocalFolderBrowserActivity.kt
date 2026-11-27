package com.tvlive.tv

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocalFolderBrowserActivity : Activity() {
    private data class FolderState(val treeUri: Uri, val documentId: String, val name: String)
    private data class Entry(
        val uri: Uri,
        val documentId: String,
        val name: String,
        val mimeType: String?,
        val size: Long,
        val directory: Boolean
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var pathText: TextView
    private lateinit var list: ListView
    private lateinit var emptyText: TextView
    private lateinit var modeButton: Button
    private lateinit var adapter: BrowserAdapter
    private var playbackMode = LocalPlaybackMode.OFF
    private val stack = ArrayDeque<FolderState>()
    private val selected = LinkedHashMap<String, Entry>()
    private var entries: List<Entry> = emptyList()
    private var loadJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_folder)
        pathText = findViewById(R.id.folder_path)
        list = findViewById(R.id.folder_list)
        emptyText = findViewById(R.id.folder_empty)
        adapter = BrowserAdapter()
        list.adapter = adapter
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE
        list.onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
            val entry = entries.getOrNull(position) ?: return@OnItemClickListener
            if (entry.directory) openFolder(entry) else toggleSelected(entry)
        }

        findViewById<Button>(R.id.folder_up).setOnClickListener { goUp() }
        findViewById<Button>(R.id.folder_change).setOnClickListener { pickFolder() }
        findViewById<Button>(R.id.folder_select_videos).setOnClickListener { selectType(video = true) }
        findViewById<Button>(R.id.folder_select_audio).setOnClickListener { selectType(video = false) }
        findViewById<Button>(R.id.folder_clear).setOnClickListener { selected.clear(); adapter.notifyDataSetChanged() }
        findViewById<Button>(R.id.folder_play_videos).setOnClickListener { playType(video = true) }
        findViewById<Button>(R.id.folder_play_audio).setOnClickListener { playType(video = false) }
        findViewById<Button>(R.id.folder_play_selected).setOnClickListener { playSelected() }
        modeButton = findViewById(R.id.folder_mode)
        modeButton.setOnClickListener {
            playbackMode = LocalPlaybackMode.entries[(playbackMode.ordinal + 1) % LocalPlaybackMode.entries.size]
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_MODE, playbackMode.ordinal).apply()
            updateModeLabel()
        }
        updateModeLabel()

        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        playbackMode = LocalPlaybackMode.entries.getOrNull(prefs.getInt(KEY_MODE, 0)) ?: LocalPlaybackMode.OFF
        updateModeLabel()
        val saved = prefs.getString(KEY_ROOT, null)?.let(Uri::parse)
        if (saved != null) openRoot(saved) else pickFolder()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_FOLDER)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_FOLDER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_ROOT, uri.toString()).apply()
        selected.clear()
        openRoot(uri)
    }

    private fun openRoot(uri: Uri) {
        val documentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return
        stack.clear()
        stack.addLast(FolderState(uri, documentId, getString(R.string.folder_root)))
        loadCurrent()
    }

    private fun openFolder(entry: Entry) {
        val current = stack.lastOrNull() ?: return
        stack.addLast(FolderState(current.treeUri, entry.documentId, entry.name))
        loadCurrent()
    }

    private fun goUp() {
        if (stack.size <= 1) return
        stack.removeLast()
        loadCurrent()
    }

    private fun loadCurrent() {
        val folder = stack.lastOrNull() ?: return
        loadJob?.cancel()
        pathText.text = folder.name
        loadJob = scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { queryChildren(folder.treeUri, folder.documentId) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            val loaded = result.getOrNull()
            if (loaded == null) {
                entries = emptyList()
                adapter.notifyDataSetChanged()
                emptyText.visibility = View.VISIBLE
                list.visibility = View.GONE
                Toast.makeText(this@LocalFolderBrowserActivity, R.string.folder_access_lost, Toast.LENGTH_LONG).show()
                if (result.exceptionOrNull() is SecurityException) pickFolder()
                return@launch
            }
            entries = loaded
            adapter.notifyDataSetChanged()
            emptyText.visibility = if (loaded.isEmpty()) View.VISIBLE else View.GONE
            list.visibility = if (loaded.isEmpty()) View.GONE else View.VISIBLE
            list.post { if (list.adapter?.count != 0) list.requestFocus() }
        }
    }

    private fun queryChildren(treeUri: Uri, parentId: String): List<Entry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        val result = ArrayList<Entry>()
        contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeColumn = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext() && result.size < 10_000) {
                val id = cursor.getString(idColumn) ?: continue
                val name = cursor.getString(nameColumn) ?: continue
                val mime = cursor.getString(mimeColumn)
                val directory = LocalMediaTypes.isDirectory(mime)
                if (!directory && !LocalMediaTypes.isMedia(name, mime)) continue
                result.add(
                    Entry(
                        uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id),
                        documentId = id,
                        name = name,
                        mimeType = mime,
                        size = cursor.getLong(sizeColumn),
                        directory = directory
                    )
                )
            }
        }
        return result.sortedWith(compareByDescending<Entry> { it.directory }.thenBy { it.name.lowercase() })
    }

    private fun toggleSelected(entry: Entry) {
        val key = entry.uri.toString()
        if (selected.containsKey(key)) selected.remove(key) else selected[key] = entry
        adapter.notifyDataSetChanged()
    }

    private fun selectType(video: Boolean) {
        selected.clear()
        entries.filterNot { it.directory }.forEach { entry ->
            val matches = if (video) LocalMediaTypes.isVideo(entry.name, entry.mimeType)
            else LocalMediaTypes.isAudio(entry.name, entry.mimeType)
            if (matches) selected[entry.uri.toString()] = entry
        }
        adapter.notifyDataSetChanged()
    }

    private fun playType(video: Boolean) {
        val queue = entries.filterNot { it.directory }.filter { entry ->
            if (video) LocalMediaTypes.isVideo(entry.name, entry.mimeType)
            else LocalMediaTypes.isAudio(entry.name, entry.mimeType)
        }
        play(queue)
    }

    private fun playSelected() {
        val queue = entries.mapNotNull { selected[it.uri.toString()] }
        play(queue)
    }

    private fun play(queue: List<Entry>) {
        if (queue.isEmpty()) {
            Toast.makeText(this, R.string.folder_nothing_to_play, Toast.LENGTH_SHORT).show()
            return
        }
        LocalFilePlayerActivity.startQueue(
            this,
            queue.map { it.uri },
            queue.map { it.name },
            playbackMode
        )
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

    private inner class BrowserAdapter : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): Any = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@LocalFolderBrowserActivity)
                .inflate(R.layout.item_local_browser_entry, parent, false)
            val entry = entries[position]
            view.findViewById<TextView>(R.id.browser_name).text = entry.name
            view.findViewById<TextView>(R.id.browser_meta).text = if (entry.directory) {
                getString(R.string.folder_directory)
            } else {
                formatSize(entry.size)
            }
            val checkbox = view.findViewById<CheckBox>(R.id.browser_selected)
            checkbox.isChecked = selected.containsKey(entry.uri.toString())
            checkbox.visibility = if (entry.directory) View.GONE else View.VISIBLE
            checkbox.isFocusable = false
            checkbox.isClickable = false
            checkbox.contentDescription = getString(R.string.folder_select_file, entry.name)
            view.contentDescription = entry.name
            list.setItemChecked(position, checkbox.isChecked)
            return view
        }
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) "%.1f GB".format(mb / 1024) else "%.1f MB".format(mb)
    }

    companion object {
        private const val PREFS = "local_folder"
        private const val KEY_ROOT = "root_uri"
        private const val KEY_MODE = "queue_mode"
        private const val REQUEST_FOLDER = 4001

        fun startActivity(context: android.content.Context) {
            context.startActivity(Intent(context, LocalFolderBrowserActivity::class.java))
        }
    }
}
