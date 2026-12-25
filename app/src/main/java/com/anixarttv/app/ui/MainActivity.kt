package com.anixarttv.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.anixarttv.app.AnixartTvApp
import com.anixarttv.app.BuildConfig
import com.anixarttv.app.R
import com.anixarttv.app.data.Prefs
import com.anixarttv.app.data.ScheduleResponse
import com.anixarttv.app.data.TvUpdater
import com.anixarttv.app.data.UpdateCheckResult
import com.anixarttv.app.data.WatchProgress
import com.anixarttv.app.databinding.ActivityMainBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Calendar

class MainActivity : AppCompatActivity() {

    private enum class Section {
        HOME, SCHEDULE, SEARCH, BOOKMARKS, HISTORY, COLLECTIONS, PROFILE, SETTINGS
    }

    private lateinit var binding: ActivityMainBinding
    private lateinit var releaseAdapter: ReleaseAdapter
    private lateinit var continueAdapter: ContinueAdapter
    private lateinit var collectionAdapter: CollectionAdapter
    private lateinit var chipAdapter: SimpleChipAdapter

    private var currentSection: Section = Section.HOME
    private var inCollectionId: Long? = null
    private var cachedSchedule: ScheduleResponse? = null
    private var loadJob: Job? = null
    private var lastBackMs: Long = 0L
    private var pendingUpdate: UpdateCheckResult? = null

    private val api get() = AnixartTvApp.api
    private val prefs get() = AnixartTvApp.prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupAdapters()
        setupRail()
        setupSearch()
        setupProfileControls()
        setupSettingsControls()
        setupBackHandling()

