package com.anixarttv.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.recyclerview.widget.LinearLayoutManager
import com.anixarttv.app.AnixartTvApp
import com.anixarttv.app.data.Episode
import com.anixarttv.app.data.ParsedVideoResult
import com.anixarttv.app.data.SimpleEpisodeArg
import com.anixarttv.app.data.VideoParsers
import com.anixarttv.app.data.VideoQualityItem
import com.anixarttv.app.data.WatchProgress
import com.anixarttv.app.databinding.ActivityPlayerBinding
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPlayerBinding
    private lateinit var episodesAdapter: EpisodeAdapter

    private val api get() = AnixartTvApp.api
    private val prefs get() = AnixartTvApp.prefs
    private val gson = Gson()

    private val streamHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private var player: ExoPlayer? = null
    private var releaseId: Long = 0L
    private var releaseTitle: String = ""
    private var releaseImage: String = ""
    private var typeId: Long = 0L
    private var typeName: String = ""
    private var sourceId: Long = 0L
    private var sourceName: String = ""
    private var episodes: MutableList<SimpleEpisodeArg> = mutableListOf()
    private var currentEpisodeIndex: Int = 0
    private var pendingResumeMs: Long = 0L

    private var currentParsed: ParsedVideoResult? = null
    private var currentQuality: VideoQualityItem? = null

    private var tickerJob: Job? = null
    private var hideOsdJob: Job? = null
    private var feedbackJob: Job? = null
    private var autoNextJob: Job? = null
    private var parseJob: Job? = null

    private var isScrubbing: Boolean = false
    private var historySentForEpisode: Int = -1
    private var watchedSentForEpisode: Int = -1
    private var tickCounter: Int = 0
    private var lastBackMs: Long = 0L
    private var currentSpeed: Float = 1.0f

    private val speeds = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f, 4.0f, 5.0f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!readIntentExtras()) {
            Toast.makeText(this, "Не удалось открыть плеер", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        currentSpeed = prefs.playbackSpeed
        setupControls()
        initPlayer()
        startTicker()
        loadAndPlayEpisode(currentEpisodeIndex, pendingResumeMs)
    }

    override fun onPause() {
        super.onPause()
        saveLocalProgressNow()
        player?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        tickerJob?.cancel()
        hideOsdJob?.cancel()
        feedbackJob?.cancel()
        autoNextJob?.cancel()
        parseJob?.cancel()
        player?.release()
        player = null
    }

    private fun readIntentExtras(): Boolean {
        releaseId = intent.getLongExtra(EXTRA_RELEASE_ID, 0L)
        releaseTitle = intent.getStringExtra(EXTRA_RELEASE_TITLE).orEmpty()
        releaseImage = intent.getStringExtra(EXTRA_RELEASE_IMAGE).orEmpty()
        typeId = intent.getLongExtra(EXTRA_TYPE_ID, 0L)
        typeName = intent.getStringExtra(EXTRA_TYPE_NAME).orEmpty()
        sourceId = intent.getLongExtra(EXTRA_SOURCE_ID, 0L)
        sourceName = intent.getStringExtra(EXTRA_SOURCE_NAME).orEmpty()
        currentEpisodeIndex = intent.getIntExtra(EXTRA_EPISODE_INDEX, 0)
        pendingResumeMs = intent.getLongExtra(EXTRA_RESUME_MS, 0L)

        val json = intent.getStringExtra(EXTRA_EPISODES_JSON).orEmpty()
        val listType = object : TypeToken<List<SimpleEpisodeArg>>() {}.type
        val parsed: List<SimpleEpisodeArg> = try {
            gson.fromJson(json, listType) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        episodes = parsed.toMutableList()
        if (episodes.isEmpty()) return false
        currentEpisodeIndex = currentEpisodeIndex.coerceIn(0, episodes.lastIndex)
        return true
    }

    private fun initPlayer() {
        // Memory-safe buffer sizes tuned for Yandex.TV / MT9256 (1.5-2 GB RAM)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 2_500, 5_000)
            .build()

        val exo = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()
            .also { p ->
                p.playbackParameters = PlaybackParameters(currentSpeed)
                p.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        binding.progressPlayer.visibility =
                            if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                        if (playbackState == Player.STATE_ENDED) {
                            onEpisodeEnded()
                        }
                        updatePlayPauseButton()
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        updatePlayPauseButton()
                        if (isPlaying) scheduleOsdHide()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        binding.progressPlayer.visibility = View.GONE
                        showError("Ошибка воспроизведения: ${error.errorCodeName}")
                    }
                })
            }

        player = exo
        binding.playerView.player = exo
    }

    private fun setupControls() {
        binding.btnSkipOpManual.text = "+${prefs.skipOpSeconds}с"
        binding.btnSpeed.text = formatSpeed(currentSpeed)

        binding.btnPlayerBack.setOnClickListener {
            saveLocalProgressNow()
            finish()
        }
        binding.btnPlayPause.setOnClickListener { togglePlayPause() }
        binding.btnRewind.setOnClickListener { seekRelative(-10_000L) }
        binding.btnForward.setOnClickListener { seekRelative(10_000L) }
        binding.btnSkipOpManual.setOnClickListener { seekRelative(prefs.skipOpSeconds * 1000L) }
        binding.btnPrevEp.setOnClickListener { playPreviousEpisode() }
        binding.btnNextEp.setOnClickListener { playNextEpisode() }
        binding.btnQuality.setOnClickListener { showQualityDialog() }
        binding.btnSpeed.setOnClickListener { cycleSpeed() }
        binding.btnEpisodesDrawer.setOnClickListener { toggleEpisodesDrawer() }

        binding.btnSkipOpening.setOnClickListener {
            val opStop = currentParsed?.opening?.stop ?: return@setOnClickListener
            player?.seekTo(opStop * 1000L)
            binding.btnSkipOpening.visibility = View.GONE
            showCenterFeedback("Опенинг пропущен")
        }

        binding.btnAutoNextNow.setOnClickListener {
            cancelAutoNext()
            playNextEpisode()
        }
        binding.btnAutoNextCancel.setOnClickListener { cancelAutoNext() }

        binding.btnRetryStream.setOnClickListener {
            binding.playerErrorOverlay.visibility = View.GONE
            loadAndPlayEpisode(currentEpisodeIndex, player?.currentPosition ?: 0L)
        }
        binding.btnOpenExternal.setOnClickListener {
            val fallback = currentParsed?.iframeFallback ?: episodes.getOrNull(currentEpisodeIndex)?.url
            if (!fallback.isNullOrBlank()) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallback)))
                } catch (_: Exception) {
                    Toast.makeText(this, "Не найден браузер на ТВ", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val dur = player?.duration?.takeIf { it > 0L } ?: return
                val targetMs = (dur * progress) / 1000L
                binding.txtCurrentTime.text = formatTime(targetMs)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isScrubbing = true
                hideOsdJob?.cancel()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isScrubbing = false
                val dur = player?.duration?.takeIf { it > 0L } ?: return
                val targetMs = (dur * (seekBar?.progress ?: 0)) / 1000L
                player?.seekTo(targetMs)
                scheduleOsdHide()
            }
        })

        episodesAdapter = EpisodeAdapter(
            matchParentWidth = true,
            onClick = { _, index ->
                binding.episodesOverlay.visibility = View.GONE
                loadAndPlayEpisode(index, 0L)
            }
        )
        binding.rvPlayerEpisodes.layoutManager = LinearLayoutManager(this)
        binding.rvPlayerEpisodes.adapter = episodesAdapter
        refreshEpisodeDrawer()
    }

    private fun refreshEpisodeDrawer() {
        val list = episodes.map {
            Episode(position = it.position, name = it.name, url = it.url, isWatched = it.isWatched)
        }
        episodesAdapter.submitList(list, currentEpisodeIndex)
    }

    private fun loadAndPlayEpisode(index: Int, startMs: Long) {
        if (index !in episodes.indices) return
        cancelAutoNext()
        parseJob?.cancel()

        currentEpisodeIndex = index
        historySentForEpisode = -1
        watchedSentForEpisode = -1
        currentParsed = null
        currentQuality = null

        val ep = episodes[index]
        binding.txtPlayerTitle.text = releaseTitle
        binding.txtPlayerSubtitle.text = "${ep.name} • $typeName ($sourceName)"
        binding.txtQualityBadge.text = ""
        binding.btnSkipOpening.visibility = View.GONE
        binding.playerErrorOverlay.visibility = View.GONE
        binding.progressPlayer.visibility = View.VISIBLE
        binding.btnPrevEp.isEnabled = index > 0
        binding.btnNextEp.isEnabled = index < episodes.lastIndex
        refreshEpisodeDrawer()
        showOsd(focusPlay = true)

        parseJob = lifecycleScope.launch {
            val parsed = VideoParsers.parseEpisodeVideo(ep.url, sourceName)
            currentParsed = parsed

            if (parsed.qualities.isEmpty()) {
                binding.progressPlayer.visibility = View.GONE
                showError("Источник ${parsed.sourceName} не отдал прямой видеопоток.\nМожно открыть в браузере или выбрать другой источник.")
                return@launch
            }

            val chosen = pickPreferredQuality(parsed.qualities, prefs.defaultQuality)
            playStream(chosen, parsed.headers, startMs)
        }
    }

    private fun pickPreferredQuality(list: List<VideoQualityItem>, preferred: String): VideoQualityItem {
        if (preferred == "auto") return list.first()
        return list.firstOrNull { it.quality == preferred }
            ?: list.firstOrNull { it.quality.startsWith(preferred) }
            ?: list.first()
    }

    private fun playStream(quality: VideoQualityItem, headers: Map<String, String>, startMs: Long) {
        val exo = player ?: return
        currentQuality = quality
        val qLabel = if (quality.quality == "auto") "Авто" else "${quality.quality}p"
        binding.btnQuality.text = qLabel
        binding.txtQualityBadge.text = "$qLabel • ${currentParsed?.sourceName.orEmpty()}"

        val dataSourceFactory = OkHttpDataSource.Factory(streamHttpClient)
        if (headers.isNotEmpty()) {
            dataSourceFactory.setDefaultRequestProperties(headers)
        }

        val mime = when (quality.type) {
            "hls" -> MimeTypes.APPLICATION_M3U8
            "mp4" -> MimeTypes.VIDEO_MP4
            else -> if (quality.src.contains(".m3u8")) MimeTypes.APPLICATION_M3U8 else null
        }

        val mediaItemBuilder = MediaItem.Builder().setUri(quality.src)
        if (mime != null) mediaItemBuilder.setMimeType(mime)

        val mediaSource = DefaultMediaSourceFactory(dataSourceFactory)
            .createMediaSource(mediaItemBuilder.build())

        exo.setMediaSource(mediaSource, startMs.coerceAtLeast(0L))
        exo.playbackParameters = PlaybackParameters(currentSpeed)
        exo.prepare()
        exo.playWhenReady = true
    }

    // Fixed coroutine ticker: never reset on playback state changes
    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = lifecycleScope.launch {
            while (isActive) {
                delay(1000L)
                val p = player ?: continue
                val pos = p.currentPosition.coerceAtLeast(0L)
                val dur = p.duration.takeIf { it > 0L } ?: 0L

                if (!isScrubbing) {
                    binding.txtCurrentTime.text = formatTime(pos)
                    binding.txtTotalTime.text = formatTime(dur)
                    if (dur > 0L) {
                        binding.seekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
                    } else {
                        binding.seekBar.progress = 0
                    }
                }

                // Smart AniLibria opening skip pill
                val op = currentParsed?.opening
                val posSec = (pos / 1000L).toInt()
                val inOpening = op != null && posSec >= op.start && posSec < op.stop
                binding.btnSkipOpening.visibility =
                    if (inOpening && binding.episodesOverlay.visibility != View.VISIBLE &&
                        binding.autoNextOverlay.visibility != View.VISIBLE
                    ) View.VISIBLE else View.GONE

                // Every 5 seconds: save local progress + sync Anixart history/watched
                tickCounter++
                if (tickCounter % 5 == 0 && p.isPlaying && pos >= 3_000L) {
                    saveLocalProgressNow()
                    syncProgressWithServer(pos, dur)
                }
            }
        }
    }

    private fun syncProgressWithServer(posMs: Long, durMs: Long) {
        if (!prefs.isSignedIn) return
        val ep = episodes.getOrNull(currentEpisodeIndex) ?: return

        if (historySentForEpisode != ep.position && posMs >= 3_000L) {
            historySentForEpisode = ep.position
            lifecycleScope.launch {
                try {
                    api.addHistory(releaseId, sourceId, ep.position)
                } catch (_: Exception) {
                }
            }
        }

        if (prefs.autoSyncWatched &&
            watchedSentForEpisode != ep.position &&
            durMs > 10_000L &&
            (posMs.toDouble() / durMs.toDouble()) >= 0.85
        ) {
            markCurrentEpisodeWatched()
        }
    }

    private fun markCurrentEpisodeWatched() {
        val ep = episodes.getOrNull(currentEpisodeIndex) ?: return
        if (watchedSentForEpisode == ep.position) return
        watchedSentForEpisode = ep.position
        episodes[currentEpisodeIndex] = ep.copy(isWatched = true)
        refreshEpisodeDrawer()

        if (prefs.isSignedIn) {
            lifecycleScope.launch {
                try {
                    api.markWatched(releaseId, sourceId, ep.position)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun saveLocalProgressNow() {
        val p = player ?: return
        val ep = episodes.getOrNull(currentEpisodeIndex) ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it > 0L } ?: 0L
        if (pos < 2_000L) return

        prefs.saveProgress(
            WatchProgress(
                releaseId = releaseId,
                releaseTitle = releaseTitle,
                releaseImage = releaseImage,
                typeId = typeId,
                typeName = typeName,
                sourceId = sourceId,
                sourceName = sourceName,
                position = ep.position,
                episodeName = ep.name,
                episodeUrl = ep.url,
                currentTimeMs = pos,
                durationMs = dur,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun onEpisodeEnded() {
        if (prefs.autoSyncWatched) markCurrentEpisodeWatched()
        if (prefs.autoNext && currentEpisodeIndex < episodes.lastIndex) {
            startAutoNextCountdown()
        }
    }

    private fun startAutoNextCountdown() {
        autoNextJob?.cancel()
        binding.autoNextOverlay.visibility = View.VISIBLE
        binding.btnAutoNextNow.requestFocus()
        autoNextJob = lifecycleScope.launch {
            for (sec in 5 downTo 1) {
                binding.txtAutoNextTitle.text = "Следующая серия через $sec с…"
                delay(1000L)
            }
            binding.autoNextOverlay.visibility = View.GONE
            playNextEpisode()
        }
    }

    private fun cancelAutoNext() {
        autoNextJob?.cancel()
        autoNextJob = null
        binding.autoNextOverlay.visibility = View.GONE
    }

    private fun playNextEpisode() {
        if (currentEpisodeIndex < episodes.lastIndex) {
            loadAndPlayEpisode(currentEpisodeIndex + 1, 0L)
        } else {
            Toast.makeText(this, "Это последняя серия", Toast.LENGTH_SHORT).show()
        }
    }

    private fun playPreviousEpisode() {
        if (currentEpisodeIndex > 0) {
            loadAndPlayEpisode(currentEpisodeIndex - 1, 0L)
        }
    }

    private fun togglePlayPause() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            showCenterFeedback("⏸ Пауза")
        } else {
            p.play()
            showCenterFeedback("▶ Воспроизведение")
        }
        updatePlayPauseButton()
        showOsd(focusPlay = false)
    }

    private fun updatePlayPauseButton() {
        val playing = player?.isPlaying == true
        binding.btnPlayPause.text = if (playing) "⏸ Пауза" else "▶ Играть"
    }

    private fun seekRelative(deltaMs: Long) {
        val p = player ?: return
        val dur = p.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (p.currentPosition + deltaMs).coerceIn(0L, dur)
        p.seekTo(target)
        val sec = (deltaMs / 1000L)
        showCenterFeedback(if (sec >= 0) "+${sec}с" else "${sec}с")
    }

    private fun cycleSpeed() {
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - currentSpeed) < 0.01f }.takeIf { it >= 0 } ?: 3
        currentSpeed = speeds[(idx + 1) % speeds.size]
        prefs.playbackSpeed = currentSpeed
        player?.playbackParameters = PlaybackParameters(currentSpeed)
        val label = formatSpeed(currentSpeed)
        binding.btnSpeed.text = label
        showCenterFeedback("Скорость $label")
        scheduleOsdHide()
    }

    private fun showQualityDialog() {
        val parsed = currentParsed ?: return
        if (parsed.qualities.isEmpty()) return
        hideOsdJob?.cancel()
        val labels = parsed.qualities.map { if (it.quality == "auto") "Авто" else "${it.quality}p" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Качество видео")
            .setItems(labels) { _, which ->
                val chosen = parsed.qualities[which]
                val pos = player?.currentPosition ?: 0L
                playStream(chosen, parsed.headers, pos)
                scheduleOsdHide()
            }
            .setOnCancelListener { scheduleOsdHide() }
            .show()
    }

    private fun toggleEpisodesDrawer() {
        val open = binding.episodesOverlay.visibility != View.VISIBLE
        binding.episodesOverlay.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            hideOsdJob?.cancel()
            binding.osdOverlay.visibility = View.GONE
            binding.rvPlayerEpisodes.scrollToPosition(currentEpisodeIndex)
            binding.rvPlayerEpisodes.requestFocus()
        } else {
            showOsd(focusPlay = true)
        }
    }

    private fun showOsd(focusPlay: Boolean) {
        binding.osdOverlay.visibility = View.VISIBLE
        if (focusPlay) binding.btnPlayPause.requestFocus()
        scheduleOsdHide()
    }

    private fun scheduleOsdHide() {
        hideOsdJob?.cancel()
        hideOsdJob = lifecycleScope.launch {
            delay(5000L)
            if (player?.isPlaying == true &&
                binding.episodesOverlay.visibility != View.VISIBLE &&
                binding.playerErrorOverlay.visibility != View.VISIBLE
            ) {
                binding.osdOverlay.visibility = View.GONE
            }
        }
    }

    private fun showCenterFeedback(text: String) {
        feedbackJob?.cancel()
        binding.txtSeekFeedback.visibility = View.VISIBLE
        binding.txtSeekFeedback.text = text
        feedbackJob = lifecycleScope.launch {
            delay(1100L)
            binding.txtSeekFeedback.visibility = View.GONE
        }
    }

    private fun showError(message: String) {
        binding.playerErrorOverlay.visibility = View.VISIBLE
        binding.txtPlayerError.text = message
        binding.btnRetryStream.requestFocus()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (binding.episodesOverlay.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                toggleEpisodesDrawer()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        if (binding.autoNextOverlay.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                cancelAutoNext()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        val osdVisible = binding.osdOverlay.visibility == View.VISIBLE
        if (osdVisible) {
            scheduleOsdHide()
        }

        when (keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (osdVisible && binding.playerErrorOverlay.visibility != View.VISIBLE) {
                    binding.osdOverlay.visibility = View.GONE
                    return true
                }
                val now = System.currentTimeMillis()
                if (now - lastBackMs < 2000L) {
                    saveLocalProgressNow()
                    finish()
                } else {
                    lastBackMs = now
                    Toast.makeText(this, "Нажмите «Назад» ещё раз для выхода", Toast.LENGTH_SHORT).show()
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                togglePlayPause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                player?.play()
                showCenterFeedback("▶ Воспроизведение")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.pause()
                showCenterFeedback("⏸ Пауза")
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekRelative(15_000L)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekRelative(-15_000L)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                playNextEpisode()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                playPreviousEpisode()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (!osdVisible) {
                    seekRelative(-10_000L)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (!osdVisible) {
                    seekRelative(10_000L)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (!osdVisible) {
                    showOsd(focusPlay = true)
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (!osdVisible) {
                    if (binding.btnSkipOpening.visibility == View.VISIBLE) {
                        binding.btnSkipOpening.performClick()
                        return true
                    }
                    togglePlayPause()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun formatSpeed(speed: Float): String {
        val str = if (speed == speed.toInt().toFloat()) speed.toInt().toString()
        else speed.toString().trimEnd('0').trimEnd('.')
        return "${str}×"
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s)
        else String.format("%02d:%02d", m, s)
    }

    companion object {
        const val EXTRA_RELEASE_ID = "release_id"
        const val EXTRA_RELEASE_TITLE = "release_title"
        const val EXTRA_RELEASE_IMAGE = "release_image"
        const val EXTRA_TYPE_ID = "type_id"
        const val EXTRA_TYPE_NAME = "type_name"
        const val EXTRA_SOURCE_ID = "source_id"
        const val EXTRA_SOURCE_NAME = "source_name"
        const val EXTRA_EPISODES_JSON = "episodes_json"
        const val EXTRA_EPISODE_INDEX = "episode_index"
        const val EXTRA_RESUME_MS = "resume_ms"
    }
}
