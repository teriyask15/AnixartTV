package com.anixarttv.app.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.anixarttv.app.BuildConfig
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class UpdateCheckResult(
    val hasUpdate: Boolean,
    val currentVersion: String,
    val latestVersion: String? = null,
    val releaseNotes: String? = null,
    val apkUrl: String? = null,
    val error: String? = null
)

object TvUpdater {

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun checkForUpdate(repoSlug: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val current = BuildConfig.VERSION_NAME
        val repo = repoSlug.trim().removePrefix("https://github.com/").trim('/')
        if (repo.isEmpty() || !repo.contains('/')) {
            return@withContext UpdateCheckResult(
                hasUpdate = false,
                currentVersion = current,
                error = "Укажите репозиторий GitHub в формате owner/repo"
            )
        }

        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "AnixartTV/$current")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckResult(
                        hasUpdate = false,
                        currentVersion = current,
                        error = "GitHub ответил HTTP ${resp.code}"
                    )
                }
                val raw = resp.body?.string().orEmpty()
                val json = gson.fromJson(raw, JsonObject::class.java)
                val tag = json.get("tag_name")?.asString?.trim()?.removePrefix("v").orEmpty()
                val notes = json.get("body")?.takeIf { it.isJsonPrimitive }?.asString
                var apkUrl: String? = null
                val assets = json.getAsJsonArray("assets")
                if (assets != null) {
                    for (elem in assets) {
                        val obj = elem.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                        val name = obj.get("name")?.asString.orEmpty()
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = obj.get("browser_download_url")?.asString
                            break
                        }
                    }
                }

                val newer = tag.isNotEmpty() && compareSemver(tag, current) > 0
                return@withContext UpdateCheckResult(
                    hasUpdate = newer && !apkUrl.isNullOrBlank(),
                    currentVersion = current,
                    latestVersion = tag.ifEmpty { null },
                    releaseNotes = notes,
                    apkUrl = apkUrl,
                    error = if (newer && apkUrl.isNullOrBlank()) "В релизе v$tag не найден .apk файл" else null
                )
            }
        } catch (e: Exception) {
            return@withContext UpdateCheckResult(
                hasUpdate = false,
                currentVersion = current,
                error = e.message ?: "Ошибка проверки обновлений"
            )
        }
    }

    suspend fun downloadApk(
        context: Context,
        apkUrl: String,
        version: String,
        onProgress: (percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) dir.mkdirs()
        dir.listFiles()?.forEach { old ->
            if (old.isFile && old.name.endsWith(".apk")) old.delete()
        }
        val safeVer = version.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val target = File(dir, "AnixartTV-$safeVer.apk")

        val req = Request.Builder()
            .url(apkUrl)
            .header("User-Agent", "AnixartTV/${BuildConfig.VERSION_NAME}")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Ошибка загрузки HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Пустой ответ сервера")
            val total = body.contentLength()
            var downloaded = 0L
            var lastPct = -1

            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                withContext(Dispatchers.Main) { onProgress(pct) }
                            }
                        }
                    }
                    output.flush()
                }
            }
        }

        if (!target.exists() || target.length() < 1024L) {
            throw IOException("Загруженный APK файл повреждён")
        }
        target
    }

    fun installApk(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun compareSemver(a: String, b: String): Int {
        val pa = a.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size, 3)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
