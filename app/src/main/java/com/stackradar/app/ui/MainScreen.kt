package com.stackradar.app.ui

import android.content.Intent
import android.net.Uri
import android.text.Html
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.res.painterResource
import com.stackradar.app.R
import kotlinx.coroutines.delay
import android.webkit.WebView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.stackradar.app.data.AuthResult
import com.stackradar.app.data.AuthUser
import com.stackradar.app.data.SupabaseAuthRepository
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stackradar.app.data.AppPresets
import com.stackradar.app.data.SalaryInfo
import com.stackradar.app.data.VacancyDetailResponse
import com.stackradar.app.data.VacancyItem

private enum class BottomTab(val label: String) {
    RADAR("Вакансии"),
    LEARN("Обучение"),
    RESUME("Резюме")
}

private const val APP_AUTHORS = "Медетбек Уалихан "

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: StackRadarViewModel = viewModel()) {
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(1200)
        showSplash = false
    }

    if (showSplash) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A4275)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(id = R.mipmap.ic_launcher),
                    contentDescription = "JobVibe Logo",
                    modifier = Modifier.size(96.dp)
                )
                Text(
                    text = "JobVibe",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
                Text(
                    text = "Вакансии • Обучение • Резюме",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFBFDBFE)
                )
            }
        }
        return
    }

    val state by vm.uiState.collectAsState()
    val context = LocalContext.current
    val authRepo = remember { SupabaseAuthRepository(context) }
    var currentUser by remember { mutableStateOf(authRepo.getSavedUser()) }
    var skippedAuth by remember { mutableStateOf(false) }

    if (currentUser == null && !skippedAuth) {
        AuthScreen(
            authRepo = authRepo,
            onAuthenticated = { user -> currentUser = user },
            onSkip = { skippedAuth = true }
        )
        return
    }

    var activeTab by remember { mutableStateOf(BottomTab.RADAR) }
    var showAboutDialog by remember { mutableStateOf(false) }

    val detail = state.selectedVacancyDetail
    if (detail != null) {
        VacancyDetailScreen(
            detail = detail,
            onBack = { vm.closeVacancyDetail() },
            onOpenBrowser = { url ->
                if (url.isNotBlank()) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            },
            onCreateResume = {
                vm.prepareResumeForCompany(
                    company = detail.employer?.name ?: "Компания",
                    role = detail.name
                )
                activeTab = BottomTab.RESUME
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("JobVibe", fontWeight = FontWeight.Bold)
                },
                actions = {
                    if (activeTab == BottomTab.RADAR) {
                        IconButton(onClick = { vm.refreshData() }, enabled = !state.isLoading) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                        }
                    }
                    IconButton(onClick = { showAboutDialog = true }) {
                        Icon(Icons.Rounded.Info, contentDescription = "О приложении")
                    }
                    IconButton(onClick = {
                        authRepo.logout()
                        currentUser = null
                        skippedAuth = false
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Выйти")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = activeTab == BottomTab.RADAR,
                    onClick = { activeTab = BottomTab.RADAR },
                    icon = { Icon(Icons.Rounded.WorkOutline, contentDescription = null) },
                    label = { Text(BottomTab.RADAR.label) }
                )
                NavigationBarItem(
                    selected = activeTab == BottomTab.LEARN,
                    onClick = { activeTab = BottomTab.LEARN },
                    icon = { Icon(Icons.Rounded.School, contentDescription = null) },
                    label = { Text(BottomTab.LEARN.label) }
                )
                NavigationBarItem(
                    selected = activeTab == BottomTab.RESUME,
                    onClick = { activeTab = BottomTab.RESUME },
                    icon = { Icon(Icons.Rounded.Description, contentDescription = null) },
                    label = { Text(BottomTab.RESUME.label) }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            when (activeTab) {
                BottomTab.RADAR -> RadarTabContent(
                    state = state,
                    vm = vm,
                    onOpenDetail = { id -> vm.openVacancyDetail(id) }
                )
                BottomTab.LEARN -> LearningTabContent(
                    stack = state.stackQuery,
                    onOpenUrl = { url ->
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                )
                BottomTab.RESUME -> AutoResumeTabContent(
                    initialCompany = state.resumeCompany,
                    initialRole = state.resumeRole
                )
            }
        }
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            icon = {
                Image(
                    painter = painterResource(id = R.mipmap.ic_launcher),
                    contentDescription = null,
                    modifier = Modifier.size(48.dp)
                )
            },
            title = {
                Text("О приложении", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "JobVibe  — мобильное приложение для поиска вакансий, подбора курсов и генерации резюме в формате PDF.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Автор: $APP_AUTHORS",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Пакет: com.jobvibe.app",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Технологии: Kotlin, Jetpack Compose , Gson, WebView PDF.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("Закрыть")
                }
            }
        )
    }
}

@Composable
private fun RadarTabContent(
    state: StackRadarUiState,
    vm: StackRadarViewModel,
    onOpenDetail: (String) -> Unit
) {
    var regionMenuExpanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // Автоматическая бесконечная подгрузка при прокрутке к концу списка
    val shouldLoadMore by remember(state.vacancies.size, state.currentPage, state.totalPages, state.isLoading, state.isLoadingMore) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItems = listState.layoutInfo.totalItemsCount
            totalItems > 0 && lastVisible >= totalItems - 4 &&
                !state.isLoading && !state.isLoadingMore &&
                state.currentPage + 1 < state.totalPages
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            vm.loadMoreVacancies()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = state.stackQuery,
                    onValueChange = vm::updateStackQuery,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Профессия или стек") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    trailingIcon = {
                        TextButton(onClick = { vm.refreshData() }) {
                            Text("Найти")
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.refreshData() })
                )

                var sortMenuExpanded by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedCard(
                            onClick = { regionMenuExpanded = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = state.selectedRegion.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = regionMenuExpanded,
                            onDismissRequest = { regionMenuExpanded = false }
                        ) {
                            AppPresets.regions.forEach { region ->
                                DropdownMenuItem(
                                    text = { Text(region.name) },
                                    onClick = {
                                        regionMenuExpanded = false
                                        vm.selectRegion(region)
                                    }
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        OutlinedCard(
                            onClick = { sortMenuExpanded = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.Sort,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = state.selectedSort.label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = sortMenuExpanded,
                            onDismissRequest = { sortMenuExpanded = false }
                        ) {
                            AppPresets.sortOptions.forEach { sort ->
                                DropdownMenuItem(
                                    text = { Text(sort.label) },
                                    onClick = {
                                        sortMenuExpanded = false
                                        vm.selectSort(sort)
                                    }
                                )
                            }
                        }
                    }
                }


            }
        }

        if (state.experienceStats.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = state.selectedExperienceId == null,
                            onClick = { vm.toggleExperienceFilter(null) },
                            label = { Text("Все (${state.totalFound})") }
                        )
                    }
                    items(state.experienceStats) { bucket ->
                        FilterChip(
                            selected = state.selectedExperienceId == bucket.id,
                            onClick = { vm.toggleExperienceFilter(bucket.id) },
                            label = { Text("${bucket.label} (${bucket.count})") }
                        )
                    }
                }
            }
        }

        if (state.isLoading || state.isDetailLoading) {
            item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        }

        state.errorMessage?.let { err ->
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFEBEE)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = err,
                        color = Color(0xFFB71C1C),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Text(
                text = "Показано: ${state.vacancies.size} из ${state.totalFound}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        items(state.vacancies, key = { it.id }) { vacancy ->
            VacancyCard(
                vacancy = vacancy,
                onOpen = { onOpenDetail(vacancy.id) }
            )
        }

        if (state.isLoadingMore) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                }
            }
        } else if (state.currentPage + 1 < state.totalPages) {
            item {
                OutlinedButton(
                    onClick = { vm.loadMoreVacancies() },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Показать ещё (загружено ${state.vacancies.size} из ${state.totalFound})")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VacancyDetailScreen(
    detail: VacancyDetailResponse,
    onBack: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onCreateResume: () -> Unit
) {
    val cleanDescription = remember(detail.description) {
        Html.fromHtml(detail.description ?: "Описание не указано", Html.FROM_HTML_MODE_COMPACT).toString().trim()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Вакансия", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(detail.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = listOfNotNull(detail.employer?.name, detail.area?.name).joinToString(" • "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )

                val formatLabel = detail.workFormat ?: detail.schedule?.name
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    detail.experience?.name?.takeIf { it.isNotBlank() }?.let { exp ->
                        item { SuggestionChip(onClick = {}, label = { Text(exp) }) }
                    }
                    formatLabel?.takeIf { it.isNotBlank() }?.let { fmt ->
                        item {
                            SuggestionChip(
                                onClick = {},
                                label = { Text(fmt, color = MaterialTheme.colorScheme.primary) }
                            )
                        }
                    }
                }
                formatSalary(detail.salary)?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF1B5E20)
                    )
                }

                if (detail.keySkills.isNotEmpty()) {
                    Text("Ключевые навыки", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(detail.keySkills) { skill ->
                            AssistChip(onClick = {}, label = { Text(skill.name) })
                        }
                    }
                }

                val clipboard = LocalClipboardManager.current
                var copiedDesc by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Описание и требования", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    TextButton(onClick = {
                        clipboard.setText(AnnotatedString(cleanDescription))
                        copiedDesc = true
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (copiedDesc) "Скопировано!" else "Копировать")
                    }
                }
                val sections = remember(cleanDescription) { parseDescriptionSections(cleanDescription) }
                sections.forEach { (secTitle, secBody) ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = secTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = secBody,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onCreateResume,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Сделать резюме под эту вакансию")
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = { onOpenBrowser(detail.alternateUrl) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Открыть на hh.ru / hh.kz")
            }
        }
    }
}

