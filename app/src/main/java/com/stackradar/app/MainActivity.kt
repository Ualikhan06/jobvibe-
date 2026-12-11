package com.stackradar.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Html
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.PopupMenu
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.viewModels
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.stackradar.app.data.AppPresets
import com.stackradar.app.data.AuthResult
import com.stackradar.app.data.AuthUser
import com.stackradar.app.data.SupabaseAuthRepository
import com.stackradar.app.data.VacancyDetailResponse
import com.stackradar.app.databinding.ActivityMainBinding
import com.stackradar.app.databinding.ItemDetailSectionBinding
import com.stackradar.app.ui.CompanyLogoLoader
import com.stackradar.app.ui.LearningAdapter
import com.stackradar.app.ui.ResumeData
import com.stackradar.app.ui.ResumePdfHelper
import com.stackradar.app.ui.StackRadarUiState
import com.stackradar.app.ui.StackRadarViewModel
import com.stackradar.app.ui.TopCompanyAdapter
import com.stackradar.app.ui.VacancyAdapter
import com.stackradar.app.ui.VacancyDayAdapter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val vm: StackRadarViewModel by viewModels()

    private lateinit var authRepo: SupabaseAuthRepository
    private var currentUser: AuthUser? = null
    private var skippedAuth = false
    private var isRegisterMode = false

    private lateinit var homeVacancyAdapter: VacancyAdapter
    private lateinit var searchVacancyAdapter: VacancyAdapter
    private lateinit var dayAdapter: VacancyDayAdapter
    private lateinit var topCompanyAdapter: TopCompanyAdapter
    private lateinit var learningAdapter: LearningAdapter
    private var isPaidLearning = false
    private var learningQuery = "Android-разработчик"
    private var resumeStep = 0
    private var wasSearchOpen = false
    private var wasDetailOpen = false

    // TODO: Укажите здесь ваши настоящие ФИО перед сдачей курсовой работы
    private val appAuthors = "Медетбек Уалихан,Жамалдинов Пархатжан"

    override fun onCreate(savedInstanceState: Bundle?) {
        val prefs = getSharedPreferences("jobvibe_prefs", MODE_PRIVATE)
        val isDark = prefs.getBoolean("dark_theme", true)
        AppCompatDelegate.setDefaultNightMode(
            if (isDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        authRepo = SupabaseAuthRepository(this)
        currentUser = authRepo.getSavedUser()

        setupBackHandling()
        setupAuthUi()
        setupTopAndBottomNav()
        setupVacanciesTab()
        setupSearchOverlay()
        setupLearningTab()
        setupResumeTab()
        setupDetailOverlay()
        observeUiState()

        lifecycleScope.launch {
            delay(1200)
            binding.splashOverlay.visibility = View.GONE
            updateRootVisibility()
        }
    }

    private fun setupBackHandling() {
        onBackPressedDispatcher.addCallback(this) {
            when {
                vm.uiState.value.selectedVacancyDetail != null -> vm.closeVacancyDetail()
                vm.uiState.value.isSearchScreenOpen -> vm.closeSearchScreen()
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }

    private fun updateRootVisibility() {
        val authenticatedOrSkipped = currentUser != null || skippedAuth
        binding.authOverlay.root.visibility = if (authenticatedOrSkipped) View.GONE else View.VISIBLE
        binding.mainShell.visibility = if (authenticatedOrSkipped) View.VISIBLE else View.GONE
        if (authenticatedOrSkipped) renderProfileHeader()
    }

    private fun setupAuthUi() {
        val auth = binding.authOverlay
        fun renderAuthMode() {
            auth.tvAuthTitle.text = if (isRegisterMode) "Регистрация в JobVibe" else "Вход в JobVibe"
            auth.tilFullName.visibility = if (isRegisterMode) View.VISIBLE else View.GONE
            auth.btnAuthSubmit.text = if (isRegisterMode) "Зарегистрироваться" else "Войти"
            auth.tvAuthStatus.visibility = View.GONE

            val primary = ContextCompat.getColor(this, R.color.jv_primary)
            val white = ContextCompat.getColor(this, R.color.jv_on_primary)
            val transparent = ContextCompat.getColor(this, android.R.color.transparent)
            if (!isRegisterMode) {
                auth.btnModeLogin.backgroundTintList = ColorStateList.valueOf(primary)
                auth.btnModeLogin.setTextColor(white)
                auth.btnModeRegister.backgroundTintList = ColorStateList.valueOf(transparent)
                auth.btnModeRegister.setTextColor(primary)
            } else {
                auth.btnModeRegister.backgroundTintList = ColorStateList.valueOf(primary)
                auth.btnModeRegister.setTextColor(white)
                auth.btnModeLogin.backgroundTintList = ColorStateList.valueOf(transparent)
                auth.btnModeLogin.setTextColor(primary)
            }
        }

        auth.btnModeLogin.setOnClickListener {
            isRegisterMode = false
            renderAuthMode()
        }
        auth.btnModeRegister.setOnClickListener {
            isRegisterMode = true
            renderAuthMode()
        }
        auth.btnAuthSkip.setOnClickListener {
            skippedAuth = true
            updateRootVisibility()
        }
        auth.btnAuthSubmit.setOnClickListener {
            val email = auth.etAuthEmail.text?.toString().orEmpty().trim()
            val password = auth.etAuthPassword.text?.toString().orEmpty()
            val fullName = auth.etAuthFullName.text?.toString().orEmpty().trim()

            if (email.isBlank() || password.length < 6) {
                showAuthStatus("Введите корректный email и пароль (минимум 6 символов)", isError = true)
                return@setOnClickListener
            }

            lifecycleScope.launch {
                auth.pbAuthLoading.visibility = View.VISIBLE
                auth.btnAuthSubmit.isEnabled = false
                auth.tvAuthStatus.visibility = View.GONE

                val res = if (isRegisterMode) {
                    authRepo.signUp(email, password, fullName)
                } else {
                    authRepo.signIn(email, password)
                }

                auth.pbAuthLoading.visibility = View.GONE
                auth.btnAuthSubmit.isEnabled = true

                when (res) {
                    is AuthResult.Success -> {
                        currentUser = res.user
                        updateRootVisibility()
                    }
                    is AuthResult.Info -> showAuthStatus(res.message, isError = false)
                    is AuthResult.Error -> showAuthStatus(res.message, isError = true)
                }
            }
        }
        renderAuthMode()
    }

    private fun showAuthStatus(message: String, isError: Boolean) {
        val tv = binding.authOverlay.tvAuthStatus
        tv.visibility = View.VISIBLE
        tv.text = message
        tv.setBackgroundColor(
            ContextCompat.getColor(this, if (isError) R.color.jv_error_soft else R.color.jv_accent_green_soft)
        )
        tv.setTextColor(
            ContextCompat.getColor(this, if (isError) R.color.jv_error else R.color.jv_accent_green)
        )
    }

    private fun setupTopAndBottomNav() {
        binding.btnRefresh.setOnClickListener { vm.refreshData() }
        binding.btnAbout.setOnClickListener { showAboutDialog() }
        binding.btnLogout.setOnClickListener {
            authRepo.logout()
            currentUser = null
            skippedAuth = false
            updateRootVisibility()
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_vacancies -> {
                    switchTab(0)
                    true
                }
                R.id.nav_learning -> {
                    switchTab(1)
                    true
                }
                R.id.nav_profile -> {
                    switchTab(2)
                    true
                }
                else -> false
            }
        }
    }

    private fun switchTab(index: Int) {
        binding.tabVacancies.root.visibility = if (index == 0) View.VISIBLE else View.GONE
        binding.tabLearning.root.visibility = if (index == 1) View.VISIBLE else View.GONE
        binding.tabProfile.root.visibility = if (index == 2) View.VISIBLE else View.GONE
        binding.btnRefresh.visibility = if (index == 0) View.VISIBLE else View.GONE
        if (index == 2) renderProfileHeader()
    }

    private fun showAboutDialog() {
        MaterialAlertDialogBuilder(this)
            .setIcon(R.mipmap.ic_launcher)
            .setTitle("О приложении JobVibe")
            .setMessage(
                "JobVibe (v1.0) — мобильное приложение для поиска вакансий по снг, подбора курсов и генерации резюме в формате PDF.\n\n" +
                    "Авторы: $appAuthors\n" +
                    "Пакет: com.jobvibe.app\n" +
                    "Технологии: Kotlin, XML-разметка, Material 3, ViewBinding, Retrofit 2, OkHttp, Gson, WebView PDF."
            )
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun openQuickResumeFromVacancy(companyRaw: String?, role: String) {
        val company = companyRaw?.takeIf { it.isNotBlank() } ?: ""
        vm.prepareResumeForCompany(company = company, role = role)
        if (vm.uiState.value.isSearchScreenOpen) {
            vm.closeSearchScreen()
        }
        val rb = binding.tabProfile.resumeBuilder
        rb.etResCompany.setText(if (company == "Kaspi.kz") "" else company)
        rb.etResRole.setText(role)
        rb.etResPosition.setText(role)
        binding.tabProfile.svProfileHome.visibility = View.GONE
        binding.tabProfile.llProfileResumeContainer.visibility = View.VISIBLE
        binding.bottomNav.selectedItemId = R.id.nav_profile
    }

    private fun setupVacanciesTab() {
        val tab = binding.tabVacancies

        tab.btnOpenSearchBar.setOnClickListener {
            vm.openSearchScreen(initialQuery = "", title = "Поиск вакансий")
        }

        tab.btnHomeRegion.setOnClickListener { anchor ->
            showRegionMenu(anchor)
        }

        // Вакансии дня (горизонтальная лента)
        dayAdapter = VacancyDayAdapter { vacancy -> vm.openVacancyDetail(vacancy.id) }
        tab.rvVacanciesOfDay.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        tab.rvVacanciesOfDay.adapter = dayAdapter

        // Лучшие компании (горизонтальная лента с переходом на страницу вакансий компании)
        topCompanyAdapter = TopCompanyAdapter(AppPresets.topCompanies) { company ->
            vm.openCompanyVacancies(company.name, company.searchQuery)
        }
        tab.rvTopCompanies.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        tab.rvTopCompanies.adapter = topCompanyAdapter

        // Свежие вакансии (вертикальная лента)
        homeVacancyAdapter = VacancyAdapter(
            onOpenDetail = { vacancy -> vm.openVacancyDetail(vacancy.id) },
            onQuickResume = { vacancy -> openQuickResumeFromVacancy(vacancy.employer?.name, vacancy.name) }
        )
        tab.rvVacancies.layoutManager = LinearLayoutManager(this)
        tab.rvVacancies.adapter = homeVacancyAdapter

        // Бесконечная подгрузка при прокрутке NestedScrollView
        tab.nsvHomeFeed.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { v, _, scrollY, _, oldScrollY ->
            if (scrollY <= oldScrollY) return@OnScrollChangeListener
            val child = v.getChildAt(0) ?: return@OnScrollChangeListener
            if (scrollY >= child.measuredHeight - v.measuredHeight - 400) {
                val st = vm.uiState.value
                if (!st.isSearchScreenOpen && !st.isLoading && !st.isLoadingMore && st.currentPage + 1 < st.totalPages) {
                    vm.loadMoreVacancies()
                }
            }
        })

        tab.btnLoadMore.setOnClickListener { vm.loadMoreVacancies() }
    }

    private fun setupSearchOverlay() {
        val s = binding.searchOverlay

        s.btnSearchBack.setOnClickListener { vm.closeSearchScreen() }

        searchVacancyAdapter = VacancyAdapter(
            onOpenDetail = { vacancy -> vm.openVacancyDetail(vacancy.id) },
            onQuickResume = { vacancy -> openQuickResumeFromVacancy(vacancy.employer?.name, vacancy.name) }
        )

        val lm = LinearLayoutManager(this)
        s.rvSearchResults.layoutManager = lm
        s.rvSearchResults.adapter = searchVacancyAdapter

        s.rvSearchResults.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val lastVisible = lm.findLastVisibleItemPosition()
                val total = lm.itemCount
                val st = vm.uiState.value
                if (st.isSearchScreenOpen && total > 0 && lastVisible >= total - 4 && !st.isLoading && !st.isLoadingMore && st.currentPage + 1 < st.totalPages) {
                    vm.loadMoreVacancies()
                }
            }
        })

        s.etSearchPageQuery.doAfterTextChanged { text ->
            val q = text?.toString().orEmpty()
            s.btnSearchClear.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
            if (vm.uiState.value.stackQuery != q) {
                vm.updateStackQuery(q)
            }
        }
        s.btnSearchClear.setOnClickListener {
            s.etSearchPageQuery.setText("")
            vm.updateStackQuery("")
            vm.refreshData()
        }
        s.etSearchPageQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                vm.refreshData()
                true
            } else {
                false
            }
        }
        s.btnSearchPageSubmit.setOnClickListener { hideKeyboard(s.etSearchPageQuery); vm.refreshData() }
        s.pillFilterRegion.setOnClickListener { anchor -> showRegionMenu(anchor) }
        s.pillFilterSchedule.setOnClickListener { anchor -> showScheduleMenu(anchor) }
        s.pillFilterExperience.setOnClickListener { anchor -> showExperienceMenu(anchor) }
        s.pillFilterEmployment.setOnClickListener { anchor -> showEmploymentMenu(anchor) }
        s.pillFilterSalary.setOnClickListener { anchor -> showSalaryMenu(anchor) }
        s.btnSearchSort.setOnClickListener { anchor -> showSortMenu(anchor) }
        s.btnSearchLoadMore.setOnClickListener { vm.loadMoreVacancies() }
    }

    private fun showRegionMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        AppPresets.regions.forEachIndexed { idx, region ->
            popup.menu.add(0, idx, idx, region.name)
        }
        popup.setOnMenuItemClickListener { item ->
            vm.selectRegion(AppPresets.regions[item.itemId])
            true
        }
        popup.show()
    }

    private fun showSortMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        AppPresets.sortOptions.forEachIndexed { idx, sort ->
            popup.menu.add(0, idx, idx, sort.label)
        }
        popup.setOnMenuItemClickListener { item ->
            vm.selectSort(AppPresets.sortOptions[item.itemId])
            true
        }
        popup.show()
    }

    private fun setupLearningTab() {
        val learn = binding.tabLearning
        learningAdapter = LearningAdapter { url -> openUrlInBrowser(url) }
        learn.rvLearningResources.layoutManager = LinearLayoutManager(this)
        learn.rvLearningResources.adapter = learningAdapter

        learn.etLearnQuery.setText(learningQuery)
        learn.etLearnQuery.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                learningQuery = learn.etLearnQuery.text?.toString().orEmpty().trim()
                renderLearningTab(learningQuery)
                true
            } else false
        }
        learn.btnLearnSearch.setOnClickListener {
            learningQuery = learn.etLearnQuery.text?.toString().orEmpty().trim()
            renderLearningTab(learningQuery)
        }

        learn.btnLearnFree.setOnClickListener {
            isPaidLearning = false
            renderLearningTab(learningQuery)
        }
        learn.btnLearnPaid.setOnClickListener {
            isPaidLearning = true
            renderLearningTab(learningQuery)
        }
        renderLearningTab(learningQuery)
    }

    private fun renderLearningTab(stack: String) {
        val learn = binding.tabLearning
        val effectiveQuery = stack.ifBlank { learningQuery.ifBlank { "Android-разработчик" } }
        val plan = AppPresets.getLearningPlan(effectiveQuery)

        learn.cgLearningSkills.removeAllViews()
        plan.skills.forEach { skill ->
            val chip = Chip(this).apply {
                text = skill
                isClickable = true
                setChipBackgroundColorResource(R.color.jv_surface)
                setChipStrokeColorResource(R.color.jv_border)
                chipStrokeWidth = 2f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.jv_text_primary))
                setOnClickListener {
                    learningQuery = skill
                    learn.etLearnQuery.setText(skill)
                    renderLearningTab(skill)
                }
            }
            learn.cgLearningSkills.addView(chip)
        }

        val primary = ContextCompat.getColor(this, R.color.jv_primary)
        val white = ContextCompat.getColor(this, R.color.jv_on_primary)
        val darkText = ContextCompat.getColor(this, R.color.jv_text_primary)
        val transparent = ContextCompat.getColor(this, android.R.color.transparent)
        if (!isPaidLearning) {
            learn.btnLearnFree.backgroundTintList = ColorStateList.valueOf(primary)
            learn.btnLearnFree.setTextColor(white)
            learn.btnLearnPaid.backgroundTintList = ColorStateList.valueOf(transparent)
            learn.btnLearnPaid.setTextColor(darkText)
        } else {
            learn.btnLearnPaid.backgroundTintList = ColorStateList.valueOf(primary)
            learn.btnLearnPaid.setTextColor(white)
            learn.btnLearnFree.backgroundTintList = ColorStateList.valueOf(transparent)
            learn.btnLearnFree.setTextColor(darkText)
        }

        learningAdapter.submitList(if (isPaidLearning) plan.paidResources else plan.freeResources, isPaidLearning)
    }

    private fun isDarkTheme(): Boolean =
        getSharedPreferences("jobvibe_prefs", MODE_PRIVATE).getBoolean("dark_theme", true)

    private fun toggleTheme() {
        val prefs = getSharedPreferences("jobvibe_prefs", MODE_PRIVATE)
        val nextDark = !prefs.getBoolean("dark_theme", true)
        prefs.edit().putBoolean("dark_theme", nextDark).apply()
        AppCompatDelegate.setDefaultNightMode(
            if (nextDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    private fun profileKeyPrefix(): String {
        val email = currentUser?.email?.trim()?.lowercase()
        return if (!email.isNullOrBlank()) "user_${email}_" else "guest_"
    }

    private fun showEditProfileDialog() {
        val prefs = getSharedPreferences("jobvibe_prefs", MODE_PRIVATE)
        val prefix = profileKeyPrefix()
        val u = currentUser
        val defaultName = u?.fullName?.ifBlank { u.email.substringBefore("@") } ?: "Гость"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etName = EditText(this).apply {
            hint = "Имя и фамилия"
            setText(prefs.getString("${prefix}name", null)?.takeIf { it.isNotBlank() } ?: defaultName)
        }
        val etAge = EditText(this).apply {
            hint = "Возраст (например, 20 лет)"
            setText(prefs.getString("${prefix}age", ""))
        }
        val etCountry = EditText(this).apply {
            hint = "Город или страна (например, Алматы)"
            setText(prefs.getString("${prefix}country", vm.uiState.value.selectedRegion.name))
        }
        container.addView(etName)
        container.addView(etAge)
        container.addView(etCountry)

        MaterialAlertDialogBuilder(this)
            .setTitle("Редактировать профиль")
            .setView(container)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit()
                    .putString("${prefix}name", etName.text.toString().trim())
                    .putString("${prefix}age", etAge.text.toString().trim())
                    .putString("${prefix}country", etCountry.text.toString().trim())
                    .apply()
                renderProfileHeader()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showJobStatusDialog() {
        val prefix = profileKeyPrefix()
        val statuses = arrayOf(
            "Активно ищу работу",
            "Рассматриваю предложения",
            "Не ищу работу"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Статус поиска работы")
            .setItems(statuses) { _, which ->
                getSharedPreferences("jobvibe_prefs", MODE_PRIVATE)
                    .edit()
                    .putString("${prefix}job_status", statuses[which])
                    .apply()
                renderProfileHeader()
            }
            .show()
    }

    private fun renderProfileHeader() {
        val p = binding.tabProfile
        val prefs = getSharedPreferences("jobvibe_prefs", MODE_PRIVATE)
        val prefix = profileKeyPrefix()
        val u = currentUser

        val savedAge = prefs.getString("${prefix}age", "")?.trim().orEmpty()
        val savedCountry = prefs.getString("${prefix}country", "")?.trim().orEmpty()
        val savedStatus = prefs.getString("${prefix}job_status", "Активно ищу работу") ?: "Активно ищу работу"
        val savedRole = prefs.getString("${prefix}resume_role", "")?.trim().orEmpty()
        val role = vm.uiState.value.resumeRole.ifBlank {
            p.resumeBuilder.etResRole.text?.toString()?.trim().orEmpty().ifBlank { savedRole }
        }

        if (u != null) {
            val authName = u.fullName.ifBlank { u.email.substringBefore("@") }
            val displayName = prefs.getString("${prefix}name", null)?.takeIf { it.isNotBlank() } ?: authName
            val metaParts = listOfNotNull(
                u.email.takeIf { it.isNotBlank() },
                savedAge.takeIf { it.isNotBlank() },
                savedCountry.takeIf { it.isNotBlank() }
            )
            p.tvProfileName.text = displayName
            p.tvProfileEmail.text = metaParts.joinToString(" • ") + "  ›"
            p.btnProfileAuthAction.text = "Выйти из аккаунта (${u.email})"

            val rb = p.resumeBuilder
            if (rb.etResFullName.text.isNullOrBlank()) rb.etResFullName.setText(displayName)
            if (rb.etResEmail.text.isNullOrBlank() && u.email.isNotBlank()) rb.etResEmail.setText(u.email)
            if (rb.etResAge.text.isNullOrBlank() && savedAge.isNotBlank()) rb.etResAge.setText(savedAge)
            if (rb.etResCity.text.isNullOrBlank() && savedCountry.isNotBlank()) rb.etResCity.setText(savedCountry)
        } else {
            val guestName = prefs.getString("${prefix}name", null)?.takeIf { it.isNotBlank() } ?: "Гость"
            val metaParts = listOfNotNull(
                savedAge.takeIf { it.isNotBlank() },
                savedCountry.takeIf { it.isNotBlank() }
            )
            p.tvProfileName.text = guestName
            p.tvProfileEmail.text = if (metaParts.isNotEmpty()) {
                metaParts.joinToString(" • ") + " • Гостевой режим  ›"
            } else {
                "Гостевой режим • Нажмите, чтобы заполнить  ›"
            }
            p.btnProfileAuthAction.text = "Войти или зарегистрироваться"
        }

        p.tvJobStatus.text = "$savedStatus  ⌄"
        p.tvThemeLabel.text = if (isDarkTheme()) "Белая тема" else "Чёрная тема"
        if (role.isNotBlank()) {
            p.tvNoResumeHint.visibility = View.GONE
            p.cardActiveResume.visibility = View.VISIBLE
            p.tvResumeCardRole.text = role
        } else {
            p.tvNoResumeHint.visibility = View.VISIBLE
            p.cardActiveResume.visibility = View.GONE
        }
    }

    private fun setupResumeTab() {
        val p = binding.tabProfile
        p.btnProfileThemeToggle.setOnClickListener { toggleTheme() }
        p.btnProfileMenu.setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menu.add(0, 1, 0, if (isDarkTheme()) "Включить белую тему" else "Включить чёрную тему")
            popup.menu.add(0, 2, 1, "Редактировать профиль")
            popup.menu.add(0, 3, 2, if (currentUser != null) "Выйти из аккаунта" else "Войти в аккаунт")
            popup.menu.add(0, 4, 3, "О приложении JobVibe")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> toggleTheme()
                    2 -> showEditProfileDialog()
                    3 -> {
                        if (currentUser != null) {
                            authRepo.logout()
                            currentUser = null
                        }
                        skippedAuth = false
                        updateRootVisibility()
                    }
                    4 -> showAboutDialog()
                }
                true
            }
            popup.show()
        }
        p.btnProfileEditAvatar.setOnClickListener { showEditProfileDialog() }
        p.tvProfileEmail.setOnClickListener { showEditProfileDialog() }
        p.btnJobStatus.setOnClickListener { showJobStatusDialog() }
        p.cardTipPush.setOnClickListener {
            Toast.makeText(this, "Уведомления о новых вакансиях включены", Toast.LENGTH_SHORT).show()
        }
        p.cardTipResponses.setOnClickListener { binding.bottomNav.selectedItemId = R.id.nav_vacancies }
        p.cardTipResume.setOnClickListener {
            p.svProfileHome.visibility = View.GONE
            p.llProfileResumeContainer.visibility = View.VISIBLE
        }
        p.tvTipsAll.setOnClickListener { binding.bottomNav.selectedItemId = R.id.nav_learning }
        p.cardAutoApply.setOnClickListener {
            Toast.makeText(this, "Автоотклики настроены для вашего резюме", Toast.LENGTH_SHORT).show()
        }
        p.cardActiveResume.setOnClickListener {
            val role = p.tvResumeCardRole.text?.toString()?.ifBlank { "Аналитик" } ?: "Аналитик"
            binding.bottomNav.selectedItemId = R.id.nav_vacancies
            vm.openSearchScreen(role, "Вакансии: $role")
        }
        p.btnOpenResumeBuilder.setOnClickListener {
            p.svProfileHome.visibility = View.GONE
            p.llProfileResumeContainer.visibility = View.VISIBLE
        }
        p.btnBackToProfile.setOnClickListener {
            val enteredRole = p.resumeBuilder.etResRole.text?.toString()?.trim().orEmpty()
            if (enteredRole.isNotBlank()) {
                getSharedPreferences("jobvibe_prefs", MODE_PRIVATE)
                    .edit()
                    .putString("${profileKeyPrefix()}resume_role", enteredRole)
                    .apply()
            }
            p.llProfileResumeContainer.visibility = View.GONE
            p.svProfileHome.visibility = View.VISIBLE
            renderProfileHeader()
        }
        p.cardProfileAbout.setOnClickListener { showAboutDialog() }
        p.btnProfileAuthAction.setOnClickListener {
            if (currentUser != null) {
                authRepo.logout()
                currentUser = null
            }
            skippedAuth = false
            updateRootVisibility()
        }
        renderProfileHeader()

        val res = p.resumeBuilder
        fun renderStep() {
            val isPreview = resumeStep >= 5
            res.llResumeWizard.visibility = if (isPreview) View.GONE else View.VISIBLE
            res.llResumePreview.visibility = if (isPreview) View.VISIBLE else View.GONE

            if (!isPreview) {
                res.tvResumeStepLabel.text = "Шаг ${resumeStep + 1} из 5"
                res.pbResumeProgress.progress = resumeStep + 1
                res.llStep0.visibility = if (resumeStep == 0) View.VISIBLE else View.GONE
                res.llStep1.visibility = if (resumeStep == 1) View.VISIBLE else View.GONE
                res.llStep2.visibility = if (resumeStep == 2) View.VISIBLE else View.GONE
                res.llStep3.visibility = if (resumeStep == 3) View.VISIBLE else View.GONE
                res.llStep4.visibility = if (resumeStep == 4) View.VISIBLE else View.GONE
                res.btnResBack.visibility = if (resumeStep > 0) View.VISIBLE else View.GONE
                res.btnResNext.text = if (resumeStep == 4) "Создать резюме" else "Далее"
            } else {
                val html = ResumePdfHelper.buildResumeHtml(collectResumeData())
                res.wvResumePreview.settings.loadWithOverviewMode = true
                res.wvResumePreview.settings.useWideViewPort = true
                res.wvResumePreview.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }

        res.btnResNext.setOnClickListener {
            if (resumeStep < 5) {
                resumeStep++
                renderStep()
            }
        }
        res.btnResBack.setOnClickListener {
            if (resumeStep > 0) {
                resumeStep--
                renderStep()
            }
        }
        res.btnResSkip.setOnClickListener {
            resumeStep = 5
            renderStep()
        }
        res.btnResEdit.setOnClickListener {
            resumeStep = 0
            renderStep()
        }
        res.btnResExportPdf.setOnClickListener {
            ResumePdfHelper.exportResumeToPdf(this, collectResumeData())
        }
        res.btnResCopyText.setOnClickListener {
            val data = collectResumeData()
            val plain = listOf(
                "${data.fullName} — ${data.role} (${data.city})",
                "Телефон: ${data.phone} | Email: ${data.email}",
                "Навыки: ${data.skills}",
                "Опыт (${data.company}): ${data.achievements}"
            ).joinToString("\n")
            copyToClipboard("Резюме", plain)
            res.btnResCopyText.text = "Скопировано в буфер!"
        }

        renderStep()
    }

    private fun collectResumeData(): ResumeData {
        val r = binding.tabProfile.resumeBuilder
        val role = r.etResRole.text?.toString().orEmpty()
        val company = r.etResCompany.text?.toString().orEmpty()
        return ResumeData(
            fullName = r.etResFullName.text?.toString().orEmpty(),
            role = role,
            city = r.etResCity.text?.toString().orEmpty(),
            age = r.etResAge.text?.toString().orEmpty(),
            phone = r.etResPhone.text?.toString().orEmpty(),
            email = r.etResEmail.text?.toString().orEmpty(),
            social = r.etResSocial.text?.toString().orEmpty(),
            desiredSalary = r.etResSalary.text?.toString().orEmpty(),
            summary = "Цель: позиция «$role»${if (company.isNotBlank()) " в компании $company" else ""}.",
            company = company,
            period = r.etResPeriod.text?.toString().orEmpty(),
            position = r.etResPosition.text?.toString().orEmpty(),
            achievements = r.etResAchievements.text?.toString().orEmpty(),
            education = r.etResEducation.text?.toString().orEmpty(),
            courses = r.etResCourses.text?.toString().orEmpty(),
            languages = r.etResLanguages.text?.toString().orEmpty(),
            skills = r.etResSkills.text?.toString().orEmpty(),
            about = r.etResAbout.text?.toString().orEmpty()
        )
    }

    private fun setupDetailOverlay() {
        binding.detailOverlay.btnDetailBack.setOnClickListener { vm.closeVacancyDetail() }
    }

    private fun renderDetailOverlay(detail: VacancyDetailResponse?) {
        val d = binding.detailOverlay
        if (detail == null) {
            if (wasDetailOpen) {
                wasDetailOpen = false
                d.root.animate().alpha(0f).translationX(90f).setDuration(160).withEndAction {
                    d.root.visibility = View.GONE
                    d.root.alpha = 1f
                    d.root.translationX = 0f
                }.start()
            } else {
                d.root.visibility = View.GONE
            }
            return
        }
        if (!wasDetailOpen) {
            wasDetailOpen = true
            d.root.visibility = View.VISIBLE
            d.root.alpha = 0f
            d.root.translationX = 90f
            d.root.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }
        d.tvDetailTitle.text = detail.name

        val salaryText = VacancyAdapter.formatSalaryText(detail.salary)
        if (salaryText != null) {
            d.tvDetailSalary.visibility = View.VISIBLE
            d.tvDetailSalary.text = salaryText
        } else {
            d.tvDetailSalary.visibility = View.GONE
        }

        d.tvDetailEmployerArea.text = listOfNotNull(
            detail.employer?.name?.trim()?.takeIf { it.isNotBlank() && it != "Компания" },
            detail.area?.name?.trim()?.takeIf { it.isNotBlank() }
        ).joinToString(" • ")

        val exp = detail.experience?.name?.takeIf { it.isNotBlank() }
        if (exp != null) {
            d.tvDetailExp.visibility = View.VISIBLE
            d.tvDetailExp.text = exp
        } else {
            d.tvDetailExp.visibility = View.GONE
        }

        val fmt = (detail.workFormat ?: detail.schedule?.name)?.takeIf { it.isNotBlank() }
        if (fmt != null) {
            d.tvDetailFormat.visibility = View.VISIBLE
            d.tvDetailFormat.text = fmt
        } else {
            d.tvDetailFormat.visibility = View.GONE
        }

        d.cgDetailSkills.removeAllViews()
        if (detail.keySkills.isNotEmpty()) {
            d.tvDetailSkillsHeader.visibility = View.VISIBLE
            d.cgDetailSkills.visibility = View.VISIBLE
            detail.keySkills.forEach { skill ->
                val chip = Chip(this).apply {
                    text = skill.name
                    isClickable = false
                    setChipBackgroundColorResource(R.color.jv_surface)
                }
                d.cgDetailSkills.addView(chip)
            }
        } else {
            d.tvDetailSkillsHeader.visibility = View.GONE
            d.cgDetailSkills.visibility = View.GONE
        }

        val cleanDesc = Html.fromHtml(
            detail.description ?: "Описание не указано",
            Html.FROM_HTML_MODE_COMPACT
        ).toString().trim()

        val copyAction = View.OnClickListener {
            copyToClipboard("Описание вакансии", cleanDesc)
            d.btnDetailCopy.text = "Скопировано!"
        }
        d.btnDetailCopy.text = "Копировать"
        d.btnDetailCopy.setOnClickListener(copyAction)
        d.btnDetailCopyTop.setOnClickListener(copyAction)

        d.llDetailSections.removeAllViews()
        val inflater = LayoutInflater.from(this)
        parseDescriptionSections(cleanDesc).forEach { (secTitle, secBody) ->
            val secBinding = ItemDetailSectionBinding.inflate(inflater, d.llDetailSections, false)
            secBinding.tvSectionTitle.text = secTitle
            val titleColor = when (secTitle) {
                "Требования" -> Color.parseColor("#B45309")
                "Мы предлагаем", "Условия" -> Color.parseColor("#0D9F6E")
                "Обязанности" -> Color.parseColor("#1D5BF2")
                else -> Color.parseColor("#0A4275")
            }
            secBinding.tvSectionTitle.setTextColor(titleColor)
            secBinding.tvSectionBody.text = secBody
            d.llDetailSections.addView(secBinding.root)
        }

        d.btnDetailOpenBrowser.setOnClickListener {
            openUrlInBrowser(detail.alternateUrl)
        }
    }

    private fun observeUiState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: StackRadarUiState) {
        val tab = binding.tabVacancies
        val s = binding.searchOverlay

        // Главный экран
        tab.tvHomeRegion.text = state.selectedRegion.name
        tab.pbVacanciesLoading.visibility = if (!state.isSearchScreenOpen && (state.isLoading || state.isDetailLoading)) View.VISIBLE else View.GONE
        binding.btnRefresh.isEnabled = !state.isLoading

        if (!state.isSearchScreenOpen && state.errorMessage != null) {
            tab.tvVacanciesError.visibility = View.VISIBLE
            tab.tvVacanciesError.text = state.errorMessage
        } else {
            tab.tvVacanciesError.visibility = View.GONE
        }

        dayAdapter.submitList(state.vacanciesOfDay)
        tab.tvDaySectionTitle.visibility = if (state.vacanciesOfDay.isNotEmpty()) View.VISIBLE else View.GONE
        tab.rvVacanciesOfDay.visibility = if (state.vacanciesOfDay.isNotEmpty()) View.VISIBLE else View.GONE

        if (!state.isSearchScreenOpen) {
            tab.tvVacanciesCount.visibility = View.GONE
            homeVacancyAdapter.submitList(state.vacancies)
            tab.pbLoadingMore.visibility = if (state.isLoadingMore) View.VISIBLE else View.GONE
            val hasMoreHome = !state.isLoadingMore && state.currentPage + 1 < state.totalPages
            tab.btnLoadMore.visibility = if (hasMoreHome) View.VISIBLE else View.GONE
            if (hasMoreHome) {
                tab.btnLoadMore.text = "Показать ещё • стр. ${state.currentPage + 1} из ${state.totalPages} (всего ${state.totalFound})"
            }
        }

        // Отдельный экран поиска и вакансий компании с плавным переходом как у hh
        if (state.isSearchScreenOpen && !wasSearchOpen) {
            wasSearchOpen = true
            s.root.visibility = View.VISIBLE
            s.root.alpha = 0f
            s.root.translationX = 90f
            s.root.animate().alpha(1f).translationX(0f).setDuration(220).start()
            if (state.stackQuery.isBlank()) {
                s.etSearchPageQuery.requestFocus()
                s.etSearchPageQuery.postDelayed({ showKeyboard(s.etSearchPageQuery) }, 160)
            }
        } else if (!state.isSearchScreenOpen && wasSearchOpen) {
            wasSearchOpen = false
            hideKeyboard(s.etSearchPageQuery)
            s.root.animate().alpha(0f).translationX(90f).setDuration(180).withEndAction {
                s.root.visibility = View.GONE
                s.root.alpha = 1f
                s.root.translationX = 0f
            }.start()
        }
        if (state.isSearchScreenOpen) {
            if (s.etSearchPageQuery.text?.toString().orEmpty() != state.stackQuery) {
                s.etSearchPageQuery.setText(state.stackQuery)
                s.etSearchPageQuery.setSelection(state.stackQuery.length)
            }
            s.btnSearchClear.visibility = if (state.stackQuery.isNotBlank()) View.VISIBLE else View.GONE
            if (!state.searchScreenTitle.isNullOrBlank()) {
                s.tvSearchHeaderTitle.visibility = View.VISIBLE
                s.tvSearchHeaderTitle.text = state.searchScreenTitle
            } else {
                s.tvSearchHeaderTitle.visibility = View.GONE
            }
            s.tvSearchSort.text = "${state.selectedSort.label} ⌄"
            renderSearchFilterPills(state)
            s.pbSearchLoading.visibility = if (state.isLoading || state.isDetailLoading) View.VISIBLE else View.GONE

            if (state.errorMessage != null) {
                s.tvSearchError.visibility = View.VISIBLE
                s.tvSearchError.text = state.errorMessage
            } else {
                s.tvSearchError.visibility = View.GONE
            }

            val qClean = state.stackQuery.trim()
            s.tvSearchCount.text = if (qClean.isNotBlank()) "Найдено ${state.totalFound} вакансий «$qClean»" else "Найдено ${state.totalFound} вакансий"
            searchVacancyAdapter.submitList(state.vacancies)
            s.pbSearchMore.visibility = if (state.isLoadingMore) View.VISIBLE else View.GONE
            val hasMoreSearch = !state.isLoadingMore && state.currentPage + 1 < state.totalPages
            s.btnSearchLoadMore.visibility = if (hasMoreSearch) View.VISIBLE else View.GONE
            if (hasMoreSearch) {
                s.btnSearchLoadMore.text = "Показать ещё • стр. ${state.currentPage + 1} из ${state.totalPages} (всего ${state.totalFound})"
            }

        }

        if (state.stackQuery.isNotBlank() && state.searchScreenTitle == null) { learningQuery = state.stackQuery; binding.tabLearning.etLearnQuery.setText(state.stackQuery); renderLearningTab(state.stackQuery) }
        renderDetailOverlay(state.selectedVacancyDetail)
    }

    private fun styleFilterPill(view: android.widget.TextView, text: String, active: Boolean) {
        view.text = text
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 50f
            setColor(if (active) Color.parseColor("#111827") else Color.parseColor("#EEF2F6"))
        }
        view.setTextColor(if (active) Color.WHITE else Color.parseColor("#1F2937"))
    }

    private fun renderSearchFilterPills(state: StackRadarUiState) {
        val s = binding.searchOverlay
        styleFilterPill(s.pillFilterRegion, "${state.selectedRegion.name} ×", true)

        val schedLabel = when (state.selectedScheduleFilter) {
            "remote" -> "Удалённо ×"
            "hybrid" -> "Гибрид ×"
            "office" -> "В офисе ×"
            else -> "+ График"
        }
        styleFilterPill(s.pillFilterSchedule, schedLabel, state.selectedScheduleFilter != null)

        val expLabel = AppPresets.experienceLevels.firstOrNull { it.first == state.selectedExperienceId }?.second
        styleFilterPill(
            s.pillFilterExperience,
            if (expLabel != null) "$expLabel ×" else "+ Опыт",
            expLabel != null
        )

        val empLabel = when (state.selectedEmploymentFilter) {
            "full" -> "Полная ×"
            "intern" -> "Стажировка ×"
            "part" -> "Подработка ×"
            else -> "+ Тип занятости"
        }
        styleFilterPill(s.pillFilterEmployment, empLabel, state.selectedEmploymentFilter != null)

        val salLabel = when (state.selectedMinSalary) {
            300000 -> "от 300 000 ₸ ×"
            600000 -> "от 600 000 ₸ ×"
            1000000 -> "от 1 000 000 ₸ ×"
            else -> "+ Уровень дохода"
        }
        styleFilterPill(s.pillFilterSalary, salLabel, state.selectedMinSalary != null)
    }

    private fun showScheduleMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val options = listOf(
            null to "Любой график",
            "remote" to "Онлайн (Удалённо)",
            "hybrid" to "Гибрид",
            "office" to "Офлайн (Офис)"
        )
        options.forEachIndexed { idx, (_, title) -> menu.menu.add(0, idx, idx, title) }
        menu.setOnMenuItemClickListener { item ->
            vm.selectScheduleFilter(options[item.itemId].first)
            true
        }
        menu.show()
    }

    private fun showExperienceMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val options = listOf<Pair<String?, String>>(null to "Любой опыт") + AppPresets.experienceLevels
        options.forEachIndexed { idx, (_, title) -> menu.menu.add(0, idx, idx, title) }
        menu.setOnMenuItemClickListener { item ->
            vm.toggleExperienceFilter(options[item.itemId].first)
            true
        }
        menu.show()
    }

    private fun showEmploymentMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val options = listOf(
            null to "Любой тип занятости",
            "full" to "Полная занятость",
            "intern" to "Стажировка",
            "part" to "Частичная / Подработка"
        )
        options.forEachIndexed { idx, (_, title) -> menu.menu.add(0, idx, idx, title) }
        menu.setOnMenuItemClickListener { item ->
            vm.selectEmploymentFilter(options[item.itemId].first)
            true
        }
        menu.show()
    }

    private fun showSalaryMenu(anchor: View) {
        val menu = PopupMenu(this, anchor)
        val options = listOf(
            null to "Любой уровень дохода",
            300000 to "от 300 000 ₸",
            600000 to "от 600 000 ₸",
            1000000 to "от 1 000 000 ₸"
        )
        options.forEachIndexed { idx, (_, title) -> menu.menu.add(0, idx, idx, title) }
        menu.setOnMenuItemClickListener { item ->
            vm.selectMinSalary(options[item.itemId].first)
            true
        }
        menu.show()
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun openUrlInBrowser(url: String) {
        if (url.isNotBlank()) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Скопировано в буфер", Toast.LENGTH_SHORT).show()
    }

    private fun parseDescriptionSections(text: String): List<Pair<String, String>> {
        val keywords = listOf(
            "Обязанности" to listOf(
                "обязанности", "задачи", "чем предстоит заниматься", "что нужно делать",
                "responsibilities", "what you will do", "what you'll do", "your role", "key responsibilities", "duties"
            ),
            "Требования" to listOf(
                "требования", "ожидания", "что мы ждём", "что мы ждем", "необходимые навыки", "навыки",
                "requirements", "qualifications", "what we expect", "must have", "skills", "what we are looking for", "you have"
            ),
            "Мы предлагаем" to listOf(
                "условия", "мы предлагаем", "что мы предлагаем", "бонусы", "преимущества",
                "benefits", "what we offer", "perks", "compensation", "conditions", "why join us"
            ),
            "О компании" to listOf(
                "о компании", "о нас", "о проекте",
                "about us", "about the company", "about", "company overview"
            )
        )

        val sections = mutableListOf<Pair<String, MutableList<String>>>()
        var currentTitle = "О вакансии"
        var currentLines = mutableListOf<String>()

        val expandedLines = text.replace(" • ", "\n• ").lines()
        expandedLines.forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank()) return@forEach

            val colonIdx = line.indexOf(':')
            val headerCandidate = if (colonIdx in 1..40) line.substring(0, colonIdx).trim().lowercase() else line.lowercase().trimEnd(':')
            val matched = keywords.firstOrNull { (_, aliases) ->
                aliases.any { alias ->
                    headerCandidate == alias ||
                        (headerCandidate.startsWith(alias) && headerCandidate.length <= alias.length + 14)
                }
            }

            if (matched != null) {
                if (currentLines.isNotEmpty()) {
                    sections.add(currentTitle to currentLines)
                }
                currentTitle = matched.first
                currentLines = mutableListOf()
                if (colonIdx in 1..40 && colonIdx + 1 < line.length) {
                    val rest = line.substring(colonIdx + 1).trim()
                    if (rest.isNotBlank()) currentLines.add(rest)
                }
            } else {
                currentLines.add(line)
            }
        }
        if (currentLines.isNotEmpty()) {
            sections.add(currentTitle to currentLines)
        }

        if (sections.isEmpty()) {
            return listOf("Описание вакансии" to text)
        }
        return sections.map { (title, lines) -> title to lines.joinToString("\n\n") }
    }
}
