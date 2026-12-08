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
    val resumeRole: String = ""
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
        fetchVacanciesPage(page = 0, append = false)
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
                    val listDeferred = async {
                        webRepo.fetchVacanciesPage(
                            query = query,
                            region = current.selectedRegion,
                            experienceId = current.selectedExperienceId,
                            orderBy = current.selectedSort.id,
                            page = 0
                        )
                    }
                    val statsDeferred = if (current.selectedRegion.isGlobal) {
                        emptyList()
                    } else {
                        AppPresets.experienceLevels.map { (expId, label) ->
                            async {
                                val res = runCatching {
                                    webRepo.fetchVacanciesPage(
                                        query = query,
                                        region = current.selectedRegion,
                                        experienceId = expId,
                                        orderBy = current.selectedSort.id,
                                        page = 0
                                    )
                                }.getOrNull()
                                ExperienceBucket(id = expId, label = label, count = res?.found ?: 0)
                            }
                        }
                    }

                    val listResponse = listDeferred.await()
                    val buckets = statsDeferred.awaitAll()
                    val totalAll = if (current.selectedExperienceId == null || current.selectedRegion.isGlobal) {
                        listResponse.found
                    } else {
                        buckets.sumOf { it.count }
                    }

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            totalFound = totalAll,
                            currentPage = listResponse.page,
                            totalPages = listResponse.pages,
                            experienceStats = buckets,
                            vacancies = listResponse.items,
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
                        currentPage = resp.page,
                        totalPages = resp.pages,
                        vacancies = if (append) (it.vacancies + resp.items).distinctBy { v -> v.id } else resp.items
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
        if (vacancyId.startsWith("rem_")) {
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
                _uiState.update { it.copy(isDetailLoading = false, selectedVacancyDetail = detail) }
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