@Composable
private fun LearningTabContent(stack: String, onOpenUrl: (String) -> Unit) {
    val plan = remember(stack) { AppPresets.getLearningPlan(stack) }
    var showPaid by remember { mutableStateOf(false) }
    val activeList = if (showPaid) plan.paidResources else plan.freeResources

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (stack.isBlank()) "Обучение: базовые навыки" else "Обучение: $stack",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        item {
            Text("Что нужно изучить", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(plan.skills) { skill ->
                    AssistChip(onClick = {}, label = { Text(skill) })
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !showPaid,
                    onClick = { showPaid = false },
                    modifier = Modifier.weight(1f),
                    label = {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("Бесплатные", fontWeight = FontWeight.SemiBold)
                        }
                    }
                )
                FilterChip(
                    selected = showPaid,
                    onClick = { showPaid = true },
                    modifier = Modifier.weight(1f),
                    label = {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("Платные", fontWeight = FontWeight.SemiBold)
                        }
                    }
                )
            }
        }

        items(activeList) { res ->
            ElevatedCard(
                onClick = { onOpenUrl(res.url) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(res.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(res.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = if (showPaid) MaterialTheme.colorScheme.primary else Color(0xFF1B5E20)
                    )
                }
            }
        }
    }
}

@Composable
private fun AutoResumeTabContent(
    initialCompany: String,
    initialRole: String
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var step by remember { mutableStateOf(0) } // 0..4 = вопросы, 5 = превью и PDF
    var fullName by remember { mutableStateOf("") }
    var role by remember(initialRole) { mutableStateOf(initialRole) }
    var city by remember { mutableStateOf("") }
    var age by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var social by remember { mutableStateOf("") }
    var desiredSalary by remember { mutableStateOf("") }
    var company by remember(initialCompany) { mutableStateOf(if (initialCompany == "Kaspi.kz") "" else initialCompany) }
    var period by remember { mutableStateOf("") }
    var position by remember(initialRole) { mutableStateOf(initialRole) }
    var achievements by remember { mutableStateOf("") }
    var education by remember { mutableStateOf("") }
    var courses by remember { mutableStateOf("") }
    var languages by remember { mutableStateOf("") }
    var skills by remember { mutableStateOf("") }
    var about by remember { mutableStateOf("") }
    var copiedBanner by remember { mutableStateOf(false) }

    val resumeData = ResumeData(
        fullName = fullName,
        role = role,
        city = city,
        age = age,
        phone = phone,
        email = email,
        social = social,
        desiredSalary = desiredSalary,
        summary = "Цель: позиция «$role»${if (company.isNotBlank()) " в компании $company" else ""}.",
        company = company,
        period = period,
        position = position,
        achievements = achievements,
        education = education,
        courses = courses,
        languages = languages,
        skills = skills,
        about = about
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (step < 5) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("конструктор резюме", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Шаг ${step + 1} из 5", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            LinearProgressIndicator(
                progress = { (step + 1) / 5f },
                modifier = Modifier.fillMaxWidth()
            )

            when (step) {
                0 -> {
                    Text("1. Представьтесь и укажите желаемую должность", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = fullName, onValueChange = { fullName = it }, label = { Text("ФИО") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = role, onValueChange = { role = it }, label = { Text("Желаемая должность") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = city, onValueChange = { city = it }, label = { Text("Город") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = age, onValueChange = { age = it }, label = { Text("Возраст (необязательно)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                1 -> {
                    Text("2. Контакты и ожидания по зарплате", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Телефон") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = social, onValueChange = { social = it }, label = { Text("Telegram / LinkedIn") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = desiredSalary, onValueChange = { desiredSalary = it }, label = { Text("Желаемая зарплата (например: 800 000 ₸)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                }
                2 -> {
                    Text("3. Опыт работы и главные достижения", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = company, onValueChange = { company = it }, label = { Text("Целевая или прошлая компания") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = position, onValueChange = { position = it }, label = { Text("Ваша роль / должность") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = period, onValueChange = { period = it }, label = { Text("Период (например: 2022 — н.в.)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(
                        value = achievements,
                        onValueChange = { achievements = it },
                        label = { Text("Что вы делали и какие результаты получили? (с новой строки)") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                }
                3 -> {
                    Text("4. Образование, курсы и языки", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = education, onValueChange = { education = it }, label = { Text("Учебное заведение и специальность") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = courses, onValueChange = { courses = it }, label = { Text("Пройденные курсы / сертификаты") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = languages, onValueChange = { languages = it }, label = { Text("Языки и уровень") }, modifier = Modifier.fillMaxWidth())
                }
                4 -> {
                    Text("5. Ключевые навыки и раздел «О себе»", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(value = skills, onValueChange = { skills = it }, label = { Text("Навыки (через запятую)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                    OutlinedTextField(value = about, onValueChange = { about = it }, label = { Text("Кратко о себе и сильных сторонах") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (step > 0) {
                    OutlinedButton(
                        onClick = { step-- },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Назад")
                    }
                }
                Button(
                    onClick = { step++ },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(if (step == 4) "Создать резюме" else "Далее")
                }
            }
            TextButton(
                onClick = { step = 5 },
                modifier = Modifier.align(Alignment.CenterHorizontally)
            ) {
                Text("Пропустить опрос и открыть шаблон")
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Готовое резюме", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                TextButton(onClick = { step = 0 }) {
                    Text("Изменить ответы")
                }
            }

            val htmlContent = remember(resumeData) { ResumePdfHelper.buildResumeHtml(resumeData) }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
                        }
                    },
                    update = { webView ->
                        webView.loadDataWithBaseURL(null, htmlContent, "text/html", "UTF-8", null)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            Button(
                onClick = { ResumePdfHelper.exportResumeToPdf(context, resumeData) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Сохранить как PDF")
            }

            OutlinedButton(
                onClick = {
                    val plain = listOf(
                        "$fullName — $role ($city)",
                        "Телефон: $phone | Email: $email",
                        "Навыки: $skills",
                        "Опыт ($company): $achievements"
                    ).joinToString("\n")
                    clipboard.setText(AnnotatedString(plain))
                    copiedBanner = true
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(if (copiedBanner) "Скопировано в буфер!" else "Копировать как текст")
            }
        }
    }
}

@Composable
private fun VacancyCard(vacancy: VacancyItem, onOpen: () -> Unit) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        onClick = onOpen
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = vacancy.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "Открыть",
                    modifier = Modifier.padding(start = 8.dp).size(20.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = listOfNotNull(
                    vacancy.employer?.name?.takeIf { it.isNotBlank() },
                    vacancy.area?.name?.takeIf { it.isNotBlank() }
                ).joinToString(" • "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                vacancy.experience?.name?.takeIf { it.isNotBlank() }?.let { exp ->
                    item {
                        SuggestionChip(
                            onClick = {},
                            label = { Text(exp, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                vacancy.workFormat?.takeIf { it.isNotBlank() }?.let { fmt ->
                    item {
                        SuggestionChip(
                            onClick = {},
                            label = {
                                Text(
                                    fmt,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        )
                    }
                }
            }
            val salaryText = formatSalary(vacancy.salary)
            Text(
                text = salaryText ?: "З/п не указана",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (salaryText != null) FontWeight.Bold else FontWeight.Normal,
                color = if (salaryText != null) Color(0xFF1B5E20) else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatNum(n: Int): String = "%,d".format(n).replace(',', ' ')

private fun formatSalary(salary: SalaryInfo?): String? {
    if (salary == null) return null
    val cur = when (salary.currency?.uppercase()) {
        "RUR", "RUB" -> "₽"
        "KZT" -> "₸"
        "USD" -> "$"
        "EUR" -> "€"
        else -> salary.currency ?: ""
    }
    return when {
        salary.from != null && salary.to != null -> "${formatNum(salary.from)} – ${formatNum(salary.to)} $cur"
        salary.from != null -> "от ${formatNum(salary.from)} $cur"
        salary.to != null -> "до ${formatNum(salary.to)} $cur"
        else -> null
    }
}


@Composable
private fun AuthScreen(
    authRepo: SupabaseAuthRepository,
    onAuthenticated: (AuthUser) -> Unit,
    onSkip: () -> Unit
) {
    var isRegister by remember { mutableStateOf(false) }
    var fullName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                painter = painterResource(id = R.mipmap.ic_launcher),
                contentDescription = "JobVibe",
                modifier = Modifier.size(72.dp)
            )
            Text(
                text = if (isRegister) "Регистрация в JobVibe" else "Вход в JobVibe",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !isRegister,
                    onClick = { isRegister = false; statusMessage = null },
                    modifier = Modifier.weight(1f),
                    label = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Вход") } }
                )
                FilterChip(
                    selected = isRegister,
                    onClick = { isRegister = true; statusMessage = null },
                    modifier = Modifier.weight(1f),
                    label = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Text("Регистрация") } }
                )
            }

            if (isRegister) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("ФИО") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp)
                )
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                shape = RoundedCornerShape(12.dp)
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Пароль (мин. 6 символов)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                shape = RoundedCornerShape(12.dp)
            )

            statusMessage?.let { msg ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isError) Color(0xFFFFEBEE) else Color(0xFFE8F5E9)
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        color = if (isError) Color(0xFFB71C1C) else Color(0xFF1B5E20),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Button(
                onClick = {
                    if (email.isBlank() || password.length < 6) {
                        isError = true
                        statusMessage = "Введите корректный email и пароль (минимум 6 символов)"
                        return@Button
                    }
                    scope.launch {
                        isLoading = true
                        statusMessage = null
                        val res = if (isRegister) {
                            authRepo.signUp(email, password, fullName)
                        } else {
                            authRepo.signIn(email, password)
                        }
                        isLoading = false
                        when (res) {
                            is AuthResult.Success -> onAuthenticated(res.user)
                            is AuthResult.Info -> {
                                isError = false
                                statusMessage = res.message
                            }
                            is AuthResult.Error -> {
                                isError = true
                                statusMessage = res.message
                            }
                        }
                    }
                },
                enabled = !isLoading,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                } else {
                    Text(if (isRegister) "Зарегистрироваться" else "Войти")
                }
            }

            TextButton(onClick = onSkip) {
                Text("Продолжить без входа")
            }
        }
    }
}


private fun parseDescriptionSections(text: String): List<Pair<String, String>> {
    val keywords = listOf(
        "Обязанности" to listOf("обязанности", "задачи", "чем предстоит заниматься", "что нужно делать"),
        "Требования" to listOf("требования", "ожидания", "что мы ждём", "что мы ждем", "необходимые навыки"),
        "Условия" to listOf("условия", "мы предлагаем", "что мы предлагаем", "бонусы"),
        "О компании" to listOf("о компании", "о нас", "о проекте")
    )

    val sections = mutableListOf<Pair<String, MutableList<String>>>()
    var currentTitle = "О вакансии"
    var currentLines = mutableListOf<String>()

    text.lines().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isBlank()) return@forEach
        val lower = line.lowercase().trimEnd(':')
        val matched = keywords.firstOrNull { (_, aliases) ->
            aliases.any { alias -> lower == alias || (lower.startsWith(alias) && lower.length <= alias.length + 12) }
        }
        if (matched != null) {
            if (currentLines.isNotEmpty()) {
                sections.add(currentTitle to currentLines)
            }
            currentTitle = matched.first
            currentLines = mutableListOf()
        } else {
            currentLines.add(line)
        }
    }
    if (currentLines.isNotEmpty()) {
        sections.add(currentTitle to currentLines)
    }

    if (sections.isEmpty()) {
        return listOf("Описание" to text)
    }
    return sections.map { (title, lines) -> title to lines.joinToString("\n\n") }
}