        updateRailUserLabel()
        switchSection(Section.HOME)
        binding.navHome.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        updateRailUserLabel()
        if (currentSection == Section.HOME) {
            refreshContinueWatching()
        }
    }

    private fun setupAdapters() {
        releaseAdapter = ReleaseAdapter { release -> openRelease(release.id) }
        continueAdapter = ContinueAdapter { progress -> openProgress(progress) }
        collectionAdapter = CollectionAdapter { col ->
            inCollectionId = col.id
            loadCollectionReleases(col.id, col.title ?: "Коллекция")
        }
        chipAdapter = SimpleChipAdapter { chip, idx -> onChipSelected(chip, idx) }

        binding.rvReleases.layoutManager = GridLayoutManager(this, 5)
        binding.rvReleases.adapter = releaseAdapter

        binding.rvCollections.layoutManager = GridLayoutManager(this, 3)
        binding.rvCollections.adapter = collectionAdapter

        binding.rvContinue.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvContinue.adapter = continueAdapter

        binding.rvChips.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvChips.adapter = chipAdapter
    }

    private fun setupRail() {
        binding.navHome.setOnClickListener { switchSection(Section.HOME) }
        binding.navSchedule.setOnClickListener { switchSection(Section.SCHEDULE) }
        binding.navSearch.setOnClickListener { switchSection(Section.SEARCH) }
        binding.navBookmarks.setOnClickListener { switchSection(Section.BOOKMARKS) }
        binding.navHistory.setOnClickListener { switchSection(Section.HISTORY) }
        binding.navCollections.setOnClickListener { switchSection(Section.COLLECTIONS) }
        binding.navRandom.setOnClickListener { openRandomRelease() }
        binding.navProfile.setOnClickListener { switchSection(Section.PROFILE) }
        binding.navSettings.setOnClickListener { switchSection(Section.SETTINGS) }
        binding.txtRailUser.setOnClickListener {
            if (prefs.isSignedIn) switchSection(Section.PROFILE)
            else showAuthDialog()
        }
    }

    private fun setupSearch() {
        binding.btnSearchSubmit.setOnClickListener { runSearch() }
        binding.edtSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runSearch()
                true
            } else {
                false
            }
        }
    }

    private fun setupProfileControls() {
        binding.btnProfileAuth.setOnClickListener { showAuthDialog() }
        binding.btnProfileLogout.setOnClickListener {
            prefs.clearAuth()
            updateRailUserLabel()
            renderProfile()
            Toast.makeText(this, "Вы вышли из аккаунта", Toast.LENGTH_SHORT).show()
        }
        binding.btnOpenHistory.setOnClickListener { switchSection(Section.HISTORY) }
    }

    private fun setupSettingsControls() {
        val qualities = listOf("1080", "720", "480", "360", "auto")
        binding.btnQualitySetting.setOnClickListener {
            val idx = qualities.indexOf(prefs.defaultQuality).takeIf { it >= 0 } ?: 1
            val next = qualities[(idx + 1) % qualities.size]
            prefs.defaultQuality = next
            renderSettingsValues()
        }
        binding.btnSkipOpMinus.setOnClickListener {
            prefs.skipOpSeconds = prefs.skipOpSeconds - 5
            renderSettingsValues()
        }
        binding.btnSkipOpPlus.setOnClickListener {
            prefs.skipOpSeconds = prefs.skipOpSeconds + 5
            renderSettingsValues()
        }
        binding.btnAutoNextToggle.setOnClickListener {
            prefs.autoNext = !prefs.autoNext
            renderSettingsValues()
        }
        binding.btnAutoSyncToggle.setOnClickListener {
            prefs.autoSyncWatched = !prefs.autoSyncWatched
            renderSettingsValues()
        }
        binding.btnMirrorSwitch.setOnClickListener {
            val list = Prefs.API_MIRRORS
            val idx = list.indexOf(prefs.apiMirrorUrl).takeIf { it >= 0 } ?: 0
            prefs.apiMirrorUrl = list[(idx + 1) % list.size]
            renderSettingsValues()
            Toast.makeText(this, "Зеркало изменено: ${prefs.apiMirrorUrl}", Toast.LENGTH_SHORT).show()
        }
        binding.btnMirrorCheck.setOnClickListener { checkMirrors() }
        binding.btnSaveRepo.setOnClickListener {
            prefs.updateRepo = binding.edtUpdateRepo.text?.toString()?.trim().orEmpty()
            Toast.makeText(this, "Репозиторий сохранён", Toast.LENGTH_SHORT).show()
        }
        binding.btnCheckUpdate.setOnClickListener { checkAppUpdate() }
        binding.btnInstallUpdate.setOnClickListener { downloadAndInstallUpdate() }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (inCollectionId != null) {
                    inCollectionId = null
                    switchSection(Section.COLLECTIONS)
                    return
                }
                val focused = currentFocus
                val inRail = focused != null && isViewInside(focused, binding.navRail)
                if (!inRail) {
                    activeNavView().requestFocus()
                    return
                }
                if (currentSection != Section.HOME) {
                    switchSection(Section.HOME)
                    binding.navHome.requestFocus()
                    return
                }
                val now = System.currentTimeMillis()
                if (now - lastBackMs < 2000L) {
                    finish()
                } else {
                    lastBackMs = now
                    Toast.makeText(this@MainActivity, "Нажмите «Назад» ещё раз для выхода", Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun isViewInside(view: View, parent: View): Boolean {
        var cur: View? = view
        while (cur != null) {
            if (cur === parent) return true
            cur = cur.parent as? View
        }
        return false
    }

    private fun activeNavView(): View = when (currentSection) {
        Section.HOME -> binding.navHome
        Section.SCHEDULE -> binding.navSchedule
        Section.SEARCH -> binding.navSearch
        Section.BOOKMARKS -> binding.navBookmarks
        Section.HISTORY -> binding.navHistory
        Section.COLLECTIONS -> binding.navCollections
        Section.PROFILE -> binding.navProfile
        Section.SETTINGS -> binding.navSettings
    }

    private fun updateNavSelection() {
        val pairs = listOf(
            Section.HOME to binding.navHome,
            Section.SCHEDULE to binding.navSchedule,
            Section.SEARCH to binding.navSearch,
            Section.BOOKMARKS to binding.navBookmarks,
            Section.HISTORY to binding.navHistory,
            Section.COLLECTIONS to binding.navCollections,
            Section.PROFILE to binding.navProfile,
            Section.SETTINGS to binding.navSettings
        )
        pairs.forEach { (sec, view) -> view.isSelected = (sec == currentSection) }
    }

    private fun updateRailUserLabel() {
        binding.txtRailUser.text = if (prefs.isSignedIn) {
            "👤 ${prefs.profileLogin.ifBlank { "Профиль" }}"
        } else {
            getString(R.string.guest_label)
        }
    }

    private fun switchSection(section: Section) {
        loadJob?.cancel()
        currentSection = section
        inCollectionId = null
        updateNavSelection()

        val isCatalog = section != Section.PROFILE && section != Section.SETTINGS
        binding.contentCatalog.visibility = if (isCatalog) View.VISIBLE else View.GONE
        binding.panelProfile.visibility = if (section == Section.PROFILE) View.VISIBLE else View.GONE
        binding.panelSettings.visibility = if (section == Section.SETTINGS) View.VISIBLE else View.GONE

        binding.searchBar.visibility = View.GONE
        binding.continueContainer.visibility = View.GONE
        binding.btnHeaderAction.visibility = View.GONE
        binding.rvChips.visibility = View.VISIBLE
        binding.rvCollections.visibility = View.GONE
        binding.rvReleases.visibility = View.VISIBLE
        binding.txtGridTitle.visibility = View.GONE
        binding.txtEmptyState.visibility = View.GONE

        when (section) {
            Section.HOME -> {
                binding.txtPageTitle.text = "Главная"
                binding.txtPageSubtitle.text = "Популярное и новинки сезона"
                refreshContinueWatching()
                val chips = listOf(
                    ChipItem(0, "Популярное"),
                    ChipItem(1, "Недавние"),
                    ChipItem(2, "Онгоинги"),
                    ChipItem(3, "Завершённые"),
                    ChipItem(4, "Анонсы")
                )
                chipAdapter.submitList(chips, 0)
                loadHomeTab(0)
            }
            Section.SCHEDULE -> {
                binding.txtPageTitle.text = "Расписание"
                binding.txtPageSubtitle.text = "Выход новых серий по дням недели"
                val todayIdx = todayMondayIndex()
                val chips = listOf(
                    ChipItem(0, "Пн"), ChipItem(1, "Вт"), ChipItem(2, "Ср"),
                    ChipItem(3, "Чт"), ChipItem(4, "Пт"), ChipItem(5, "Сб"), ChipItem(6, "Вс")
                )
                chipAdapter.submitList(chips, todayIdx)
                loadSchedule(todayIdx)
            }
            Section.SEARCH -> {
                binding.txtPageTitle.text = "Поиск"
                binding.txtPageSubtitle.text = "Поиск по каталогу Anixart"
                binding.searchBar.visibility = View.VISIBLE
                binding.rvChips.visibility = View.GONE
                releaseAdapter.submitList(emptyList())
                showEmpty("Введите название аниме и нажмите «Найти»")
                binding.edtSearch.requestFocus()
            }
            Section.BOOKMARKS -> {
                binding.txtPageTitle.text = "Закладки"
                binding.txtPageSubtitle.text = "Ваши списки и избранное"
                val chips = listOf(
                    ChipItem(1, "Смотрю"),
                    ChipItem(2, "В планах"),
                    ChipItem(3, "Просмотрено"),
                    ChipItem(4, "Отложено"),
                    ChipItem(5, "Брошено"),
                    ChipItem(99, "Избранное")
                )
                chipAdapter.submitList(chips, 0)
                loadBookmarkTab(1)
            }
            Section.HISTORY -> {
                binding.txtPageTitle.text = "История"
                binding.txtPageSubtitle.text = "Недавно просмотренные релизы"
                binding.rvChips.visibility = View.GONE
                loadHistory()
            }
            Section.COLLECTIONS -> {
                binding.txtPageTitle.text = "Коллекции"
                binding.txtPageSubtitle.text = "Тематические подборки сообщества"
                binding.rvChips.visibility = View.GONE
                binding.rvReleases.visibility = View.GONE
                binding.rvCollections.visibility = View.VISIBLE
                loadCollections()
            }
            Section.PROFILE -> renderProfile()
            Section.SETTINGS -> renderSettingsValues()
        }
    }

    private fun onChipSelected(chip: ChipItem, index: Int) {
        if (inCollectionId != null && chip.id == -1L) {
            inCollectionId = null
            switchSection(Section.COLLECTIONS)
            return
        }
        when (currentSection) {
            Section.HOME -> loadHomeTab(chip.id.toInt())
            Section.SCHEDULE -> loadSchedule(index)
            Section.BOOKMARKS -> loadBookmarkTab(chip.id.toInt())
            else -> Unit
        }
    }

    private fun refreshContinueWatching() {
        if (currentSection != Section.HOME) return
        val progress = prefs.getProgressList().take(12)
        if (progress.isNotEmpty()) {
            binding.continueContainer.visibility = View.VISIBLE
            binding.txtGridTitle.visibility = View.VISIBLE
            binding.txtGridTitle.text = "Каталог"
            continueAdapter.submitList(progress)
        } else {
            binding.continueContainer.visibility = View.GONE
            binding.txtGridTitle.visibility = View.GONE
        }
    }

    private fun loadHomeTab(tabId: Int) {
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = when (tabId) {
                    0 -> api.filter(page = 0, sort = 0)
                    1 -> api.filter(page = 0, sort = 1)
                    2 -> api.filter(page = 0, sort = 1, statusId = 2)
                    3 -> api.filter(page = 0, sort = 0, statusId = 1)
                    4 -> api.filter(page = 0, sort = 1, statusId = 3)
                    else -> api.filter(page = 0, sort = 0)
                }
                val items = res.content.orEmpty()
                releaseAdapter.submitList(items)
                if (items.isEmpty()) showEmpty("Список пуст") else hideEmpty()
            } catch (e: Exception) {
                releaseAdapter.submitList(emptyList())
                showEmpty("Ошибка загрузки: ${e.message ?: "проверьте сеть"}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun loadSchedule(dayIndex: Int) {
        cachedSchedule?.let { cached ->
            val list = cached.dayList(dayIndex)
            releaseAdapter.submitList(list)
            if (list.isEmpty()) showEmpty("В этот день выходов нет") else hideEmpty()
            return
        }
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = api.schedule()
                cachedSchedule = res
                val list = res.dayList(dayIndex)
                releaseAdapter.submitList(list)
                if (list.isEmpty()) showEmpty("В этот день выходов нет") else hideEmpty()
            } catch (e: Exception) {
                releaseAdapter.submitList(emptyList())
                showEmpty("Не удалось загрузить расписание: ${e.message ?: ""}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun runSearch() {
        val query = binding.edtSearch.text?.toString()?.trim().orEmpty()
        if (query.isEmpty()) return
        hideKeyboard()
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = api.searchReleases(query, 0)
                val items = res.items()
                releaseAdapter.submitList(items)
                if (items.isEmpty()) {
                    showEmpty("По запросу «$query» ничего не найдено")
                } else {
                    hideEmpty()
                    binding.rvReleases.requestFocus()
                }
            } catch (e: Exception) {
                releaseAdapter.submitList(emptyList())
                showEmpty("Ошибка поиска: ${e.message ?: ""}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun loadBookmarkTab(statusId: Int) {
        if (!prefs.isSignedIn) {
            releaseAdapter.submitList(emptyList())
            binding.btnHeaderAction.visibility = View.VISIBLE
            binding.btnHeaderAction.text = "Войти по QR"
            binding.btnHeaderAction.setOnClickListener { showAuthDialog() }
            showEmpty("Войдите в аккаунт Anixart, чтобы видеть свои закладки и избранное")
            return
        }
        binding.btnHeaderAction.visibility = View.GONE
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = if (statusId == 99) api.favorites(0) else api.listByStatus(statusId, 0)
                val items = res.content.orEmpty()
                releaseAdapter.submitList(items)
                if (items.isEmpty()) showEmpty("В этом списке пока пусто") else hideEmpty()
            } catch (e: Exception) {
                releaseAdapter.submitList(emptyList())
                showEmpty("Ошибка загрузки закладок: ${e.message ?: ""}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun loadHistory() {
        if (!prefs.isSignedIn) {
            val local = prefs.getProgressList()
            releaseAdapter.submitList(emptyList())
            binding.btnHeaderAction.visibility = View.VISIBLE
            binding.btnHeaderAction.text = "Войти по QR"
            binding.btnHeaderAction.setOnClickListener { showAuthDialog() }
            if (local.isNotEmpty()) {
                hideEmpty()
                binding.continueContainer.visibility = View.VISIBLE
                continueAdapter.submitList(local)
            } else {
                showEmpty("Войдите в аккаунт для синхронизации истории просмотров")
            }
            return
        }
        binding.btnHeaderAction.visibility = View.GONE
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = api.history(0)
                val items = res.content.orEmpty()
                releaseAdapter.submitList(items)
                if (items.isEmpty()) showEmpty("История просмотров пуста") else hideEmpty()
            } catch (e: Exception) {
                releaseAdapter.submitList(emptyList())
                showEmpty("Ошибка загрузки истории: ${e.message ?: ""}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun loadCollections() {
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = api.collections(0)
                val items = res.content.orEmpty()
                collectionAdapter.submitList(items)
                if (items.isEmpty()) showEmpty("Коллекции не найдены") else hideEmpty()
            } catch (e: Exception) {
                collectionAdapter.submitList(emptyList())
                showEmpty("Ошибка загрузки коллекций: ${e.message ?: ""}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun loadCollectionReleases(collectionId: Long, title: String) {
        binding.txtPageTitle.text = title
        binding.txtPageSubtitle.text = "Релизы в коллекции"
        binding.rvChips.visibility = View.VISIBLE
        chipAdapter.submitList(listOf(ChipItem(-1L, "← Ко всем коллекциям")), 0)
        binding.rvCollections.visibility = View.GONE
        binding.rvReleases.visibility = View.VISIBLE
        showLoading(true)
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            try {
                val res = api.collectionReleases(collectionId, 0)
                val items = res.content.orEmpty()
                releaseAdapter.submitList(items)
                if (items.isEmpty()) showEmpty("Коллекция пуста") else hideEmpty()
            } catch (e: Exception) {
                showEmpty("Ошибка загрузки коллекции: ${e.message ?: ""}")
            } finally {
                showLoading(false)
            }
        }
    }

    private fun openRandomRelease() {
        Toast.makeText(this, "Подбираем случайное аниме…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val res = api.randomRelease()
                val id = res.release?.id ?: 0L
                if (id > 0L) openRelease(id)
                else Toast.makeText(this@MainActivity, "Не удалось получить релиз", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "Ошибка: ${e.message ?: "нет сети"}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun renderProfile() {
        if (!prefs.isSignedIn) {
            binding.txtProfileName.text = "Гость"
            binding.txtProfileStatus.text = "Войдите по QR-коду с телефона для синхронизации закладок и истории"
            binding.imgProfileAvatar.setImageResource(R.drawable.poster_placeholder)
            binding.btnProfileAuth.visibility = View.VISIBLE
            binding.btnProfileLogout.visibility = View.GONE
            binding.profileStatsBox.visibility = View.GONE
            return
        }

        binding.txtProfileName.text = prefs.profileLogin.ifBlank { "Профиль" }
        binding.txtProfileStatus.text = "Загрузка данных профиля…"
        binding.btnProfileAuth.visibility = View.GONE
        binding.btnProfileLogout.visibility = View.VISIBLE
        binding.profileStatsBox.visibility = View.VISIBLE
        if (prefs.profileAvatar.isNotBlank()) {
            binding.imgProfileAvatar.load(prefs.profileAvatar) {
                placeholder(R.drawable.poster_placeholder)
                error(R.drawable.poster_placeholder)
            }
        }

        val id = prefs.profileId
        if (id <= 0L) {
            binding.txtProfileStatus.text = "ID профиля не найден — попробуйте перезайти по QR"
            return
        }

        lifecycleScope.launch {
            try {
                val res = api.profile(id)
                val p = res.profile
                if (res.code == 0 && p != null) {
                    binding.txtProfileName.text = p.login
                    binding.txtProfileStatus.text = p.status?.takeIf { it.isNotBlank() } ?: "В сети через Anixart TV"
                    if (!p.avatar.isNullOrBlank()) {
                        prefs.profileAvatar = p.avatar
                        binding.imgProfileAvatar.load(p.avatar) {
                            placeholder(R.drawable.poster_placeholder)
                            error(R.drawable.poster_placeholder)
                        }
                    }
                    val hours = (p.watchedTime / 3600L)
                    binding.txtProfileStats.text = buildString {
                        appendLine("Смотрю: ${p.watchingCount}   •   В планах: ${p.planCount}   •   Просмотрено: ${p.completedCount}")
                        appendLine("Отложено: ${p.holdOnCount}   •   Брошено: ${p.droppedCount}   •   Избранное: ${p.favoriteCount}")
                        append("Просмотрено серий: ${p.watchedEpisodeCount}   •   Часов: $hours   •   Очков рейтинга: ${p.ratingScore}")
                    }
                } else {
                    binding.txtProfileStatus.text = "Не удалось загрузить профиль (код ${res.code})"
                }
            } catch (e: Exception) {
                binding.txtProfileStatus.text = "Ошибка сети: ${e.message ?: ""}"
            }
        }
    }

    private fun renderSettingsValues() {
        binding.btnQualitySetting.text = if (prefs.defaultQuality == "auto") "Авто" else "${prefs.defaultQuality}p"
        binding.txtSkipOpValue.text = "${prefs.skipOpSeconds} с"
        binding.btnAutoNextToggle.text = if (prefs.autoNext) "Вкл" else "Выкл"
        binding.btnAutoSyncToggle.text = if (prefs.autoSyncWatched) "Вкл" else "Выкл"
        binding.txtMirrorValue.text = prefs.apiMirrorUrl
        binding.txtAppVersion.text = "Обновление APK • v${BuildConfig.VERSION_NAME}"
        if (binding.edtUpdateRepo.text.isNullOrBlank() && prefs.updateRepo.isNotBlank()) {
            binding.edtUpdateRepo.setText(prefs.updateRepo)
        }
    }

    private fun checkMirrors() {
        binding.txtMirrorStatus.text = "Проверка зеркал…"
        lifecycleScope.launch {
            val results = api.checkMirrors()
            val text = results.joinToString("\n") { r ->
                val status = if (r.ok) "OK (${r.latencyMs} мс)" else "недоступно"
                "${r.url} — $status"
            }
            binding.txtMirrorStatus.text = text
        }
    }

    private fun checkAppUpdate() {
        val repo = binding.edtUpdateRepo.text?.toString()?.trim().orEmpty().ifBlank { prefs.updateRepo }
        if (repo.isNotBlank()) prefs.updateRepo = repo
        binding.txtUpdateStatus.text = "Проверка обновлений…"
        binding.btnInstallUpdate.visibility = View.GONE
        pendingUpdate = null

        lifecycleScope.launch {
            val res = TvUpdater.checkForUpdate(repo)
            when {
                res.error != null -> binding.txtUpdateStatus.text = res.error
                res.hasUpdate -> {
                    pendingUpdate = res
                    binding.txtUpdateStatus.text = "Доступна версия v${res.latestVersion} (у вас v${res.currentVersion})"
                    binding.btnInstallUpdate.visibility = View.VISIBLE
                    binding.btnInstallUpdate.requestFocus()
                }
                else -> binding.txtUpdateStatus.text = "У вас последняя версия (v${res.currentVersion})"
            }
        }
    }

    private fun downloadAndInstallUpdate() {
        val upd = pendingUpdate ?: return
        val apkUrl = upd.apkUrl ?: return
        val ver = upd.latestVersion ?: "latest"
        binding.btnInstallUpdate.isEnabled = false
        binding.progressUpdate.visibility = View.VISIBLE
        binding.progressUpdate.progress = 0
        binding.txtUpdateStatus.text = "Загрузка APK…"

        lifecycleScope.launch {
            try {
                val file = TvUpdater.downloadApk(this@MainActivity, apkUrl, ver) { pct ->
                    binding.progressUpdate.progress = pct
                    binding.txtUpdateStatus.text = "Загрузка APK… $pct%"
                }
                binding.txtUpdateStatus.text = "Запуск установщика…"
                TvUpdater.installApk(this@MainActivity, file)
            } catch (e: Exception) {
                binding.txtUpdateStatus.text = "Ошибка загрузки: ${e.message ?: "сбой"}"
            } finally {
                binding.btnInstallUpdate.isEnabled = true
            }
        }
    }

    private fun showAuthDialog() {
        AuthDialog(this) {
            updateRailUserLabel()
            if (currentSection == Section.PROFILE) renderProfile()
            else if (currentSection == Section.BOOKMARKS || currentSection == Section.HISTORY) switchSection(currentSection)
        }.show()
    }

    private fun openRelease(releaseId: Long) {
        val intent = Intent(this, ReleaseActivity::class.java)
            .putExtra(ReleaseActivity.EXTRA_RELEASE_ID, releaseId)
        startActivity(intent)
    }

    private fun openProgress(progress: WatchProgress) {
        val intent = Intent(this, ReleaseActivity::class.java)
            .putExtra(ReleaseActivity.EXTRA_RELEASE_ID, progress.releaseId)
        startActivity(intent)
    }

    private fun todayMondayIndex(): Int {
        val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        return when (dow) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            Calendar.SUNDAY -> 6
            else -> 0
        }
    }

    private fun showLoading(loading: Boolean) {
        binding.progressMain.visibility = if (loading) View.VISIBLE else View.GONE
        if (loading) binding.txtEmptyState.visibility = View.GONE
    }

    private fun showEmpty(text: String) {
        binding.txtEmptyState.visibility = View.VISIBLE
        binding.txtEmptyState.text = text
    }

    private fun hideEmpty() {
        binding.txtEmptyState.visibility = View.GONE
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(binding.edtSearch.windowToken, 0)
    }
}
