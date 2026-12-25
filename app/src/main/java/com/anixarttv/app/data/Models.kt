package com.anixarttv.app.data

import com.google.gson.annotations.SerializedName
import java.util.Locale

data class NamedRef(
    val id: Int = 0,
    val name: String? = null,
    @SerializedName("name_ru") val nameRu: String? = null
)

data class Release(
    val id: Long = 0L,
    val poster: String? = null,
    val image: String? = null,
    val year: String? = null,
    val genres: String? = null,
    val country: String? = null,
    val studio: String? = null,
    val director: String? = null,
    val description: String? = null,
    val category: NamedRef? = null,
    val status: NamedRef? = null,
    val rating: Double? = null,
    val grade: Double? = null,
    val duration: Int? = null,
    val season: Int? = null,
    @SerializedName("title_original") val titleOriginal: String? = null,
    @SerializedName("title_ru") val titleRu: String? = null,
    @SerializedName("title_alt") val titleAlt: String? = null,
    @SerializedName("episodes_released") val episodesReleased: Int? = null,
    @SerializedName("episodes_total") val episodesTotal: Int? = null,
    @SerializedName("release_date") val releaseDate: String? = null,
    @SerializedName("vote_count") val voteCount: Int? = null,
    @SerializedName("favorites_count") val favoritesCount: Int? = null,
    @SerializedName("age_rating") val ageRating: Int? = null,
    @SerializedName("your_vote") val yourVote: Int? = null,
    @SerializedName("profile_list_status") val profileListStatus: Int? = null,
    @SerializedName("is_favorite") val isFavorite: Boolean = false,
    @SerializedName("is_viewed") val isViewed: Boolean = false,
    @SerializedName("last_view_episode") val lastViewEpisode: Episode? = null,
    @SerializedName("last_view_timestamp") val lastViewTimestamp: Long? = null,
    @SerializedName("related_releases") val relatedReleases: List<Release>? = null,
    @SerializedName("recommended_releases") val recommendedReleases: List<Release>? = null
) {
    fun displayTitle(): String =
        titleRu?.takeIf { it.isNotBlank() }
            ?: titleOriginal?.takeIf { it.isNotBlank() }
            ?: titleAlt?.takeIf { it.isNotBlank() }
            ?: "Без названия"

    fun posterUrl(): String =
        image?.takeIf { it.isNotBlank() }
            ?: poster?.takeIf { it.isNotBlank() }
            ?: ""

    fun ratingValue(): Double {
        val g = grade ?: 0.0
        val r = rating ?: 0.0
        return if (g > 0.0) g else r
    }

    fun ratingText(): String {
        val value = ratingValue()
        return if (value > 0.0) String.format(Locale.US, "%.1f", value) else ""
    }

    fun episodesText(): String {
        val rel = episodesReleased ?: 0
        val tot = episodesTotal ?: 0
        return when {
            rel > 0 && tot > 0 -> "$rel / $tot эп."
            rel > 0 -> "$rel эп."
            tot > 0 -> "$tot эп."
            else -> ""
        }
    }

    fun metaLine(): String {
        val parts = mutableListOf<String>()
        year?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        category?.name?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        status?.name?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        val ep = episodesText()
        if (ep.isNotEmpty()) parts.add(ep)
        ageRatingLabel(ageRating)?.let { parts.add(it) }
        return parts.joinToString(" • ")
    }
}

data class DubType(
    val id: Long = 0L,
    val name: String = "",
    val workers: String? = null,
    @SerializedName("is_sub") val isSub: Boolean = false,
    @SerializedName("episodes_count") val episodesCount: Int = 0,
    val pinned: Boolean = false
)

data class EpisodeSource(
    val id: Long = 0L,
    val name: String = "",
    @SerializedName("episodes_count") val episodesCount: Int = 0,
    val type: DubType? = null
)

data class Episode(
    val releaseId: Long? = null,
    val sourceId: Long? = null,
    val position: Int = 0,
    val name: String? = null,
    val url: String? = null,
    val iframe: Boolean = false,
    @SerializedName("is_filler") val isFiller: Boolean = false,
    @SerializedName("is_watched") val isWatched: Boolean = false
) {
    fun displayName(): String =
        name?.takeIf { it.isNotBlank() } ?: "$position серия"
}

data class Profile(
    val id: Long = 0L,
    val login: String = "",
    val avatar: String? = null,
    val status: String? = null,
    @SerializedName("is_verified") val isVerified: Boolean = false,
    @SerializedName("is_sponsor") val isSponsor: Boolean = false,
    @SerializedName("watching_count") val watchingCount: Int = 0,
    @SerializedName("plan_count") val planCount: Int = 0,
    @SerializedName("completed_count") val completedCount: Int = 0,
    @SerializedName("hold_on_count") val holdOnCount: Int = 0,
    @SerializedName("dropped_count") val droppedCount: Int = 0,
    @SerializedName("favorite_count") val favoriteCount: Int = 0,
    @SerializedName("watched_episode_count") val watchedEpisodeCount: Int = 0,
    @SerializedName("watched_time") val watchedTime: Long = 0L,
    @SerializedName("rating_score") val ratingScore: Int = 0,
    val history: List<Release>? = null
)

