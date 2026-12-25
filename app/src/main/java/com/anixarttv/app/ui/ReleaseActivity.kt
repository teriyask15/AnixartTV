package com.anixarttv.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.anixarttv.app.AnixartTvApp
import com.anixarttv.app.R
import com.anixarttv.app.data.DubPref
import com.anixarttv.app.data.DubType
import com.anixarttv.app.data.Episode
import com.anixarttv.app.data.EpisodeSource
import com.anixarttv.app.data.LIST_STATUS_LABELS
import com.anixarttv.app.data.Release
import com.anixarttv.app.data.SimpleEpisodeArg
import com.anixarttv.app.databinding.ActivityReleaseBinding
import com.google.gson.Gson
import kotlinx.coroutines.launch

class ReleaseActivity : AppCompatActivity() {

    private lateinit var binding: ActivityReleaseBinding
    private lateinit var dubAdapter: SimpleChipAdapter
    private lateinit var sourceAdapter: SimpleChipAdapter
    private lateinit var episodeAdapter: EpisodeAdapter
    private lateinit var relatedAdapter: ReleaseAdapter

    private val api get() = AnixartTvApp.api
    private val prefs get() = AnixartTvApp.prefs
    private val gson = Gson()

    private var releaseId: Long = 0L
    private var currentRelease: Release? = null
    private var dubTypes: List<DubType> = emptyList()
    private var sources: List<EpisodeSource> = emptyList()
    private var episodes: MutableList<Episode> = mutableListOf()

    private var selectedDub: DubType? = null
    private var selectedSource: EpisodeSource? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReleaseBinding.inflate(layoutInflater)
        setContentView(binding.root)

