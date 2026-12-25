package com.anixarttv.app.data

import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

object VideoParsers {

    const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Safari/537.36"

    private val gson = Gson()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val noRedirectClient: OkHttpClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun parseEpisodeVideo(url: String, sourceName: String = "Unknown"): ParsedVideoResult =
        withContext(Dispatchers.IO) {
            val normalized = normalizeUrl(url, null)
            val lowerUrl = normalized.lowercase(Locale.ROOT)
            val lowerSource = sourceName.lowercase(Locale.ROOT)

            try {
                when {
                    lowerUrl.contains("kodik") || lowerSource.contains("kodik") ->
                        parseKodik(normalized)?.let { return@withContext it }

                    lowerUrl.contains("libria") ||
                        lowerUrl.contains("aniliberty") ||
                        lowerSource.contains("libria") ||
                        lowerSource.contains("liberty") ->
                        parseAniLibria(normalized)?.let { return@withContext it }

                    lowerUrl.contains("sibnet") || lowerSource.contains("sibnet") ->
                        parseSibnet(normalized)?.let { return@withContext it }

                    lowerUrl.contains("rutube.ru") || lowerSource.contains("rutube") ->
                        parseRutube(normalized)?.let { return@withContext it }
                }
            } catch (_: Exception) {
                // Fall back to direct URL detection below
            }

            parseDirectOrFallback(normalized, sourceName)
        }

