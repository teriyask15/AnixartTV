package com.anixarttv.app.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    var token: String?
        get() = sp.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
        set(value) = sp.edit().putString(KEY_TOKEN, value).apply()

    var profileId: Long
        get() = sp.getLong(KEY_PROFILE_ID, 0L)
        set(value) = sp.edit().putLong(KEY_PROFILE_ID, value).apply()

    var profileLogin: String
        get() = sp.getString(KEY_PROFILE_LOGIN, "") ?: ""
        set(value) = sp.edit().putString(KEY_PROFILE_LOGIN, value).apply()

    var profileAvatar: String
        get() = sp.getString(KEY_PROFILE_AVATAR, "") ?: ""
        set(value) = sp.edit().putString(KEY_PROFILE_AVATAR, value).apply()

    var apiMirrorUrl: String
        get() = sp.getString(KEY_API_MIRROR, DEFAULT_MIRROR)?.takeIf { it.isNotBlank() } ?: DEFAULT_MIRROR
        set(value) = sp.edit().putString(KEY_API_MIRROR, value.trimEnd('/')).apply()

    var defaultQuality: String
        get() = sp.getString(KEY_DEFAULT_QUALITY, "720") ?: "720"
        set(value) = sp.edit().putString(KEY_DEFAULT_QUALITY, value).apply()

    var skipOpSeconds: Int
        get() = sp.getInt(KEY_SKIP_OP_SECONDS, 85).coerceIn(30, 180)
        set(value) = sp.edit().putInt(KEY_SKIP_OP_SECONDS, value.coerceIn(30, 180)).apply()

    var autoNext: Boolean
        get() = sp.getBoolean(KEY_AUTO_NEXT, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_NEXT, value).apply()

    var autoSyncWatched: Boolean
        get() = sp.getBoolean(KEY_AUTO_SYNC_WATCHED, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_SYNC_WATCHED, value).apply()

    var playbackSpeed: Float
        get() = sp.getFloat(KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.25f, 5.0f)
        set(value) = sp.edit().putFloat(KEY_PLAYBACK_SPEED, value.coerceIn(0.25f, 5.0f)).apply()

    var updateRepo: String
        get() = sp.getString(KEY_UPDATE_REPO, DEFAULT_UPDATE_REPO)?.takeIf { it.isNotBlank() } ?: DEFAULT_UPDATE_REPO
        set(value) = sp.edit().putString(KEY_UPDATE_REPO, value.trim()).apply()

    val isSignedIn: Boolean
        get() = !token.isNullOrBlank()

    fun saveAuth(token: String, profileId: Long, login: String, avatar: String?) {
        sp.edit()
            .putString(KEY_TOKEN, token)
            .putLong(KEY_PROFILE_ID, profileId)
            .putString(KEY_PROFILE_LOGIN, login)
            .putString(KEY_PROFILE_AVATAR, avatar ?: "")
            .apply()
    }

    fun clearAuth() {
        sp.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_PROFILE_ID)
            .remove(KEY_PROFILE_LOGIN)
            .remove(KEY_PROFILE_AVATAR)
            .apply()
    }

    fun getDubPref(releaseId: Long): DubPref? {
        val raw = sp.getString(KEY_DUB_PREFS, null) ?: return null
        return try {
            val type = object : TypeToken<Map<String, DubPref>>() {}.type
            val map: Map<String, DubPref> = gson.fromJson(raw, type) ?: return null
            map[releaseId.toString()]
        } catch (_: Exception) {
            null
        }
    }

    fun saveDubPref(releaseId: Long, pref: DubPref) {
        val raw = sp.getString(KEY_DUB_PREFS, null)
        val map: MutableMap<String, DubPref> = try {
            val type = object : TypeToken<MutableMap<String, DubPref>>() {}.type
            if (raw != null) gson.fromJson(raw, type) ?: mutableMapOf() else mutableMapOf()
        } catch (_: Exception) {
            mutableMapOf()
        }
        map[releaseId.toString()] = pref
        sp.edit().putString(KEY_DUB_PREFS, gson.toJson(map)).apply()
    }

    fun getProgressList(): List<WatchProgress> {
        val raw = sp.getString(KEY_PROGRESS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<WatchProgress>>() {}.type
            val list: List<WatchProgress> = gson.fromJson(raw, type) ?: emptyList()
            list.sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getProgress(releaseId: Long): WatchProgress? =
        getProgressList().firstOrNull { it.releaseId == releaseId }

    fun saveProgress(entry: WatchProgress) {
        val current = getProgressList().toMutableList()
        current.removeAll { it.releaseId == entry.releaseId }
        current.add(0, entry)
        val trimmed = current.take(40)
        sp.edit().putString(KEY_PROGRESS, gson.toJson(trimmed)).apply()
    }

    fun deleteProgress(releaseId: Long) {
        val current = getProgressList().filterNot { it.releaseId == releaseId }
        sp.edit().putString(KEY_PROGRESS, gson.toJson(current)).apply()
    }

    companion object {
        private const val PREFS_NAME = "anixart_tv_prefs"
        private const val KEY_TOKEN = "token"
        private const val KEY_PROFILE_ID = "profile_id"
        private const val KEY_PROFILE_LOGIN = "profile_login"
        private const val KEY_PROFILE_AVATAR = "profile_avatar"
        private const val KEY_API_MIRROR = "api_mirror"
        private const val KEY_DEFAULT_QUALITY = "default_quality"
        private const val KEY_SKIP_OP_SECONDS = "skip_op_seconds"
        private const val KEY_AUTO_NEXT = "auto_next"
        private const val KEY_AUTO_SYNC_WATCHED = "auto_sync_watched"
        private const val KEY_PLAYBACK_SPEED = "playback_speed"
        private const val KEY_UPDATE_REPO = "update_repo"
        private const val KEY_DUB_PREFS = "dub_prefs"
        private const val KEY_PROGRESS = "watch_progress"

        const val DEFAULT_MIRROR = "https://api-s.anixsekai.com"
        const val DEFAULT_UPDATE_REPO = "teriyask15/AnixartTV"
        val API_MIRRORS = listOf(
            "https://api-s.anixsekai.com",
            "https://api.anixsekai.com",
            "https://api.anixart.tv"
        )
    }
}
