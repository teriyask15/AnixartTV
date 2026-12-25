package com.anixarttv.app.data

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.lang.reflect.Type
import java.util.concurrent.TimeUnit

class AnixApi(private val prefs: Prefs) {

    private val gson = Gson()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val emptyBody: RequestBody = "".toRequestBody(null)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private fun mirrorOrder(): List<String> {
        val preferred = prefs.apiMirrorUrl
        return (listOf(preferred) + Prefs.API_MIRRORS).distinct()
    }

    private suspend fun <T> execute(
        method: String,
        path: String,
        responseType: Type,
        query: Map<String, String> = emptyMap(),
        jsonBody: Any? = null,
        formBody: Map<String, String>? = null,
        noAuth: Boolean = false,
        tokenOverride: String? = null
    ): T = withContext(Dispatchers.IO) {
        val cleanPath = path.trimStart('/')
        var lastError: Exception? = null

        for (base in mirrorOrder()) {
            val urlBuilder = "$base/$cleanPath".toHttpUrlOrNull()?.newBuilder()
                ?: continue
            query.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
            val activeToken = if (noAuth) null else (tokenOverride ?: prefs.token)
            if (!activeToken.isNullOrBlank()) {
                urlBuilder.addQueryParameter("token", activeToken)
            }

            val reqBuilder = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", ANIXART_USER_AGENT)
                .header("API-Version", API_VERSION)
                .header("Accept", "application/json")

            when (method.uppercase()) {
                "GET" -> reqBuilder.get()
                "POST" -> {
                    val body: RequestBody = when {
                        formBody != null -> FormBody.Builder().apply {
                            formBody.forEach { (k, v) -> add(k, v) }
                        }.build()
                        jsonBody != null -> gson.toJson(jsonBody).toRequestBody(jsonMedia)
                        else -> emptyBody
                    }
                    reqBuilder.post(body)
                }
                else -> reqBuilder.method(method.uppercase(), null)
            }

            try {
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful && raw.isBlank()) {
                        throw IOException("HTTP ${resp.code} from $base")
                    }
                    if (raw.isBlank()) {
                        throw IOException("Empty response from $base")
                    }
                    val parsed: T = gson.fromJson(raw, responseType)
                        ?: throw IOException("Null JSON response from $base")
                    return@withContext parsed
                }
            } catch (e: IOException) {
                lastError = e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Не удалось подключиться к API Anixart")
    }

    // ---- Auth ----

    suspend fun signIn(login: String, password: String): AuthResponse =
        execute(
            method = "POST",
            path = "auth/signIn",
            responseType = AuthResponse::class.java,
            formBody = mapOf("login" to login, "password" to password),
            noAuth = true
        )

    suspend fun qrCreate(): QrCreateResponse =
        execute(
            method = "POST",
            path = "auth/qr/create",
            responseType = QrCreateResponse::class.java,
            formBody = mapOf("device" to "Anixart TV"),
            noAuth = true
        )

    suspend fun qrStatus(key: String, secret: String?): QrStatusResponse {
        val form = mutableMapOf("key" to key)
        if (!secret.isNullOrBlank()) form["secret"] = secret
        return execute(
            method = "POST",
            path = "auth/qr/status",
            responseType = QrStatusResponse::class.java,
            formBody = form,
            noAuth = true
        )
    }

    // ---- Discovery & Catalog ----

    suspend fun filter(
        page: Int = 0,
        sort: Int = 0,
        statusId: Int? = null,
        categoryId: Int? = null
    ): PageResponse<Release> {
        val body = mutableMapOf<String, Any?>("sort" to sort)
        if (statusId != null) body["status_id"] = statusId
        if (categoryId != null) body["category_id"] = categoryId
        val type = object : TypeToken<PageResponse<Release>>() {}.type
        return execute("POST", "filter/$page", type, jsonBody = body)
    }

    suspend fun discoverHub(): DiscoverHubResponse =
        execute("GET", "discover/hub", DiscoverHubResponse::class.java)

    suspend fun discoverWatching(page: Int = 0): PageResponse<Release> {
        val type = object : TypeToken<PageResponse<Release>>() {}.type
        return execute("POST", "discover/watching/$page", type, jsonBody = emptyMap<String, Any>())
    }

    suspend fun schedule(): ScheduleResponse =
        execute("GET", "schedule", ScheduleResponse::class.java)

    // Note: POST /search/releases/{page} returns { code, related, releases: [] }
    suspend fun searchReleases(query: String, page: Int = 0): SearchReleasesResponse =
        execute(
            method = "POST",
            path = "search/releases/$page",
            responseType = SearchReleasesResponse::class.java,
            jsonBody = mapOf("query" to query, "searchBy" to 0)
        )

    // ---- Release & Actions ----

    suspend fun release(id: Long): ReleaseResponse =
        execute("GET", "release/$id", ReleaseResponse::class.java)

    suspend fun randomRelease(): ReleaseResponse =
        execute("GET", "release/random", ReleaseResponse::class.java)

    suspend fun voteRelease(id: Long, vote: Int): CodeResponse =
        execute("GET", "release/vote/add/$id/$vote", CodeResponse::class.java)

    suspend fun deleteVote(id: Long): CodeResponse =
        execute("GET", "release/vote/delete/$id", CodeResponse::class.java)

    // ---- Episodes & Watch Sync ----

