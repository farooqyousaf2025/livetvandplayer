package com.tvlive.tv

import android.provider.DocumentsContract

object LocalMediaTypes {
    val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "3gp", "ts", "m2ts", "mpg", "mpeg")
    val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus", "wma")
    val MEDIA_EXTENSIONS = VIDEO_EXTENSIONS + AUDIO_EXTENSIONS

    fun isVideo(name: String, mimeType: String?): Boolean =
        mimeType?.startsWith("video/") == true || name.substringAfterLast('.', "").lowercase() in VIDEO_EXTENSIONS

    fun isAudio(name: String, mimeType: String?): Boolean =
        mimeType?.startsWith("audio/") == true || name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

    fun isMedia(name: String, mimeType: String?): Boolean = isVideo(name, mimeType) || isAudio(name, mimeType)

    fun isDirectory(mimeType: String?): Boolean = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
}
