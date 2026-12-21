package com.lucasvinicius.musicwallpaper2

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class ItunesCandidate(
    val albumName: String,
    val collectionViewUrl: String,
    val artworkUrl: String,
    val score: Int
)

internal data class M3u8Variants(
    val tallUrl: String?,
    val squareUrl: String?
) {
    fun isValid(): Boolean = !tallUrl.isNullOrEmpty() || !squareUrl.isNullOrEmpty()
}

internal data class AppleTokenOutcome(
    val token: String?,
    val failReason: String?
)

internal data class AmpHttpOutcome(
    val body: String?,
    val httpCode: Int,
    val errorTag: String?
)

internal data class AmpLookupResult(
    val variants: M3u8Variants?,
    val staticArtworkUrl: String?,
    val matchedAlbumName: String?,
    val confirmedStatic: Boolean
)

internal data class AmpQueryOutcome(
    val result: AmpLookupResult?,
    val storefront: String?,
    val failTag: String?
)

internal data class ScoredAmpSong(
    val songObj: JSONObject,
    val hitName: String,
    val hitArtist: String,
    val hitAlbum: String,
    val score: Int
)

internal data class OrbBucket(
    val h: Float,
    val s: Float,
    val v: Float,
    val score: Float
)

internal interface ArtworkNetworkPolicy {
    fun isDeviceOffline(): Boolean
    fun getNetworkTimeoutMs(defaultMs: Int): Int
    fun onHttpResponse()
}

internal object ArtworkFetcher {

    private const val APPLE_TOKEN_RETRY_BACKOFF_MS = 30L * 60L * 1000L
    private const val APPLE_DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val defaultOrbColors = intArrayOf(
        Color.rgb(92, 122, 234),
        Color.rgb(166, 108, 255),
        Color.rgb(242, 120, 159),
        Color.rgb(64, 196, 178)
    )

    fun defaultOrbColorsCopy(): IntArray = defaultOrbColors.copyOf()

    // Token anônimo do Apple Music Web Player (cacheado e thread-safe no escopo do serviço)
    private var appleWebToken: String? = null
    private var appleWebTokenExpiresAtMs: Long = 0L
    private var appleTokenRetryAfterMs: Long = 0L
    private val rejectedAppleTokens = mutableSetOf<String>()