data class ProfileToken(
    val id: Long = 0L,
    val token: String = ""
)

data class AuthResponse(
    val code: Int = -1,
    val profile: Profile? = null,
    val profileToken: ProfileToken? = null
)

data class QrCreateResponse(
    val code: Int = -1,
    val key: String? = null,
    val secret: String? = null,
    val pin: String? = null,
    @SerializedName("expires_in") val expiresIn: Int = 180,
    @SerializedName("poll_interval") val pollInterval: Int = 3
)

data class QrStatusResponse(
    val code: Int = -1,
    val status: String? = null,
    val profile: Profile? = null,
    val profileToken: ProfileToken? = null
)

data class ProfileResponse(
    val code: Int = -1,
    @SerializedName("is_my_profile") val isMyProfile: Boolean = false,
    val profile: Profile? = null
)

data class ProfileInfoResponse(
    val code: Int = -1,
    @SerializedName("is_sponsor") val isSponsor: Boolean = false,
    @SerializedName("privilege_level") val privilegeLevel: Int = 0,
    @SerializedName("rating_score") val ratingScore: Int = 0
)

data class ReleaseResponse(
    val code: Int = -1,
    val release: Release? = null
)

data class PageResponse<T>(
    val code: Int = -1,
    val content: List<T>? = null,
    @SerializedName("total_count") val totalCount: Int = 0,
    @SerializedName("total_page_count") val totalPageCount: Int = 0,
    @SerializedName("current_page") val currentPage: Int = 0
)

data class SearchReleasesResponse(
    val code: Int = -1,
    val releases: List<Release>? = null,
    val content: List<Release>? = null
) {
    fun items(): List<Release> = releases ?: content ?: emptyList()
}

data class ScheduleResponse(
    val code: Int = -1,
    val monday: List<Release>? = null,
    val tuesday: List<Release>? = null,
    val wednesday: List<Release>? = null,
    val thursday: List<Release>? = null,
    val friday: List<Release>? = null,
    val saturday: List<Release>? = null,
    val sunday: List<Release>? = null
) {
    fun dayList(index: Int): List<Release> = when (index) {
        0 -> monday
        1 -> tuesday
        2 -> wednesday
        3 -> thursday
        4 -> friday
        5 -> saturday
        6 -> sunday
        else -> emptyList()
    } ?: emptyList()
}

data class CollectionItem(
    val id: Long = 0L,
    val title: String? = null,
    val description: String? = null,
    val image: String? = null,
    @SerializedName("release_count") val releaseCount: Int = 0,
    @SerializedName("favorites_count") val favoritesCount: Int = 0
)

data class DiscoverHubResponse(
    val code: Int = -1,
    val watching: List<Release>? = null,
    val recommendations: List<Release>? = null,
    val discussing: List<Release>? = null,
    val collections: List<CollectionItem>? = null
)

data class DubTypesResponse(
    val code: Int = -1,
    val types: List<DubType>? = null
)

data class EpisodeSourcesResponse(
    val code: Int = -1,
    val sources: List<EpisodeSource>? = null
)

data class EpisodesResponse(
    val code: Int = -1,
    val episodes: List<Episode>? = null
)

data class CodeResponse(
    val code: Int = -1
)

data class VideoQualityItem(
    val quality: String,
    val src: String,
    val type: String
)

data class SkipRange(
    val start: Int,
    val stop: Int
)

data class ParsedVideoResult(
    val sourceName: String,
    val qualities: List<VideoQualityItem>,
    val headers: Map<String, String>,
    val iframeFallback: String? = null,
    val opening: SkipRange? = null,
    val ending: SkipRange? = null
)

data class DubPref(
    val typeId: Long,
    val typeName: String,
    val sourceId: Long,
    val sourceName: String
)

data class WatchProgress(
    val releaseId: Long,
    val releaseTitle: String,
    val releaseImage: String,
    val typeId: Long,
    val typeName: String,
    val sourceId: Long,
    val sourceName: String,
    val position: Int,
    val episodeName: String,
    val episodeUrl: String,
    val currentTimeMs: Long,
    val durationMs: Long,
    val updatedAt: Long
)

data class SimpleEpisodeArg(
    val position: Int,
    val name: String,
    val url: String,
    val isWatched: Boolean
)

data class MirrorCheckResult(
    val url: String,
    val ok: Boolean,
    val latencyMs: Long
)

val LIST_STATUS_LABELS = mapOf(
    0 to "Не в списке",
    1 to "Смотрю",
    2 to "В планах",
    3 to "Просмотрено",
    4 to "Отложено",
    5 to "Брошено"
)

fun ageRatingLabel(rating: Int?): String? = when (rating) {
    1 -> "0+"
    2 -> "6+"
    3 -> "12+"
    4 -> "16+"
    5 -> "18+"
    else -> null
}