    suspend fun dubTypes(releaseId: Long): DubTypesResponse =
        execute("GET", "episode/$releaseId", DubTypesResponse::class.java)

    suspend fun episodeSources(releaseId: Long, typeId: Long): EpisodeSourcesResponse =
        execute("GET", "episode/$releaseId/$typeId", EpisodeSourcesResponse::class.java)

    suspend fun episodes(releaseId: Long, typeId: Long, sourceId: Long): EpisodesResponse =
        execute("GET", "episode/$releaseId/$typeId/$sourceId", EpisodesResponse::class.java)

    // CRITICAL: episode/watch and episode/unwatch MUST be POST
    suspend fun markWatched(releaseId: Long, sourceId: Long, position: Int): CodeResponse =
        execute("POST", "episode/watch/$releaseId/$sourceId/$position", CodeResponse::class.java)

    suspend fun markUnwatched(releaseId: Long, sourceId: Long, position: Int): CodeResponse =
        execute("POST", "episode/unwatch/$releaseId/$sourceId/$position", CodeResponse::class.java)

    suspend fun pinDubType(releaseId: Long, typeId: Long): CodeResponse =
        execute("GET", "type/pin/$releaseId/$typeId", CodeResponse::class.java)

    // ---- Bookmarks, Favorites & History ----

    suspend fun listByStatus(status: Int, page: Int = 0, sort: Int = 1): PageResponse<Release> {
        val type = object : TypeToken<PageResponse<Release>>() {}.type
        return execute(
            "GET",
            "profile/list/all/$status/$page",
            type,
            query = mapOf("sort" to sort.toString())
        )
    }

    suspend fun addToList(status: Int, releaseId: Long): CodeResponse =
        execute("GET", "profile/list/add/$status/$releaseId", CodeResponse::class.java)

    suspend fun removeFromList(status: Int, releaseId: Long): CodeResponse =
        execute("GET", "profile/list/delete/$status/$releaseId", CodeResponse::class.java)

    suspend fun favorites(page: Int = 0, sort: Int = 1): PageResponse<Release> {
        val type = object : TypeToken<PageResponse<Release>>() {}.type
        return execute(
            "GET",
            "favorite/all/$page",
            type,
            query = mapOf("sort" to sort.toString())
        )
    }

    suspend fun addFavorite(releaseId: Long): CodeResponse =
        execute("GET", "favorite/add/$releaseId", CodeResponse::class.java)

    suspend fun removeFavorite(releaseId: Long): CodeResponse =
        execute("GET", "favorite/delete/$releaseId", CodeResponse::class.java)

    suspend fun history(page: Int = 0): PageResponse<Release> {
        val type = object : TypeToken<PageResponse<Release>>() {}.type
        return execute("GET", "history/$page", type)
    }

    suspend fun addHistory(releaseId: Long, sourceId: Long, position: Int): CodeResponse =
        execute("GET", "history/add/$releaseId/$sourceId/$position", CodeResponse::class.java)

    suspend fun deleteHistory(releaseId: Long): CodeResponse =
        execute("GET", "history/delete/$releaseId", CodeResponse::class.java)

    // ---- Collections ----

    suspend fun collections(page: Int = 0, sort: Int = 1, where: Int = 0): PageResponse<CollectionItem> {
        val type = object : TypeToken<PageResponse<CollectionItem>>() {}.type
        return execute(
            "GET",
            "collection/all/$page",
            type,
            query = mapOf("sort" to sort.toString(), "where" to where.toString())
        )
    }

    suspend fun collectionReleases(id: Long, page: Int = 0): PageResponse<Release> {
        val type = object : TypeToken<PageResponse<Release>>() {}.type
        return execute("GET", "collection/$id/releases/$page", type)
    }

    // ---- Profile (GET /profile/{id}, NOT profile/info) ----

    suspend fun profile(id: Long, tokenOverride: String? = null): ProfileResponse =
        execute("GET", "profile/$id", ProfileResponse::class.java, tokenOverride = tokenOverride)

    suspend fun profileInfo(tokenOverride: String? = null): ProfileInfoResponse =
        execute("GET", "profile/info", ProfileInfoResponse::class.java, tokenOverride = tokenOverride)

    // ---- Mirror Health Check ----

    suspend fun checkMirrors(): List<MirrorCheckResult> = withContext(Dispatchers.IO) {
        val probeClient = httpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        Prefs.API_MIRRORS.map { mirror ->
            val started = System.currentTimeMillis()
            try {
                val req = Request.Builder()
                    .url("$mirror/schedule")
                    .header("User-Agent", ANIXART_USER_AGENT)
                    .header("API-Version", API_VERSION)
                    .get()
                    .build()
                probeClient.newCall(req).execute().use { resp ->
                    MirrorCheckResult(
                        url = mirror,
                        ok = resp.isSuccessful,
                        latencyMs = System.currentTimeMillis() - started
                    )
                }
            } catch (_: Exception) {
                MirrorCheckResult(
                    url = mirror,
                    ok = false,
                    latencyMs = System.currentTimeMillis() - started
                )
            }
        }
    }

    companion object {
        const val ANIXART_USER_AGENT =
            "AnixartApp/10.0-26090418 (Android 14; SDK 34; x86_64; OnePlus NE2210; ru)"
        const val API_VERSION = "v2"
    }
}
