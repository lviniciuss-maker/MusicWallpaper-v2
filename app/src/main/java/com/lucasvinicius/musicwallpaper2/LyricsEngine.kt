package com.lucasvinicius.musicwallpaper2

import android.media.session.PlaybackState
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class LyricSyllable(
    val startMs: Long,
    val endMs: Long,
    val startChar: Int,
    val endChar: Int
)

internal data class LyricWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val syllables: List<LyricSyllable> = emptyList()
) {
    fun charsSungAt(positionMs: Long): Float {
        if (text.isEmpty()) return 0f
        if (positionMs <= startMs) return 0f
        if (positionMs >= endMs) return text.length.toFloat()
        if (syllables.isEmpty()) {
            val dur = (endMs - startMs).coerceAtLeast(1L)
            val frac = ((positionMs - startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            return frac * text.length.toFloat()
        }
        var sung = 0f
        for (syl in syllables) {
            val sStart = syl.startChar.coerceIn(0, text.length)
            val sEnd = syl.endChar.coerceIn(sStart, text.length)
            if (positionMs >= syl.endMs) {
                sung = max(sung, sEnd.toFloat())
            } else if (positionMs > syl.startMs) {
                val dur = (syl.endMs - syl.startMs).coerceAtLeast(1L)
                val frac = ((positionMs - syl.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val interp = sStart.toFloat() + frac * (sEnd - sStart).toFloat()
                sung = max(sung, interp)
                break
            } else {
                break
            }
        }
        return sung.coerceIn(0f, text.length.toFloat())
    }
}

internal data class LyricBackgroundVocal(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val isWordSynced: Boolean = false,
    val romanizedText: String? = null
)

internal data class LyricLine(
    val timeMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val isWordSynced: Boolean = false,
    val isOppositeVoice: Boolean = false,
    val backgroundVocals: List<LyricBackgroundVocal> = emptyList(),
    val romanizedText: String? = null
)

internal data class CachedLyricsEntry(
    val lines: List<LyricLine>,
    val sourceLabel: String,
    val isWordSynced: Boolean,
    val hasLyrics: Boolean
)

internal data class LyricsFetchCandidate(
    val trackName: String,
    val artistName: String,
    val durationSec: Double,
    val isrc: String?,
    val lyricsUrl: String?,
    val syncedLrc: String?,
    val durationDiffSec: Double
)

internal class LyricPlaybackClock {
    private var anchorPosMs: Long = 0L
    private var anchorRealtimeMs: Long = 0L
    private var playbackSpeed: Float = 1.0f
    private var isPlaying: Boolean = false

    private var displayedMs: Long = 0L
    private var lastSampleRealtimeMs: Long = 0L
    private var hasInitialized: Boolean = false

    fun reset(posMs: Long = 0L) {
        val now = SystemClock.elapsedRealtime()
        anchorPosMs = posMs.coerceAtLeast(0L)
        anchorRealtimeMs = now
        playbackSpeed = 1.0f
        isPlaying = false
        displayedMs = anchorPosMs
        lastSampleRealtimeMs = now
        hasInitialized = false
    }

    fun updateFromPlaybackState(state: PlaybackState?, forceSnap: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        if (state == null) {
            isPlaying = false
            anchorRealtimeMs = now
            return
        }
        val playing = state.state == PlaybackState.STATE_PLAYING
        val speed = if (state.playbackSpeed > 0.05f && state.playbackSpeed <= 4.0f) state.playbackSpeed else 1.0f
        val rawReported = state.position.coerceAtLeast(0L)
        val updateTime = state.lastPositionUpdateTime
        val extrapolatedTarget = if (playing && updateTime > 0L && now >= updateTime) {
            val delta = (now - updateTime).coerceIn(0L, 120_000L)
            rawReported + (delta * speed).toLong()
        } else {
            rawReported
        }.coerceAtLeast(0L)

        if (hasInitialized) {
            sampleDisplayedMs(now)
        }

        anchorPosMs = extrapolatedTarget
        anchorRealtimeMs = now
        playbackSpeed = speed
        isPlaying = playing

        if (!hasInitialized || forceSnap) {
            displayedMs = extrapolatedTarget
            lastSampleRealtimeMs = now
            hasInitialized = true
            return
        }

        val drift = extrapolatedTarget - displayedMs
        if (abs(drift) > 600L || !playing) {
            displayedMs = extrapolatedTarget
            lastSampleRealtimeMs = now
        }
    }

    fun setPaused() {
        val now = SystemClock.elapsedRealtime()
        if (hasInitialized) {
            sampleDisplayedMs(now)
        }
        anchorPosMs = displayedMs
        anchorRealtimeMs = now
        isPlaying = false
    }

    fun getCurrentRawTargetMs(now: Long = SystemClock.elapsedRealtime()): Long {
        if (!hasInitialized) return 0L
        return if (isPlaying) {
            val elapsed = (now - anchorRealtimeMs).coerceAtLeast(0L)
            (anchorPosMs + (elapsed * playbackSpeed).toLong()).coerceAtLeast(0L)
        } else {
            anchorPosMs.coerceAtLeast(0L)
        }
    }

    fun sampleDisplayedMs(now: Long = SystemClock.elapsedRealtime()): Long {
        if (!hasInitialized) return 0L
        val target = getCurrentRawTargetMs(now)
        if (!isPlaying) {
            displayedMs = target
            lastSampleRealtimeMs = now
            return displayedMs
        }
        val dt = (now - lastSampleRealtimeMs).coerceIn(0L, 250L)
        lastSampleRealtimeMs = now
        if (dt <= 0L) return displayedMs

        val drift = target - displayedMs
        if (abs(drift) > 600L) {
            displayedMs = target
            return displayedMs
        }
        val rateMultiplier = when {
            drift > 25L -> 1.25f
            drift < -25L -> 0.50f
            else -> 1.0f
        }
        val step = (dt * playbackSpeed * rateMultiplier).toLong()
        val candidate = displayedMs + step
        displayedMs = when {
            drift > 25L -> min(candidate, target)
            drift < -25L -> max(candidate, target)
            else -> target
        }.coerceAtLeast(0L)
        return displayedMs
    }

    fun getEffectivePositionMs(offsetMs: Int, now: Long = SystemClock.elapsedRealtime()): Long {
        return (sampleDisplayedMs(now) + offsetMs.toLong()).coerceAtLeast(0L)
    }

    fun exportAnchor(): Triple<Long, Long, Float> {
        val now = SystemClock.elapsedRealtime()
        val pos = if (hasInitialized) sampleDisplayedMs(now) else 0L
        return Triple(pos, now, playbackSpeed)
    }

    fun isActivelyPlaying(): Boolean = isPlaying
    fun getPlaybackSpeed(): Float = playbackSpeed
}

internal class LyricsEngine(
    private val artworkCacheDirProvider: () -> File,
    private val diskCacheLock: Any
) {

    private val lyricsCacheLock = Any()
    private val lyricsCache = object : LinkedHashMap<String, CachedLyricsEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedLyricsEntry>?): Boolean {
            return size > 64
        }
    }

    fun clearRam() {
        synchronized(lyricsCacheLock) {
            lyricsCache.clear()
        }
    }

    fun removeFromRam(trackKey: String) {
        synchronized(lyricsCacheLock) {
            lyricsCache.remove(trackKey)
        }
    }

    fun deleteDiskEntryLocked(trackKey: String) {
        try {
            val hash = ArtworkFetcher.hashTrackKey(trackKey)
            File(getLyricsCacheDir(), "l_$hash.json").delete()
        } catch (_: Throwable) {}
    }

    fun getLyricsCacheDir(): File {
        val dir = File(artworkCacheDirProvider(), "lyrics")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getFromRam(trackKey: String): CachedLyricsEntry? {
        synchronized(lyricsCacheLock) {
            return lyricsCache[trackKey]
        }
    }

    fun putInRam(trackKey: String, entry: CachedLyricsEntry) {
        synchronized(lyricsCacheLock) {
            lyricsCache[trackKey] = entry
        }
    }

    fun saveToDisk(
        trackKey: String,
        format: String,
        rawContent: String,
        sourceLabel: String,
        isWordSynced: Boolean
    ) {
        thread {
            synchronized(diskCacheLock) {
                try {
                    val dir = getLyricsCacheDir()
                    val hash = ArtworkFetcher.hashTrackKey(trackKey)
                    val target = File(dir, "l_$hash.json")
                    val root = JSONObject().apply {
                        put("format", format)
                        put("source", sourceLabel)
                        put("wordSynced", isWordSynced)
                        put("content", rawContent)
                        put("ts", System.currentTimeMillis())
                    }
                    target.writeText(root.toString(), Charsets.UTF_8)
                    val files = dir.listFiles()?.toList() ?: return@thread
                    if (files.size > 120) {
                        val oldest = files.sortedBy { it.lastModified() }.take(files.size - 120)
                        for (f in oldest) f.delete()
                    }
                } catch (_: Throwable) {}
            }
        }
    }

    fun loadRawFromDisk(trackKey: String): JSONObject? {
        synchronized(diskCacheLock) {
            return try {
                val file = File(getLyricsCacheDir(), "l_${ArtworkFetcher.hashTrackKey(trackKey)}.json")
                if (!file.exists() || file.length() <= 0L) return null
                file.setLastModified(System.currentTimeMillis())
                JSONObject(file.readText(Charsets.UTF_8))
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun parseTimestampToMs(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        if (s.endsWith("ms", ignoreCase = true)) {
            return s.dropLast(2).trim().toDoubleOrNull()?.toLong()?.coerceAtLeast(0L)
        }
        if (s.endsWith("s", ignoreCase = true) && !s.contains(":")) {
            return s.dropLast(1).trim().toDoubleOrNull()?.let { (it * 1000.0).toLong().coerceAtLeast(0L) }
        }
        val parts = s.split(":")
        return try {
            when (parts.size) {
                1 -> {
                    val sec = parts[0].toDoubleOrNull() ?: return null
                    (sec * 1000.0).toLong().coerceAtLeast(0L)
                }
                2 -> {
                    val min = parts[0].toLongOrNull() ?: return null
                    val sec = parts[1].toDoubleOrNull() ?: return null
                    (min * 60_000L + (sec * 1000.0).toLong()).coerceAtLeast(0L)
                }
                3 -> {
                    val hr = parts[0].toLongOrNull() ?: return null
                    val min = parts[1].toLongOrNull() ?: return null
                    val sec = parts[2].toDoubleOrNull() ?: return null
                    (hr * 3_600_000L + min * 60_000L + (sec * 1000.0).toLong()).coerceAtLeast(0L)
                }
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isInstrumentalPlaceholderText(text: String): Boolean {
        val t = text.trim().lowercase(Locale.ROOT)
        if (t.isEmpty()) return true
        if (t == "♪" || t == "♫" || t == "..." || t == "…") return true
        return t.contains("pure music") ||
                t.contains("纯音乐") ||
                t == "instrumental" ||
                t == "[instrumental]" ||
                t == "(instrumental)"
    }

    private fun getXmlAttrFlexible(el: Element, prefixedName: String, localName: String): String {
        val direct = el.getAttribute(prefixedName)
        if (!direct.isNullOrEmpty()) return direct.trim()
        val plain = el.getAttribute(localName)
        if (!plain.isNullOrEmpty()) return plain.trim()
        val attrs = el.attributes ?: return ""
        for (i in 0 until attrs.length) {
            val node = attrs.item(i) ?: continue
            val n = node.nodeName ?: continue
            if (n.equals(prefixedName, ignoreCase = true) ||
                n.equals(localName, ignoreCase = true) ||
                n.endsWith(":$localName", ignoreCase = true)
            ) {
                return node.nodeValue?.trim() ?: ""
            }
        }
        return ""
    }

    private fun extractVisibleTextFromElement(node: Node, skipBg: Boolean = true): String {
        val sb = StringBuilder()
        fun walk(n: Node) {
            when (n.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> sb.append(n.nodeValue ?: "")
                Node.ELEMENT_NODE -> {
                    val el = n as Element
                    val role = getXmlAttrFlexible(el, "ttm:role", "role").lowercase(Locale.ROOT)
                    if (role == "x-translation" || role == "x-roman" || (skipBg && role == "x-bg")) return
                    val children = el.childNodes
                    for (i in 0 until children.length) {
                        walk(children.item(i))
                    }
                }
            }
        }
        walk(node)
        return sb.toString()
    }

    private fun hasTimedChildSpan(el: Element): Boolean {
        val grandKids = el.childNodes
        for (g in 0 until grandKids.length) {
            val gk = grandKids.item(g) as? Element ?: continue
            val gTag = gk.tagName.substringAfter(":").lowercase(Locale.ROOT)
            if (gTag == "span" && parseTimestampToMs(getXmlAttrFlexible(gk, "begin", "begin")) != null) {
                return true
            }
        }
        return false
    }

    private fun hasExplicitWordSpacing(rootNode: Node, skipBg: Boolean): Boolean {
        var foundExplicit = false

        fun inspect(parent: Node) {
            if (foundExplicit) return
            val children = parent.childNodes
            for (c in 0 until children.length) {
                if (foundExplicit) return
                val child = children.item(c) ?: continue
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                        val rawText = child.nodeValue ?: ""
                        if (rawText.any { it.isWhitespace() } &&
                            !rawText.contains('\n') &&
                            !rawText.contains('\r')
                        ) {
                            foundExplicit = true
                            return
                        }
                    }
                    Node.ELEMENT_NODE -> {
                        val el = child as Element
                        val role = getXmlAttrFlexible(el, "ttm:role", "role").lowercase(Locale.ROOT)
                        if (role == "x-translation" || role == "x-roman") continue
                        if (role == "x-bg" && skipBg) continue
                        val tag = el.tagName.substringAfter(":").lowercase(Locale.ROOT)
                        if (tag == "span") {
                            val sBegin = parseTimestampToMs(getXmlAttrFlexible(el, "begin", "begin"))
                            val sEnd = parseTimestampToMs(getXmlAttrFlexible(el, "end", "end"))
                            if (sBegin != null && sEnd != null && !hasTimedChildSpan(el)) {
                                val spanRaw = extractVisibleTextFromElement(el, skipBg = skipBg)
                                if (spanRaw.isEmpty()) continue
                                if (spanRaw.first().isWhitespace() ||
                                    spanRaw.last().isWhitespace() ||
                                    spanRaw.trim().isEmpty()
                                ) {
                                    foundExplicit = true
                                    return
                                }
                            } else {
                                inspect(el)
                            }
                        } else {
                            inspect(el)
                        }
                    }
                }
            }
        }

        inspect(rootNode)
        return foundExplicit
    }

    private fun isSingleAlphabeticLetterToken(token: String): Boolean {
        if (token.length != 1) return false
        val ch = token[0]
        if (!ch.isLetter()) return false
        val code = ch.code
        // Preserva sistemas de escrita ideográficos/silábicos (CJK, Hiragana, Katakana, Hangul, Bopomofo)
        if (Character.isIdeographic(code)) return false
        if (code in 0x1100..0x11FF || // Hangul Jamo
            code in 0x2E80..0x2FDF || // CJK Radicals
            code in 0x3040..0x309F || // Hiragana
            code in 0x30A0..0x30FF || // Katakana
            code in 0x3100..0x312F || // Bopomofo
            code in 0x3130..0x318F || // Hangul Compatibility Jamo
            code in 0x31A0..0x31BF || // Bopomofo Extended
            code in 0x31F0..0x31FF || // Katakana Phonetic Extensions
            code in 0x3400..0x4DBF || // CJK Extension A
            code in 0x4E00..0x9FFF || // CJK Unified Ideographs
            code in 0xA000..0xA4CF || // Yi
            code in 0xA960..0xA97F || // Hangul Jamo Extended-A
            code in 0xAC00..0xD7AF || // Hangul Syllables
            code in 0xD7B0..0xD7FF || // Hangul Jamo Extended-B
            code in 0xF900..0xFAFF || // CJK Compatibility Ideographs
            code in 0xFF65..0xFF9F    // Halfwidth Katakana
        ) {
            return false
        }
        return true
    }

    private fun isFullwidthLatinLetter(ch: Char): Boolean {
        val code = ch.code
        return code in 0xFF21..0xFF3A || code in 0xFF41..0xFF5A
    }

    private fun hasCorruptedFullwidthLatin(text: String): Boolean {
        if (text.isEmpty()) return false
        var consecutive = 0
        var total = 0
        for (i in text.indices) {
            if (isFullwidthLatinLetter(text[i])) {
                consecutive++
                total++
                if (consecutive >= 6 || total >= 8) return true
            } else {
                consecutive = 0
            }
        }
        return false
    }

    private fun hasCorruptedLyricsText(lines: List<LyricLine>): Boolean {
        val whitespaceRegex = Regex("""\s+""")

        fun isTokenListCorrupted(tokens: List<String>): Boolean {
            if (tokens.size < 10) return false
            var singleAlphaCount = 0
            for (t in tokens) {
                if (isSingleAlphabeticLetterToken(t)) {
                    singleAlphaCount++
                }
            }
            return singleAlphaCount * 10 >= tokens.size * 8
        }

        fun isEntryCorrupted(text: String, wordList: List<LyricWord>): Boolean {
            if (hasCorruptedFullwidthLatin(text)) return true
            if (wordList.isNotEmpty() && isTokenListCorrupted(wordList.map { it.text })) return true
            val trimmed = text.trim()
            if (trimmed.isNotEmpty()) {
                val splitTokens = trimmed.split(whitespaceRegex).filter { it.isNotEmpty() }
                if (isTokenListCorrupted(splitTokens)) return true
            }
            return false
        }

        for (line in lines) {
            if (isEntryCorrupted(line.text, line.words)) return true
            for (bg in line.backgroundVocals) {
                if (isEntryCorrupted(bg.text, bg.words)) return true
            }
        }
        return false
    }

    private fun normalizeResidualFullwidthText(text: String): String {
        var needsNorm = false
        for (i in text.indices) {
            val code = text[i].code
            if (code == 0x3000 || code in 0xFF01..0xFF5E) {
                needsNorm = true
                break
            }
        }
        if (!needsNorm) return text
        val sb = StringBuilder(text.length)
        for (i in text.indices) {
            val ch = text[i]
            val code = ch.code
            when {
                code == 0x3000 -> sb.append(' ')
                code in 0xFF01..0xFF5E -> sb.append((code - 0xFEE0).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun normalizeResidualFullwidthLines(lines: List<LyricLine>): List<LyricLine> {
        if (lines.isEmpty()) return lines
        return lines.map { line ->
            val normText = normalizeResidualFullwidthText(line.text)
            val normWords = if (line.words.isEmpty()) {
                line.words
            } else {
                line.words.map { w ->
                    val nw = normalizeResidualFullwidthText(w.text)
                    if (nw === w.text) w else w.copy(text = nw)
                }
            }
            val normBgs = if (line.backgroundVocals.isEmpty()) {
                line.backgroundVocals
            } else {
                line.backgroundVocals.map { bg ->
                    val nBgText = normalizeResidualFullwidthText(bg.text)
                    val nBgWords = if (bg.words.isEmpty()) {
                        bg.words
                    } else {
                        bg.words.map { w ->
                            val nw = normalizeResidualFullwidthText(w.text)
                            if (nw === w.text) w else w.copy(text = nw)
                        }
                    }
                    bg.copy(text = nBgText, words = nBgWords)
                }
            }
            line.copy(text = normText, words = normWords, backgroundVocals = normBgs)
        }
    }

    private fun extractTimedWordsFromNode(
        rootNode: Node,
        skipBg: Boolean,
        outBgNodes: MutableList<Element>? = null
    ): List<LyricWord> {
        val usesExplicitSpacing = hasExplicitWordSpacing(rootNode, skipBg)
        val words = mutableListOf<LyricWord>()
        var curWordBuf = StringBuilder()
        var curSyls = mutableListOf<LyricSyllable>()
        var curWordStartMs = Long.MAX_VALUE
        var curWordEndMs = 0L
        var sawSpaceSinceLastSpan = false

        fun flushWord() {
            val wText = curWordBuf.toString().trim()
            if (wText.isNotEmpty() && curWordStartMs != Long.MAX_VALUE) {
                val safeEnd = max(curWordEndMs, curWordStartMs + 50L)
                words.add(
                    LyricWord(
                        startMs = curWordStartMs,
                        endMs = safeEnd,
                        text = wText,
                        syllables = curSyls.toList()
                    )
                )
            }
            curWordBuf = StringBuilder()
            curSyls = mutableListOf()
            curWordStartMs = Long.MAX_VALUE
            curWordEndMs = 0L
        }

        fun walk(parent: Node) {
            val children = parent.childNodes
            for (c in 0 until children.length) {
                val child = children.item(c) ?: continue
                when (child.nodeType) {
                    Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                        val rawText = child.nodeValue ?: ""
                        val isPureXmlIndentation = rawText.isBlank() &&
                                (rawText.contains('\n') || rawText.contains('\r'))
                        if (rawText.any { it.isWhitespace() } && !(usesExplicitSpacing && isPureXmlIndentation)) {
                            sawSpaceSinceLastSpan = true
                        }
                    }
                    Node.ELEMENT_NODE -> {
                        val el = child as Element
                        val role = getXmlAttrFlexible(el, "ttm:role", "role").lowercase(Locale.ROOT)
                        if (role == "x-translation" || role == "x-roman") {
                            continue
                        }
                        if (role == "x-bg" && skipBg) {
                            outBgNodes?.add(el)
                            continue
                        }
                        val tag = el.tagName.substringAfter(":").lowercase(Locale.ROOT)
                        if (tag == "span") {
                            val sBegin = parseTimestampToMs(getXmlAttrFlexible(el, "begin", "begin"))
                            val sEnd = parseTimestampToMs(getXmlAttrFlexible(el, "end", "end"))
                            // Se for um span pai que contém sub-spans com timing (ex.: x-bg wrapper), desce nos filhos
                            if (sBegin != null && sEnd != null && !hasTimedChildSpan(el)) {
                                val spanRaw = extractVisibleTextFromElement(el, skipBg = skipBg)
                                if (spanRaw.isEmpty()) continue
                                val startsWithWs = spanRaw.first().isWhitespace()
                                val endsWithWs = spanRaw.last().isWhitespace()
                                val cleanPiece = spanRaw.trim()
                                if (cleanPiece.isEmpty()) {
                                    sawSpaceSinceLastSpan = true
                                    continue
                                }
                                if (sawSpaceSinceLastSpan || startsWithWs) {
                                    flushWord()
                                    sawSpaceSinceLastSpan = false
                                }
                                val startChar = curWordBuf.length
                                curWordBuf.append(cleanPiece)
                                val endChar = curWordBuf.length
                                val safeEnd = max(sEnd, sBegin + 30L)
                                curWordStartMs = min(curWordStartMs, sBegin)
                                curWordEndMs = max(curWordEndMs, safeEnd)
                                curSyls.add(LyricSyllable(sBegin, safeEnd, startChar, endChar))
                                if (endsWithWs) {
                                    sawSpaceSinceLastSpan = true
                                }
                            } else {
                                walk(el)
                            }
                        } else {
                            walk(el)
                        }
                    }
                }
            }
        }

        walk(rootNode)
        flushWord()
        return words
    }

    private fun extractInlineRomanizedText(node: Node): String? {
        val sb = StringBuilder()
        fun walk(n: Node, insideRoman: Boolean) {
            when (n.nodeType) {
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                    if (insideRoman) sb.append(n.nodeValue ?: "")
                }
                Node.ELEMENT_NODE -> {
                    val el = n as Element
                    val role = getXmlAttrFlexible(el, "ttm:role", "role").lowercase(Locale.ROOT)
                    if (role == "x-translation") return
                    val nowRoman = insideRoman || role == "x-roman"
                    val children = el.childNodes
                    for (i in 0 until children.length) {
                        walk(children.item(i), nowRoman)
                    }
                }
            }
        }
        walk(node, false)
        return sb.toString().replace(Regex("""\s+"""), " ").trim().takeIf { it.isNotEmpty() }
    }

    private fun parseBackgroundVocalElement(
        bgEl: Element,
        fallbackStartMs: Long,
        fallbackEndMs: Long
    ): LyricBackgroundVocal? {
        val bgBegin = parseTimestampToMs(getXmlAttrFlexible(bgEl, "begin", "begin"))
        val bgEnd = parseTimestampToMs(getXmlAttrFlexible(bgEl, "end", "end"))
        val bgRoman = extractInlineRomanizedText(bgEl)
        val bgWords = extractTimedWordsFromNode(bgEl, skipBg = false, outBgNodes = null)
        if (bgWords.isNotEmpty()) {
            val joined = bgWords.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
            if (isInstrumentalPlaceholderText(joined)) return null
            val start = bgBegin ?: bgWords.first().startMs
            val end = max(bgEnd ?: bgWords.last().endMs, bgWords.last().endMs)
            return LyricBackgroundVocal(
                startMs = start,
                endMs = max(end, start + 100L),
                text = joined,
                words = bgWords,
                isWordSynced = true,
                romanizedText = bgRoman
            )
        }
        val plain = extractVisibleTextFromElement(bgEl, skipBg = false).replace(Regex("""\s+"""), " ").trim()
        if (isInstrumentalPlaceholderText(plain)) return null
        val start = bgBegin ?: fallbackStartMs
        val end = max(bgEnd ?: fallbackEndMs, start + 150L)
        return LyricBackgroundVocal(
            startMs = start,
            endMs = end,
            text = plain,
            words = emptyList(),
            isWordSynced = false,
            romanizedText = bgRoman
        )
    }

    fun parseTtmlLyrics(ttml: String): List<LyricLine> {
        val trimmed = ttml.trim()
        if (!trimmed.contains("<")) return emptyList()
        val doc = try {
            val dbf = DocumentBuilderFactory.newInstance()
            dbf.isNamespaceAware = false
            runCatching { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            runCatching { dbf.isXIncludeAware = false }
            runCatching { dbf.isExpandEntityReferences = false }
            dbf.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
        } catch (_: Throwable) {
            return emptyList()
        }

        // Detecta agente principal (v1 ou primeiro agente listado) e transliterações nativas do TTML
        var primaryAgentId: String? = null
        val nativeTranslitByKey = HashMap<String, String>()
        val allElements = doc.getElementsByTagName("*")
        for (i in 0 until allElements.length) {
            val el = allElements.item(i) as? Element ?: continue
            val tag = el.tagName.substringAfter(":").lowercase(Locale.ROOT)
            if (tag == "agent") {
                val id = getXmlAttrFlexible(el, "xml:id", "id")
                if (id.isNotEmpty()) {
                    if (primaryAgentId == null) primaryAgentId = id
                    if (id.equals("v1", ignoreCase = true)) {
                        primaryAgentId = id
                    }
                }
            } else if (tag == "transliteration") {
                val kids = el.childNodes
                for (k in 0 until kids.length) {
                    val childEl = kids.item(k) as? Element ?: continue
                    val cTag = childEl.tagName.substringAfter(":").lowercase(Locale.ROOT)
                    if (cTag == "text") {
                        val refKey = getXmlAttrFlexible(childEl, "for", "for")
                        val txt = extractVisibleTextFromElement(childEl, skipBg = true)
                            .replace(Regex("""\s+"""), " ")
                            .trim()
                        if (refKey.isNotEmpty() && txt.isNotEmpty() && !nativeTranslitByKey.containsKey(refKey)) {
                            nativeTranslitByKey[refKey] = txt
                        }
                    }
                }
            }
        }

        val parsed = mutableListOf<LyricLine>()
        val standaloneBgVocals = mutableListOf<LyricBackgroundVocal>()
        val standaloneRomanByBegin = HashMap<Long, String>()
        val pNodes = doc.getElementsByTagName("p")

        for (i in 0 until pNodes.length) {
            val pEl = pNodes.item(i) as? Element ?: continue
            val pRole = getXmlAttrFlexible(pEl, "ttm:role", "role").lowercase(Locale.ROOT)
            if (pRole == "x-translation") continue

            val pBegin = parseTimestampToMs(getXmlAttrFlexible(pEl, "begin", "begin"))
            val pEnd = parseTimestampToMs(getXmlAttrFlexible(pEl, "end", "end"))

            if (pRole == "x-roman") {
                val romTxt = pEl.textContent?.replace(Regex("""\s+"""), " ")?.trim().orEmpty()
                if (romTxt.isNotEmpty()) {
                    val keyAttr = getXmlAttrFlexible(pEl, "itunes:key", "key")
                        .ifEmpty { getXmlAttrFlexible(pEl, "for", "for") }
                    if (keyAttr.isNotEmpty() && !nativeTranslitByKey.containsKey(keyAttr)) {
                        nativeTranslitByKey[keyAttr] = romTxt
                    }
                    if (pBegin != null && !standaloneRomanByBegin.containsKey(pBegin)) {
                        standaloneRomanByBegin[pBegin] = romTxt
                    }
                }
                continue
            }

            if (pRole == "x-bg") {
                val bg = parseBackgroundVocalElement(
                    bgEl = pEl,
                    fallbackStartMs = pBegin ?: 0L,
                    fallbackEndMs = pEnd ?: ((pBegin ?: 0L) + 2500L)
                )
                if (bg != null) standaloneBgVocals.add(bg)
                continue
            }

            val agent = getXmlAttrFlexible(pEl, "ttm:agent", "agent")
            if (agent.isNotEmpty() && primaryAgentId == null) {
                primaryAgentId = agent
            }
            val isOpposite = agent.isNotEmpty() &&
                    primaryAgentId != null &&
                    !agent.equals(primaryAgentId, ignoreCase = true)

            val pKey = getXmlAttrFlexible(pEl, "itunes:key", "key")
                .ifEmpty { getXmlAttrFlexible(pEl, "xml:id", "id") }
            val inlineRoman = extractInlineRomanizedText(pEl)
            val keyedRoman = if (pKey.isNotEmpty()) nativeTranslitByKey[pKey] else null

            val inlineBgElements = mutableListOf<Element>()
            val words = extractTimedWordsFromNode(pEl, skipBg = true, outBgNodes = inlineBgElements)

            val defaultStart = pBegin ?: words.firstOrNull()?.startMs ?: 0L
            val defaultEnd = pEnd ?: words.lastOrNull()?.endMs ?: (defaultStart + 4000L)
            val inlineBgs = inlineBgElements.mapNotNull { bgEl ->
                parseBackgroundVocalElement(bgEl, defaultStart, defaultEnd)
            }

            if (words.isNotEmpty()) {
                val joinedText = words.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
                if (isInstrumentalPlaceholderText(joinedText)) continue
                val lineStart = pBegin ?: words.first().startMs
                val maxBgEnd = inlineBgs.maxOfOrNull { it.endMs } ?: 0L
                val lineEnd = max(max(pEnd ?: words.last().endMs, words.last().endMs), maxBgEnd)
                val lineRoman = inlineRoman ?: keyedRoman
                parsed.add(
                    LyricLine(
                        timeMs = lineStart,
                        endMs = max(lineEnd, lineStart + 100L),
                        text = joinedText,
                        words = words,
                        isWordSynced = true,
                        isOppositeVoice = isOpposite,
                        backgroundVocals = inlineBgs,
                        romanizedText = lineRoman
                    )
                )
            } else if (pBegin != null) {
                val plainText = extractVisibleTextFromElement(pEl, skipBg = true).replace(Regex("""\s+"""), " ").trim()
                if (isInstrumentalPlaceholderText(plainText)) continue
                val maxBgEnd = inlineBgs.maxOfOrNull { it.endMs } ?: 0L
                val lineEnd = max(pEnd ?: (pBegin + 5000L), maxBgEnd)
                val lineRoman = inlineRoman ?: keyedRoman
                parsed.add(
                    LyricLine(
                        timeMs = pBegin,
                        endMs = max(lineEnd, pBegin + 100L),
                        text = plainText,
                        words = emptyList(),
                        isWordSynced = false,
                        isOppositeVoice = isOpposite,
                        backgroundVocals = inlineBgs,
                        romanizedText = lineRoman
                    )
                )
            }
        }

        if (parsed.isEmpty()) return emptyList()
        parsed.sortBy { it.timeMs }

        // Vincula <p ttm:role="x-bg"> avulsos à linha principal sobreposta ou imediatamente anterior
        if (standaloneBgVocals.isNotEmpty()) {
            for (bg in standaloneBgVocals) {
                var targetIdx = -1
                for (idx in parsed.indices) {
                    val line = parsed[idx]
                    if (bg.startMs >= line.timeMs - 200L && bg.startMs <= line.endMs + 400L) {
                        targetIdx = idx
                    } else if (line.timeMs <= bg.startMs) {
                        targetIdx = idx
                    }
                }
                if (targetIdx in parsed.indices) {
                    val parent = parsed[targetIdx]
                    val mergedBgs = parent.backgroundVocals + bg
                    parsed[targetIdx] = parent.copy(
                        endMs = max(parent.endMs, bg.endMs),
                        backgroundVocals = mergedBgs
                    )
                }
            }
        }

        val finalized = ArrayList<LyricLine>(parsed.size)
        for (idx in parsed.indices) {
            val cur = parsed[idx]
            val nextStart = if (idx + 1 < parsed.size) parsed[idx + 1].timeMs else cur.timeMs + 5000L
            // Preserva o endMs real das linhas sobrepostas no TTML (sem cortar antes da hora)
            val safeEnd = if (cur.endMs > cur.timeMs) cur.endMs else max(nextStart, cur.timeMs + 500L)
            val matchedRoman = cur.romanizedText ?: standaloneRomanByBegin[cur.timeMs]
            finalized.add(cur.copy(endMs = safeEnd, romanizedText = matchedRoman))
        }
        return finalized
    }

    private fun parseLrcTimestampToken(minStr: String, secStr: String, fracStr: String): Long? {
        val min = minStr.toLongOrNull() ?: return null
        val sec = secStr.toLongOrNull() ?: return null
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (min * 60_000L + sec * 1000L + ms).coerceAtLeast(0L)
    }

    fun parseLrcLyrics(lrc: String): List<LyricLine> {
        if (lrc.isBlank()) return emptyList()
        val lineTsRegex = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
        val wordTsRegex = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
        val voicePrefixRegex = Regex("""^\s*(v\d+)\s*:\s*""", RegexOption.IGNORE_CASE)

        val rawEntries = mutableListOf<LyricLine>()

        for (rawLine in lrc.lineSequence()) {
            val tsMatches = lineTsRegex.findAll(rawLine).toList()
            if (tsMatches.isEmpty()) continue
            val lastTsEnd = tsMatches.last().range.last + 1
            var content = if (lastTsEnd <= rawLine.length) rawLine.substring(lastTsEnd).trim() else ""
            if (content.isEmpty()) continue

            var isOpposite = false
            val voiceMatch = voicePrefixRegex.find(content)
            if (voiceMatch != null) {
                val vTag = voiceMatch.groupValues[1].lowercase(Locale.ROOT)
                if (vTag != "v1") isOpposite = true
                content = content.substring(voiceMatch.range.last + 1).trim()
            }
            if (content.isEmpty()) continue

            val wordMatches = wordTsRegex.findAll(content).toList()
            if (wordMatches.isNotEmpty()) {
                val parsedWords = mutableListOf<LyricWord>()
                for (wi in wordMatches.indices) {
                    val m = wordMatches[wi]
                    val wStart = parseLrcTimestampToken(m.groupValues[1], m.groupValues[2], m.groupValues[3]) ?: continue
                    val textStart = m.range.last + 1
                    val textEnd = if (wi + 1 < wordMatches.size) wordMatches[wi + 1].range.first else content.length
                    val wText = content.substring(textStart, textEnd).trim()
                    val wEnd = if (wi + 1 < wordMatches.size) {
                        val nm = wordMatches[wi + 1]
                        parseLrcTimestampToken(nm.groupValues[1], nm.groupValues[2], nm.groupValues[3]) ?: (wStart + 400L)
                    } else {
                        wStart + 500L
                    }
                    if (wText.isNotEmpty()) {
                        parsedWords.add(
                            LyricWord(
                                startMs = wStart,
                                endMs = max(wEnd, wStart + 40L),
                                text = wText
                            )
                        )
                    }
                }
                val joined = parsedWords.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
                if (isInstrumentalPlaceholderText(joined)) continue
                for (tm in tsMatches) {
                    val tMs = parseLrcTimestampToken(tm.groupValues[1], tm.groupValues[2], tm.groupValues[3]) ?: continue
                    rawEntries.add(
                        LyricLine(
                            timeMs = tMs,
                            endMs = if (parsedWords.isNotEmpty()) max(parsedWords.last().endMs, tMs + 100L) else tMs + 5000L,
                            text = joined,
                            words = parsedWords,
                            isWordSynced = parsedWords.isNotEmpty(),
                            isOppositeVoice = isOpposite
                        )
                    )
                }
            } else {
                val clean = content.replace(Regex("""\s+"""), " ").trim()
                if (isInstrumentalPlaceholderText(clean)) continue
                for (tm in tsMatches) {
                    val tMs = parseLrcTimestampToken(tm.groupValues[1], tm.groupValues[2], tm.groupValues[3]) ?: continue
                    rawEntries.add(
                        LyricLine(
                            timeMs = tMs,
                            endMs = tMs + 5000L,
                            text = clean,
                            words = emptyList(),
                            isWordSynced = false,
                            isOppositeVoice = isOpposite
                        )
                    )
                }
            }
        }

        if (rawEntries.isEmpty()) return emptyList()
        rawEntries.sortBy { it.timeMs }
        val finalized = ArrayList<LyricLine>(rawEntries.size)
        for (idx in rawEntries.indices) {
            val cur = rawEntries[idx]
            val nextStart = if (idx + 1 < rawEntries.size) rawEntries[idx + 1].timeMs else cur.timeMs + 5000L
            val endMs = if (cur.isWordSynced && cur.words.isNotEmpty()) {
                max(cur.endMs, cur.words.last().endMs)
            } else {
                max(nextStart, cur.timeMs + 400L)
            }
            finalized.add(cur.copy(endMs = endMs))
        }
        return finalized
    }

    // --- Limpeza e Validação Estrita de Candidatos de Letras ---

    private fun cleanTitleForLyrics(title: String): String {
        val original = title.trim()
        if (original.isEmpty()) return ""
        val cleaned = original
            .replace(Regex("""\s*\|.*$"""), "")
            .replace(
                Regex(
                    """\s*[(\[]\s*(?:feat\.?|ft\.?|with)\b[^)\]]*[)\]]""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    """\s*[(\[]\s*(?:official\s+(?:music\s+)?video|official\s+audio|official\s+lyrics?(?:\s+video)?|official\s+visualizer|visualizer|lyrical|lyrics|audio|4k\s+video|full\s+song)\s*[)\]]""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    """\b(?:official\s+(?:music\s+)?video|official\s+audio|official\s+visualizer|4k\s+video|full\s+song)\b""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.ifEmpty { original }
    }

    private fun cleanTitleFlexible(title: String): String {
        val base = cleanTitleForLyrics(title)
        if (base.isEmpty()) return ""
        val stripped = base
            .replace(
                Regex(
                    """\s*[(\[]\s*(?:deluxe|super\s+deluxe|expanded|special|anniversary|collector'?s?|bonus\s+track|explicit|clean|single\s+version|album\s+version|radio\s+edit|original\s+mix|remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|mono|stereo|from\s+[^)\]]+)[^)\]]*[)\]]""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    """\s*-\s*(?:remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|single\s+version|album\s+version|radio\s+edit|bonus\s+track|deluxe(?:\s+edition)?|from\s+.+)$""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\s+"""), " ")
            .trim()
        return stripped.ifEmpty { base }
    }

    private fun cleanArtistForLyrics(artist: String): String {
        return artist
            .replace(Regex("""\s*-\s*Topic$""", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    fun parseKpoeLyrics(rawJson: String): List<LyricLine> {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return emptyList()
        return try {
            val root = JSONObject(trimmed)
            val arr = root.optJSONArray("lyrics") ?: return emptyList()
            val parsed = mutableListOf<LyricLine>()
            val standaloneBgs = mutableListOf<LyricBackgroundVocal>()
            var primarySinger: String? = null

            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val startMs = item.optLong("time", -1L)
                if (startMs < 0L) continue
                val durMs = item.optLong("duration", 0L).coerceAtLeast(0L)
                val endMs = if (durMs > 0L) startMs + durMs else startMs + 4000L
                val rawText = item.optString("text", "").replace(Regex("""\s+"""), " ").trim()
                val kpoeRoman = item.optString("romanized", "")
                    .ifEmpty { item.optString("transliteration", "") }
                    .ifEmpty { item.optString("roman", "") }
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .takeIf { it.isNotEmpty() }
                val element = item.optJSONObject("element")
                val isBgLine = element?.optBoolean("isBackground", false) == true
                val singer = element?.optString("singer", "")?.trim().orEmpty()
                if (!isBgLine && singer.isNotEmpty() && primarySinger == null) {
                    primarySinger = singer
                }
                val isOpposite = singer.isNotEmpty() &&
                        primarySinger != null &&
                        !singer.equals(primarySinger, ignoreCase = true)

                val sylArr = item.optJSONArray("syllabus")
                val words = mutableListOf<LyricWord>()
                val bgWords = mutableListOf<LyricWord>()

                if (sylArr != null && sylArr.length() > 0) {
                    fun buildWordsFromSyllabus(filterBg: Boolean): List<LyricWord> {
                        val out = mutableListOf<LyricWord>()
                        var curBuf = StringBuilder()
                        var curSyls = mutableListOf<LyricSyllable>()
                        var wStart = Long.MAX_VALUE
                        var wEnd = 0L
                        var sawSpace = false

                        fun flush() {
                            val wt = curBuf.toString().trim()
                            if (wt.isNotEmpty() && wStart != Long.MAX_VALUE) {
                                out.add(
                                    LyricWord(
                                        startMs = wStart,
                                        endMs = max(wEnd, wStart + 40L),
                                        text = wt,
                                        syllables = curSyls.toList()
                                    )
                                )
                            }
                            curBuf = StringBuilder()
                            curSyls = mutableListOf()
                            wStart = Long.MAX_VALUE
                            wEnd = 0L
                        }

                        for (sIdx in 0 until sylArr.length()) {
                            val sObj = sylArr.optJSONObject(sIdx) ?: continue
                            val sIsBg = sObj.optBoolean("isBackground", false)
                            if (sIsBg != filterBg) continue
                            val sTime = sObj.optLong("time", -1L)
                            if (sTime < 0L) continue
                            val sDur = sObj.optLong("duration", 0L).coerceAtLeast(30L)
                            val sRaw = sObj.optString("text", "")
                            if (sRaw.isEmpty()) continue
                            val startsWs = sRaw.first().isWhitespace()
                            val endsWs = sRaw.last().isWhitespace()
                            val piece = sRaw.trim()
                            if (piece.isEmpty()) {
                                sawSpace = true
                                continue
                            }
                            if (sawSpace || startsWs) {
                                flush()
                                sawSpace = false
                            }
                            val sc = curBuf.length
                            curBuf.append(piece)
                            val ec = curBuf.length
                            val se = sTime + sDur
                            wStart = min(wStart, sTime)
                            wEnd = max(wEnd, se)
                            curSyls.add(LyricSyllable(sTime, se, sc, ec))
                            if (endsWs) sawSpace = true
                        }
                        flush()
                        return out
                    }

                    words.addAll(buildWordsFromSyllabus(filterBg = false))
                    bgWords.addAll(buildWordsFromSyllabus(filterBg = true))
                }

                if (isBgLine) {
                    val chosenWords = if (bgWords.isNotEmpty()) bgWords else words
                    val bgText = if (chosenWords.isNotEmpty()) {
                        chosenWords.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
                    } else {
                        rawText
                    }
                    if (!isInstrumentalPlaceholderText(bgText)) {
                        val bStart = chosenWords.firstOrNull()?.startMs ?: startMs
                        val bEnd = max(endMs, chosenWords.lastOrNull()?.endMs ?: endMs)
                        standaloneBgs.add(
                            LyricBackgroundVocal(
                                startMs = bStart,
                                endMs = max(bEnd, bStart + 100L),
                                text = bgText,
                                words = chosenWords,
                                isWordSynced = chosenWords.isNotEmpty(),
                                romanizedText = kpoeRoman
                            )
                        )
                    }
                    continue
                }

                val inlineBgs = mutableListOf<LyricBackgroundVocal>()
                if (bgWords.isNotEmpty()) {
                    val bgText = bgWords.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
                    if (!isInstrumentalPlaceholderText(bgText)) {
                        inlineBgs.add(
                            LyricBackgroundVocal(
                                startMs = bgWords.first().startMs,
                                endMs = max(bgWords.last().endMs, bgWords.first().startMs + 100L),
                                text = bgText,
                                words = bgWords,
                                isWordSynced = true
                            )
                        )
                    }
                }

                val mainText = if (words.isNotEmpty()) {
                    words.joinToString(" ") { it.text }.replace(Regex("""\s+"""), " ").trim()
                } else {
                    rawText
                }
                if (isInstrumentalPlaceholderText(mainText)) continue

                val lineStart = if (words.isNotEmpty()) min(startMs, words.first().startMs) else startMs
                val maxBgEnd = inlineBgs.maxOfOrNull { it.endMs } ?: 0L
                val lineEnd = max(max(endMs, words.lastOrNull()?.endMs ?: endMs), maxBgEnd)
                parsed.add(
                    LyricLine(
                        timeMs = lineStart,
                        endMs = max(lineEnd, lineStart + 100L),
                        text = mainText,
                        words = words,
                        isWordSynced = words.isNotEmpty(),
                        isOppositeVoice = isOpposite,
                        backgroundVocals = inlineBgs,
                        romanizedText = kpoeRoman
                    )
                )
            }

            if (parsed.isEmpty()) return emptyList()
            parsed.sortBy { it.timeMs }
            if (standaloneBgs.isNotEmpty()) {
                for (bg in standaloneBgs) {
                    var targetIdx = -1
                    for (idx in parsed.indices) {
                        val line = parsed[idx]
                        if (bg.startMs >= line.timeMs - 200L && bg.startMs <= line.endMs + 400L) {
                            targetIdx = idx
                        } else if (line.timeMs <= bg.startMs) {
                            targetIdx = idx
                        }
                    }
                    if (targetIdx in parsed.indices) {
                        val parent = parsed[targetIdx]
                        parsed[targetIdx] = parent.copy(
                            endMs = max(parent.endMs, bg.endMs),
                            backgroundVocals = parent.backgroundVocals + bg
                        )
                    }
                }
            }
            parsed
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun extractLyricsVersionMarkers(text: String): Set<String> {
        val lower = ArtworkFetcher.stripLatinDiacritics(text).lowercase(Locale.ROOT)
        val found = mutableSetOf<String>()
        if (Regex("""\blive\b""").containsMatchIn(lower)) found.add("live")
        if (lower.contains("remix")) found.add("remix")
        if (lower.contains("acoustic")) found.add("acoustic")
        if (lower.contains("sped up") || lower.contains("spedup")) found.add("spedup")
        if (lower.contains("slowed")) found.add("slowed")
        return found
    }

    private fun extractArtistTokensForLyrics(rawArtist: String): Set<String> {
        return cleanArtistForLyrics(rawArtist)
            .split(Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bwith\b|/|\bx\b)\s*""", RegexOption.IGNORE_CASE))
            .map { ArtworkFetcher.normalizeFull(it) }
            .filter { it.length >= 2 }
            .toSet()
    }

    private fun isLyricsCandidateValid(
        expectedCleanTitle: String,
        expectedArtistTokens: Set<String>,
        expectedVersionMarkers: Set<String>,
        expectedDurationSec: Double,
        candTitle: String,
        candArtist: String,
        candDurationSec: Double,
        maxDurationDiffSec: Double = 3.0
    ): Double? {
        if (candTitle.isBlank()) return null
        val expBase = ArtworkFetcher.normalizeBase(cleanTitleFlexible(expectedCleanTitle))
        val candBase = ArtworkFetcher.normalizeBase(cleanTitleFlexible(candTitle))
        if (expBase.isEmpty() || candBase.isEmpty() || expBase != candBase) return null

        val candMarkers = extractLyricsVersionMarkers(candTitle)
        if (candMarkers != expectedVersionMarkers) return null

        if (expectedArtistTokens.isNotEmpty()) {
            val candTokens = extractArtistTokensForLyrics(candArtist)
            val candNormFull = ArtworkFetcher.normalizeFull(candArtist)
            val sharesArtist = candTokens.any { ct ->
                expectedArtistTokens.any { et -> ct == et || ct.contains(et) || et.contains(ct) }
            } || expectedArtistTokens.any { et -> candNormFull.contains(et) }
            if (!sharesArtist) return null
        }

        return if (expectedDurationSec > 1.0 && candDurationSec > 1.0) {
            val diff = abs(expectedDurationSec - candDurationSec)
            if (diff > maxDurationDiffSec) return null
            diff
        } else {
            0.0
        }
    }

    private fun extractValidIsrc(raw: String?): String? {
        val clean = raw?.trim()?.uppercase(Locale.US) ?: return null
        return if (Regex("""^[A-Z]{2}[A-Z0-9]{3}\d{7}$""").matches(clean)) clean else null
    }

    private fun lyricsHttpGet(
        urlString: String,
        timeoutMs: Int,
        net: ArtworkNetworkPolicy,
        userAgent: String = "MusicWallpaper-Android"
    ): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = net.getNetworkTimeoutMs(timeoutMs)
                readTimeout = net.getNetworkTimeoutMs(timeoutMs)
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json,application/xml,text/xml,text/plain,*/*")
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {}
        }
    }

    private fun parseDurationSecondsFlexible(obj: JSONObject): Double {
        val d1 = obj.optDouble("duration", Double.NaN)
        if (!d1.isNaN() && d1 > 0.0) return if (d1 > 3600.0) d1 / 1000.0 else d1
        val d2 = obj.optDouble("durationSec", Double.NaN)
        if (!d2.isNaN() && d2 > 0.0) return d2
        val d3 = obj.optDouble("durationMs", Double.NaN)
        if (!d3.isNaN() && d3 > 0.0) return d3 / 1000.0
        val d4 = obj.optDouble("length", Double.NaN)
        if (!d4.isNaN() && d4 > 0.0) return if (d4 > 3600.0) d4 / 1000.0 else d4
        return 0.0
    }

    private fun unwrapLyricsPayload(rawBody: String): Pair<String, String>? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("<")) return Pair("ttml", trimmed)
        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val ttmlKeys = listOf("ttml", "syncedTtml", "lyricsTtml")
                for (k in ttmlKeys) {
                    val v = obj.optString(k, "").trim()
                    if (v.contains("<")) return Pair("ttml", v)
                }
                val genericKeys = listOf("lyrics", "syncedLyrics", "lrc", "data")
                for (k in genericKeys) {
                    val rawVal = obj.opt(k)
                    if (rawVal is String) {
                        val s = rawVal.trim()
                        if (s.contains("<tt") || s.contains("<p ")) return Pair("ttml", s)
                        if (s.contains("[")) return Pair("lrc", s)
                    } else if (rawVal is JSONObject) {
                        val nested = unwrapLyricsPayload(rawVal.toString())
                        if (nested != null) return nested
                    }
                }
            } catch (_: Throwable) {}
        }
        if (trimmed.contains("[")) return Pair("lrc", trimmed)
        return null
    }

    // --- Cascata de 5 Fontes Públicas Sem Login ---

    fun fetchLyricsAsync(
        trackKey: String,
        artist: String,
        album: String,
        title: String,
        durationMs: Long,
        net: ArtworkNetworkPolicy,
        isStillCurrent: () -> Boolean,
        onResult: (CachedLyricsEntry) -> Unit
    ) {
        thread {
            try {
                // 0. Verifica cache leve em disco primeiro
                val diskJson = loadRawFromDisk(trackKey)
                if (diskJson != null) {
                    val fmt = diskJson.optString("format", "none")
                    val src = diskJson.optString("source", "")
                    val rawContent = diskJson.optString("content", "")
                    val lines = when (fmt) {
                        "ttml" -> parseTtmlLyrics(rawContent)
                        "kpoe" -> parseKpoeLyrics(rawContent)
                        "lrc" -> parseLrcLyrics(rawContent)
                        else -> emptyList()
                    }
                    if (lines.isNotEmpty() && hasCorruptedLyricsText(lines)) {
                        synchronized(diskCacheLock) {
                            deleteDiskEntryLocked(trackKey)
                        }
                        if (net.isDeviceOffline()) {
                            return@thread
                        }
                    } else {
                        val normalizedLines = normalizeResidualFullwidthLines(lines)
                        val wordSynced = normalizedLines.any { it.isWordSynced }
                        val entry = CachedLyricsEntry(
                            lines = normalizedLines,
                            sourceLabel = src,
                            isWordSynced = wordSynced,
                            hasLyrics = normalizedLines.isNotEmpty()
                        )
                        putInRam(trackKey, entry)
                        onResult(entry)
                        return@thread
                    }
                }

                val cleanTitle = cleanTitleForLyrics(title)
                val flexibleTitle = cleanTitleFlexible(title)
                val cleanArtist = cleanArtistForLyrics(artist)
                val primaryArtist = cleanArtist.split(",", "&", "feat.", "ft.", "/").firstOrNull()?.trim() ?: cleanArtist
                val cleanAlbum = ArtworkFetcher.cleanMediaNoise(album)
                val durationSec = if (durationMs > 0L) durationMs / 1000.0 else 0.0
                val durationSecInt = if (durationMs > 0L) (durationMs / 1000L) else 0L

                if (cleanTitle.isBlank() || primaryArtist.isBlank()) return@thread

                val expectedArtistTokens = extractArtistTokensForLyrics(cleanArtist)
                val expectedVersionMarkers = extractLyricsVersionMarkers(cleanTitle)

                var discoveredIsrc: String? = null
                val attemptedUrls = mutableSetOf<String>()

                fun deliverResult(
                    lines: List<LyricLine>,
                    sourceLabel: String,
                    format: String,
                    rawContent: String
                ) {
                    val normalizedLines = normalizeResidualFullwidthLines(lines)
                    val wordSynced = normalizedLines.any { it.isWordSynced }
                    val entry = CachedLyricsEntry(
                        lines = normalizedLines,
                        sourceLabel = sourceLabel,
                        isWordSynced = wordSynced,
                        hasLyrics = normalizedLines.isNotEmpty()
                    )
                    putInRam(trackKey, entry)
                    saveToDisk(trackKey, format, rawContent, sourceLabel, wordSynced)
                    onResult(entry)
                }

                fun queryBiniLyrics(qTitle: String, qAlbum: String, includeDur: Boolean, maxDiffSec: Double): Boolean {
                    if (net.isDeviceOffline() || !isStillCurrent()) return false
                    val biniUrl = buildString {
                        append("https://lyrics-api.binimum.org/?track=")
                        append(URLEncoder.encode(qTitle, "UTF-8"))
                        append("&artist=")
                        append(URLEncoder.encode(primaryArtist, "UTF-8"))
                        if (qAlbum.isNotEmpty()) {
                            append("&album=")
                            append(URLEncoder.encode(qAlbum, "UTF-8"))
                        }
                        if (includeDur && durationSecInt > 0L) {
                            append("&duration=")
                            append(durationSecInt)
                        }
                    }
                    if (biniUrl in attemptedUrls) return false
                    attemptedUrls.add(biniUrl)
                    val biniBody = lyricsHttpGet(biniUrl, 3500, net) ?: return false
                    if (biniBody.isBlank()) return false

                    val candidates = mutableListOf<LyricsFetchCandidate>()
                    val trimmed = biniBody.trim()
                    try {
                        val arr: JSONArray? = when {
                            trimmed.startsWith("[") -> JSONArray(trimmed)
                            trimmed.startsWith("{") -> {
                                val obj = JSONObject(trimmed)
                                obj.optJSONArray("results")
                                    ?: obj.optJSONArray("data")
                                    ?: obj.optJSONArray("tracks")
                                    ?: JSONArray().put(obj)
                            }
                            else -> null
                        }
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val item = arr.optJSONObject(i) ?: continue
                                val cTitle = item.optString("trackName", "")
                                    .ifEmpty { item.optString("name", "") }
                                    .ifEmpty { item.optString("title", "") }
                                    .ifEmpty { item.optString("track", "") }
                                val cArtist = item.optString("artistName", "")
                                    .ifEmpty { item.optString("artist", "") }
                                val cDur = parseDurationSecondsFlexible(item)
                                val cIsrc = extractValidIsrc(item.optString("isrc", ""))
                                val cUrl = item.optString("lyricsUrl", "")
                                    .ifEmpty { item.optString("ttmlUrl", "") }
                                    .ifEmpty { item.optString("url", "") }
                                    .trim()
                                    .takeIf { it.startsWith("http", ignoreCase = true) }
                                val cInline = item.optString("ttml", "")
                                    .ifEmpty { item.optString("syncedLyrics", "") }
                                    .ifEmpty { item.optString("lyrics", "") }
                                    .trim()
                                    .takeIf { it.isNotEmpty() }

                                val diff = isLyricsCandidateValid(
                                    expectedCleanTitle = qTitle,
                                    expectedArtistTokens = expectedArtistTokens,
                                    expectedVersionMarkers = expectedVersionMarkers,
                                    expectedDurationSec = durationSec,
                                    candTitle = cTitle,
                                    candArtist = cArtist,
                                    candDurationSec = cDur,
                                    maxDurationDiffSec = maxDiffSec
                                ) ?: continue

                                candidates.add(
                                    LyricsFetchCandidate(
                                        trackName = cTitle,
                                        artistName = cArtist,
                                        durationSec = cDur,
                                        isrc = cIsrc,
                                        lyricsUrl = cUrl,
                                        syncedLrc = cInline,
                                        durationDiffSec = diff
                                    )
                                )
                            }
                        }
                    } catch (_: Throwable) {}

                    candidates.sortBy { it.durationDiffSec }
                    for (cand in candidates) {
                        if (discoveredIsrc == null && cand.isrc != null) {
                            discoveredIsrc = cand.isrc
                        }
                        if (!cand.syncedLrc.isNullOrEmpty()) {
                            val unwrapped = unwrapLyricsPayload(cand.syncedLrc)
                            if (unwrapped != null) {
                                val lines = if (unwrapped.first == "ttml") parseTtmlLyrics(unwrapped.second) else parseLrcLyrics(unwrapped.second)
                                if (lines.isNotEmpty() && !hasCorruptedLyricsText(lines)) {
                                    deliverResult(lines, "BiniLyrics", unwrapped.first, unwrapped.second)
                                    return true
                                }
                            }
                        }
                        if (!cand.lyricsUrl.isNullOrEmpty() && cand.lyricsUrl !in attemptedUrls && !net.isDeviceOffline()) {
                            attemptedUrls.add(cand.lyricsUrl)
                            val fetched = lyricsHttpGet(cand.lyricsUrl, 3500, net)
                            if (!fetched.isNullOrBlank()) {
                                val unwrapped = unwrapLyricsPayload(fetched)
                                if (unwrapped != null) {
                                    val lines = if (unwrapped.first == "ttml") parseTtmlLyrics(unwrapped.second) else parseLrcLyrics(unwrapped.second)
                                    if (lines.isNotEmpty() && !hasCorruptedLyricsText(lines)) {
                                        deliverResult(lines, "BiniLyrics", unwrapped.first, unwrapped.second)
                                        return true
                                    }
                                }
                            }
                        }
                    }
                    return false
                }

                fun queryLrcRedSearch(qTitle: String, maxDiffSec: Double): Boolean {
                    if (net.isDeviceOffline() || !isStillCurrent()) return false
                    val q = URLEncoder.encode("$qTitle $primaryArtist", "UTF-8")
                    val searchUrl = "https://lrc.red/search.json?q=$q"
                    if (searchUrl in attemptedUrls) return false
                    attemptedUrls.add(searchUrl)
                    val searchBody = lyricsHttpGet(searchUrl, 3500, net) ?: return false
                    if (searchBody.isBlank()) return false

                    val candidates = mutableListOf<LyricsFetchCandidate>()
                    try {
                        val trimmed = searchBody.trim()
                        val arr: JSONArray? = when {
                            trimmed.startsWith("[") -> JSONArray(trimmed)
                            trimmed.startsWith("{") -> {
                                val obj = JSONObject(trimmed)
                                obj.optJSONArray("results") ?: obj.optJSONArray("data") ?: obj.optJSONArray("hits")
                            }
                            else -> null
                        }
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val item = arr.optJSONObject(i) ?: continue
                                val cTitle = item.optString("title", "")
                                    .ifEmpty { item.optString("name", "") }
                                    .ifEmpty { item.optString("trackName", "") }
                                val cArtist = item.optString("artist", "")
                                    .ifEmpty { item.optString("artistName", "") }
                                val cDur = parseDurationSecondsFlexible(item)
                                val cIsrc = extractValidIsrc(item.optString("isrc", "")) ?: continue
                                val diff = isLyricsCandidateValid(
                                    expectedCleanTitle = qTitle,
                                    expectedArtistTokens = expectedArtistTokens,
                                    expectedVersionMarkers = expectedVersionMarkers,
                                    expectedDurationSec = durationSec,
                                    candTitle = cTitle,
                                    candArtist = cArtist,
                                    candDurationSec = cDur,
                                    maxDurationDiffSec = maxDiffSec
                                ) ?: continue
                                candidates.add(
                                    LyricsFetchCandidate(
                                        trackName = cTitle,
                                        artistName = cArtist,
                                        durationSec = cDur,
                                        isrc = cIsrc,
                                        lyricsUrl = "https://lrc.red/s/$cIsrc.ttml",
                                        syncedLrc = null,
                                        durationDiffSec = diff
                                    )
                                )
                            }
                        }
                    } catch (_: Throwable) {}

                    candidates.sortBy { it.durationDiffSec }
                    for (cand in candidates) {
                        val u = cand.lyricsUrl ?: continue
                        if (u in attemptedUrls || net.isDeviceOffline()) continue
                        attemptedUrls.add(u)
                        val ttmlBody = lyricsHttpGet(u, 3500, net)
                        if (!ttmlBody.isNullOrBlank()) {
                            val lines = parseTtmlLyrics(ttmlBody)
                            if (lines.isNotEmpty() && !hasCorruptedLyricsText(lines)) {
                                deliverResult(lines, "lrc.red", "ttml", ttmlBody)
                                return true
                            }
                        }
                    }
                    return false
                }

                fun queryBetterLyrics(qTitle: String, qAlbum: String, includeDur: Boolean): Boolean {
                    if (net.isDeviceOffline() || !isStillCurrent()) return false
                    val betterUrl = buildString {
                        append("https://lyrics-api.boidu.dev/getLyrics?s=")
                        append(URLEncoder.encode(qTitle, "UTF-8"))
                        append("&a=")
                        append(URLEncoder.encode(primaryArtist, "UTF-8"))
                        if (includeDur && durationSecInt > 0L) {
                            append("&d=")
                            append(durationSecInt)
                        }
                        if (qAlbum.isNotEmpty()) {
                            append("&al=")
                            append(URLEncoder.encode(qAlbum, "UTF-8"))
                        }
                    }
                    if (betterUrl in attemptedUrls) return false
                    attemptedUrls.add(betterUrl)
                    val betterBody = lyricsHttpGet(betterUrl, 3800, net) ?: return false
                    if (betterBody.isBlank()) return false
                    val unwrapped = unwrapLyricsPayload(betterBody) ?: return false
                    val lines = if (unwrapped.first == "ttml") parseTtmlLyrics(unwrapped.second) else parseLrcLyrics(unwrapped.second)
                    if (lines.isNotEmpty() && !hasCorruptedLyricsText(lines)) {
                        deliverResult(lines, "BetterLyrics", unwrapped.first, unwrapped.second)
                        return true
                    }
                    return false
                }

                fun queryLyricsPlusKpoe(qTitle: String, qAlbum: String): Boolean {
                    if (net.isDeviceOffline() || !isStillCurrent()) return false
                    val hosts = listOf(
                        "https://lyricsplus.atomix.one/v2/lyrics/get",
                        "https://lyricsplus.prjktla.workers.dev/v2/lyrics/get"
                    )
                    for (host in hosts) {
                        if (net.isDeviceOffline() || !isStillCurrent()) return false
                        val kpoeUrl = buildString {
                            append(host)
                            append("?title=")
                            append(URLEncoder.encode(qTitle, "UTF-8"))
                            append("&artist=")
                            append(URLEncoder.encode(primaryArtist, "UTF-8"))
                            if (qAlbum.isNotEmpty()) {
                                append("&album=")
                                append(URLEncoder.encode(qAlbum, "UTF-8"))
                            }
                            if (durationSecInt > 0L) {
                                append("&duration=")
                                append(durationSecInt)
                            }
                            append("&source=apple,lyricsplus,musixmatch")
                        }
                        if (kpoeUrl in attemptedUrls) continue
                        attemptedUrls.add(kpoeUrl)
                        val body = lyricsHttpGet(kpoeUrl, 3000, net) ?: continue
                        if (body.isBlank()) continue
                        try {
                            val obj = JSONObject(body.trim())
                            val meta = obj.optJSONObject("metadata")
                            if (meta != null) {
                                val rTitle = meta.optString("title", "")
                                val rArtist = meta.optString("artist", "")
                                val rDur = parseDurationSecondsFlexible(meta)
                                if (rTitle.isNotBlank() && rArtist.isNotBlank()) {
                                    val valid = isLyricsCandidateValid(
                                        expectedCleanTitle = qTitle,
                                        expectedArtistTokens = expectedArtistTokens,
                                        expectedVersionMarkers = expectedVersionMarkers,
                                        expectedDurationSec = durationSec,
                                        candTitle = rTitle,
                                        candArtist = rArtist,
                                        candDurationSec = rDur,
                                        maxDurationDiffSec = 4.5
                                    )
                                    if (valid == null) continue
                                }
                            }
                            val lines = parseKpoeLyrics(body)
                            if (lines.isNotEmpty() && !hasCorruptedLyricsText(lines)) {
                                deliverResult(lines, "LyricsPlus", "kpoe", body)
                                return true
                            }
                        } catch (_: Throwable) {}
                    }
                    return false
                }

                // Fonte 1: BiniLyrics — Passagem 1 (estrita) + Passagem 2 (flexível sem álbum)
                if (queryBiniLyrics(cleanTitle, cleanAlbum, includeDur = true, maxDiffSec = 3.0)) return@thread
                if (flexibleTitle != cleanTitle || cleanAlbum.isNotEmpty()) {
                    if (queryBiniLyrics(flexibleTitle, "", includeDur = false, maxDiffSec = 4.5)) return@thread
                }

                // Fonte 2: lrc.red — ISRC direto + Passagem 1 (estrita) + Passagem 2 (flexível)
                if (!net.isDeviceOffline() && isStillCurrent() && discoveredIsrc != null) {
                    val directUrl = "https://lrc.red/s/$discoveredIsrc.ttml"
                    if (directUrl !in attemptedUrls) {
                        attemptedUrls.add(directUrl)
                        val ttmlBody = lyricsHttpGet(directUrl, 3500, net)
                        if (!ttmlBody.isNullOrBlank()) {
                            val lines = parseTtmlLyrics(ttmlBody)
                            if (lines.isNotEmpty() && !hasCorruptedLyricsText(lines)) {
                                deliverResult(lines, "lrc.red", "ttml", ttmlBody)
                                return@thread
                            }
                        }
                    }
                }
                if (queryLrcRedSearch(cleanTitle, maxDiffSec = 3.0)) return@thread
                if (flexibleTitle != cleanTitle) {
                    if (queryLrcRedSearch(flexibleTitle, maxDiffSec = 4.5)) return@thread
                }

                // Fonte 3: BetterLyrics — Passagem 1 (estrita) + Passagem 2 (flexível sem álbum)
                if (queryBetterLyrics(cleanTitle, cleanAlbum, includeDur = true)) return@thread
                if (flexibleTitle != cleanTitle || cleanAlbum.isNotEmpty()) {
                    if (queryBetterLyrics(flexibleTitle, "", includeDur = false)) return@thread
                }

                // Fonte 4: LyricsPlus / KPOE v2 (público sem login, word-sync + x-bg + duetos)
                if (queryLyricsPlusKpoe(flexibleTitle, cleanAlbum)) return@thread
                if (cleanAlbum.isNotEmpty()) {
                    if (queryLyricsPlusKpoe(flexibleTitle, "")) return@thread
                }

                // Fonte 5: LRCLIB (https://lrclib.net/api)
                if (!net.isDeviceOffline() && isStillCurrent()) {
                    val lrcGetUrl = buildString {
                        append("https://lrclib.net/api/get?track_name=")
                        append(URLEncoder.encode(cleanTitle, "UTF-8"))
                        append("&artist_name=")
                        append(URLEncoder.encode(primaryArtist, "UTF-8"))
                        if (durationSecInt > 0L) {
                            append("&duration=")
                            append(durationSecInt)
                        }
                    }
                    val lrcGetBody = lyricsHttpGet(lrcGetUrl, 4000, net, "MusicWallpaper-Android")
                    if (!lrcGetBody.isNullOrBlank()) {
                        try {
                            val obj = JSONObject(lrcGetBody)
                            val synced = obj.optString("syncedLyrics", "").trim()
                            if (synced.isNotEmpty()) {
                                val lines = parseLrcLyrics(synced)
                                if (lines.isNotEmpty()) {
                                    deliverResult(lines, "LRCLIB", "lrc", synced)
                                    return@thread
                                }
                            }
                        } catch (_: Throwable) {}
                    }

                    if (!net.isDeviceOffline() && isStillCurrent()) {
                        val lrcSearchUrl = "https://lrclib.net/api/search?track_name=${URLEncoder.encode(cleanTitle, "UTF-8")}&artist_name=${URLEncoder.encode(primaryArtist, "UTF-8")}"
                        val lrcSearchBody = lyricsHttpGet(lrcSearchUrl, 4000, net, "MusicWallpaper-Android")
                        if (!lrcSearchBody.isNullOrBlank()) {
                            val candidates = mutableListOf<LyricsFetchCandidate>()
                            try {
                                val arr = JSONArray(lrcSearchBody.trim())
                                for (i in 0 until arr.length()) {
                                    val item = arr.optJSONObject(i) ?: continue
                                    val synced = item.optString("syncedLyrics", "").trim()
                                    if (synced.isEmpty()) continue
                                    val cTitle = item.optString("trackName", "").ifEmpty { item.optString("name", "") }
                                    val cArtist = item.optString("artistName", "")
                                    val cDur = parseDurationSecondsFlexible(item)
                                    val diff = isLyricsCandidateValid(
                                        expectedCleanTitle = cleanTitle,
                                        expectedArtistTokens = expectedArtistTokens,
                                        expectedVersionMarkers = expectedVersionMarkers,
                                        expectedDurationSec = durationSec,
                                        candTitle = cTitle,
                                        candArtist = cArtist,
                                        candDurationSec = cDur
                                    ) ?: continue
                                    candidates.add(
                                        LyricsFetchCandidate(
                                            trackName = cTitle,
                                            artistName = cArtist,
                                            durationSec = cDur,
                                            isrc = null,
                                            lyricsUrl = null,
                                            syncedLrc = synced,
                                            durationDiffSec = diff
                                        )
                                    )
                                }
                            } catch (_: Throwable) {}

                            candidates.sortBy { it.durationDiffSec }
                            val best = candidates.firstOrNull()
                            if (best?.syncedLrc != null) {
                                val lines = parseLrcLyrics(best.syncedLrc)
                                if (lines.isNotEmpty()) {
                                    deliverResult(lines, "LRCLIB", "lrc", best.syncedLrc)
                                    return@thread
                                }
                            }
                        }
                    }
                }

                // Cache negativo em memória e disco para não repetir buscas sem resultado
                if (isStillCurrent()) {
                    deliverResult(emptyList(), "None", "none", "")
                }
            } catch (e: Throwable) {
                Log.e("BlurWallpaper", "Erro ao buscar letras sincronizadas", e)
            }
        }
    }
}
