package com.tvlive.tv

import java.io.InputStream

object M3U8Parser {
    private const val MAX_BYTES = 25L * 1024L * 1024L
    private const val MAX_LINES = 200_000
    private const val MAX_CHANNELS = 50_000
    private val ATTRIBUTE_RE = Regex("""([A-Za-z0-9_-]+)\s*=\s*"((?:\\.|[^"\\])*)""")

    private data class PendingInfo(
        val title: String?,
        val tvgId: String?,
        val tvgLogo: String?,
        val groupTitle: String?,
        val userAgent: String? = null,
        val referrer: String? = null
    )

    fun parse(text: String, source: String = ""): List<Channel> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Playlist is too large" }
        return parseLines(text.lineSequence().asSequence(), source)
    }

    fun parseFile(file: java.io.File, source: String = file.nameWithoutExtension): List<Channel> {
        require(file.length() <= MAX_BYTES) { "Playlist is too large" }
        return file.bufferedReader(Charsets.UTF_8).use { parseLines(it.lineSequence(), source) }
    }

    fun parseStream(input: InputStream, source: String = ""): List<Channel> =
        input.bufferedReader(Charsets.UTF_8).use { reader ->
            var byteCount = 0L
            var lineCount = 0
            val lines = sequence {
                while (true) {
                    val line = reader.readLine() ?: break
                    lineCount++
                    byteCount += line.toByteArray(Charsets.UTF_8).size + 1L
                    require(byteCount <= MAX_BYTES) { "Playlist is too large" }
                    require(lineCount <= MAX_LINES) { "Playlist has too many lines" }
                    yield(line)
                }
            }
            parseLines(lines, source)
        }

    private fun parseLines(lines: Sequence<String>, source: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        var pending: PendingInfo? = null
        var lineIndex = 0

        for (raw in lines) {
            lineIndex++
            require(lineIndex <= MAX_LINES) { "Playlist has too many lines" }
            val line = raw.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val separator = titleSeparator(line)
                    val title = if (separator >= 0) {
                        line.substring(separator + 1).trim().ifEmpty { null }
                    } else {
                        null
                    }
                    val attributes = ATTRIBUTE_RE.findAll(line).associate { match ->
                        match.groupValues[1].lowercase() to unescape(match.groupValues[2])
                    }
                    pending = PendingInfo(
                        title = title,
                        tvgId = attributes["tvg-id"]?.takeIf { it.isNotBlank() },
                        tvgLogo = attributes["tvg-logo"]?.takeIf { it.isNotBlank() },
                        groupTitle = attributes["group-title"]?.takeIf { it.isNotBlank() },
                        userAgent = attributes["http-user-agent"]?.takeIf { it.isNotBlank() },
                        referrer = attributes["http-referrer"]?.takeIf { it.isNotBlank() }
                    )
                }

                line.startsWith("#EXTVLCOPT", ignoreCase = true) -> {
                    val current = pending ?: continue
                    val body = line.substringAfter(':', "")
                    val ua = body.takeIf { it.startsWith("http-user-agent=", true) }
                        ?.substringAfter('=')?.trim()?.ifEmpty { null }
                    val ref = body.takeIf { it.startsWith("http-referrer=", true) }
                        ?.substringAfter('=')?.trim()?.ifEmpty { null }
                    if (ua != null || ref != null) {
                        pending = current.copy(
                            userAgent = ua ?: current.userAgent,
                            referrer = ref ?: current.referrer
                        )
                    }
                }

                line.startsWith("#") -> Unit

                else -> {
                    if (line.startsWith("http://", true) || line.startsWith("https://", true)) {
                        val info = pending
                        val name = info?.title?.takeIf { it.isNotBlank() }
                            ?: line.substringAfterLast('/').substringBeforeLast('.')
                        channels.add(
                            Channel(
                                id = lineIndex.toString(),
                                name = name,
                                url = line,
                                groupTitle = info?.groupTitle,
                                tvgId = info?.tvgId,
                                tvgLogo = info?.tvgLogo,
                                source = source,
                                userAgent = info?.userAgent,
                                referrer = info?.referrer
                            )
                        )
                        require(channels.size <= MAX_CHANNELS) { "Playlist has too many channels" }
                    }
                    pending = null
                }
            }
        }
        return channels
    }

    private fun titleSeparator(line: String): Int {
        var quoted = false
        var escaped = false
        for (index in line.indices) {
            val char = line[index]
            when {
                escaped -> escaped = false
                char == '\\' && quoted -> escaped = true
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> return index
            }
        }
        return -1
    }

    private fun unescape(value: String): String = value.replace("\\\"", "\"").replace("\\\\", "\\")
}
