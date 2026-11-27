package com.tvlive.tv

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object PlaylistBackupStore {
    private const val MAX_ENTRY_BYTES = 50L * 1024L * 1024L
    private const val MAX_TOTAL_BYTES = 100L * 1024L * 1024L
    private const val MAX_BACKUPS = 10

    private fun directory(context: Context) = File(context.filesDir, "playlist_backups")

    fun latestBackup(context: Context): File? =
        directory(context).listFiles()
            ?.filter { it.extension.equals("zip", true) }
            ?.sortedByDescending { it.lastModified() }
            ?.firstOrNull()

    @Synchronized
    fun createBackup(context: Context): File {
        val dir = directory(context)
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Could not create backup folder")
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val target = File(dir, "playlists_$stamp.zip")
        val temp = File(dir, ".$stamp.tmp")
        try {
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                PlaylistStore.userPlaylistsDir(context).listFiles()
                    ?.filter { it.extension.equals("m3u8", true) }
                    ?.sortedBy { it.name }
                    ?.forEach { file -> addEntry(zip, "playlists/${file.name}", file.readBytes()) }

                File(context.filesDir, "custom_categories.json").takeIf { it.exists() }
                    ?.let { addEntry(zip, "custom_categories.json", it.readBytes()) }
                File(context.filesDir, "remote_playlists.json").takeIf { it.exists() }
                    ?.let { addEntry(zip, "remote_playlists.json", it.readBytes()) }
                addEntry(zip, "manifest.txt", "TVLive playlist backup\n".toByteArray())
            }
            AtomicFiles.writeBytes(target, temp.readBytes())
        } finally {
            temp.delete()
        }
        trim(context)
        return target
    }

    private fun addEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    @Synchronized
    fun restore(context: Context, backup: File) {
        val entries = HashMap<String, ByteArray>()
        var total = 0L
        ZipFile(backup).use { zip ->
            val enumeration = zip.entries()
            while (enumeration.hasMoreElements()) {
                val entry = enumeration.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                val playlistName = name.removePrefix("playlists/")
                val allowed = name == "custom_categories.json" ||
                    name == "remote_playlists.json" ||
                    (name.startsWith("playlists/") && playlistName.isNotEmpty() &&
                        '/' !in playlistName && '\\' !in playlistName &&
                        playlistName.endsWith(".m3u8", true))
                if (!allowed || name.contains("..") || entries.containsKey(name)) {
                    throw IllegalArgumentException("Invalid backup entry")
                }
                require(entry.size <= MAX_ENTRY_BYTES) { "Backup entry is too large" }
                val bytes = zip.getInputStream(entry).use { readLimited(it, MAX_ENTRY_BYTES) }
                total += bytes.size
                require(total <= MAX_TOTAL_BYTES) { "Backup is too large" }
                entries[name] = bytes
            }
        }

        createBackup(context)
        val playlistDir = PlaylistStore.userPlaylistsDir(context)
        playlistDir.listFiles()?.filter { it.extension.equals("m3u8", true) }?.forEach { it.delete() }
        entries.filterKeys { it.startsWith("playlists/") }.forEach { (name, bytes) ->
            val fileName = name.substringAfterLast('/')
            require(fileName.matches(Regex("^[^/\\\\]+\\.[Mm]3[Uu]8$"))) { "Invalid playlist name" }
            AtomicFiles.writeBytes(File(playlistDir, fileName), bytes)
        }
        restoreOptional(context, "custom_categories.json", entries)
        restoreOptional(context, "remote_playlists.json", entries)
        PlaylistStore.notifyChanged()
        CustomCategoryStore.notifyChanged()
        RemotePlaylistStore.notifyChanged()
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            require(output.size().toLong() + read <= maxBytes) { "Backup entry is too large" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun restoreOptional(context: Context, name: String, entries: Map<String, ByteArray>) {
        val file = File(context.filesDir, name)
        val bytes = entries[name]
        if (bytes == null) {
            file.delete()
        } else {
            AtomicFiles.writeBytes(file, bytes)
        }
    }

    private fun trim(context: Context) {
        directory(context).listFiles()
            ?.filter { it.extension.equals("zip", true) }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(MAX_BACKUPS)
            ?.forEach { it.delete() }
    }
}