        releaseId = intent.getLongExtra(EXTRA_RELEASE_ID, 0L)
        if (releaseId <= 0L) {
            Toast.makeText(this, "Некорректный ID релиза", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setupViews()
        loadRelease()
    }

    override fun onResume() {
        super.onResume()
        updatePrimaryPlayLabel()
    }

    private fun setupViews() {
        binding.btnBackRelease.setOnClickListener { finish() }

        dubAdapter = SimpleChipAdapter { chip, _ ->
            val dub = dubTypes.firstOrNull { it.id == chip.id } ?: return@SimpleChipAdapter
            selectedDub = dub
            loadSources(dub)
        }
        binding.rvDubTypes.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvDubTypes.adapter = dubAdapter

        sourceAdapter = SimpleChipAdapter { chip, _ ->
            val src = sources.firstOrNull { it.id == chip.id } ?: return@SimpleChipAdapter
            selectedSource = src
            saveLocalDubPref()
            loadEpisodes(selectedDub ?: return@SimpleChipAdapter, src)
        }
        binding.rvSources.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvSources.adapter = sourceAdapter

        episodeAdapter = EpisodeAdapter(
            matchParentWidth = true,
            onClick = { _, index -> launchPlayer(index, 0L) },
            onLongClick = { ep, index -> toggleEpisodeWatched(ep, index) }
        )
        binding.rvEpisodes.layoutManager = GridLayoutManager(this, 6)
        binding.rvEpisodes.adapter = episodeAdapter

        relatedAdapter = ReleaseAdapter(horizontalWidthDp = 154) { rel ->
            val intent = Intent(this, ReleaseActivity::class.java)
                .putExtra(EXTRA_RELEASE_ID, rel.id)
            startActivity(intent)
        }
        binding.rvRelated.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvRelated.adapter = relatedAdapter

        binding.btnPlayPrimary.setOnClickListener { startPrimaryPlayback() }
        binding.btnStatusList.setOnClickListener { showStatusDialog() }
        binding.btnFavorite.setOnClickListener { toggleFavorite() }
        binding.btnVote.setOnClickListener { showVoteDialog() }
        binding.btnPinDub.setOnClickListener { pinCurrentDub() }
    }

    private fun loadRelease() {
        binding.progressRelease.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val res = api.release(releaseId)
                val rel = res.release
                if (res.code != 0 || rel == null) {
                    Toast.makeText(this@ReleaseActivity, "Релиз не найден", Toast.LENGTH_SHORT).show()
                    finish()
                    return@launch
                }
                currentRelease = rel
                bindRelease(rel)
                loadDubTypes()
            } catch (e: Exception) {
                Toast.makeText(this@ReleaseActivity, "Ошибка: ${e.message ?: "нет сети"}", Toast.LENGTH_SHORT).show()
            } finally {
                binding.progressRelease.visibility = View.GONE
            }
        }
    }

    private fun bindRelease(rel: Release) {
        binding.txtReleaseTitle.text = rel.displayTitle()
        binding.txtReleaseOriginal.text = rel.titleOriginal.orEmpty()
        binding.txtReleaseMeta.text = rel.metaLine()
        binding.txtReleaseGenres.text = rel.genres.orEmpty()
        binding.txtReleaseDescription.text = rel.description?.takeIf { it.isNotBlank() } ?: "Описание отсутствует."

        val rating = rel.ratingText()
        if (rating.isNotEmpty()) {
            binding.txtReleaseRating.visibility = View.VISIBLE
            binding.txtReleaseRating.text = "★ $rating"
        } else {
            binding.txtReleaseRating.visibility = View.GONE
        }
        val votes = rel.voteCount ?: 0
        val yourVote = rel.yourVote ?: 0
        binding.txtReleaseVoteInfo.text = buildString {
            if (votes > 0) append("$votes оценок")
            if (yourVote > 0) {
                if (isNotEmpty()) append(" • ")
                append("Ваша оценка: $yourVote★")
            }
        }

        val poster = rel.posterUrl()
        if (poster.isNotBlank()) {
            binding.imgReleasePoster.load(poster) {
                placeholder(R.drawable.poster_placeholder)
                error(R.drawable.poster_placeholder)
            }
            binding.imgBackdrop.load(poster)
        }

        updateActionLabels(rel)

        val related = (rel.relatedReleases.orEmpty() + rel.recommendedReleases.orEmpty())
            .filter { it.id > 0L && it.id != rel.id }
            .distinctBy { it.id }
            .take(15)
        if (related.isNotEmpty()) {
            binding.relatedContainer.visibility = View.VISIBLE
            relatedAdapter.submitList(related)
        } else {
            binding.relatedContainer.visibility = View.GONE
        }

        binding.btnPlayPrimary.requestFocus()
    }

    private fun updateActionLabels(rel: Release) {
        val status = rel.profileListStatus ?: 0
        binding.btnStatusList.text = if (status > 0) {
            "📋 ${LIST_STATUS_LABELS[status] ?: "В списке"}"
        } else {
            "📋 В список"
        }
        binding.btnFavorite.text = if (rel.isFavorite) "♥ В избранном" else "♡ Избранное"
        val vote = rel.yourVote ?: 0
        binding.btnVote.text = if (vote > 0) "★ $vote/5" else "★ Оценить"
    }

    private fun loadDubTypes() {
        lifecycleScope.launch {
            try {
                val res = api.dubTypes(releaseId)
                val list = res.types.orEmpty()
                dubTypes = list
                if (list.isEmpty()) {
                    binding.btnPlayPrimary.isEnabled = false
                    binding.btnPlayPrimary.text = "Нет доступных серий"
                    return@launch
                }

                val saved = prefs.getDubPref(releaseId)
                val chosenIdx = when {
                    list.any { it.pinned } -> list.indexOfFirst { it.pinned }
                    saved != null -> list.indexOfFirst { it.id == saved.typeId }.takeIf { it >= 0 } ?: 0
                    else -> 0
                }
                val chosen = list[chosenIdx]
                selectedDub = chosen
                dubAdapter.submitList(list.map { ChipItem(it.id, "${it.name} (${it.episodesCount})") }, chosenIdx)
                loadSources(chosen)
            } catch (e: Exception) {
                Toast.makeText(this@ReleaseActivity, "Ошибка загрузки озвучек: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadSources(dub: DubType) {
        lifecycleScope.launch {
            try {
                val res = api.episodeSources(releaseId, dub.id)
                val list = res.sources.orEmpty()
                sources = list
                if (list.isEmpty()) {
                    episodes.clear()
                    episodeAdapter.submitList(emptyList())
                    return@launch
                }
                val saved = prefs.getDubPref(releaseId)
                val chosenIdx = if (saved != null && saved.typeId == dub.id) {
                    list.indexOfFirst { it.id == saved.sourceId }.takeIf { it >= 0 } ?: 0
                } else {
                    0
                }
                val chosen = list[chosenIdx]
                selectedSource = chosen
                sourceAdapter.submitList(list.map { ChipItem(it.id, it.name) }, chosenIdx)
                loadEpisodes(dub, chosen)
            } catch (e: Exception) {
                Toast.makeText(this@ReleaseActivity, "Ошибка загрузки источников: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadEpisodes(dub: DubType, source: EpisodeSource) {
        lifecycleScope.launch {
            try {
                val res = api.episodes(releaseId, dub.id, source.id)
                episodes = res.episodes.orEmpty().toMutableList()
                val progress = prefs.getProgress(releaseId)
                val activeIdx = if (progress != null) {
                    episodes.indexOfFirst { it.position == progress.position }
                } else {
                    -1
                }
                episodeAdapter.submitList(episodes.toList(), activeIdx)
                updatePrimaryPlayLabel()
            } catch (e: Exception) {
                Toast.makeText(this@ReleaseActivity, "Ошибка загрузки серий: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updatePrimaryPlayLabel() {
        if (episodes.isEmpty()) return
        val progress = prefs.getProgress(releaseId)
        if (progress != null && progress.currentTimeMs > 5_000L) {
            binding.btnPlayPrimary.text = "▶  Продолжить: ${progress.position} сер. (${formatTime(progress.currentTimeMs)})"
        } else {
            val firstUnwatched = episodes.firstOrNull { !it.isWatched } ?: episodes.first()
            binding.btnPlayPrimary.text = "▶  Смотреть: ${firstUnwatched.displayName()}"
        }
    }

    private fun startPrimaryPlayback() {
        if (episodes.isEmpty()) {
            Toast.makeText(this, "Серии ещё загружаются или недоступны", Toast.LENGTH_SHORT).show()
            return
        }
        val progress = prefs.getProgress(releaseId)
        if (progress != null) {
            val idx = episodes.indexOfFirst { it.position == progress.position }
            if (idx >= 0) {
                launchPlayer(idx, progress.currentTimeMs)
                return
            }
        }
        val unwatchedIdx = episodes.indexOfFirst { !it.isWatched }.takeIf { it >= 0 } ?: 0
        launchPlayer(unwatchedIdx, 0L)
    }

    private fun launchPlayer(episodeIndex: Int, resumeMs: Long) {
        val rel = currentRelease ?: return
        val dub = selectedDub ?: return
        val src = selectedSource ?: return
        if (episodeIndex !in episodes.indices) return

        saveLocalDubPref()
        val args = episodes.map {
            SimpleEpisodeArg(
                position = it.position,
                name = it.displayName(),
                url = it.url.orEmpty(),
                isWatched = it.isWatched
            )
        }
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_RELEASE_ID, rel.id)
            putExtra(PlayerActivity.EXTRA_RELEASE_TITLE, rel.displayTitle())
            putExtra(PlayerActivity.EXTRA_RELEASE_IMAGE, rel.posterUrl())
            putExtra(PlayerActivity.EXTRA_TYPE_ID, dub.id)
            putExtra(PlayerActivity.EXTRA_TYPE_NAME, dub.name)
            putExtra(PlayerActivity.EXTRA_SOURCE_ID, src.id)
            putExtra(PlayerActivity.EXTRA_SOURCE_NAME, src.name)
            putExtra(PlayerActivity.EXTRA_EPISODES_JSON, gson.toJson(args))
            putExtra(PlayerActivity.EXTRA_EPISODE_INDEX, episodeIndex)
            putExtra(PlayerActivity.EXTRA_RESUME_MS, resumeMs)
        }
        startActivity(intent)
    }

    private fun toggleEpisodeWatched(ep: Episode, index: Int) {
        if (!requireAuth()) return
        val src = selectedSource ?: return
        val newWatched = !ep.isWatched
        lifecycleScope.launch {
            try {
                val res = if (newWatched) api.markWatched(releaseId, src.id, ep.position)
                else api.markUnwatched(releaseId, src.id, ep.position)
                if (res.code == 0) {
                    episodes[index] = ep.copy(isWatched = newWatched)
                    episodeAdapter.submitList(episodes.toList())
                    val label = if (newWatched) "Отмечено просмотренной" else "Отметка снята"
                    Toast.makeText(this@ReleaseActivity, "${ep.displayName()}: $label", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@ReleaseActivity, "Ошибка: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showStatusDialog() {
        if (!requireAuth()) return
        val rel = currentRelease ?: return
        val statuses = listOf(1, 2, 3, 4, 5, 0)
        val labels = statuses.map { st ->
            if (st == 0) "Убрать из списка" else LIST_STATUS_LABELS[st].orEmpty()
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Добавить в список")
            .setItems(labels) { _, which ->
                val target = statuses[which]
                val prev = rel.profileListStatus ?: 0
                lifecycleScope.launch {
                    try {
                        val res = if (target == 0) {
                            if (prev > 0) api.removeFromList(prev, releaseId) else return@launch
                        } else {
                            api.addToList(target, releaseId)
                        }
                        if (res.code == 0) {
                            val updated = rel.copy(profileListStatus = target)
                            currentRelease = updated
                            updateActionLabels(updated)
                            Toast.makeText(
                                this@ReleaseActivity,
                                if (target == 0) "Удалено из списка" else "Список: ${LIST_STATUS_LABELS[target]}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(this@ReleaseActivity, "Ошибка: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun toggleFavorite() {
        if (!requireAuth()) return
        val rel = currentRelease ?: return
        val newFav = !rel.isFavorite
        lifecycleScope.launch {
            try {
                val res = if (newFav) api.addFavorite(releaseId) else api.removeFavorite(releaseId)
                if (res.code == 0) {
                    val updated = rel.copy(isFavorite = newFav)
                    currentRelease = updated
                    updateActionLabels(updated)
                    Toast.makeText(
                        this@ReleaseActivity,
                        if (newFav) "Добавлено в избранное" else "Убрано из избранного",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@ReleaseActivity, "Ошибка: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showVoteDialog() {
        if (!requireAuth()) return
        val rel = currentRelease ?: return
        val labels = arrayOf("★ 5 — Шедевр", "★ 4 — Отлично", "★ 3 — Нормально", "★ 2 — Слабо", "★ 1 — Плохо", "Убрать оценку")
        val votes = intArrayOf(5, 4, 3, 2, 1, 0)
        AlertDialog.Builder(this)
            .setTitle("Оценить аниме")
            .setItems(labels) { _, which ->
                val v = votes[which]
                lifecycleScope.launch {
                    try {
                        val res = if (v == 0) api.deleteVote(releaseId) else api.voteRelease(releaseId, v)
                        if (res.code == 0) {
                            val updated = rel.copy(yourVote = v)
                            currentRelease = updated
                            updateActionLabels(updated)
                            Toast.makeText(this@ReleaseActivity, if (v == 0) "Оценка удалена" else "Оценка: $v★", Toast.LENGTH_SHORT).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(this@ReleaseActivity, "Ошибка: ${e.message ?: ""}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun pinCurrentDub() {
        val dub = selectedDub ?: return
        saveLocalDubPref()
        if (!prefs.isSignedIn) {
            Toast.makeText(this, "Озвучка «${dub.name}» сохранена локально", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            try {
                api.pinDubType(releaseId, dub.id)
                Toast.makeText(this@ReleaseActivity, "Озвучка «${dub.name}» закреплена", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                Toast.makeText(this@ReleaseActivity, "Озвучка сохранена локально", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun saveLocalDubPref() {
        val dub = selectedDub ?: return
        val src = selectedSource ?: return
        prefs.saveDubPref(releaseId, DubPref(dub.id, dub.name, src.id, src.name))
    }

    private fun requireAuth(): Boolean {
        if (prefs.isSignedIn) return true
        AuthDialog(this) {
            loadRelease()
        }.show()
        return false
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format("%02d:%02d", m, s)
    }

    companion object {
        const val EXTRA_RELEASE_ID = "release_id"
    }
}
