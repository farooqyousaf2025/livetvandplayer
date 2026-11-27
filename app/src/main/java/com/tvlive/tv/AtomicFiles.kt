package com.tvlive.tv

import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

object AtomicFiles {
    fun writeText(file: File, text: String) {
        writeBytes(file, text.toByteArray(Charsets.UTF_8))
    }

    fun writeBytes(file: File, bytes: ByteArray) {
        val parent = file.parentFile ?: throw IOException("Missing parent directory")
        if (!parent.exists() && !parent.mkdirs()) throw IOException("Could not create ${parent.name}")
        val temp = File(parent, ".${file.name}.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            Os.rename(temp.absolutePath, file.absolutePath)
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}
