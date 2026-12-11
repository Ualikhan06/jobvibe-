package com.stackradar.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stackradar.app.data.AppPresets
import com.stackradar.app.data.ExperienceBucket
import com.stackradar.app.data.HhApiService
import com.stackradar.app.data.HhRssRepository
import com.stackradar.app.data.RegionOption
import com.stackradar.app.data.SortOption
import com.stackradar.app.data.VacancyDetailResponse
import com.stackradar.app.data.VacancyItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StackRadarUiState(
    val stackQuery: String = "",
    val selectedRegion: RegionOption = AppPresets.regions.first(),
    val selectedSort: SortOption = AppPresets.sortOptions.first(),
    val selectedExperienceId: String? = null,
    val selectedScheduleFilter: String? = null,
    val selectedEmploymentFilter: String? = null,
    val selectedMinSalary: Int? = null,
    val totalFound: Int = 0,
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val experienceStats: List<ExperienceBucket> = emptyList(),
    val vacancies: List<VacancyItem> = emptyList(),
    val selectedVacancyDetail: VacancyDetailResponse? = null,
    val isDetailLoading: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val lastUpdated: String = "",
    val resumeCompany: String = "Kaspi.kz",
    val resumeRole: String = "",
    val isSearchScreenOpen: Boolean = false,
    val searchScreenTitle: String? = null,
    val vacanciesOfDay: List<VacancyItem> = emptyList()
)

class StackRadarViewModel : ViewModel() {

    private val api: HhApiService = HhApiService.create()
    private val webRepo: HhRssRepository = HhRssRepository()

    private val _uiState = MutableStateFlow(StackRadarUiState())
    val uiState: StateFlow<StackRadarUiState> = _uiState.asStateFlow()

    init {
        refreshData()
    }

    fun updateStackQuery(query: String) {
        _uiState.update { it.copy(stackQuery = query) }
    }

    fun openSearchScreen(initialQuery: String = _uiState.value.stackQuery, title: String? = null) {
        _uiState.update {
            it.copy(
                isSearchScreenOpen = true,
                searchScreenTitle = title,
                stackQuery = initialQuery,
                selectedExperienceId = null
            )
        }
        refreshData()
    }

    fun openCompanyVacancies(companyName: String, searchQuery: String) {
        _uiState.update {
            it.copy(
                isSearchScreenOpen = true,
                searchScreenTitle = companyName,
                stackQuery = searchQuery,
                selectedExperienceId = null
            )
        }
        refreshData()
    }

    fun closeSearchScreen() {
        _uiState.update {
            it.copy(
                isSearchScreenOpen = false,
                searchScreenTitle = null,
                stackQuery = "",
                selectedExperienceId = null
            )
        }
        refreshData()
    }

    fun selectRegion(region: RegionOption) {
        _uiState.update { it.copy(selectedRegion = region, selectedExperienceId = null) }
        refreshData()
    }

    fun selectSort(sort: SortOption) {
        _uiState.update { it.copy(selectedSort = sort) }
        fetchVacanciesPage(page = 0, append = false)
    }

    fun toggleExperienceFilter(experienceId: String?) {
        val next = if (experienceId == null || _uiState.value.selectedExperienceId == experienceId) null else experienceId
        _uiState.update { it.copy(selectedExperienceId = next) }
        refreshData()
    }

    fun selectScheduleFilter(schedule: String?) {
        _uiState.update { it.copy(selectedScheduleFilter = schedule) }
        refreshData()
    }

    fun selectEmploymentFilter(employment: String?) {
        _uiState.update { it.copy(selectedEmploymentFilter = employment) }
        refreshData()
    }

    fun selectMinSalary(minSalary: Int?) {
        _uiState.update { it.copy(selectedMinSalary = minSalary) }
        refreshData()
    }

    private fun applyExtraFilters(items: List<VacancyItem>, state: StackRadarUiState): List<VacancyItem> {
        return items.filter { item ->
            val wf = item.workFormat.orEmpty().lowercase()
            val matchSchedule = when (state.selectedScheduleFilter) {
                "remote" -> wf.contains("онлайн") || wf.contains("удалён") || wf.contains("удален")
                "hybrid" -> wf.contains("гибрид")
                "office" -> wf.contains("офлайн") || wf.contains("офис") || wf.contains("разъезд") || wf.contains("сменн")
                else -> true
            }
            val titleAndDesc = (item.name + " " + item.descriptionPreview.orEmpty()).lowercase()
            val matchEmployment = when (state.selectedEmploymentFilter) {
                "intern" -> titleAndDesc.contains("стаж") || item.experience?.id == "noExperience"
                "part" -> titleAndDesc.contains("смен") || titleAndDesc.contains("гибк") || titleAndDesc.contains("курьер")
                "full" -> !titleAndDesc.contains("стажировк")
                else -> true
            }
            val minSal = state.selectedMinSalary
            val matchSalary = if (minSal == null) {
                true
            } else {
                val top = item.salary?.to ?: item.salary?.from ?: 0
                val cur = item.salary?.currency?.uppercase()
                val kztApprox = when (cur) {
                    "USD" -> top * 480
                    "EUR" -> top * 520
                    "RUB", "RUR" -> top * 5
                    else -> top
                }
                kztApprox >= minSal
            }
            matchSchedule && matchEmployment && matchSalary
        }
    }

    fun goToNextPage() {
        val current = _uiState.value
        if (current.isLoading || current.currentPage + 1 >= current.totalPages) return
        fetchVacanciesPage(page = current.currentPage + 1, append = false)
    }