    fun decodeKodikRot18Base64(encoded: String): String {
        val trimmed = encoded.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("/")
        ) {
            return if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        }
        val rotated = buildString(trimmed.length) {
            for (ch in trimmed) {
                when (ch) {
                    in 'A'..'Z' -> append((((ch - 'A') + 18) % 26 + 'A'.code).toChar())
                    in 'a'..'z' -> append((((ch - 'a') + 18) % 26 + 'a'.code).toChar())
                    else -> append(ch)
                }
            }
        }
        val decodedBytes = decodeBase64Flexible(rotated) ?: return ""
        val decoded = String(decodedBytes, Charsets.UTF_8)
        return if (decoded.startsWith("//")) "https:$decoded" else decoded
    }

    private fun decodeBase64Flexible(value: String): ByteArray? {
        val clean = value.replace("\\s".toRegex(), "")
        val pad = (4 - clean.length % 4) % 4
        val padded = clean + "=".repeat(pad)
        return try {
            Base64.getDecoder().decode(padded)
        } catch (_: Exception) {
            try {
                Base64.getUrlDecoder().decode(padded)
            } catch (_: Exception) {
                null
            }
        }
    }

    private fun normalizeUrl(raw: String, base: String?): String {
        val s = raw.trim()
        if (s.startsWith("//")) return "https:$s"
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            return s
        }
        if (!base.isNullOrBlank()) {
            base.toHttpUrlOrNull()?.resolve(s)?.let { return it.toString() }
        }
        return s
    }

    private fun detectStreamType(url: String, mime: String? = null): String {
        val m = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (m == "hls" || m.endsWith("mpegurl")) return "hls"
        if (m == "mp4" || m.startsWith("video/")) return "mp4"
        val path = url.toHttpUrlOrNull()?.encodedPath?.lowercase(Locale.ROOT)
            ?: url.lowercase(Locale.ROOT)
        if (path.endsWith(".m3u8") || path.contains(".m3u8")) return "hls"
        if (Regex("\\.(mp4|m4v|webm|mov)(\\?|$)").containsMatchIn(path)) return "mp4"
        return "unknown"
    }

    private fun qualityScore(q: String): Int {
        val digits = q.replace(Regex("\\D"), "")
        return digits.toIntOrNull() ?: 0
    }

    private fun sortQualities(items: List<VideoQualityItem>): List<VideoQualityItem> =
        items.sortedByDescending { qualityScore(it.quality) }

    private fun fetchText(url: String, headers: Map<String, String> = emptyMap()): Pair<String, String>? {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string() ?: return null
            return resp.request.url.toString() to body
        }
    }

    private fun parseKodik(link: String): ParsedVideoResult? {
        val pageUrl = normalizeUrl(link, null)
        val (finalPageUrl, html) = fetchText(pageUrl) ?: return null
        val originUrl = finalPageUrl.toHttpUrlOrNull() ?: return null
        val origin = "${originUrl.scheme}://${originUrl.host}" +
            if (originUrl.port != 80 && originUrl.port != 443) ":${originUrl.port}" else ""

        val hash = Regex("""\w+\.hash\s*=\s*'([^']*)'""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null
        val id = Regex("""\w+\.id\s*=\s*'([^']*)'""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null
        val type = Regex("""\w+\.type\s*=\s*'([^']*)'""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1) ?: return null

        val rawParams = Regex("""var\s+urlParams\s*=\s*'(.*?)';""", setOf(RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)

        val params = mutableMapOf<String, String>()
        if (!rawParams.isNullOrBlank()) {
            try {
                val obj = gson.fromJson(rawParams, JsonObject::class.java)
                obj?.entrySet()?.forEach { (k, v) ->
                    if (v != null && v.isJsonPrimitive) {
                        params[k] = v.asString
                    }
                }
            } catch (_: Exception) {
                // Ignore malformed urlParams
            }
        }

        var endpointPath = "/ftor"
        val scriptPath = Regex(
            """\bsrc\s*=\s*["']([^"']*\/assets\/js\/app\.player_single\.[^"']+\.js(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.get(1)

        if (!scriptPath.isNullOrBlank()) {
            try {
                val jsUrl = normalizeUrl(scriptPath, finalPageUrl)
                val jsText = fetchText(jsUrl)?.second
                if (!jsText.isNullOrBlank()) {
                    val encodedPath = Regex(
                        """url\s*:\s*atob\(\s*["']([^"']+)["']\s*\)""",
                        RegexOption.IGNORE_CASE
                    ).find(jsText)?.groupValues?.get(1)
                    if (!encodedPath.isNullOrBlank()) {
                        decodeBase64Flexible(encodedPath)?.let {
                            val decodedPath = String(it, Charsets.UTF_8)
                            if (decodedPath.startsWith("/")) endpointPath = decodedPath
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep /ftor fallback
            }
        }

        var linksObj: JsonObject? = null
        val candidates = listOf(endpointPath, "/ftor", "/video-links").distinct()
        for (pathCandidate in candidates) {
            try {
                val epBuilder = "$origin$pathCandidate".toHttpUrlOrNull()?.newBuilder() ?: continue
                params.forEach { (k, v) -> epBuilder.setQueryParameter(k, v) }
                epBuilder.setQueryParameter("type", type)
                epBuilder.setQueryParameter("hash", hash)
                epBuilder.setQueryParameter("id", id)

                val body = fetchText(
                    epBuilder.build().toString(),
                    mapOf("Referer" to finalPageUrl, "Origin" to origin)
                )?.second ?: continue

                val json = gson.fromJson(body, JsonObject::class.java)
                val candidateLinks = json?.getAsJsonObject("links")
                if (candidateLinks != null && candidateLinks.size() > 0) {
                    linksObj = candidateLinks
                    break
                }
            } catch (_: Exception) {
                // Try next endpoint candidate
            }
        }

        if (linksObj == null) return null

        val qualities = mutableListOf<VideoQualityItem>()
        for ((quality, elem) in linksObj.entrySet()) {
            if (!elem.isJsonArray) continue
            val arr = elem.asJsonArray
            for (item in arr) {
                if (!item.isJsonObject) continue
                val obj = item.asJsonObject
                val srcRaw = obj.get("src")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
                if (srcRaw.isNullOrEmpty()) continue
                val mime = obj.get("type")?.takeIf { it.isJsonPrimitive }?.asString
                val decoded = decodeKodikRot18Base64(srcRaw)
                if (decoded.isEmpty()) continue
                val abs = normalizeUrl(decoded, finalPageUrl)
                qualities.add(VideoQualityItem(quality, abs, detectStreamType(abs, mime)))
                break
            }
        }

        if (qualities.isEmpty()) return null
        return ParsedVideoResult(
            sourceName = "Kodik",
            qualities = sortQualities(qualities),
            headers = mapOf("Referer" to "$origin/", "User-Agent" to DESKTOP_UA),
            iframeFallback = finalPageUrl
        )
    }

    private fun parseAniLibria(link: String): ParsedVideoResult? {
        val normalized = normalizeUrl(link, null)
        val directType = detectStreamType(normalized)
        if (directType == "hls" || directType == "mp4") {
            return ParsedVideoResult(
                sourceName = "AniLibria",
                qualities = listOf(VideoQualityItem("auto", normalized, directType)),
                headers = mapOf("User-Agent" to DESKTOP_UA)
            )
        }

        val httpUrl = normalized.toHttpUrlOrNull() ?: return null
        val idFromQuery = httpUrl.queryParameter("id")?.takeIf { it.all(Char::isDigit) && it.isNotEmpty() }
        val epFromQuery = httpUrl.queryParameter("ep")?.toIntOrNull()
        val idFromPath = Regex("""/releases/(\d+)""").find(httpUrl.encodedPath)?.groupValues?.get(1)
        val releaseId = idFromQuery ?: idFromPath ?: return null

        val endpoint = "https://aniliberty.top/api/v1/anime/releases/$releaseId"
        val jsonText = fetchText(endpoint)?.second ?: return null
        val root = gson.fromJson(jsonText, JsonObject::class.java) ?: return null
        val episodes = root.getAsJsonArray("episodes") ?: return null
        if (episodes.size() == 0) return null

        var targetEp: JsonObject? = null
        if (epFromQuery != null) {
            for (elem in episodes) {
                if (!elem.isJsonObject) continue
                val epObj = elem.asJsonObject
                val ord = epObj.get("ordinal")?.takeIf { it.isJsonPrimitive }?.asInt
                if (ord == epFromQuery) {
                    targetEp = epObj
                    break
                }
            }
        }
        if (targetEp == null) {
            targetEp = episodes[0].takeIf { it.isJsonObject }?.asJsonObject
        }
        if (targetEp == null) return null

        val qualities = mutableListOf<VideoQualityItem>()
        targetEp.get("hls_1080")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }?.let {
            qualities.add(VideoQualityItem("1080", normalizeUrl(it, endpoint), "hls"))
        }
        targetEp.get("hls_720")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }?.let {
            qualities.add(VideoQualityItem("720", normalizeUrl(it, endpoint), "hls"))
        }
        targetEp.get("hls_480")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }?.let {
            qualities.add(VideoQualityItem("480", normalizeUrl(it, endpoint), "hls"))
        }
        if (qualities.isEmpty()) return null

        val opening = extractSkipRange(targetEp.getAsJsonObject("opening"))
        val ending = extractSkipRange(targetEp.getAsJsonObject("ending"))

        return ParsedVideoResult(
            sourceName = "AniLibria",
            qualities = sortQualities(qualities),
            headers = mapOf("User-Agent" to DESKTOP_UA),
            iframeFallback = normalized,
            opening = opening,
            ending = ending
        )
    }

    private fun extractSkipRange(obj: JsonObject?): SkipRange? {
        if (obj == null) return null
        val start = obj.get("start")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
            ?: return null
        val stop = obj.get("stop")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
            ?: return null
        return if (stop > start) SkipRange(start, stop) else null
    }

    private fun parseSibnet(link: String): ParsedVideoResult? {
        val pageUrl = normalizeUrl(link, null)
        val (finalPageUrl, html) = fetchText(pageUrl) ?: return null
        val match = Regex("""\bsrc\s*:\s*(?:"([^"]+)"|'([^']+)')""", RegexOption.IGNORE_CASE).find(html)
            ?: return null
        val rawSrc = match.groupValues[1].ifBlank { match.groupValues[2] }
        if (rawSrc.isBlank()) return null

        val sourceUrl = normalizeUrl(rawSrc, finalPageUrl)
        var finalUrl = sourceUrl
        val req = Request.Builder()
            .url(sourceUrl)
            .header("User-Agent", DESKTOP_UA)
            .header("Referer", finalPageUrl)
            .get()
            .build()
        noRedirectClient.newCall(req).execute().use { resp ->
            val location = resp.header("Location")
            if (!location.isNullOrBlank()) {
                finalUrl = normalizeUrl(location, sourceUrl)
            }
        }

        return ParsedVideoResult(
            sourceName = "Sibnet",
            qualities = listOf(VideoQualityItem("auto", finalUrl, "mp4")),
            headers = mapOf("Referer" to "https://video.sibnet.ru/", "User-Agent" to DESKTOP_UA),
            iframeFallback = finalPageUrl
        )
    }

    private fun parseRutube(link: String): ParsedVideoResult? {
        val httpUrl = normalizeUrl(link, null).toHttpUrlOrNull() ?: return null
        val videoId = Regex("""^/play/embed/([\w-]+)/?$""").find(httpUrl.encodedPath)?.groupValues?.get(1)
            ?: return null
        val optionsUrl = "https://rutube.ru/api/play/options/$videoId/?no_404=true&referer&pver=v2"
        val jsonText = fetchText(optionsUrl)?.second ?: return null
        val root = gson.fromJson(jsonText, JsonObject::class.java) ?: return null
        val balancer = root.getAsJsonObject("video_balancer")
            ?.get("default")
            ?.takeIf { it.isJsonPrimitive }
            ?.asString
            ?.takeIf { it.isNotBlank() }
            ?: return null

        val headers = mapOf("User-Agent" to DESKTOP_UA)
        val masterUrl = normalizeUrl(balancer, httpUrl.toString())
        val qualities = parseHlsMasterVariants(masterUrl, headers)
        return ParsedVideoResult(
            sourceName = "RuTube",
            qualities = qualities,
            headers = headers,
            iframeFallback = httpUrl.toString()
        )
    }

    private fun parseHlsMasterVariants(
        masterUrl: String,
        headers: Map<String, String>
    ): List<VideoQualityItem> {
        try {
            val (finalUrl, text) = fetchText(masterUrl, headers) ?: return listOf(
                VideoQualityItem("auto", masterUrl, "hls")
            )
            val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val items = mutableListOf<VideoQualityItem>()
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                    val res = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE)
                        .find(lines[i])?.groupValues?.get(1) ?: "auto"
                    val next = lines.getOrNull(i + 1)
                    if (!next.isNullOrEmpty() && !next.startsWith("#")) {
                        val abs = normalizeUrl(next, finalUrl)
                        if (items.none { it.quality == res }) {
                            items.add(VideoQualityItem(res, abs, "hls"))
                        }
                    }
                }
            }
            if (items.isNotEmpty()) return sortQualities(items)
        } catch (_: Exception) {
            // Fall back to master URL
        }
        return listOf(VideoQualityItem("auto", masterUrl, "hls"))
    }

    private fun parseDirectOrFallback(link: String, sourceName: String): ParsedVideoResult {
        val type = detectStreamType(link)
        return if (type == "hls" || type == "mp4") {
            ParsedVideoResult(
                sourceName = sourceName,
                qualities = listOf(VideoQualityItem("auto", link, type)),
                headers = mapOf("User-Agent" to DESKTOP_UA)
            )
        } else {
            ParsedVideoResult(
                sourceName = sourceName,
                qualities = emptyList(),
                headers = mapOf("User-Agent" to DESKTOP_UA),
                iframeFallback = link
            )
        }
    }
}
