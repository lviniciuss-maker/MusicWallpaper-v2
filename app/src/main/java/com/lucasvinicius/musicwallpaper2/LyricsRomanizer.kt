package com.lucasvinicius.musicwallpaper2

import android.icu.text.Transliterator
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import kotlin.math.max

internal enum class TrackScriptKind {
    LATIN_ONLY,
    JAPANESE,
    CHINESE,
    KOREAN,
    OTHER_NON_LATIN
}

internal data class RomanizeImmediateResult(
    val entry: CachedLyricsEntry,
    val needsOnlineKanji: Boolean,
    val appliedRomanization: Boolean
)

internal class LyricsRomanizer(
    private val artworkCacheDirProvider: () -> File,
    private val diskCacheLock: Any
) {

    private val ramCache = ConcurrentHashMap<String, Map<String, String>>()

    private val hanTransliterator: Transliterator? by lazy {
        runCatching { Transliterator.getInstance("Han-Latin; Latin-ASCII") }.getOrNull()
    }

    private val anyLatinTransliterator: Transliterator? by lazy {
        runCatching { Transliterator.getInstance("Any-Latin; Latin-ASCII") }.getOrNull()
    }

    fun clearRam() {
        ramCache.clear()
    }

    fun removeFromRam(trackKey: String) {
        ramCache.remove(trackKey)
    }

    fun getRomanizationCacheDir(): File {
        val dir = File(artworkCacheDirProvider(), "romanization")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private val logTag = "LyricsRomanizer"
    private val cacheSchemaVersion = 2

    fun deleteDiskEntryLocked(trackKey: String) {
        try {
            val hash = ArtworkFetcher.hashTrackKey(trackKey)
            val dir = getRomanizationCacheDir()
            File(dir, "r_$hash.json").delete()
            File(dir, "r_v2_$hash.json").delete()
        } catch (_: Throwable) {}
    }

    // =========================================================================
    // DETECTOR DE ESCRITA (LATINO / JAPONÊS / CHINÊS / COREANO / OUTROS)
    // =========================================================================

    private fun isKanaChar(ch: Char): Boolean {
        val c = ch.code
        return c in 0x3040..0x309F || // Hiragana
                c in 0x30A0..0x30FF || // Katakana
                c in 0x31F0..0x31FF || // Katakana Phonetic Extensions
                c in 0xFF66..0xFF9F    // Halfwidth Katakana
    }

    private fun isCjkIdeograph(ch: Char): Boolean {
        val c = ch.code
        return c in 0x4E00..0x9FFF || // CJK Unified Ideographs
                c in 0x3400..0x4DBF || // CJK Extension A
                c in 0xF900..0xFAFF    // CJK Compatibility Ideographs
    }

    private fun isHangulChar(ch: Char): Boolean {
        val c = ch.code
        return c in 0xAC00..0xD7A3 || // Hangul Syllables
                c in 0x1100..0x11FF || // Hangul Jamo
                c in 0x3130..0x318F || // Hangul Compatibility Jamo
                c in 0xA960..0xA97F || // Hangul Jamo Extended-A
                c in 0xD7B0..0xD7FF    // Hangul Jamo Extended-B
    }

    private fun isLatinOrNeutralChar(ch: Char): Boolean {
        val c = ch.code
        if (c <= 0x024F) return true // Basic Latin, Latin-1 Supplement, Latin Extended-A/B
        if (c in 0x1E00..0x1EFF) return true // Latin Extended Additional
        if (c in 0x2000..0x206F) return true // General Punctuation
        if (c in 0x2600..0x27BF) return true // Symbols / Music notes
        if (c in 0xFF01..0xFF5E) return true // Fullwidth ASCII / Latin
        return !ch.isLetter()
    }

    fun hasNonLatinScript(text: String): Boolean {
        for (i in text.indices) {
            if (!isLatinOrNeutralChar(text[i])) return true
        }
        return false
    }

    private fun hasKanji(text: String): Boolean {
        for (i in text.indices) {
            if (isCjkIdeograph(text[i])) return true
        }
        return false
    }

    private fun hasKana(text: String): Boolean {
        for (i in text.indices) {
            if (isKanaChar(text[i])) return true
        }
        return false
    }

    fun detectTrackScript(lines: List<LyricLine>): TrackScriptKind {
        var kanaCount = 0
        var cjkCount = 0
        var hangulCount = 0
        var otherCount = 0

        fun scan(s: String) {
            for (i in s.indices) {
                val ch = s[i]
                if (isLatinOrNeutralChar(ch)) continue
                when {
                    isKanaChar(ch) -> kanaCount++
                    isHangulChar(ch) -> hangulCount++
                    isCjkIdeograph(ch) -> cjkCount++
                    else -> otherCount++
                }
            }
        }

        for (line in lines) {
            scan(line.text)
            for (bg in line.backgroundVocals) {
                scan(bg.text)
            }
        }

        if (kanaCount == 0 && cjkCount == 0 && hangulCount == 0 && otherCount == 0) {
            return TrackScriptKind.LATIN_ONLY
        }
        if (kanaCount > 0) {
            // Presença de Hiragana/Katakana na faixa classifica todos os ideogramas como Kanji japonês
            return TrackScriptKind.JAPANESE
        }
        if (hangulCount > 0 && hangulCount >= cjkCount) {
            return TrackScriptKind.KOREAN
        }
        if (cjkCount > 0) {
            return TrackScriptKind.CHINESE
        }
        return TrackScriptKind.OTHER_NON_LATIN
    }

    // =========================================================================
    // ROMANIZAÇÃO REVISADA DO COREANO (100% OFFLINE EM KOTLIN PURO)
    // =========================================================================

    private val hangulInitials = arrayOf(
        "g", "kk", "n", "d", "tt", "r", "m", "b", "pp",
        "s", "ss", "", "j", "jj", "ch", "k", "t", "p", "h"
    )
    private val hangulVowels = arrayOf(
        "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o",
        "wa", "wae", "oe", "yo", "u", "wo", "we", "wi", "yu",
        "eu", "ui", "i"
    )
    private val hangulFinals = arrayOf(
        "", "k", "k", "k", "n", "n", "n", "t", "l", "k",
        "m", "p", "l", "l", "l", "l", "m", "p", "p", "t",
        "t", "ng", "t", "t", "k", "t", "p", "t"
    )
    private val hangulFinalsBeforeVowel = arrayOf(
        "", "g", "kk", "ks", "n", "nj", "nh", "d", "r", "lg",
        "lm", "lb", "ls", "lt", "lp", "lh", "m", "b", "bs", "s",
        "ss", "ng", "j", "ch", "k", "t", "p", ""
    )

    private fun romanizeHangulRange(
        source: String,
        startIdx: Int,
        endIdx: Int
    ): String {
        val sb = StringBuilder((endIdx - startIdx) * 3)
        var i = startIdx
        while (i < endIdx) {
            val ch = source[i]
            val code = ch.code
            if (code in 0xAC00..0xD7A3) {
                val sIdx = code - 0xAC00
                val l = sIdx / 588
                val v = (sIdx % 588) / 28
                val t = sIdx % 28

                val nextChar = if (i + 1 < source.length) source[i + 1] else '\u0000'
                val nextCode = nextChar.code
                val nextIsHangul = nextCode in 0xAC00..0xD7A3
                val nextL = if (nextIsHangul) (nextCode - 0xAC00) / 588 else -1

                val prevChar = if (i > 0) source[i - 1] else '\u0000'
                val prevCode = prevChar.code
                val prevIsHangul = prevCode in 0xAC00..0xD7A3
                val prevT = if (prevIsHangul) (prevCode - 0xAC00) % 28 else 0

                val initialStr = if (l == 5 && prevT == 8) {
                    // ㄹ + ㄹ -> ll
                    "l"
                } else {
                    hangulInitials[l]
                }
                val vowelStr = hangulVowels[v]
                val finalStr = when {
                    t == 0 -> ""
                    nextIsHangul && nextL == 11 -> hangulFinalsBeforeVowel[t]
                    t == 8 && nextIsHangul && nextL == 5 -> "l"
                    else -> hangulFinals[t]
                }
                sb.append(initialStr).append(vowelStr).append(finalStr)
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    // =========================================================================
    // JAPONÊS KANA (HEPBURN 100% OFFLINE EM KOTLIN PURO)
    // =========================================================================

    private val kanaDigraphs = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho", "しぇ" to "she",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho", "ちぇ" to "che",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo", "じぇ" to "je",
        "ぢゃ" to "ja", "ぢゅ" to "ju", "ぢょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
        "てぃ" to "ti", "でぃ" to "di", "とぅ" to "tu", "どぅ" to "du",
        "うぃ" to "wi", "うぇ" to "we", "うぉ" to "wo",
        "つぁ" to "tsa", "つぃ" to "tsi", "つぇ" to "tse", "つぉ" to "tso",
        "ゔぁ" to "va", "ゔぃ" to "vi", "ゔぇ" to "ve", "ゔぉ" to "vo"
    )

    private val kanaSingles = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "wi", 'ゑ' to "we", 'を' to "o", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ゔ' to "vu",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
        'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo", 'ゎ' to "wa"
    )

    private fun toHiraganaChar(ch: Char): Char {
        val c = ch.code
        return if (c in 0x30A1..0x30F6) (c - 0x60).toChar() else ch
    }

    private fun romanizeKanaHepburn(text: String): String {
        val norm = CharArray(text.length) { toHiraganaChar(text[it]) }
        val sb = StringBuilder(text.length * 2)
        var i = 0
        var doubleNext = false
        while (i < norm.size) {
            val ch = norm[i]
            if (ch == 'っ') {
                doubleNext = true
                i++
                continue
            }
            if (ch == 'ー') {
                if (sb.isNotEmpty()) {
                    val last = sb[sb.length - 1]
                    if (last == 'a' || last == 'i' || last == 'u' || last == 'e' || last == 'o') {
                        sb.append(last)
                    }
                }
                i++
                continue
            }
            var rom: String? = null
            var step = 1
            if (i + 1 < norm.size) {
                val pair = "${norm[i]}${norm[i + 1]}"
                val dig = kanaDigraphs[pair]
                if (dig != null) {
                    rom = dig
                    step = 2
                }
            }
            if (rom == null) {
                rom = kanaSingles[ch]
            }
            if (rom != null) {
                if (doubleNext && rom.isNotEmpty()) {
                    val first = rom[0]
                    if (first != 'a' && first != 'i' && first != 'u' && first != 'e' && first != 'o') {
                        sb.append(if (rom.startsWith("ch")) 't' else first)
                    }
                    doubleNext = false
                }
                sb.append(rom)
            } else {
                doubleNext = false
                sb.append(text[i])
            }
            i += step
        }
        return sb.toString()
    }

    // =========================================================================
    // TRANSLITERAÇÃO OFFLINE POR SEGMENTO (CHINÊS / COREANO / KANA / OUTROS)
    // =========================================================================

    private fun sanitizeRomanizedOutput(raw: String): String {
        if (raw.isEmpty()) return raw
        return raw
            .replace('\u3000', ' ')
            .replace(Regex("""[ \t]+"""), " ")
            .replace(Regex("""\s+([,.;:!?])"""), "$1")
            .trim()
    }

    private fun romanizeSegmentOffline(
        fullWord: String,
        segStart: Int,
        segEnd: Int,
        scriptKind: TrackScriptKind
    ): String {
        val piece = fullWord.substring(segStart, segEnd)
        if (!hasNonLatinScript(piece)) return piece

        return when (scriptKind) {
            TrackScriptKind.LATIN_ONLY -> piece
            TrackScriptKind.KOREAN -> {
                val hangulConverted = romanizeHangulRange(fullWord, segStart, segEnd)
                if (hasNonLatinScript(hangulConverted)) {
                    runCatching { anyLatinTransliterator?.transliterate(hangulConverted) ?: hangulConverted }
                        .getOrDefault(hangulConverted)
                } else {
                    hangulConverted
                }
            }
            TrackScriptKind.JAPANESE -> {
                // Converte todos os trechos em Kana com Hepburn (preserva eventual Kanji sem enviar ao Pinyin chinês!)
                romanizeKanaHepburn(piece)
            }
            TrackScriptKind.CHINESE -> {
                val converted = runCatching {
                    hanTransliterator?.transliterate(piece) ?: piece
                }.getOrDefault(piece)
                sanitizeRomanizedOutput(converted)
            }
            TrackScriptKind.OTHER_NON_LATIN -> {
                val converted = runCatching {
                    anyLatinTransliterator?.transliterate(piece) ?: piece
                }.getOrDefault(piece)
                sanitizeRomanizedOutput(converted)
            }
        }
    }

    private fun romanizeWordListOffline(
        words: List<LyricWord>,
        scriptKind: TrackScriptKind
    ): Pair<String, List<LyricWord>> {
        val newWords = ArrayList<LyricWord>(words.size)
        for (word in words) {
            if (!hasNonLatinScript(word.text)) {
                newWords.add(word)
                continue
            }
            if (word.syllables.isEmpty()) {
                val rom = romanizeSegmentOffline(word.text, 0, word.text.length, scriptKind).trim()
                val safeText = rom.ifEmpty { word.text }
                newWords.add(word.copy(text = safeText))
            } else {
                val buf = StringBuilder(word.text.length * 3)
                val newSyls = ArrayList<LyricSyllable>(word.syllables.size)
                var covered = 0
                for (syl in word.syllables) {
                    val sStart = syl.startChar.coerceIn(0, word.text.length)
                    val sEnd = syl.endChar.coerceIn(sStart, word.text.length)
                    if (sStart > covered) {
                        val gapRom = romanizeSegmentOffline(word.text, covered, sStart, scriptKind)
                        buf.append(gapRom)
                    }
                    val needsChineseSep = (scriptKind == TrackScriptKind.CHINESE) &&
                            buf.isNotEmpty() &&
                            !buf.last().isWhitespace() &&
                            sStart < sEnd &&
                            isCjkIdeograph(word.text[sStart])
                    if (needsChineseSep) {
                        buf.append(' ')
                    }
                    val newStartChar = buf.length
                    val sylRom = romanizeSegmentOffline(word.text, sStart, sEnd, scriptKind)
                    buf.append(sylRom)
                    val newEndChar = buf.length
                    newSyls.add(
                        LyricSyllable(
                            startMs = syl.startMs,
                            endMs = syl.endMs,
                            startChar = newStartChar,
                            endChar = max(newEndChar, newStartChar)
                        )
                    )
                    covered = max(covered, sEnd)
                }
                if (covered < word.text.length) {
                    buf.append(romanizeSegmentOffline(word.text, covered, word.text.length, scriptKind))
                }
                val finalWordText = buf.toString().trim()
                if (finalWordText.isNotEmpty()) {
                    val leadTrim = buf.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    val adjustedSyls = newSyls.map { s ->
                        val ns = (s.startChar - leadTrim).coerceIn(0, finalWordText.length)
                        val ne = (s.endChar - leadTrim).coerceIn(ns, finalWordText.length)
                        s.copy(startChar = ns, endChar = ne)
                    }
                    newWords.add(
                        word.copy(
                            text = finalWordText,
                            syllables = adjustedSyls
                        )
                    )
                } else {
                    newWords.add(word)
                }
            }
        }
        val joined = newWords.joinToString(" ") { it.text }.replace(Regex("""[ \t]+"""), " ").trim()
        return Pair(joined, newWords)
    }

    /**
     * Distribui uma linha romanizada (vinda de transliteração nativa TTML/KPOE ou do fallback online
     * de Kanji japonês) proporcionalmente sobre os timestamps das palavras/sílabas originais para
     * preservar a sincronia milissegundo a milissegundo em Varredura Suave e Onda com Zoom.
     */
    private fun alignRomanizedLineToWords(
        romanizedLine: String,
        origWords: List<LyricWord>,
        lineStartMs: Long,
        lineEndMs: Long
    ): Pair<String, List<LyricWord>> {
        val cleanRom = sanitizeRomanizedOutput(romanizedLine)
        if (cleanRom.isEmpty()) {
            val origJoined = origWords.joinToString(" ") { it.text }
            return Pair(origJoined, origWords)
        }
        if (origWords.isEmpty()) {
            return Pair(cleanRom, emptyList())
        }
        val tokens = cleanRom.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) {
            return Pair(cleanRom, emptyList())
        }

        // Caso ideal: mesma quantidade de palavras — mapeia 1:1 com timestamps exatos
        if (tokens.size == origWords.size) {
            val mapped = ArrayList<LyricWord>(tokens.size)
            for (i in tokens.indices) {
                val ow = origWords[i]
                val tok = tokens[i]
                val newSyls = if (ow.syllables.size > 1 && tok.isNotEmpty()) {
                    distributeSyllablesProportionally(tok, ow.syllables)
                } else {
                    listOf(LyricSyllable(ow.startMs, ow.endMs, 0, tok.length))
                }
                mapped.add(
                    LyricWord(
                        startMs = ow.startMs,
                        endMs = ow.endMs,
                        text = tok,
                        syllables = newSyls
                    )
                )
            }
            return Pair(tokens.joinToString(" "), mapped)
        }

        // Achata a linha do tempo em segmentos cronológicos originais (sílabas se existirem, senão palavras)
        val spans = ArrayList<Pair<Long, Long>>(origWords.size * 2)
        for (w in origWords) {
            if (w.syllables.isNotEmpty()) {
                for (s in w.syllables) {
                    spans.add(Pair(s.startMs, max(s.endMs, s.startMs + 30L)))
                }
            } else {
                spans.add(Pair(w.startMs, max(w.endMs, w.startMs + 40L)))
            }
        }
        if (spans.isEmpty()) {
            spans.add(Pair(lineStartMs, max(lineEndMs, lineStartMs + 200L)))
        }

        // Interpolação monotônica proporcional ao comprimento acumulado dos tokens romanizados
        val totalChars = tokens.sumOf { it.length }.coerceAtLeast(1).toFloat()
        val spanCount = spans.size
        fun timeAtFraction(fracRaw: Float): Long {
            val frac = fracRaw.coerceIn(0f, 1f)
            val pos = frac * spanCount.toFloat()
            val idx = pos.toInt().coerceIn(0, spanCount - 1)
            val localFrac = (pos - idx.toFloat()).coerceIn(0f, 1f)
            val (sStart, sEnd) = spans[idx]
            return sStart + ((sEnd - sStart) * localFrac).toLong()
        }

        val mapped = ArrayList<LyricWord>(tokens.size)
        var accChars = 0
        for (i in tokens.indices) {
            val tok = tokens[i]
            val f0 = accChars.toFloat() / totalChars
            accChars += tok.length
            val f1 = accChars.toFloat() / totalChars
            val tStart = if (i == 0) spans.first().first else timeAtFraction(f0)
            val rawEnd = if (i == tokens.lastIndex) spans.last().second else timeAtFraction(f1)
            val tEnd = max(rawEnd, tStart + 45L)
            mapped.add(
                LyricWord(
                    startMs = tStart,
                    endMs = tEnd,
                    text = tok,
                    syllables = listOf(LyricSyllable(tStart, tEnd, 0, tok.length))
                )
            )
        }
        return Pair(tokens.joinToString(" "), mapped)
    }

    private fun distributeSyllablesProportionally(
        token: String,
        origSyls: List<LyricSyllable>
    ): List<LyricSyllable> {
        val len = token.length
        if (len == 0 || origSyls.isEmpty()) return emptyList()
        val totalOrigChars = origSyls.sumOf { max(1, it.endChar - it.startChar) }.coerceAtLeast(1)
        val out = ArrayList<LyricSyllable>(origSyls.size)
        var accOrig = 0
        var prevChar = 0
        for (idx in origSyls.indices) {
            val s = origSyls[idx]
            accOrig += max(1, s.endChar - s.startChar)
            val nextChar = if (idx == origSyls.lastIndex) {
                len
            } else {
                ((accOrig.toFloat() / totalOrigChars.toFloat()) * len.toFloat()).toInt().coerceIn(prevChar, len)
            }
            out.add(
                LyricSyllable(
                    startMs = s.startMs,
                    endMs = s.endMs,
                    startChar = prevChar,
                    endChar = nextChar
                )
            )
            prevChar = nextChar
        }
        return out
    }

    // =========================================================================
    // CACHE PERSISTENTE EM DISCO (KANJI JAPONÊS)
    // =========================================================================

    private fun computeLyricsContentHash(lines: List<LyricLine>): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            for (line in lines) {
                md.update(line.text.toByteArray(Charsets.UTF_8))
                md.update(0)
                for (bg in line.backgroundVocals) {
                    md.update(bg.text.toByteArray(Charsets.UTF_8))
                    md.update(1)
                }
            }
            md.digest().take(12).joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            lines.size.toString()
        }
    }

    private fun normalizeValidatedRomaji(raw: String): String? {
        var cleaned = sanitizeRomanizedOutput(raw)
        if (cleaned.isEmpty()) return null
        if (hasKana(cleaned)) {
            cleaned = sanitizeRomanizedOutput(romanizeKanaHepburn(cleaned))
        }
        if (cleaned.isEmpty() || hasKanji(cleaned)) return null
        return cleaned
    }

    private fun loadKanjiMapFromDisk(trackKey: String, expectedContentHash: String): Map<String, String>? {
        ramCache[trackKey]?.let {
            Log.d(logTag, "RAM cache hit for Japanese Kanji (${it.size} lines)")
            return it
        }
        synchronized(diskCacheLock) {
            return try {
                val dir = getRomanizationCacheDir()
                val hash = ArtworkFetcher.hashTrackKey(trackKey)
                val legacyFile = File(dir, "r_$hash.json")
                if (legacyFile.exists()) legacyFile.delete()

                val file = File(dir, "r_v2_$hash.json")
                if (!file.exists() || file.length() <= 0L) return null
                val json = JSONObject(file.readText(Charsets.UTF_8))
                if (json.optInt("version", 0) != cacheSchemaVersion) {
                    file.delete()
                    return null
                }
                if (json.optString("contentHash", "") != expectedContentHash) return null
                val mapObj = json.optJSONObject("map") ?: return null
                val result = HashMap<String, String>(mapObj.length())
                val keys = mapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val validated = normalizeValidatedRomaji(mapObj.optString(k, ""))
                    if (validated != null) result[k] = validated
                }
                if (result.isEmpty()) return null
                file.setLastModified(System.currentTimeMillis())
                ramCache[trackKey] = result
                Log.d(logTag, "Disk cache v2 hit for Japanese Kanji (${result.size} lines)")
                result
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun saveKanjiMapToDisk(
        trackKey: String,
        contentHash: String,
        map: Map<String, String>
    ) {
        val cleanMap = HashMap<String, String>(map.size)
        for ((k, v) in map) {
            val validated = normalizeValidatedRomaji(v)
            if (validated != null) cleanMap[k] = validated
        }
        if (cleanMap.isEmpty()) return
        ramCache[trackKey] = cleanMap
        thread {
            synchronized(diskCacheLock) {
                try {
                    val dir = getRomanizationCacheDir()
                    val hash = ArtworkFetcher.hashTrackKey(trackKey)
                    File(dir, "r_$hash.json").delete()
                    val target = File(dir, "r_v2_$hash.json")
                    val mapObj = JSONObject()
                    for ((k, v) in cleanMap) {
                        mapObj.put(k, v)
                    }
                    val root = JSONObject().apply {
                        put("version", cacheSchemaVersion)
                        put("contentHash", contentHash)
                        put("map", mapObj)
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

    // =========================================================================
    // APLICAÇÃO DA CAMADA DE ROMANIZAÇÃO (IMEDIATA + FALLBACK ONLINE EM LOTE)
    // =========================================================================

    private fun transformEntry(
        rawEntry: CachedLyricsEntry,
        scriptKind: TrackScriptKind,
        kanjiMap: Map<String, String>?
    ): Pair<CachedLyricsEntry, Boolean> {
        var missingOnlineKanji = false
        val newLines = ArrayList<LyricLine>(rawEntry.lines.size)

        for (li in rawEntry.lines.indices) {
            val line = rawEntry.lines[li]
            val lineKey = li.toString()

            val newBgs = if (line.backgroundVocals.isEmpty()) {
                line.backgroundVocals
            } else {
                line.backgroundVocals.mapIndexed { bi, bg ->
                    val bgKey = "$li:bg:$bi"
                    val nativeBgRom = bg.romanizedText?.trim()?.takeIf { it.isNotEmpty() }
                    val cachedBgRom = kanjiMap?.get(bgKey)?.takeIf { it.isNotEmpty() }
                    val chosenFullBgRom = nativeBgRom ?: cachedBgRom

                    when {
                        !hasNonLatinScript(bg.text) -> bg
                        chosenFullBgRom != null -> {
                            val (alignedText, alignedWords) = alignRomanizedLineToWords(
                                chosenFullBgRom,
                                bg.words,
                                bg.startMs,
                                bg.endMs
                            )
                            bg.copy(text = alignedText, words = alignedWords)
                        }
                        else -> {
                            if (scriptKind == TrackScriptKind.JAPANESE && hasKanji(bg.text)) {
                                missingOnlineKanji = true
                            }
                            if (bg.isWordSynced && bg.words.isNotEmpty()) {
                                val (romText, romWords) = romanizeWordListOffline(bg.words, scriptKind)
                                bg.copy(text = romText.ifEmpty { bg.text }, words = romWords)
                            } else {
                                val romText = sanitizeRomanizedOutput(
                                    romanizeSegmentOffline(bg.text, 0, bg.text.length, scriptKind)
                                )
                                bg.copy(text = romText.ifEmpty { bg.text })
                            }
                        }
                    }
                }
            }

            val nativeLineRom = line.romanizedText?.trim()?.takeIf { it.isNotEmpty() }
            val cachedLineRom = kanjiMap?.get(lineKey)?.takeIf { it.isNotEmpty() }
            val chosenFullRom = nativeLineRom ?: cachedLineRom

            val transformedLine = when {
                !hasNonLatinScript(line.text) -> line.copy(backgroundVocals = newBgs)
                chosenFullRom != null -> {
                    val (alignedText, alignedWords) = alignRomanizedLineToWords(
                        chosenFullRom,
                        line.words,
                        line.timeMs,
                        line.endMs
                    )
                    line.copy(
                        text = alignedText,
                        words = alignedWords,
                        backgroundVocals = newBgs
                    )
                }
                else -> {
                    if (scriptKind == TrackScriptKind.JAPANESE && hasKanji(line.text)) {
                        missingOnlineKanji = true
                    }
                    if (line.isWordSynced && line.words.isNotEmpty()) {
                        val (romText, romWords) = romanizeWordListOffline(line.words, scriptKind)
                        line.copy(
                            text = romText.ifEmpty { line.text },
                            words = romWords,
                            backgroundVocals = newBgs
                        )
                    } else {
                        val romText = sanitizeRomanizedOutput(
                            romanizeSegmentOffline(line.text, 0, line.text.length, scriptKind)
                        )
                        line.copy(
                            text = romText.ifEmpty { line.text },
                            backgroundVocals = newBgs
                        )
                    }
                }
            }
            newLines.add(transformedLine)
        }

        val outEntry = rawEntry.copy(lines = newLines)
        return Pair(outEntry, missingOnlineKanji)
    }

    fun romanizeImmediate(
        trackKey: String,
        rawEntry: CachedLyricsEntry
    ): RomanizeImmediateResult {
        if (!rawEntry.hasLyrics || rawEntry.lines.isEmpty()) {
            return RomanizeImmediateResult(rawEntry, needsOnlineKanji = false, appliedRomanization = false)
        }
        val scriptKind = detectTrackScript(rawEntry.lines)
        if (scriptKind == TrackScriptKind.LATIN_ONLY) {
            return RomanizeImmediateResult(rawEntry, needsOnlineKanji = false, appliedRomanization = false)
        }
        val contentHash = if (scriptKind == TrackScriptKind.JAPANESE) {
            computeLyricsContentHash(rawEntry.lines)
        } else {
            ""
        }
        val cachedKanjiMap = if (scriptKind == TrackScriptKind.JAPANESE) {
            loadKanjiMapFromDisk(trackKey, contentHash)
        } else {
            null
        }
        val (transformed, needsOnlineKanji) = transformEntry(rawEntry, scriptKind, cachedKanjiMap)
        return RomanizeImmediateResult(
            entry = transformed,
            needsOnlineKanji = needsOnlineKanji,
            appliedRomanization = true
        )
    }

    private fun extractRomajiFromTranslateJson(rawBody: String): String? {
        return try {
            val root = JSONArray(rawBody.trim())
            val segArr = root.optJSONArray(0) ?: return null
            val summarySb = StringBuilder()
            val inlineSb = StringBuilder()

            for (i in 0 until segArr.length()) {
                val seg = segArr.optJSONArray(i) ?: continue
                var piece = ""
                if (seg.length() >= 4 && !seg.isNull(3)) {
                    piece = seg.optString(3, "")
                }
                if (piece.isEmpty() && seg.length() >= 3 && !seg.isNull(2)) {
                    piece = seg.optString(2, "")
                }
                if (piece.isNotEmpty()) {
                    if (seg.isNull(0) && seg.isNull(1)) {
                        summarySb.append(piece)
                    } else {
                        inlineSb.append(piece)
                    }
                }
            }

            val resolved = if (summarySb.isNotEmpty()) summarySb.toString() else inlineSb.toString()
            resolved.trim().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun executeJapaneseRomajiHttp(
        payloadText: String,
        net: ArtworkNetworkPolicy
    ): Pair<Int, String?> {
        val baseUrl = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=ja&tl=en&dt=rm"
        val encodedBody = "q=" + URLEncoder.encode(payloadText, "UTF-8")
        val userAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        val timeout = net.getNetworkTimeoutMs(5000)

        var conn: HttpURLConnection? = null
        var httpCode = -1
        try {
            conn = (URL(baseUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeout
                readTimeout = timeout
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept", "application/json,text/plain,*/*")
            }
            conn.outputStream.use { out ->
                out.write(encodedBody.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            httpCode = conn.responseCode
            net.onHttpResponse()
            if (httpCode in 200..299) {
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                if (body.isNotBlank()) return Pair(httpCode, body)
            }
        } catch (t: Throwable) {
            Log.w(logTag, "POST dt=rm error: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {}
        }

        // Fallback leve para GET curto caso algum proxy recuse POST (400/405)
        if ((httpCode == 400 || httpCode == 405 || httpCode == -1) && encodedBody.length <= 1600 && !net.isDeviceOffline()) {
            var getConn: HttpURLConnection? = null
            try {
                getConn = (URL("$baseUrl&$encodedBody").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = timeout
                    readTimeout = timeout
                    setRequestProperty("User-Agent", userAgent)
                    setRequestProperty("Accept", "application/json,text/plain,*/*")
                }
                val getCode = getConn.responseCode
                net.onHttpResponse()
                if (getCode in 200..299) {
                    val body = getConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.isNotBlank()) return Pair(getCode, body)
                }
                return Pair(getCode, null)
            } catch (t: Throwable) {
                Log.w(logTag, "GET dt=rm fallback error: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                try {
                    getConn?.disconnect()
                } catch (_: Throwable) {}
            }
        }
        return Pair(httpCode, null)
    }

    private fun parseMarkerDelimitedRomaji(
        resolved: String,
        expectedSize: Int
    ): Map<Int, String> {
        val out = HashMap<Int, String>(expectedSize)
        val markerRegex = Regex("""@\s*@\s*@\s*(\d+)\s*@\s*@\s*@""")
        val matches = markerRegex.findAll(resolved).toList()
        if (matches.isEmpty()) return out

        for (mi in matches.indices) {
            val m = matches[mi]
            val idx = m.groupValues[1].toIntOrNull() ?: continue
            if (idx !in 0 until expectedSize) continue
            val sliceStart = m.range.last + 1
            val sliceEnd = if (mi + 1 < matches.size) matches[mi + 1].range.first else resolved.length
            if (sliceStart <= sliceEnd) {
                val rawPiece = resolved.substring(sliceStart, sliceEnd)
                    .replace(Regex("""\r?\n+"""), " ")
                    .replace(Regex("""@\s*@\s*@"""), "")
                val validated = normalizeValidatedRomaji(rawPiece)
                if (validated != null) {
                    out[idx] = validated
                }
            }
        }
        return out
    }

    private fun requestJapaneseRomajiBatch(
        linesBatch: List<String>,
        net: ArtworkNetworkPolicy
    ): Map<Int, String> {
        if (linesBatch.isEmpty() || net.isDeviceOffline()) return emptyMap()

        if (linesBatch.size == 1) {
            val (code, body) = executeJapaneseRomajiHttp(linesBatch[0], net)
            val resolved = body?.let { extractRomajiFromTranslateJson(it) }
            val validated = resolved?.let { normalizeValidatedRomaji(it.replace(Regex("""\r?\n+"""), " ")) }
            Log.d(logTag, "Single Kanji line HTTP $code -> ok=${validated != null}")
            return if (validated != null) mapOf(0 to validated) else emptyMap()
        }

        // Prefixa cada linha com delimitador numérico resistente à transliteração (@@@0@@@ ...)
        val markedPayload = buildString {
            for (i in linesBatch.indices) {
                if (i > 0) append('\n')
                append("@@@").append(i).append("@@@ ").append(linesBatch[i])
            }
        }
        val (code, body) = executeJapaneseRomajiHttp(markedPayload, net)
        if (body.isNullOrBlank()) {
            Log.w(logTag, "Kanji batch (${linesBatch.size} lines) failed: HTTP $code")
            return emptyMap()
        }
        val resolved = extractRomajiFromTranslateJson(body)
        if (resolved.isNullOrEmpty()) {
            Log.w(logTag, "Kanji batch (${linesBatch.size} lines) HTTP $code returned empty dt=rm payload")
            return emptyMap()
        }

        val parsed = parseMarkerDelimitedRomaji(resolved, linesBatch.size)
        if (parsed.isNotEmpty()) {
            Log.d(logTag, "Kanji batch HTTP $code -> marker-parsed ${parsed.size}/${linesBatch.size} lines")
            return parsed
        }

        // Fallback por quebra de linha caso o serviço tenha removido os marcadores
        val splitLines = resolved.split(Regex("""\r?\n"""))
            .map { it.replace(Regex("""@\s*@\s*@\s*\d+\s*@\s*@\s*@"""), "") }
        if (splitLines.size == linesBatch.size) {
            val lineOut = HashMap<Int, String>(linesBatch.size)
            for (i in splitLines.indices) {
                val validated = normalizeValidatedRomaji(splitLines[i])
                if (validated != null) lineOut[i] = validated
            }
            Log.d(logTag, "Kanji batch HTTP $code -> newline-parsed ${lineOut.size}/${linesBatch.size} lines")
            return lineOut
        }

        Log.w(logTag, "Kanji batch HTTP $code line-count mismatch (${splitLines.size} vs ${linesBatch.size})")
        return emptyMap()
    }

    fun fetchJapaneseKanjiRomanizationAsync(
        trackKey: String,
        rawEntry: CachedLyricsEntry,
        net: ArtworkNetworkPolicy,
        isStillCurrent: () -> Boolean,
        onComplete: (CachedLyricsEntry) -> Unit
    ) {
        if (net.isDeviceOffline() || !rawEntry.hasLyrics || rawEntry.lines.isEmpty()) return
        thread {
            try {
                val scriptKind = detectTrackScript(rawEntry.lines)
                if (scriptKind != TrackScriptKind.JAPANESE || !isStillCurrent()) return@thread

                val contentHash = computeLyricsContentHash(rawEntry.lines)
                val existingMap = loadKanjiMapFromDisk(trackKey, contentHash)
                val mergedMap = HashMap<String, String>(existingMap ?: emptyMap())

                val itemsToFetch = ArrayList<Pair<String, String>>()
                for (li in rawEntry.lines.indices) {
                    val line = rawEntry.lines[li]
                    val lk = li.toString()
                    if (line.romanizedText.isNullOrBlank() &&
                        !mergedMap.containsKey(lk) &&
                        hasKanji(line.text)
                    ) {
                        itemsToFetch.add(Pair(lk, line.text))
                    }
                    for (bi in line.backgroundVocals.indices) {
                        val bg = line.backgroundVocals[bi]
                        val bk = "$li:bg:$bi"
                        if (bg.romanizedText.isNullOrBlank() &&
                            !mergedMap.containsKey(bk) &&
                            hasKanji(bg.text)
                        ) {
                            itemsToFetch.add(Pair(bk, bg.text))
                        }
                    }
                }

                if (itemsToFetch.isEmpty()) {
                    if (isStillCurrent() && mergedMap.isNotEmpty()) {
                        val (updated, _) = transformEntry(rawEntry, scriptKind, mergedMap)
                        onComplete(updated)
                    }
                    return@thread
                }

                Log.d(logTag, "Fetching Japanese Kanji romaji online: ${itemsToFetch.size} line(s) for track")

                // Agrupa em lotes curtos (até 14 linhas) via POST para máxima confiabilidade
                var cursor = 0
                var fetchedCount = 0
                while (cursor < itemsToFetch.size && isStillCurrent() && !net.isDeviceOffline()) {
                    val batchKeys = ArrayList<String>(14)
                    val batchTexts = ArrayList<String>(14)
                    var charBudget = 0
                    while (cursor < itemsToFetch.size && batchTexts.size < 14) {
                        val (k, t) = itemsToFetch[cursor]
                        if (batchTexts.isNotEmpty() && charBudget + t.length > 750) break
                        batchKeys.add(k)
                        batchTexts.add(t)
                        charBudget += t.length + 12
                        cursor++
                    }

                    val batchMap = requestJapaneseRomajiBatch(batchTexts, net)
                    val missingIndices = ArrayList<Int>()
                    for (idx in batchKeys.indices) {
                        val rom = batchMap[idx]
                        if (rom != null) {
                            mergedMap[batchKeys[idx]] = rom
                            fetchedCount++
                        } else {
                            missingIndices.add(idx)
                        }
                    }

                    // Se algum trecho não veio no lote principal, tenta sub-lotes/recuperação pontual
                    if (missingIndices.isNotEmpty() && batchTexts.size > 1 && isStillCurrent() && !net.isDeviceOffline()) {
                        if (missingIndices.size == batchTexts.size) {
                            val mid = batchTexts.size / 2
                            val leftMap = requestJapaneseRomajiBatch(batchTexts.subList(0, mid), net)
                            for ((localIdx, rom) in leftMap) {
                                mergedMap[batchKeys[localIdx]] = rom
                                fetchedCount++
                            }
                            if (isStillCurrent() && !net.isDeviceOffline()) {
                                val rightMap = requestJapaneseRomajiBatch(batchTexts.subList(mid, batchTexts.size), net)
                                for ((localIdx, rom) in rightMap) {
                                    mergedMap[batchKeys[mid + localIdx]] = rom
                                    fetchedCount++
                                }
                            }
                        } else if (missingIndices.size <= 4) {
                            for (missIdx in missingIndices) {
                                if (!isStillCurrent() || net.isDeviceOffline()) break
                                val singleMap = requestJapaneseRomajiBatch(listOf(batchTexts[missIdx]), net)
                                singleMap[0]?.let { rom ->
                                    mergedMap[batchKeys[missIdx]] = rom
                                    fetchedCount++
                                }
                            }
                        }
                    }
                }

                if (fetchedCount > 0) {
                    saveKanjiMapToDisk(trackKey, contentHash, mergedMap)
                    Log.d(logTag, "Japanese Kanji romaji updated: $fetchedCount/${itemsToFetch.size} lines cached (v2)")
                    if (isStillCurrent()) {
                        val (updated, _) = transformEntry(rawEntry, scriptKind, mergedMap)
                        onComplete(updated)
                    }
                } else {
                    Log.w(logTag, "Japanese Kanji online lookup returned 0 lines; keeping local Kana fallback")
                }
            } catch (t: Throwable) {
                Log.w(logTag, "Japanese Kanji async error: ${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }
}