    private fun decodeJwtPartUtf8(part: String): String? {
        return try {
            val bytes = Base64.decode(part, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            String(bytes, Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    private fun fetchAppleWebText(urlString: String, timeoutMs: Int, onHttpResponse: () -> Unit): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", APPLE_DESKTOP_USER_AGENT)
                setRequestProperty("Accept", "text/html,application/javascript,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            val code = conn.responseCode
            onHttpResponse()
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

    @Synchronized
    fun invalidateAppleWebToken(token: String) {
        if (rejectedAppleTokens.size >= 32) {
            rejectedAppleTokens.clear()
        }
        rejectedAppleTokens.add(token)
        if (appleWebToken == token) {
            appleWebToken = null
            appleWebTokenExpiresAtMs = 0L
        }
    }

    @Synchronized
    fun getOrFetchAppleWebToken(timeoutMs: Int, onHttpResponse: () -> Unit): AppleTokenOutcome {
        val now = System.currentTimeMillis()
        val cached = appleWebToken
        if (cached != null && now < appleWebTokenExpiresAtMs - 60_000L) {
            return AppleTokenOutcome(cached, null)
        }
        if (now < appleTokenRetryAfterMs) {
            return AppleTokenOutcome(null, "token backoff")
        }

        val browseHtml = fetchAppleWebText("https://music.apple.com/us/browse", timeoutMs, onHttpResponse)
        if (browseHtml.isNullOrEmpty()) {
            appleTokenRetryAfterMs = now + APPLE_TOKEN_RETRY_BACKOFF_MS
            return AppleTokenOutcome(null, "no token: browse")
        }

        val bundleRegex = Regex("""/assets/index(?:-legacy)?[~-][A-Za-z0-9_-]+\.js""")
        val bundlePaths = bundleRegex.findAll(browseHtml)
            .map { it.value }
            .distinct()
            .sortedBy { if (it.contains("-legacy")) 1 else 0 }
            .take(6)
            .toList()

        if (bundlePaths.isEmpty()) {
            appleTokenRetryAfterMs = now + APPLE_TOKEN_RETRY_BACKOFF_MS
            return AppleTokenOutcome(null, "no token: bundle")
        }

        val jwtRegex = Regex("""ey[A-Za-z0-9_-]+\.ey[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
        var preferredToken: String? = null
        var preferredExpMs = 0L
        var fallbackToken: String? = null
        var fallbackExpMs = 0L

        for (path in bundlePaths) {
            val jsBody = fetchAppleWebText("https://music.apple.com$path", timeoutMs, onHttpResponse) ?: continue
            val jwtMatches = jwtRegex.findAll(jsBody).map { it.value }.distinct()
            for (jwt in jwtMatches) {
                if (jwt in rejectedAppleTokens) continue
                val parts = jwt.split(".")
                if (parts.size != 3) continue

                val headerStr = decodeJwtPartUtf8(parts[0]) ?: continue
                val payloadStr = decodeJwtPartUtf8(parts[1]) ?: continue

                val expSec = try {
                    JSONObject(payloadStr).optLong("exp", 0L)
                } catch (_: Throwable) {
                    0L
                }
                val expMs = expSec * 1000L
                if (expMs <= now) continue

                val isPreferred = headerStr.contains("WebPlayKid", ignoreCase = true) ||
                        payloadStr.contains("AMPWebPlay", ignoreCase = true)
                if (isPreferred) {
                    if (preferredToken == null || expMs > preferredExpMs) {
                        preferredToken = jwt
                        preferredExpMs = expMs
                    }
                } else if (fallbackToken == null || expMs > fallbackExpMs) {
                    fallbackToken = jwt
                    fallbackExpMs = expMs
                }
            }
            if (preferredToken != null) break
        }

        val chosenToken = preferredToken ?: fallbackToken
        val chosenExpMs = if (preferredToken != null) preferredExpMs else fallbackExpMs

        if (chosenToken != null) {
            appleWebToken = chosenToken
            appleWebTokenExpiresAtMs = chosenExpMs
            appleTokenRetryAfterMs = 0L
            return AppleTokenOutcome(chosenToken, null)
        }

        appleTokenRetryAfterMs = now + APPLE_TOKEN_RETRY_BACKOFF_MS
        return AppleTokenOutcome(null, "no token: jwt")
    }

    fun hashTrackKey(trackKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(trackKey.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun isCompleteImageBytes(bytes: ByteArray): Boolean {
        val len = bytes.size
        if (len < 16) return false

        // JPEG: SOI (FF D8) ... EOI (FF D9) perto do final (tolerando padding 0x00)
        if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            var end = len - 1
            while (end > 2 && bytes[end].toInt() == 0) end--
            val scanStart = max(2, end - 16)
            for (i in end downTo scanStart) {
                if ((bytes[i - 1].toInt() and 0xFF) == 0xFF && (bytes[i].toInt() and 0xFF) == 0xD9) {
                    return true
                }
            }
            return false
        }

        // PNG: assinatura 89 50 4E 47 ... chunk final IEND + CRC (49 45 4E 44 AE 42 60 82)
        if ((bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1].toInt() == 0x50 &&
            bytes[2].toInt() == 0x4E &&
            bytes[3].toInt() == 0x47
        ) {
            val scanStart = max(8, len - 24)
            for (i in (len - 8) downTo scanStart) {
                if (bytes[i].toInt() == 0x49 &&
                    bytes[i + 1].toInt() == 0x45 &&
                    bytes[i + 2].toInt() == 0x4E &&
                    bytes[i + 3].toInt() == 0x44 &&
                    (bytes[i + 4].toInt() and 0xFF) == 0xAE &&
                    (bytes[i + 5].toInt() and 0xFF) == 0x42 &&
                    (bytes[i + 6].toInt() and 0xFF) == 0x60 &&
                    (bytes[i + 7].toInt() and 0xFF) == 0x82
                ) {
                    return true
                }
            }
            return false
        }

        // WebP: RIFF + tamanho little-endian + WEBP
        if (bytes[0].toInt() == 'R'.code &&
            bytes[1].toInt() == 'I'.code &&
            bytes[2].toInt() == 'F'.code &&
            bytes[3].toInt() == 'F'.code &&
            bytes[8].toInt() == 'W'.code &&
            bytes[9].toInt() == 'E'.code &&
            bytes[10].toInt() == 'B'.code &&
            bytes[11].toInt() == 'P'.code
        ) {
            val riffPayload = (bytes[4].toLong() and 0xFFL) or
                    ((bytes[5].toLong() and 0xFFL) shl 8) or
                    ((bytes[6].toLong() and 0xFFL) shl 16) or
                    ((bytes[7].toLong() and 0xFFL) shl 24)
            return len.toLong() >= (8L + riffPayload)
        }

        return true
    }

    fun stripLatinDiacritics(text: String): String {
        if (text.isEmpty()) return ""
        val nfd = Normalizer.normalize(text, Normalizer.Form.NFD)
        val stripped = nfd.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        return Normalizer.normalize(stripped, Normalizer.Form.NFC)
    }

    fun normalizeFull(text: String): String {
        return stripLatinDiacritics(text)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9가-힣一-龯ぁ-んァ-ン]"), "")
    }

    fun normalizeBase(text: String): String {
        val withoutBrackets = text.replace(Regex("""\s*[(\[].*?[)\]]"""), "")
        return stripLatinDiacritics(withoutBrackets)
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9가-힣一-龯ぁ-んァ-ン]"), "")
    }

    fun cleanMediaNoise(text: String): String {
        val original = text.trim()
        if (original.isEmpty()) return ""
        val cleaned = original
            .replace(Regex("""\s*\|.*$"""), "")
            .replace(
                Regex(
                    """\s*[(\[]\s*(?:official\s+(?:music\s+)?video|official\s+audio|lyrical|audio|4k\s+video|full\s+song)\s*[)\]]""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    """\b(?:official\s+(?:music\s+)?video|official\s+audio|4k\s+video|full\s+song)\b""",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("""\s+"""), " ")
            .trim()
        return cleaned.ifEmpty { original }
    }

    fun isCompilationOrPlaylistName(name: String): Boolean {
        if (name.isBlank()) return false
        val lower = name.lowercase(Locale.ROOT)
        val blocked = listOf(
            "playlist",
            "set list",
            "essentials",
            "dj mix",
            "mixed",
            "apple music",
            "today's hits",
            "session"
        )
        return blocked.any { lower.contains(it) }
    }

    fun isArtistMatch(expectedArtist: String, returnedArtist: String): Boolean {
        val exp = normalizeFull(expectedArtist)
        val ret = normalizeFull(returnedArtist)
        if (exp.isEmpty() || ret.isEmpty()) return true
        if (ret.contains(exp) || exp.contains(ret)) return true
        if ((exp.contains("kanyewest") || exp == "ye") && (ret.contains("kanyewest") || ret == "ye")) return true
        return false
    }

    fun isTextMatch(expected: String, returned: String): Boolean {
        val cleanExp = normalizeBase(expected)
        val cleanRet = normalizeBase(returned)
        if (cleanExp.isEmpty() || cleanRet.isEmpty()) return false
        return cleanRet.contains(cleanExp) || cleanExp.contains(cleanRet)
    }

    fun extractSecondaryArtists(rawArtist: String): List<String> {
        val parts = rawArtist.split(Regex("""\s*(?:,|&|\bfeat\.?|\bft\.?|\bwith\b|/)\s*""", RegexOption.IGNORE_CASE))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (parts.size <= 1) return emptyList()
        return parts.drop(1).map { normalizeFull(it) }.filter { it.length >= 2 }
    }

    fun extractEditionQualifiers(album: String, title: String): List<String> {
        val qualifiers = linkedSetOf<String>()
        val ignoredTokens = setOf(
            "explicit", "clean", "single", "ep", "album", "explicitversion", "cleanversion",
            "remaster", "remastered", "audio", "officialaudio", "officialvideo", "lyrics"
        )

        fun addIfMeaningful(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return
            val lower = trimmed.lowercase()
            if (lower.startsWith("feat") || lower.startsWith("ft.") || lower.startsWith("ft ") || lower.startsWith("with ")) {
                return
            }
            val norm = normalizeFull(trimmed)
            if (norm.length >= 3 && norm !in ignoredTokens && !norm.matches(Regex("""^(19|20)\d{2}$"""))) {
                qualifiers.add(norm)
            }
        }

        if (album.contains(":")) {
            addIfMeaningful(album.substringAfter(":"))
        }
        if (album.contains(" - ")) {
            addIfMeaningful(album.substringAfter(" - "))
        }

        val parenRegex = Regex("""[(\[]([^)\]]+)[)\]]""")
        for (src in listOf(album, title)) {
            for (match in parenRegex.findAll(src)) {
                addIfMeaningful(match.groupValues[1])
            }
        }

        return qualifiers.toList()
    }

    fun hasStrongVariantMarker(text: String): Boolean {
        val lower = text.lowercase()
        val markers = listOf(
            "remix", "acoustic", "slowed", "sped up", "instrumental",
            "karaoke", "nightcore", "8d", "mashup", "tribute",
            "dub mix", "club mix", "extended mix", "radio mix"
        )
        if (markers.any { lower.contains(it) }) return true
        return Regex("""\b(live|mix|cover)\b""").containsMatchIn(lower)
    }

    fun matchesEditionQualifier(normalizedCandidate: String, normalizedQualifier: String): Boolean {
        if (normalizedQualifier == "bonusedition" ||
            normalizedQualifier == "bonustrackversion" ||
            normalizedQualifier == "bonustracks"
        ) {
            val bonusAliases = listOf(
                "bonusedition",
                "bonustrackversion",
                "deluxeedition",
                "deluxeversion",
                "deluxe",
                "expandededition"
            )
            return bonusAliases.any { normalizedCandidate.contains(it) }
        }
        return normalizedCandidate.contains(normalizedQualifier)
    }

    fun isStrongVariantQualifier(normalizedQualifier: String): Boolean {
        val normMarkers = listOf(
            "remix", "acoustic", "slowed", "spedup", "instrumental",
            "karaoke", "nightcore", "8d", "mashup", "tribute",
            "dubmix", "clubmix", "extendedmix", "radiomix", "mix"
        )
        if (normMarkers.any { normalizedQualifier.contains(it) }) return true
        return normalizedQualifier == "live" ||
                normalizedQualifier.startsWith("liveat") ||
                normalizedQualifier.startsWith("livein") ||
                normalizedQualifier.startsWith("livefrom") ||
                normalizedQualifier.endsWith("live")
    }

    fun buildCleanItunesQuery(primaryArtist: String, text: String): String {
        var cleaned = cleanMediaNoise(text)
            .replace(Regex("""\s*-\s*(Single|EP|Album)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*[(\[]\s*(?:feat\.?|ft\.?|with)\b[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[()\[\]:]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        if (cleaned.isEmpty()) cleaned = text.trim()
        return "$primaryArtist $cleaned".replace(Regex("""\s+"""), " ").trim()
    }

    fun getItunesCountryOrder(): List<String> {
        val deviceCountry = Locale.getDefault().country.lowercase(Locale.US)
        val order = linkedSetOf<String>()
        if (deviceCountry.length == 2 && deviceCountry.all { it in 'a'..'z' }) {
            order.add(deviceCountry)
        }
        order.add("us")
        order.add("jp")
        return order.toList()
    }

    fun mergeVariants(primary: M3u8Variants?, secondary: M3u8Variants?): M3u8Variants? {
        val tall = primary?.tallUrl ?: secondary?.tallUrl
        val square = primary?.squareUrl ?: secondary?.squareUrl
        val merged = M3u8Variants(tallUrl = tall, squareUrl = square)
        return if (merged.isValid()) merged else null
    }

    fun getAppleAmpStorefronts(): List<String> {
        val deviceCountry = Locale.getDefault().country.lowercase(Locale.US)
        val order = linkedSetOf<String>()
        if (deviceCountry.length == 2 && deviceCountry.all { it in 'a'..'z' }) {
            order.add(deviceCountry)
        }
        order.add("us")
        return order.toList()
    }

    private fun appleAmpGet(url: String, bearer: String, net: ArtworkNetworkPolicy): AmpHttpOutcome {
        var conn: HttpURLConnection? = null
        return try {
            val timeoutMs = net.getNetworkTimeoutMs(5000)
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Authorization", "Bearer $bearer")
                setRequestProperty("Origin", "https://music.apple.com")
                setRequestProperty("Referer", "https://music.apple.com/")
                setRequestProperty("User-Agent", APPLE_DESKTOP_USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code == 401) {
                invalidateAppleWebToken(bearer)
                return AmpHttpOutcome(null, 401, "HTTP 401")
            }
            if (code !in 200..299) {
                return AmpHttpOutcome(null, code, "HTTP $code")
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            AmpHttpOutcome(body, code, null)
        } catch (_: Throwable) {
            AmpHttpOutcome(null, 0, "net err")
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {}
        }
    }

    private fun buildAppleAmpSearchTerm(primaryArtist: String, album: String, title: String): String {
        val parts = mutableListOf<String>()
        val cleanArtist = primaryArtist.trim()
        val cleanTitle = cleanMediaNoise(title)
        val cleanAlbum = cleanMediaNoise(album)
            .replace(Regex("""\s*-\s*(Single|EP|Album)\b""", RegexOption.IGNORE_CASE), "")
            .trim()

        if (cleanArtist.isNotEmpty()) parts.add(cleanArtist)
        if (cleanTitle.isNotEmpty()) {
            val titleNorm = normalizeFull(cleanTitle)
            val alreadyIn = parts.any {
                val pNorm = normalizeFull(it)
                pNorm.isNotEmpty() && titleNorm.isNotEmpty() && pNorm.contains(titleNorm)
            }
            if (!alreadyIn) parts.add(cleanTitle)
        }
        if (cleanAlbum.isNotEmpty()) {
            val albumNorm = normalizeFull(cleanAlbum)
            val combinedNorm = normalizeFull(parts.joinToString(" "))
            if (albumNorm.isNotEmpty() && !combinedNorm.contains(albumNorm)) {
                parts.add(cleanAlbum)
            }
        }
        return parts.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
    }

    private fun extractVideoUrlFromEditorialNode(node: JSONObject?): String? {
        if (node == null) return null
        val keys = listOf("video", "videoUrl", "hlsUrl", "url")
        for (k in keys) {
            val v = node.optString(k, "").trim()
            if (v.startsWith("https://", ignoreCase = true) && v.contains(".m3u8", ignoreCase = true)) {
                return v
            }
        }
        return null
    }

    private fun extractM3u8FromEditorialVideoJson(videoObj: JSONObject?): M3u8Variants? {
        if (videoObj == null) return null
        val tallUrl = extractVideoUrlFromEditorialNode(videoObj.optJSONObject("motionDetailTall"))
            ?: extractVideoUrlFromEditorialNode(videoObj.optJSONObject("motionTallVideo3x4"))
        val squareUrl = extractVideoUrlFromEditorialNode(videoObj.optJSONObject("motionDetailSquare"))
            ?: extractVideoUrlFromEditorialNode(videoObj.optJSONObject("motionSquareVideo1x1"))
            ?: extractVideoUrlFromEditorialNode(videoObj.optJSONObject("motionDetailRaw"))
        val variants = M3u8Variants(tallUrl = tallUrl, squareUrl = squareUrl)
        return if (variants.isValid()) variants else null
    }

    private fun formatAppleArtworkUrl1000(artworkObj: JSONObject?): String? {
        val raw = artworkObj?.optString("url", "")?.trim() ?: ""
        if (raw.isEmpty()) return null
        return raw
            .replace("{w}x{h}", "1000x1000")
            .replace("{w}", "1000")
            .replace("{h}", "1000")
            .replace("{f}", "jpg")
    }

    private fun extractAlbumIdFromAmpSong(songObj: JSONObject, attrs: JSONObject): String? {
        val relAlbums = songObj.optJSONObject("relationships")
            ?.optJSONObject("albums")
            ?.optJSONArray("data")
        if (relAlbums != null && relAlbums.length() > 0) {
            val relId = relAlbums.optJSONObject(0)?.optString("id", "")?.trim() ?: ""
            if (relId.isNotEmpty() && !relId.startsWith("pl.", ignoreCase = true)) {
                return relId
            }
        }
        val songUrl = attrs.optString("url", "").trim()
        if (songUrl.isNotEmpty()) {
            val match = Regex("""/album/[^/]+/([^/?#]+)""").find(songUrl)
            val parsedId = match?.groupValues?.get(1)?.trim() ?: ""
            if (parsedId.isNotEmpty() && !parsedId.startsWith("pl.", ignoreCase = true)) {
                return parsedId
            }
        }
        return null
    }

    private fun scoreAppleAmpSong(
        hitName: String,
        hitArtist: String,
        hitAlbum: String,
        primaryArtist: String,
        secondaryArtists: List<String>,
        cleanedAlbum: String,
        cleanedTitle: String,
        editionQualifiers: List<String>,
        strongVariantQualifiers: List<String>,
        expAlbumFull: String,
        expTitleFull: String,
        expAlbumBase: String,
        expTitleBase: String,
        expectedHasVariant: Boolean
    ): Int? {
        if (isCompilationOrPlaylistName(hitName) || isCompilationOrPlaylistName(hitAlbum)) {
            return null
        }
        if (hitArtist.isBlank() || !isArtistMatch(primaryArtist, hitArtist)) {
            return null
        }

        val foundAlbumFull = normalizeFull(hitAlbum)
        val foundTrackFull = normalizeFull(hitName)
        val foundAlbumBase = normalizeBase(hitAlbum)
        val foundTrackBase = normalizeBase(hitName)
        val foundCombinedFull = "$foundAlbumFull $foundTrackFull"
        val foundArtistAndTrackFull = "${normalizeFull(hitArtist)} $foundTrackFull"

        if (strongVariantQualifiers.isNotEmpty()) {
            val candidateHasVariant = hasStrongVariantMarker("$hitAlbum $hitName")
            val matchesSpecificVariant = strongVariantQualifiers.any { foundCombinedFull.contains(it) }
            if (!candidateHasVariant && !matchesSpecificVariant) {
                return null
            }
        }

        var score = 10

        // Título
        if (expTitleFull.isNotEmpty()) {
            when {
                foundTrackFull == expTitleFull -> score += 40
                expTitleBase.isNotEmpty() && foundTrackBase == expTitleBase -> score += 25
                (foundTrackFull.isNotEmpty() && (foundTrackFull.contains(expTitleFull) || expTitleFull.contains(foundTrackFull))) ||
                        isTextMatch(cleanedTitle, hitName) -> score += 12
                else -> score -= 25
            }
        }

        // Álbum (quando informado)
        if (expAlbumFull.isNotEmpty()) {
            when {
                foundAlbumFull == expAlbumFull -> score += 60
                foundAlbumFull.isNotEmpty() && (foundAlbumFull.contains(expAlbumFull) || expAlbumFull.contains(foundAlbumFull)) -> score += 40
                expAlbumBase.isNotEmpty() && foundAlbumBase == expAlbumBase -> score += 25
                isTextMatch(cleanedAlbum, hitAlbum) -> score += 15
                else -> if (expAlbumBase.isNotEmpty() && expAlbumBase != expTitleBase) {
                    score -= 75
                }
            }
        }

        // Edições e qualificadores
        if (editionQualifiers.isNotEmpty()) {
            for (qual in editionQualifiers) {
                if (matchesEditionQualifier(foundCombinedFull, qual)) {
                    score += 35
                } else {
                    score -= 40
                }
            }
        } else {
            if (expAlbumFull.isNotEmpty() &&
                foundAlbumFull != expAlbumFull &&
                extractEditionQualifiers(hitAlbum, "").isNotEmpty()
            ) {
                score -= 35
            }
        }

        if (editionQualifiers.none { it.contains("anniversary") } &&
            foundCombinedFull.contains("anniversary")
        ) {
            score -= 25
        }

        if (!expectedHasVariant && hasStrongVariantMarker("$hitAlbum $hitName")) {
            score -= 40
        }

        val editionWords = listOf("deluxe", "expanded", "remastered", "remix", "version", "edit", "mix", "bonus")
        val expectedLower = "$cleanedAlbum $cleanedTitle".lowercase(Locale.ROOT)
        val foundLower = "$hitAlbum $hitName".lowercase(Locale.ROOT)
        for (word in editionWords) {
            val wordRegex = Regex("""\b$word\b""")
            val inExpected = wordRegex.containsMatchIn(expectedLower)
            val inFound = wordRegex.containsMatchIn(foundLower)
            if (inExpected && inFound) {
                score += 5
            } else if (inExpected != inFound) {
                score -= 3
            }
        }

        // Artistas secundários
        if (secondaryArtists.isNotEmpty()) {
            for (secArtist in secondaryArtists) {
                if (foundArtistAndTrackFull.contains(secArtist)) {
                    score += 15
                } else {
                    score -= 8
                }
            }
        }

        return if (score >= 25) score else null
    }

    fun queryAppleAmpCatalog(
        rawArtist: String,
        primaryArtist: String,
        album: String,
        title: String,
        net: ArtworkNetworkPolicy
    ): AmpQueryOutcome {
        if (net.isDeviceOffline()) return AmpQueryOutcome(null, null, "offline")
        val tokenOutcome = getOrFetchAppleWebToken(net.getNetworkTimeoutMs(5000)) {
            net.onHttpResponse()
        }
        var currentBearer = tokenOutcome.token
            ?: return AmpQueryOutcome(null, null, tokenOutcome.failReason ?: "no token")
        var hasRetried401 = false

        fun ampGetWithSingle401Retry(url: String): AmpHttpOutcome {
            val firstResp = appleAmpGet(url, currentBearer, net)
            if (firstResp.httpCode != 401 || hasRetried401 || net.isDeviceOffline()) {
                return firstResp
            }
            hasRetried401 = true
            Log.d("BlurWallpaper", "Apple AMP HTTP 401 -> tentando renovação única imediata do token.")
            val refreshed = getOrFetchAppleWebToken(net.getNetworkTimeoutMs(5000)) {
                net.onHttpResponse()
            }
            val newToken = refreshed.token
            if (newToken.isNullOrEmpty() || newToken == currentBearer) {
                val reason = refreshed.failReason ?: "no token"
                return AmpHttpOutcome(null, 401, "HTTP 401 ($reason)")
            }
            currentBearer = newToken
            val retryResp = appleAmpGet(url, currentBearer, net)
            return if (retryResp.httpCode == 401) {
                AmpHttpOutcome(null, 401, "HTTP 401 (retry)")
            } else {
                retryResp
            }
        }

        val cleanedAlbum = cleanMediaNoise(album)
        val cleanedTitle = cleanMediaNoise(title)
        val searchTerm = buildAppleAmpSearchTerm(primaryArtist, cleanedAlbum, cleanedTitle)
        if (searchTerm.isBlank()) return AmpQueryOutcome(null, null, "empty query")

        val secondaryArtists = extractSecondaryArtists(rawArtist)
        val editionQualifiers = extractEditionQualifiers(cleanedAlbum, cleanedTitle)
        val strongVariantQualifiers = editionQualifiers.filter { isStrongVariantQualifier(it) }
        val expAlbumFull = normalizeFull(cleanedAlbum)
        val expTitleFull = normalizeFull(cleanedTitle)
        val expAlbumBase = normalizeBase(cleanedAlbum)
        val expTitleBase = normalizeBase(cleanedTitle)
        val expectedHasVariant = hasStrongVariantMarker("$cleanedAlbum $cleanedTitle")
        val requireExplicitAlbumMatch = expAlbumBase.isNotEmpty() && expAlbumBase != expTitleBase

        val encTerm = URLEncoder.encode(searchTerm, "UTF-8")
        val storefronts = getAppleAmpStorefronts()
        val triedStorefronts = mutableListOf<String>()
        var sawUnauthorized = false
        var hadSearchResponse = false
        var lastHttpErrorTag: String? = null
        var totalHits = 0
        var passedScoreHits = 0

        for (storefront in storefronts) {
            if (net.isDeviceOffline()) break
            triedStorefronts.add(storefront)
            val searchUrl = "https://amp-api.music.apple.com/v1/catalog/$storefront/search?term=$encTerm&types=songs&limit=10&extend=editorialVideo&include=albums"
            val searchResp = ampGetWithSingle401Retry(searchUrl)
            if (searchResp.httpCode == 401) {
                sawUnauthorized = true
                lastHttpErrorTag = searchResp.errorTag ?: "HTTP 401"
                break
            }
            val searchBody = searchResp.body
            if (searchBody == null) {
                lastHttpErrorTag = searchResp.errorTag
                continue
            }
            hadSearchResponse = true

            val songsData = try {
                JSONObject(searchBody)
                    .optJSONObject("results")
                    ?.optJSONObject("songs")
                    ?.optJSONArray("data")
            } catch (_: Throwable) {
                null
            } ?: continue

            totalHits += songsData.length()

            val scoredHits = mutableListOf<ScoredAmpSong>()
            for (i in 0 until songsData.length()) {
                val songObj = songsData.optJSONObject(i) ?: continue
                val attrs = songObj.optJSONObject("attributes") ?: continue
                val hitName = attrs.optString("name", "").trim()
                val hitArtist = attrs.optString("artistName", "").trim()
                val hitAlbum = attrs.optString("albumName", "").trim()

                val score = scoreAppleAmpSong(
                    hitName = hitName,
                    hitArtist = hitArtist,
                    hitAlbum = hitAlbum,
                    primaryArtist = primaryArtist,
                    secondaryArtists = secondaryArtists,
                    cleanedAlbum = cleanedAlbum,
                    cleanedTitle = cleanedTitle,
                    editionQualifiers = editionQualifiers,
                    strongVariantQualifiers = strongVariantQualifiers,
                    expAlbumFull = expAlbumFull,
                    expTitleFull = expTitleFull,
                    expAlbumBase = expAlbumBase,
                    expTitleBase = expTitleBase,
                    expectedHasVariant = expectedHasVariant
                ) ?: continue

                scoredHits.add(
                    ScoredAmpSong(
                        songObj = songObj,
                        hitName = hitName,
                        hitArtist = hitArtist,
                        hitAlbum = hitAlbum,
                        score = score
                    )
                )
            }

            if (scoredHits.isEmpty()) continue
            passedScoreHits += scoredHits.size
            scoredHits.sortByDescending { it.score }

            for (candidate in scoredHits) {
                if (candidate.score < 25) break

                // Dupla validação antes de aceitar o candidato
                if (!isArtistMatch(primaryArtist, candidate.hitArtist)) continue
                if (cleanedTitle.isNotEmpty() && !isTextMatch(cleanedTitle, candidate.hitName)) continue
                if (requireExplicitAlbumMatch && !isTextMatch(cleanedAlbum, candidate.hitAlbum)) continue

                val attrs = candidate.songObj.optJSONObject("attributes") ?: continue
                val songArtUrl = formatAppleArtworkUrl1000(attrs.optJSONObject("artwork"))

                // 1. Checar editorialVideo inline na música
                val inlineSongVideo = extractM3u8FromEditorialVideoJson(attrs.optJSONObject("editorialVideo"))
                if (inlineSongVideo != null) {
                    return AmpQueryOutcome(
                        result = AmpLookupResult(
                            variants = inlineSongVideo,
                            staticArtworkUrl = songArtUrl,
                            matchedAlbumName = candidate.hitAlbum.ifEmpty { null },
                            confirmedStatic = false
                        ),
                        storefront = storefront,
                        failTag = null
                    )
                }

                // 2. Checar editorialVideo inline no álbum incluído em relationships.albums.data[0]
                val relAlbumObj = candidate.songObj.optJSONObject("relationships")
                    ?.optJSONObject("albums")
                    ?.optJSONArray("data")
                    ?.optJSONObject(0)
                val relAlbumAttrs = relAlbumObj?.optJSONObject("attributes")
                val inlineRelAlbumVideo = extractM3u8FromEditorialVideoJson(relAlbumAttrs?.optJSONObject("editorialVideo"))
                if (inlineRelAlbumVideo != null) {
                    val relAlbumArt = formatAppleArtworkUrl1000(relAlbumAttrs?.optJSONObject("artwork")) ?: songArtUrl
                    val relAlbumName = relAlbumAttrs?.optString("name", "")?.trim().orEmpty().ifEmpty { candidate.hitAlbum }
                    return AmpQueryOutcome(
                        result = AmpLookupResult(
                            variants = inlineRelAlbumVideo,
                            staticArtworkUrl = relAlbumArt,
                            matchedAlbumName = relAlbumName.ifEmpty { null },
                            confirmedStatic = false
                        ),
                        storefront = storefront,
                        failTag = null
                    )
                }

                // 3. Buscar o álbum exato por ID com extend=editorialVideo
                val albumId = extractAlbumIdFromAmpSong(candidate.songObj, attrs)
                if (!albumId.isNullOrEmpty() && !net.isDeviceOffline()) {
                    val albumUrl = "https://amp-api.music.apple.com/v1/catalog/$storefront/albums/$albumId?extend=editorialVideo"
                    val albumResp = ampGetWithSingle401Retry(albumUrl)
                    if (albumResp.httpCode == 401) {
                        sawUnauthorized = true
                        lastHttpErrorTag = albumResp.errorTag ?: "HTTP 401"
                        break
                    }
                    val albumBody = albumResp.body
                    if (albumBody != null) {
                        val albumData = try {
                            JSONObject(albumBody).optJSONArray("data")?.optJSONObject(0)
                        } catch (_: Throwable) {
                            null
                        }
                        val albumAttrs = albumData?.optJSONObject("attributes")
                        if (albumAttrs != null) {
                            val albumName = albumAttrs.optString("name", "").trim().ifEmpty { candidate.hitAlbum }
                            val albumArtUrl = formatAppleArtworkUrl1000(albumAttrs.optJSONObject("artwork")) ?: songArtUrl
                            val albumVariants = extractM3u8FromEditorialVideoJson(albumAttrs.optJSONObject("editorialVideo"))
                            if (albumVariants != null) {
                                return AmpQueryOutcome(
                                    result = AmpLookupResult(
                                        variants = albumVariants,
                                        staticArtworkUrl = albumArtUrl,
                                        matchedAlbumName = albumName.ifEmpty { null },
                                        confirmedStatic = false
                                    ),
                                    storefront = storefront,
                                    failTag = null
                                )
                            }
                            // Álbum exato existe na Apple e não tem editorialVideo -> estático confirmado
                            return AmpQueryOutcome(
                                result = AmpLookupResult(
                                    variants = null,
                                    staticArtworkUrl = albumArtUrl,
                                    matchedAlbumName = albumName.ifEmpty { null },
                                    confirmedStatic = true
                                ),
                                storefront = storefront,
                                failTag = null
                            )
                        }
                    } else if (albumResp.errorTag != null) {
                        lastHttpErrorTag = "album ${albumResp.errorTag}"
                    }
                }
            }
            if (sawUnauthorized) break
        }

        val sfTag = triedStorefronts.joinToString("/")
        val failTag = when {
            sawUnauthorized -> lastHttpErrorTag ?: "HTTP 401"
            !hadSearchResponse && lastHttpErrorTag != null ->
                if (sfTag.isNotEmpty()) "$lastHttpErrorTag $sfTag" else lastHttpErrorTag
            lastHttpErrorTag != null && passedScoreHits > 0 ->
                if (sfTag.isNotEmpty()) "$lastHttpErrorTag $sfTag" else lastHttpErrorTag
            totalHits == 0 ->
                if (sfTag.isNotEmpty()) "no match $sfTag" else "no match"
            passedScoreHits == 0 ->
                if (sfTag.isNotEmpty()) "no match $sfTag" else "no match"
            else ->
                if (sfTag.isNotEmpty()) "no match $sfTag" else "no match"
        }
        Log.d("BlurWallpaper", "Apple AMP fallback -> $failTag (artist=$primaryArtist, album=$cleanedAlbum, title=$cleanedTitle)")
        return AmpQueryOutcome(null, sfTag.ifEmpty { null }, failTag)
    }

    fun queryDeezerCoverUrl(
        primaryArtist: String,
        album: String,
        title: String,
        net: ArtworkNetworkPolicy
    ): String {
        if (net.isDeviceOffline()) return ""
        val cleanTitle = cleanMediaNoise(title).replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
        val cleanAlbum = cleanMediaNoise(album).replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()

        // 1ª tentativa: busca estruturada artist:"..." track:"..."
        if (primaryArtist.isNotBlank() && cleanTitle.isNotBlank()) {
            val safeArt = primaryArtist.replace("\"", "")
            val safeTrk = cleanTitle.replace("\"", "")
            val structuredQuery = "artist:\"$safeArt\" track:\"$safeTrk\""
            val firstCover = fetchBestDeezerCoverFromQuery(structuredQuery, primaryArtist, album, title, net)
            if (firstCover.isNotEmpty()) return firstCover
        }

        if (net.isDeviceOffline()) return ""

        // 2ª tentativa (fallback): busca ampla por artista + álbum/faixa
        val cleanAlbumOrTitle = cleanAlbum.ifEmpty { cleanTitle }
        val fallbackQuery = "$primaryArtist $cleanAlbumOrTitle".replace(Regex("""\s+"""), " ").trim()
        if (fallbackQuery.isNotBlank()) {
            return fetchBestDeezerCoverFromQuery(fallbackQuery, primaryArtist, album, title, net)
        }
        return ""
    }

    private fun fetchBestDeezerCoverFromQuery(
        queryText: String,
        primaryArtist: String,
        album: String,
        title: String,
        net: ArtworkNetworkPolicy
    ): String {
        return try {
            val encodedQ = URLEncoder.encode(queryText, "UTF-8")
            val url = URL("https://api.deezer.com/search?q=$encodedQ&limit=8")
            val timeoutMs = net.getNetworkTimeoutMs(5000)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) return ""

            val body = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(body)
            val data = json.optJSONArray("data") ?: return ""

            val expAlbumBase = normalizeBase(album)
            val expTitleBase = normalizeBase(title)
            val requireExplicitAlbumMatch = expAlbumBase.isNotEmpty() && expAlbumBase != expTitleBase
            val expectedHasVariant = hasStrongVariantMarker("$album $title")
            var bestUrl = ""
            var bestScore = Int.MIN_VALUE

            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val foundArtist = item.optJSONObject("artist")?.optString("name", "")?.trim() ?: ""
                val foundTrack = item.optString("title", "").trim()
                val albumObj = item.optJSONObject("album")
                val foundAlbum = albumObj?.optString("title", "")?.trim() ?: ""

                val artistOk = isArtistMatch(primaryArtist, foundArtist)
                val albumMatches = album.isNotEmpty() && isTextMatch(album, foundAlbum)
                val contentOk = if (requireExplicitAlbumMatch) {
                    albumMatches
                } else {
                    albumMatches ||
                            (title.isNotEmpty() && isTextMatch(title, foundTrack)) ||
                            (title.isNotEmpty() && isTextMatch(title, foundAlbum))
                }

                if (!artistOk || !contentOk) continue

                val coverXl = albumObj?.optString("cover_xl", "")?.trim() ?: ""
                val coverBig = albumObj?.optString("cover_big", "")?.trim() ?: ""
                val coverUrl = coverXl.ifEmpty { coverBig }
                if (coverUrl.isEmpty()) continue

                var score = 0
                if (coverXl.isNotEmpty()) score += 20
                if (album.isNotEmpty() && isTextMatch(album, foundAlbum)) score += 60
                if (title.isNotEmpty() && isTextMatch(title, foundTrack)) score += 50
                if (!expectedHasVariant && hasStrongVariantMarker("$foundAlbum $foundTrack")) score -= 45

                if (score > bestScore) {
                    bestScore = score
                    bestUrl = coverUrl
                }
            }
            bestUrl
        } catch (_: Throwable) {
            ""
        }
    }

    fun queryItunesCatalog(
        rawArtist: String,
        primaryArtist: String,
        album: String,
        title: String,
        net: ArtworkNetworkPolicy
    ): ItunesCandidate? {
        if (net.isDeviceOffline()) return null

        val secondaryArtists = extractSecondaryArtists(rawArtist)
        val editionQualifiers = extractEditionQualifiers(album, title)

        val firstQuery = buildCleanItunesQuery(primaryArtist, if (album.isNotEmpty()) album else title)
        var bestCandidate = fetchBestItunesCandidate(
            queryText = firstQuery,
            primaryArtist = primaryArtist,
            secondaryArtists = secondaryArtists,
            album = album,
            title = title,
            editionQualifiers = editionQualifiers,

            net = net
        )

        val confidenceThreshold = if (editionQualifiers.isNotEmpty()) 130 else 80
        if (bestCandidate != null && bestCandidate.score >= confidenceThreshold) {
            return bestCandidate
        }

        if (net.isDeviceOffline()) return bestCandidate

        if (album.isNotEmpty() && title.isNotEmpty() && !album.equals(title, ignoreCase = true)) {
            val secondQuery = buildCleanItunesQuery(primaryArtist, title)
            if (secondQuery != firstQuery && secondQuery.isNotBlank()) {
                val secondCandidate = fetchBestItunesCandidate(
                    queryText = secondQuery,
                    primaryArtist = primaryArtist,
                    secondaryArtists = secondaryArtists,
                    album = album,
                    title = title,
                    editionQualifiers = editionQualifiers,

                    net = net
                )
                if (secondCandidate != null && (bestCandidate == null || secondCandidate.score > bestCandidate.score)) {
                    bestCandidate = secondCandidate
                }
            }
        }

        if (bestCandidate == null && !net.isDeviceOffline()) {
            val cleanAlbum = album.replace(Regex("""\s*[(\[].*?[)\]]"""), "").substringBefore(":").trim()
            val cleanTitle = title.replace(Regex("""\s*[(\[].*?[)\]]"""), "").trim()
            val fallbackQuery = buildCleanItunesQuery(primaryArtist, if (cleanAlbum.isNotEmpty()) cleanAlbum else cleanTitle)
            if (fallbackQuery != firstQuery && fallbackQuery.isNotBlank()) {
                bestCandidate = fetchBestItunesCandidate(
                    queryText = fallbackQuery,
                    primaryArtist = primaryArtist,
                    secondaryArtists = secondaryArtists,
                    album = album,
                    title = title,
                    editionQualifiers = editionQualifiers,

                    net = net
                )
            }
        }

        return bestCandidate
    }

    private fun fetchBestItunesCandidate(
        queryText: String,
        primaryArtist: String,
        secondaryArtists: List<String>,
        album: String,
        title: String,
        editionQualifiers: List<String>,
        net: ArtworkNetworkPolicy
    ): ItunesCandidate? {
        if (queryText.isBlank()) return null
        val countries = getItunesCountryOrder()
        val goodEnoughThreshold = if (editionQualifiers.isNotEmpty()) 130 else 80
        var overallBest: ItunesCandidate? = null

        for (country in countries) {
            if (net.isDeviceOffline()) break
            val candidate = fetchBestItunesCandidateForCountry(
                queryText = queryText,
                countryCode = country,
                primaryArtist = primaryArtist,
                secondaryArtists = secondaryArtists,
                album = album,
                title = title,
                editionQualifiers = editionQualifiers,

                net = net
            )
            if (candidate != null && (overallBest == null || candidate.score > overallBest.score)) {
                overallBest = candidate
            }
            if (overallBest != null && overallBest.score >= goodEnoughThreshold) {
                return overallBest
            }
        }

        return overallBest
    }

    private fun fetchBestItunesCandidateForCountry(
        queryText: String,
        countryCode: String,
        primaryArtist: String,
        secondaryArtists: List<String>,
        album: String,
        title: String,
        editionQualifiers: List<String>,
        net: ArtworkNetworkPolicy
    ): ItunesCandidate? {
        return try {
            val term = URLEncoder.encode(queryText, "UTF-8")
            val url = URL("https://itunes.apple.com/search?term=$term&country=$countryCode&entity=song&limit=25")
            val timeoutMs = net.getNetworkTimeoutMs(5000)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) return null

            val body = conn.inputStream.bufferedReader().readText()
            val json = JSONObject(body)
            val results = json.optJSONArray("results") ?: return null

            val expAlbumFull = normalizeFull(album)
            val expTitleFull = normalizeFull(title)
            val expAlbumBase = normalizeBase(album)
            val expTitleBase = normalizeBase(title)
            val expectedHasVariant = hasStrongVariantMarker("$album $title")
            val strongVariantQualifiers = editionQualifiers.filter { isStrongVariantQualifier(it) }

            var best: ItunesCandidate? = null

            for (i in 0 until results.length()) {
                val item = results.getJSONObject(i)
                val foundArtist = item.optString("artistName", "")
                val foundTrack = item.optString("trackName", "")
                val foundAlbum = item.optString("collectionName", "")

                if (isCompilationOrPlaylistName(foundTrack) || isCompilationOrPlaylistName(foundAlbum)) continue

                val artistOk = isArtistMatch(primaryArtist, foundArtist)
                val contentOk = (album.isNotEmpty() && isTextMatch(album, foundAlbum)) ||
                        (title.isNotEmpty() && isTextMatch(title, foundTrack)) ||
                        (title.isNotEmpty() && isTextMatch(title, foundAlbum))

                if (!artistOk || !contentOk) continue

                val foundAlbumFull = normalizeFull(foundAlbum)
                val foundTrackFull = normalizeFull(foundTrack)
                val foundAlbumBase = normalizeBase(foundAlbum)
                val foundTrackBase = normalizeBase(foundTrack)
                val foundCombinedFull = "$foundAlbumFull $foundTrackFull"
                val foundArtistAndTrackFull = "${normalizeFull(foundArtist)} $foundTrackFull"

                if (strongVariantQualifiers.isNotEmpty()) {
                    val candidateHasVariant = hasStrongVariantMarker("$foundAlbum $foundTrack")
                    val matchesSpecificVariant = strongVariantQualifiers.any { foundCombinedFull.contains(it) }
                    if (!candidateHasVariant && !matchesSpecificVariant) {
                        continue
                    }
                }

                var score = 0

                if (expAlbumFull.isNotEmpty()) {
                    when {
                        foundAlbumFull == expAlbumFull -> score += 120
                        foundAlbumFull.contains(expAlbumFull) -> score += 85
                        expAlbumBase.isNotEmpty() && foundAlbumBase == expAlbumBase -> score += 45
                        isTextMatch(album, foundAlbum) -> score += 25
                        else -> if (expAlbumBase.isNotEmpty() && expAlbumBase != expTitleBase) {
                            score -= 75
                        }
                    }
                }

                if (expTitleFull.isNotEmpty()) {
                    when {
                        foundTrackFull == expTitleFull -> score += 90
                        foundTrackFull.contains(expTitleFull) -> score += 65
                        expTitleBase.isNotEmpty() && foundTrackBase == expTitleBase -> score += 35
                        isTextMatch(title, foundTrack) -> score += 20
                    }
                }

                if (editionQualifiers.isNotEmpty()) {
                    for (qual in editionQualifiers) {
                        if (matchesEditionQualifier(foundCombinedFull, qual)) {
                            score += 75
                        } else {
                            score -= 70
                        }
                    }
                } else {
                    if (expAlbumFull.isNotEmpty() &&
                        foundAlbumFull != expAlbumFull &&
                        extractEditionQualifiers(foundAlbum, "").isNotEmpty()
                    ) {
                        score -= 65
                    }
                    if (!expectedHasVariant && hasStrongVariantMarker("$foundAlbum $foundTrack")) {
                        score -= 55
                    }
                }

                if (editionQualifiers.none { it.contains("anniversary") } &&
                    foundCombinedFull.contains("anniversary")
                ) {
                    score -= 25
                }

                if (secondaryArtists.isNotEmpty()) {
                    for (secArtist in secondaryArtists) {
                        if (foundArtistAndTrackFull.contains(secArtist)) {
                            score += 35
                        } else {
                            score -= 12
                        }
                    }
                }

                val lowerFoundAll = "$foundArtist $foundAlbum $foundTrack".lowercase()
                if (!expectedHasVariant && (lowerFoundAll.contains("karaoke") || lowerFoundAll.contains("tribute"))) {
                    score -= 100
                }

                val rawCollectionUrl = item.optString("collectionViewUrl", "")
                val cleanCollectionUrl = rawCollectionUrl.substringBefore("?")
                val art100 = item.optString("artworkUrl100", "")
                val highResArt = if (art100.isNotEmpty()) art100.replace("100x100bb", "1000x1000bb") else ""

                if (foundAlbum.isNotEmpty() || cleanCollectionUrl.isNotEmpty() || highResArt.isNotEmpty()) {
                    val candidate = ItunesCandidate(
                        albumName = foundAlbum,
                        collectionViewUrl = cleanCollectionUrl,
                        artworkUrl = highResArt,
                        score = score
                    )
                    if (best == null || candidate.score > best.score) {
                        best = candidate
                    }
                }
            }

            if (best != null && best.score < 20) {
                return null
            }

            best
        } catch (_: Throwable) {
            null
        }
    }

    private fun isTallM3u8Url(url: String): Boolean {
        return url.contains("1080x1440") ||
                url.contains("768x1024") ||
                url.contains("2160x2880") ||
                url.contains("1440x1920") ||
                url.contains("tall", ignoreCase = true) ||
                url.contains("3x4", ignoreCase = true)
    }

    private fun isSquareM3u8Url(url: String): Boolean {
        return url.contains("1080x1080") ||
                url.contains("2160x2160") ||
                url.contains("1440x1440") ||
                url.contains("768x768") ||
                url.contains("960x960") ||
                url.contains("square", ignoreCase = true) ||
                url.contains("1x1", ignoreCase = true)
    }

    fun extractM3u8VariantsFromBody(rawBody: String): M3u8Variants? {
        val normalized = rawBody
            .replace("\\/", "/")
            .replace("\\u002F", "/")
            .replace("&amp;", "&")

        // 1. Busca direta ou aninhada em JSON por chaves explícitas de 1:1 (square) e 3:4 (tall)
        val squareContextRegex = Regex(
            """"(?:url_square|square_url|squareUrl|editorialVideoSquare|motionDetailSquare|motionSquareVideo1x1|video_square|square|1x1)"\s*:\s*(?:\{[^{}]{0,400}?)?"(https://[^\s"'<>\\]+\.m3u8)"""" ,
            RegexOption.IGNORE_CASE
        )
        val tallContextRegex = Regex(
            """"(?:url_tall|tall_url|tallUrl|editorialVideoTall|motionDetailTall|motionTallVideo3x4|video_tall|tall|3x4)"\s*:\s*(?:\{[^{}]{0,400}?)?"(https://[^\s"'<>\\]+\.m3u8)"""" ,
            RegexOption.IGNORE_CASE
        )

        var squareUrl = squareContextRegex.find(normalized)?.groupValues?.get(1)
        var tallUrl = tallContextRegex.find(normalized)?.groupValues?.get(1)

        // 2. Fallback por padrão na URL + dedução de par distinto (quando existem 2 streams .m3u8)
        val allMatches = Regex("""https://[^\s"'<>\\]+\.m3u8""")
            .findAll(normalized)
            .map { it.value }
            .distinct()
            .toList()

        if (tallUrl.isNullOrEmpty()) {
            tallUrl = allMatches.firstOrNull { isTallM3u8Url(it) }
        }
        if (squareUrl.isNullOrEmpty()) {
            squareUrl = allMatches.firstOrNull { isSquareM3u8Url(it) && it != tallUrl }
        }

        if (!tallUrl.isNullOrEmpty() && squareUrl.isNullOrEmpty()) {
            squareUrl = allMatches.firstOrNull { it != tallUrl && !isTallM3u8Url(it) }
        } else if (!squareUrl.isNullOrEmpty() && tallUrl.isNullOrEmpty()) {
            tallUrl = allMatches.firstOrNull { it != squareUrl && !isSquareM3u8Url(it) }
        } else if (tallUrl.isNullOrEmpty() && squareUrl.isNullOrEmpty()) {
            tallUrl = allMatches.lastOrNull()
            if (allMatches.size >= 2) {
                squareUrl = allMatches.firstOrNull { it != tallUrl }
            }
        }

        val variants = M3u8Variants(tallUrl = tallUrl, squareUrl = squareUrl)
        return if (variants.isValid()) variants else null
    }

    fun requestM3u8FromEndpoint(
        urlString: String,
        expectedArtist: String,
        expectedAlbumOrTitle: String,
        expectedEditionQualifiers: List<String> = emptyList(),
        net: ArtworkNetworkPolicy
    ): M3u8Variants? {
        return try {
            val timeoutMs = net.getNetworkTimeoutMs(4500)
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "Mozilla/5.0")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) return null

            val body = conn.inputStream.bufferedReader().readText()

            val artistRegex = Regex(""""(?:artist|artistName|artist_name)"\s*:\s*"([^"]+)"""")
            val returnedArtist = artistRegex.find(body)?.groupValues?.get(1)?.trim()
            if (!returnedArtist.isNullOrEmpty() && !isArtistMatch(expectedArtist, returnedArtist)) return null

            val albumRegex = Regex(""""(?:album|albumName|album_name|collectionName|title)"\s*:\s*"([^"]+)"""")
            val returnedAlbum = albumRegex.find(body)?.groupValues?.get(1)?.trim()
            if (!returnedAlbum.isNullOrEmpty()) {
                if (expectedAlbumOrTitle.isNotEmpty() && !isTextMatch(expectedAlbumOrTitle, returnedAlbum)) return null
                if (expectedEditionQualifiers.isNotEmpty()) {
                    val normRetAlbum = normalizeFull(returnedAlbum)
                    val editionMatched = expectedEditionQualifiers.any { matchesEditionQualifier(normRetAlbum, it) }
                    if (!editionMatched) return null
                } else if (expectedAlbumOrTitle.isNotEmpty() &&
                    extractEditionQualifiers(returnedAlbum, "").isNotEmpty()
                ) {
                    return null
                }
            }

            extractM3u8VariantsFromBody(body)
        } catch (_: Throwable) {
            null
        }
    }

    fun extractM3u8FromAppleMusicPage(collectionViewUrl: String, net: ArtworkNetworkPolicy): M3u8Variants? {
        return try {
            val appleMusicUrl = collectionViewUrl.replace("itunes.apple.com", "music.apple.com").trim()
            val timeoutMs = net.getNetworkTimeoutMs(5500)
            val conn = (URL(appleMusicUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }

            val code = conn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) return null

            val html = conn.inputStream.bufferedReader().readText()
            val stopMarkers = listOf(
                "track-list",
                "track-list-footer",
                "other-versions",
                "more-by-artist",
                "you-might-also-like",
                "see-also",
                "related-albums"
            )
            val headerSectionIdx = html.indexOf("album-detail-header-section", ignoreCase = true)
            val headerSlice = if (headerSectionIdx >= 0) {
                val endIdx = stopMarkers
                    .map { html.indexOf(it, startIndex = headerSectionIdx + 1, ignoreCase = true) }
                    .filter { it > headerSectionIdx }
                    .minOrNull() ?: html.length
                html.substring(headerSectionIdx, endIdx)
            } else {
                val searchBase = html.indexOf("serialized-server-data", ignoreCase = true).let { if (it >= 0) it else 0 }
                val firstStopIdx = stopMarkers
                    .map { html.indexOf(it, startIndex = searchBase, ignoreCase = true) }
                    .filter { it > searchBase }
                    .minOrNull() ?: html.length
                val editorialIdx = html.indexOf("editorialVideo", startIndex = searchBase, ignoreCase = true)
                if (editorialIdx in searchBase until firstStopIdx) {
                    html.substring(editorialIdx, firstStopIdx)
                } else {
                    null
                }
            }
            if (headerSlice.isNullOrEmpty()) return null
            extractM3u8VariantsFromBody(headerSlice)
        } catch (e: Throwable) {
            Log.e("BlurWallpaper", "Erro no fallback da página da Apple", e)
            null
        }
    }

    fun downloadBitmapFromUrl(imageUrl: String, net: ArtworkNetworkPolicy): Bitmap? {
        var imgConn: HttpURLConnection? = null
        return try {
            val timeoutMs = net.getNetworkTimeoutMs(5500)
            imgConn = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val code = imgConn.responseCode
            net.onHttpResponse()
            if (code !in 200..299) return null

            val expectedLength = imgConn.contentLengthLong
            val maxAllowedBytes = 12 * 1024 * 1024
            if (expectedLength > maxAllowedBytes) return null

            val bytes = imgConn.inputStream.use { input ->
                val out = ByteArrayOutputStream(
                    if (expectedLength in 1024L..maxAllowedBytes) expectedLength.toInt() else 65_536
                )
                val buffer = ByteArray(16_384)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    total += read
                    if (total > maxAllowedBytes) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }

            // Descarta imagens truncadas por oscilação de rede antes de decodificar ou gravar em cache
            if (expectedLength > 0L && bytes.size.toLong() < expectedLength) {
                Log.w("BlurWallpaper", "Download de capa incompleto (${bytes.size}/$expectedLength bytes), descartado.")
                return null
            }
            if (!isCompleteImageBytes(bytes)) {
                Log.w("BlurWallpaper", "Capa sem marcador final válido (EOF JPEG/PNG/WebP), descartada.")
                return null
            }

            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bmp != null && bmp.width > 0 && bmp.height > 0) bmp else null
        } catch (_: Throwable) {
            null
        } finally {
            try {
                imgConn?.disconnect()
            } catch (_: Throwable) {}
        }
    }

    fun boostColorReadabilityHsl(rgbColor: Int, minLightness: Float = 0.82f): Int {
        val r = Color.red(rgbColor) / 255f
        val g = Color.green(rgbColor) / 255f
        val b = Color.blue(rgbColor) / 255f
        val maxC = max(r, max(g, b))
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        var l = (maxC + minC) * 0.5f
        var s = 0f
        var h = 0f
        if (delta > 0.0001f) {
            s = if (l > 0.5f) delta / (2f - maxC - minC) else delta / (maxC + minC)
            h = when (maxC) {
                r -> ((g - b) / delta) + (if (g < b) 6f else 0f)
                g -> ((b - r) / delta) + 2f
                else -> ((r - g) / delta) + 4f
            }
            h /= 6f
        }
        if (s < 0.14f) return Color.WHITE
        val targetL = l.coerceIn(minLightness.coerceIn(0.76f, 0.92f), 0.92f)
        val targetS = s.coerceIn(0.25f, 0.62f)

        fun hueToRgb(p: Float, q: Float, tRaw: Float): Float {
            var t = tRaw
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 0.5f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        val q = if (targetL < 0.5f) targetL * (1f + targetS) else targetL + targetS - targetL * targetS
        val p = 2f * targetL - q
        val outR = (hueToRgb(p, q, h + 1f / 3f) * 255f).toInt().coerceIn(0, 255)
        val outG = (hueToRgb(p, q, h) * 255f).toInt().coerceIn(0, 255)
        val outB = (hueToRgb(p, q, h - 1f / 3f) * 255f).toInt().coerceIn(0, 255)
        return Color.rgb(outR, outG, outB)
    }

    internal fun extractReadableCoverAccentColorFromPixels(pixels: IntArray): Int {
        val totalPixels = pixels.size
        if (totalPixels <= 0) return Color.WHITE
        return try {
            val binCount = IntArray(18)
            val binSumR = LongArray(18)
            val binSumG = LongArray(18)
            val binSumB = LongArray(18)
            val binSumSat = FloatArray(18)
            val binSumVal = FloatArray(18)
            val hsv = FloatArray(3)
            var colorfulCount = 0

            for (c in pixels) {
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val chroma = maxC - minC
                if (chroma < 28) continue

                Color.colorToHSV(c, hsv)
                val sat = hsv[1]
                val value = hsv[2]
                if (sat < 0.22f || value < 0.15f) continue

                colorfulCount++
                val normHue = ((hsv[0] % 360f) + 360f) % 360f
                val bin = (normHue / 20f).toInt().coerceIn(0, 17)
                binCount[bin]++
                binSumR[bin] += r.toLong()
                binSumG[bin] += g.toLong()
                binSumB[bin] += b.toLong()
                binSumSat[bin] += sat
                binSumVal[bin] += value
            }

            if (colorfulCount.toFloat() / totalPixels.toFloat() < 0.145f) {
                return Color.WHITE
            }

            val minBinPop = totalPixels.toFloat() * 0.03f
            var bestBin = -1
            var bestScore = 0f
            for (i in 0 until 18) {
                val cnt = binCount[i]
                if (cnt <= 0 || cnt.toFloat() < minBinPop) continue
                val freq = cnt.toFloat() / totalPixels.toFloat()
                val avgSat = binSumSat[i] / cnt.toFloat()
                val avgVal = binSumVal[i] / cnt.toFloat()
                val score = freq * avgSat * (0.45f + 0.55f * avgVal)
                if (score > bestScore) {
                    bestScore = score
                    bestBin = i
                }
            }

            if (bestBin < 0) return Color.WHITE
            val winCnt = binCount[bestBin].coerceAtLeast(1)
            val avgColor = Color.rgb(
                (binSumR[bestBin] / winCnt).toInt().coerceIn(0, 255),
                (binSumG[bestBin] / winCnt).toInt().coerceIn(0, 255),
                (binSumB[bestBin] / winCnt).toInt().coerceIn(0, 255)
            )
            boostColorReadabilityHsl(avgColor, 0.82f)
        } catch (_: Throwable) {
            Color.WHITE
        }
    }

    fun extractReadableCoverAccentColor(bitmap: Bitmap?): Int {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return Color.WHITE
        }
        return try {
            val sampleSize = 24
            val tiny = Bitmap.createScaledBitmap(bitmap, sampleSize, sampleSize, true)
            val pixels = IntArray(sampleSize * sampleSize)
            tiny.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
            if (tiny !== bitmap) tiny.recycle()
            extractReadableCoverAccentColorFromPixels(pixels)
        } catch (_: Throwable) {
            Color.WHITE
        }
    }

    fun blendColorWithWhite(rgbColor: Int, whiteRatio: Float, alpha: Int): Int {
        val t = whiteRatio.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (Color.red(rgbColor) * inv + 255f * t).toInt().coerceIn(0, 255)
        val g = (Color.green(rgbColor) * inv + 255f * t).toInt().coerceIn(0, 255)
        val b = (Color.blue(rgbColor) * inv + 255f * t).toInt().coerceIn(0, 255)
        return Color.argb(alpha.coerceIn(0, 255), r, g, b)
    }

    fun computeVerticalBandLumaFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        centerScreenYFrac: Float,
        halfBandFrac: Float = 0.09f
    ): Float {
        if (pixels.isEmpty() || width <= 0 || height <= 0 || pixels.size < width * height) return 0.25f
        return try {
            // OpenGL glReadPixels retorna linhas de baixo (y=0) para cima (y=height-1); screenY=0 é topo.
            val screenTop = (centerScreenYFrac - halfBandFrac).coerceIn(0f, 1f)
            val screenBot = (centerScreenYFrac + halfBandFrac).coerceIn(screenTop, 1f)
            val glYMin = ((1f - screenBot) * (height - 1)).toInt().coerceIn(0, height - 1)
            val glYMax = ((1f - screenTop) * (height - 1)).toInt().coerceIn(glYMin, height - 1)
            var sumLuma = 0.0
            var count = 0
            val xStep = max(1, width / 16)
            var y = glYMin
            while (y <= glYMax) {
                val rowOff = y * width
                var x = 0
                while (x < width) {
                    val c = pixels[rowOff + x]
                    val r = Color.red(c) / 255.0
                    val g = Color.green(c) / 255.0
                    val b = Color.blue(c) / 255.0
                    sumLuma += 0.2126 * r + 0.7152 * g + 0.0722 * b
                    count++
                    x += xStep
                }
                y++
            }
            if (count <= 0) 0.25f else (sumLuma / count.toDouble()).toFloat().coerceIn(0f, 1f)
        } catch (_: Throwable) {
            0.25f
        }
    }

    private fun orbHueDistance(h1: Float, h2: Float): Float {
        val d = abs(h1 - h2) % 360f
        return if (d > 180f) 360f - d else d
    }

    fun extractOrbPaletteFromPixels(pixels: IntArray): IntArray {
        if (pixels.isEmpty()) return defaultOrbColors.copyOf()
        return try {
            val bucketCount = IntArray(4096)
            val bucketSumR = IntArray(4096)
            val bucketSumG = IntArray(4096)
            val bucketSumB = IntArray(4096)
            val usedBuckets = IntArray(pixels.size)
            var usedSize = 0
            val hsv = FloatArray(3)
            var maxSat = 0f
            var totalLum = 0.0
            var maxPop = 1
            var domBucket = -1

            for (c in pixels) {
                val r = Color.red(c)
                val g = Color.green(c)
                val b = Color.blue(c)
                val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
                totalLum += lum
                Color.colorToHSV(c, hsv)
                if (hsv[2] >= 0.06f && hsv[1] > maxSat) {
                    maxSat = hsv[1]
                }
                val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
                if (bucketCount[key] == 0) {
                    usedBuckets[usedSize++] = key
                }
                val nextCount = bucketCount[key] + 1
                bucketCount[key] = nextCount
                bucketSumR[key] += r
                bucketSumG[key] += g
                bucketSumB[key] += b
                if (nextCount > maxPop) {
                    maxPop = nextCount
                    domBucket = key
                }
            }

            if (usedSize == 0) return defaultOrbColors.copyOf()
            if (domBucket < 0) domBucket = usedBuckets[0]

            val avgLum = (totalLum / pixels.size.toDouble()).toFloat()
            val domCnt = bucketCount[domBucket].coerceAtLeast(1)
            val domR = bucketSumR[domBucket] / domCnt
            val domG = bucketSumG[domBucket] / domCnt
            val domB = bucketSumB[domBucket] / domCnt
            val domLum = (0.2126f * domR + 0.7152f * domG + 0.0722f * domB) / 255f
            val isMonochrome = maxSat < 0.18f

            // Capas P&B: preserva cinza neutro (S = 0) com V em [0.30, 0.68] e distância de luminosidade >= 0.08
            if (isMonochrome) {
                val bucketIndices = ArrayList<Int>(usedSize)
                for (i in 0 until usedSize) bucketIndices.add(usedBuckets[i])
                bucketIndices.sortByDescending { bucketCount[it] }

                val selectedVs = ArrayList<Float>(4)
                for (key in bucketIndices) {
                    val cnt = bucketCount[key].coerceAtLeast(1)
                    val ar = bucketSumR[key] / cnt
                    val ag = bucketSumG[key] / cnt
                    val ab = bucketSumB[key] / cnt
                    val v = ((0.2126f * ar + 0.7152f * ag + 0.0722f * ab) / 255f).coerceIn(0.30f, 0.68f)
                    if (selectedVs.all { abs(it - v) >= 0.08f }) {
                        selectedVs.add(v)
                        if (selectedVs.size == 4) break
                    }
                }
                val grayFallbacks = floatArrayOf(0.32f, 0.44f, 0.56f, 0.68f)
                for (gv in grayFallbacks) {
                    if (selectedVs.size >= 4) break
                    if (selectedVs.all { abs(it - gv) >= 0.08f }) {
                        selectedVs.add(gv)
                    }
                }
                var fbIdx = 0
                while (selectedVs.size < 4) {
                    selectedVs.add(grayFallbacks[fbIdx % grayFallbacks.size])
                    fbIdx++
                }
                return IntArray(4) { idx ->
                    Color.HSVToColor(floatArrayOf(0f, 0f, selectedVs[idx].coerceIn(0.30f, 0.68f)))
                }
            }

            // Capas quase pretas (não monocromáticas): 4 tons grafite escuros
            if (domLum < 0.06f && avgLum < 0.08f) {
                return intArrayOf(
                    Color.rgb(34, 36, 44),
                    Color.rgb(48, 50, 60),
                    Color.rgb(28, 30, 38),
                    Color.rgb(58, 60, 72)
                )
            }

            // Capas coloridas: ranqueia buckets por saturação * 0.62 + (população / maxPop) * 0.38
            val ranked = ArrayList<OrbBucket>(usedSize)
            for (i in 0 until usedSize) {
                val key = usedBuckets[i]
                val cnt = bucketCount[key].coerceAtLeast(1)
                val ar = bucketSumR[key] / cnt
                val ag = bucketSumG[key] / cnt
                val ab = bucketSumB[key] / cnt
                Color.colorToHSV(Color.rgb(ar, ag, ab), hsv)
                val score = hsv[1] * 0.62f + (cnt.toFloat() / maxPop.toFloat()) * 0.38f
                ranked.add(OrbBucket(hsv[0], hsv[1], hsv[2], score))
            }
            ranked.sortByDescending { it.score }

            val pickedHsv = ArrayList<FloatArray>(4)
            for (pass in 0..1) {
                val minSat = if (pass == 0) 0.14f else 0.04f
                val minVal = if (pass == 0) 0.10f else 0.04f
                for (b in ranked) {
                    if (pickedHsv.size >= 4) break
                    if (b.s < minSat || b.v < minVal) continue
                    if (pickedHsv.all { orbHueDistance(it[0], b.h) >= 28f }) {
                        val adjS = (b.s * 1.45f).coerceIn(0.55f, 1.0f)
                        val adjV = b.v.coerceAtMost(0.80f).coerceAtLeast(0.22f)
                        pickedHsv.add(floatArrayOf(b.h, adjS, adjV))
                    }
                }
            }

            if (pickedHsv.isEmpty()) {
                val top = ranked.first()
                val adjS = (top.s * 1.45f).coerceIn(0.55f, 1.0f)
                val adjV = top.v.coerceAtMost(0.80f).coerceAtLeast(0.22f)
                pickedHsv.add(floatArrayOf(top.h, adjS, adjV))
            }

            val baseHsv = pickedHsv[0]
            val harmonicOffsets = floatArrayOf(34f, -34f, 68f)
            val valueMultipliers = floatArrayOf(0.94f, 1.06f, 0.88f)
            var hIdx = 0
            while (pickedHsv.size < 4) {
                val offset = harmonicOffsets[hIdx % harmonicOffsets.size]
                val nextH = (baseHsv[0] + offset + 360f) % 360f
                val nextS = baseHsv[1].coerceIn(0.55f, 1.0f)
                val nextV = (baseHsv[2] * valueMultipliers[hIdx % valueMultipliers.size]).coerceIn(0.22f, 0.80f)
                pickedHsv.add(floatArrayOf(nextH, nextS, nextV))
                hIdx++
            }

            IntArray(4) { idx -> Color.HSVToColor(pickedHsv[idx]) }
        } catch (_: Throwable) {
            defaultOrbColors.copyOf()
        }
    }

    fun extractOrbPaletteFromBitmap(bitmap: Bitmap?): IntArray {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return defaultOrbColors.copyOf()
        }
        return try {
            val sampleSize = 24
            val tiny = Bitmap.createScaledBitmap(bitmap, sampleSize, sampleSize, true)
            val pixels = IntArray(sampleSize * sampleSize)
            tiny.getPixels(pixels, 0, sampleSize, 0, 0, sampleSize, sampleSize)
            if (tiny !== bitmap) tiny.recycle()
            extractOrbPaletteFromPixels(pixels)
        } catch (_: Throwable) {
            defaultOrbColors.copyOf()
        }
    }
}