    fun goToPrevPage() {
        val current = _uiState.value
        if (current.isLoading || current.currentPage <= 0) return
        fetchVacanciesPage(page = current.currentPage - 1, append = false)
    }

    fun refreshData() {
        val current = _uiState.value
        val query = current.stackQuery.trim()

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

            try {
                coroutineScope {
                    val listResponse = webRepo.fetchVacanciesPage(
                        query = query,
                        region = current.selectedRegion,
                        experienceId = current.selectedExperienceId,
                        orderBy = current.selectedSort.id,
                        page = 0
                    )
                    val buckets = if (current.selectedRegion.isGlobal) {
                        emptyList()
                    } else {
                        AppPresets.experienceLevels.map { (expId, label) ->
                            val cnt = listResponse.items.count { item ->
                                item.experience?.id == expId ||
                                    item.experience?.name.orEmpty().contains(label.take(4), ignoreCase = true)
                            }
                            ExperienceBucket(id = expId, label = label, count = cnt)
                        }
                    }
                    val filteredItems = applyExtraFilters(listResponse.items, current)
                    val totalAll = if (current.selectedScheduleFilter != null || current.selectedEmploymentFilter != null || current.selectedMinSalary != null) {
                        filteredItems.size
                    } else {
                        listResponse.found
                    }

                    val dayPicks = if (!current.isSearchScreenOpen && query.isBlank()) {
                        val withSalary = listResponse.items.filter { it.salary != null }
                        val withoutSalary = listResponse.items.filter { it.salary == null }
                        (withSalary + withoutSalary).take(8)
                    } else {
                        _uiState.value.vacanciesOfDay
                    }

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            totalFound = totalAll,
                            currentPage = listResponse.page,
                            totalPages = listResponse.pages,
                            experienceStats = buckets,
                            vacancies = filteredItems,
                            vacanciesOfDay = dayPicks,
                            lastUpdated = timeStr
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Ошибка сети: ${e.localizedMessage ?: "проверьте интернет"}"
                    )
                }
            }
        }
    }

    fun loadMoreVacancies() {
        val current = _uiState.value
        if (current.isLoadingMore || current.currentPage + 1 >= current.totalPages) return
        fetchVacanciesPage(page = current.currentPage + 1, append = true)
    }

    private fun fetchVacanciesPage(page: Int, append: Boolean) {
        val current = _uiState.value
        val query = current.stackQuery.trim()

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = !append, isLoadingMore = append, errorMessage = null) }
            try {
                val resp = webRepo.fetchVacanciesPage(
                    query = query,
                    region = current.selectedRegion,
                    experienceId = current.selectedExperienceId,
                    orderBy = current.selectedSort.id,
                    page = page
                )
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        totalFound = if (resp.found > 0) resp.found else it.totalFound,
                        currentPage = resp.page,
                        totalPages = resp.pages,
                        vacancies = if (append) (it.vacancies + applyExtraFilters(resp.items, it)).distinctBy { v -> v.id } else applyExtraFilters(resp.items, it)
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = "Ошибка загрузки: ${e.localizedMessage ?: "проверьте интернет"}"
                    )
                }
            }
        }
    }

    fun openVacancyDetail(vacancyId: String) {
        val item = _uiState.value.vacancies.find { it.id == vacancyId }
        if (vacancyId.startsWith("rem_") || vacancyId.startsWith("arb_") || vacancyId.startsWith("kz_")) {
            val detail = VacancyDetailResponse(
                id = vacancyId,
                name = item?.name ?: "Remote Job",
                description = item?.descriptionPreview ?: "Описание доступно по ссылке ниже.",
                area = item?.area,
                salary = item?.salary,
                employer = item?.employer,
                experience = item?.experience,
                alternateUrl = item?.alternateUrl ?: "https://remotive.com",
                workFormat = item?.workFormat
            )
            _uiState.update { it.copy(selectedVacancyDetail = detail) }
            return
        }

        val cleanId = vacancyId.substringBefore("_")
        viewModelScope.launch {
            _uiState.update { it.copy(isDetailLoading = true) }
            try {
                val detail = webRepo.fetchVacancyDetailFromWeb(cleanId, item)
                _uiState.update { state ->
                    val updatedList = if (!detail.employer?.name.isNullOrBlank()) {
                        state.vacancies.map { v ->
                            if (v.id == vacancyId && v.employer?.name.isNullOrBlank()) {
                                v.copy(employer = detail.employer)
                            } else v
                        }
                    } else state.vacancies
                    state.copy(isDetailLoading = false, selectedVacancyDetail = detail, vacancies = updatedList)
                }
            } catch (_: Exception) {
                val fallbackDetail = VacancyDetailResponse(
                    id = cleanId,
                    name = item?.name ?: "Вакансия",
                    description = item?.descriptionPreview
                        ?: "Не удалось загрузить описание — нажмите «Открыть на hh.ru / hh.kz» ниже.",
                    area = item?.area,
                    salary = item?.salary,
                    employer = item?.employer,
                    experience = item?.experience,
                    alternateUrl = item?.alternateUrl ?: "https://hh.kz/vacancy/$cleanId",
                    workFormat = item?.workFormat
                )
                _uiState.update { it.copy(isDetailLoading = false, selectedVacancyDetail = fallbackDetail) }
            }
        }
    }

    fun closeVacancyDetail() {
        _uiState.update { it.copy(selectedVacancyDetail = null) }
    }

    fun prepareResumeForCompany(company: String, role: String) {
        _uiState.update {
            it.copy(
                resumeCompany = company,
                resumeRole = role,
                selectedVacancyDetail = null
            )
        }
    }
}
