package com.stackradar.app.data

import android.text.Html
import android.util.Log
import android.util.Xml
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class HhRssRepository {

    private val supabaseUrl = "https://tidgmaxrmkkdhxzkljno.supabase.co"
    private val supabaseKey = "sb_publishable_muZgzlRBFgGcvSRKUOBVQw_4GxoOewv"
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    @Volatile private var seededToSupabase = false

    private val cookieStore = mutableMapOf<String, MutableList<Cookie>>()

    private val client = OkHttpClient.Builder()
        .cookieJar(object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                val list = cookieStore.getOrPut(url.host) { mutableListOf() }
                val names = cookies.map { it.name }.toSet()
                list.removeAll { it.name in names }
                list.addAll(cookies)
            }
            override fun loadForRequest(url: HttpUrl): List<Cookie> {
                return cookieStore[url.host].orEmpty()
            }
        })
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    suspend fun fetchVacanciesPage(
        query: String,
        region: RegionOption,
        experienceId: String?,
        orderBy: String = "publication_time",
        page: Int = 0
    ): VacancySearchResponse = withContext(Dispatchers.IO) {
        val encodedText = URLEncoder.encode(query, "UTF-8")
        val areaPart = if (!region.id.isNullOrBlank()) "&area=${region.id}" else ""
        val expPart = if (!experienceId.isNullOrBlank()) "&experience=$experienceId" else ""
        val orderPart = "&order_by=$orderBy"
        val pagePart = "&page=$page"

        // 1. Официальный открытый API HeadHunter (отдаёт реальные названия компаний, зарплаты и все страницы)
        val apiResult = runCatching {
            fetchFromHhPublicApi(query, region, experienceId, orderBy, page)
        }.onFailure {
            Log.w("JobVibeHH", "Public API fallback: ${it.message}")
        }.getOrNull()
        if (apiResult != null && apiResult.items.isNotEmpty()) {
            saveVacanciesToSupabase(apiResult.items)
            return@withContext apiResult
        }

        val domains = when (region.id) {
            "1", "2", "3", "4", "88", "113" -> listOf("https://hh.ru")
            "16", "1002" -> listOf("https://rabota.by", "https://hh.ru")
            "97", "2759" -> listOf("https://hh.uz", "https://hh.ru")
            "48" -> listOf("https://hh.kz", "https://hh.ru")
            else -> listOf("https://hh.kz", "https://hh.ru")
        }
        for (domain in domains) {
            val webUrl = "$domain/search/vacancy?text=$encodedText$areaPart$expPart$orderPart$pagePart&items_on_page=50"
            val webReq = Request.Builder()
                .url(webUrl)
                .header("User-Agent", desktopUserAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
                .header("Referer", "$domain/")
                .build()

            val webResult = runCatching {
                client.newCall(webReq).execute().use { response ->
                    Log.d("JobVibeHH", "$domain HTTP ${response.code}")
                    if (!response.isSuccessful) return@use null
                    val html = response.body?.string().orEmpty()
                    parseHhInitialState(html, page) ?: parseHhHtmlCardsFallback(html, domain, page)
                }
            }.onFailure {
                Log.e("JobVibeHH", "Web error $domain: ${it.message}")
            }.getOrNull()

            if (webResult != null && webResult.items.isNotEmpty()) {
                val enrichedItems = enrichMissingEmployers(webResult.items)
                val finalWeb = webResult.copy(items = enrichedItems)
                saveVacanciesToSupabase(enrichedItems)
                return@withContext finalWeb
            }
        }

        val rssDomains = domains
        var rssItems: List<VacancyItem> = emptyList()
        for (rssDomain in rssDomains) {
            val collected = if (experienceId == null) {
                val combined = LinkedHashMap<String, VacancyItem>()
                runCatching { fetchVacanciesFromRss(query, region.id, null, rssDomain, region.name) }.getOrNull()?.forEach {
                    combined[it.id] = it
                }
                AppPresets.experienceLevels.forEach { (expId, _) ->
                    runCatching { fetchVacanciesFromRss(query, region.id, expId, rssDomain, region.name) }.getOrNull()?.forEach {
                        combined.putIfAbsent(it.id, it)
                    }
                }
                combined.values.toList()
            } else {
                runCatching { fetchVacanciesFromRss(query, region.id, experienceId, rssDomain) }.getOrDefault(emptyList())
            }
            if (collected.isNotEmpty()) {
                rssItems = collected
                break
            }
        }
        if (rssItems.isNotEmpty()) {
            val pageSize = 20
            val total = rssItems.size
            val totalPages = ((total + pageSize - 1) / pageSize).coerceAtLeast(1)
            val safePage = page.coerceIn(0, totalPages - 1)
            val pageItems = enrichMissingEmployers(rssItems.drop(safePage * pageSize).take(pageSize))
            saveVacanciesToSupabase(pageItems)
            return@withContext VacancySearchResponse(
                found = total,
                pages = totalPages,
                page = safePage,
                items = pageItems
            )
        }

        // Резервный источник: расширенный каталог Казахстана + Supabase + Remotive + Arbeitnow с пагинацией по 20 вакансий
        val fallbackList = buildFallbackVacancies(query, region, experienceId, orderBy)
        val pageSize = 20
        val total = fallbackList.size
        val totalPages = ((total + pageSize - 1) / pageSize).coerceAtLeast(1)
        val pageItems = fallbackList.drop(page * pageSize).take(pageSize)
        VacancySearchResponse(
            found = total,
            pages = totalPages,
            page = page,
            items = pageItems
        )
    }

    private fun buildFallbackVacancies(
        query: String,
        region: RegionOption,
        experienceId: String?,
        orderBy: String = "publication_time"
    ): List<VacancyItem> {
        val localKz = listOf(
            VacancyItem(
                id = "kz_1",
                name = "Android-разработчик (Kotlin / XML)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 750000, to = 1200000, currency = "KZT"),
                employer = EmployerInfo(name = "Kaspi.kz", logoUrl = "local://kaspi"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Android+Kaspi",
                descriptionPreview = "Обязанности:\n• Разработка и развитие Android-приложения Kaspi.kz (Kotlin, XML, Coroutines)\n• Интеграция с REST API, оптимизация скорости и стабильности экранов\n\nТребования:\n• Опыт разработки под Android от 1 года\n• Уверенное знание Kotlin, Android SDK, MVVM/Clean Architecture\n• Опыт работы с Retrofit, Room, Git\n\nУсловия:\n• Гибридный график, современный офис в Алматы\n• ДМС, бонусы и обучение за счёт компании",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_2",
                name = "Data Engineer (Python / SQL)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 900000, to = 1400000, currency = "KZT"),
                employer = EmployerInfo(name = "Kolesa Group", logoUrl = "local://kolesa"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Data+Engineer+Kolesa",
                descriptionPreview = "Обязанности:\n• Проектирование и поддержка ETL-пайплайнов (Python, Airflow)\n• Оптимизация витрин данных в PostgreSQL и ClickHouse\n\nТребования:\n• Уверенное знание Python и SQL (оконные функции, оптимизация запросов)\n• Опыт работы с Docker, Apache Airflow или dbt\n\nУсловия:\n• Удалённая работа или офис в Алматы\n• Гибкое начало дня, компенсация техники и курсов",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "kz_3",
                name = "Junior QA Engineer (Мобильные приложения)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 350000, to = 500000, currency = "KZT"),
                employer = EmployerInfo(name = "Halyk Bank", logoUrl = "local://halyk"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.kz/search/vacancy?text=QA+Halyk",
                descriptionPreview = "Обязанности:\n• Функциональное и регрессионное тестирование мобильных приложений\n• Проверка API через Postman и перехват трафика в Charles\n\nТребования:\n• Базовое понимание клиент-серверной архитектуры и REST API\n• Умение составлять тест-кейсы и баг-репорты\n\nУсловия:\n• Менторство от старших QA-инженеров\n• Официальное оформление, офис в Алматы",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_4",
                name = "Backend-разработчик (Java / Spring)",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 1100000, to = 1600000, currency = "KZT"),
                employer = EmployerInfo(name = "Freedom Holding", logoUrl = "local://freedom"),
                experience = ExperienceInfo(id = "between3And6", name = "От 3 до 6 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Java+Freedom",
                descriptionPreview = "Обязанности:\n• Разработка высоконагруженных микросервисов на Java 17 и Spring Boot\n• Проектирование интеграций через Kafka и PostgreSQL\n\nТребования:\n• Опыт коммерческой разработки на Java от 3 лет\n• Знание Spring Boot, Hibernate, Docker, SQL\n\nУсловия:\n• Полностью удалённый формат или офис в Астане\n• Конкурентная зарплата, ДМС, годовые бонусы",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "kz_5",
                name = "Product Manager (Digital-сервисы)",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 800000, to = 1150000, currency = "KZT"),
                employer = EmployerInfo(name = "Beeline Казахстан", logoUrl = "local://beeline"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Product+Beeline",
                descriptionPreview = "Обязанности:\n• Управление развитием цифровых сервисов и продуктовых метрик\n• Проведение A/B-тестов, формирование бэклога и гипотез\n\nТребования:\n• Опыт работы Product Manager от 1 года\n• Понимание продуктовой аналитики, UX и Agile/Scrum\n\nУсловия:\n• Гибридный формат в Астане\n• Корпоративная связь, обучение и карьерный рост",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_6",
                name = "Frontend-разработчик (React / TypeScript)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 650000, to = 950000, currency = "KZT"),
                employer = EmployerInfo(name = "Chocofamily", logoUrl = "local://choco"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Frontend+Chocofamily",
                descriptionPreview = "Обязанности:\n• Разработка пользовательских интерфейсов на React и TypeScript\n• Оптимизация рендеринга и интеграция с бэкендом\n\nТребования:\n• Опыт с React, TypeScript, Redux/Zustand от 1 года\n• Понимание адаптивной вёрстки и REST API\n\nУсловия:\n• Гибрид в Алматы, гибкий график\n• Скидки на сервисы экосистемы",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_7",
                name = "Системный аналитик (System Analyst)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 700000, to = 1100000, currency = "KZT"),
                employer = EmployerInfo(name = "Jusan Bank", logoUrl = "local://jusan"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=System+Analyst+Jusan",
                descriptionPreview = "Обязанности:\n• Сбор и формализация бизнес-требований (BRD, FSD)\n• Проектирование REST API, Swagger-спецификаций и интеграций\n\nТребования:\n• Опыт работы системным аналитиком от 1 года\n• Знание SQL, BPMN/UML, JSON/XML, Postman\n\nУсловия:\n• Офис в Алматы, официальное трудоустройство\n• Медицинская страховка и премии",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_8",
                name = "Middle / Senior Kotlin Developer",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 1300000, to = 1900000, currency = "KZT"),
                employer = EmployerInfo(name = "EPAM Kazakhstan", logoUrl = "local://epam"),
                experience = ExperienceInfo(id = "between3And6", name = "От 3 до 6 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Kotlin+EPAM",
                descriptionPreview = "Обязанности:\n• Разработка международных проектов на Kotlin (Android / Backend)\n• Проведение code review и участие в архитектурных решениях\n\nТребования:\n• Опыт разработки на Kotlin от 3 лет\n• Уверенный английский язык (B1+)\n\nУсловия:\n• Удалённая работа по всему Казахстану или офис в Астане\n• Релокационные программы и сертификация",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "kz_9",
                name = "Системный администратор (Linux / System Admin)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 550000, to = 850000, currency = "KZT"),
                employer = EmployerInfo(name = "Kolesa Group", logoUrl = "local://kolesa"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=System+Administrator+Almaty",
                descriptionPreview = "Обязанности:\n• Администрирование Linux-серверов, Docker и Kubernetes-кластеров\n• Настройка мониторинга (Prometheus/Grafana) и резервного копирования\n\nТребования:\n• Опыт администрирования Linux от 1 года\n• Знание сетей (TCP/IP, DNS, Nginx), Bash и Docker\n\nУсловия:\n• Гибридный график в Алматы\n• Оплата сертификаций и профильных конференций",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_10",
                name = "DevOps / System Engineer",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 1000000, to = 1500000, currency = "KZT"),
                employer = EmployerInfo(name = "Kaspi.kz", logoUrl = "local://kaspi"),
                experience = ExperienceInfo(id = "between3And6", name = "От 3 до 6 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=DevOps+Kaspi",
                descriptionPreview = "Обязанности:\n• Автоматизация CI/CD-пайплайнов и инфраструктуры как кода (Terraform)\n• Обеспечение отказоустойчивости и масштабирования сервисов\n\nТребования:\n• Опыт с Kubernetes, Terraform, GitLab CI, Linux от 3 лет\n• Понимание сетевой безопасности и облачных платформ\n\nУсловия:\n• Гибридный формат, Астана\n• Высокий доход и квартальные премии",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_11",
                name = "Python-разработчик (FastAPI / Django)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 700000, to = 1150000, currency = "KZT"),
                employer = EmployerInfo(name = "Chocofamily", logoUrl = "local://choco"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Python+Almaty",
                descriptionPreview = "Обязанности:\n• Разработка бэкенд-сервисов на Python (FastAPI / Django)\n• Работа с PostgreSQL, Redis и очередями задач\n\nТребования:\n• Опыт коммерческой разработки на Python от 1 года\n• Знание SQL, Docker, Git и написание тестов (Pytest)\n\nУсловия:\n• Удалённая работа, гибкий график\n• Оплачиваемый отпуск и обучение",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "kz_12",
                name = "iOS-разработчик (Swift / UIKit)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 850000, to = 1350000, currency = "KZT"),
                employer = EmployerInfo(name = "Kaspi.kz", logoUrl = "local://kaspi"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=iOS+Kaspi",
                descriptionPreview = "Обязанности:\n• Развитие мобильного приложения под iOS (Swift, UIKit/SwiftUI)\n• Оптимизация анимаций, плавности скролла и работы с сетью\n\nТребования:\n• Опыт iOS-разработки от 1.5 лет\n• Знание Swift, URLSession/Alamofire, CoreData/Realm\n\nУсловия:\n• Офис в Алматы, современное оборудование MacBook Pro\n• ДМС и корпоративные льготы",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_13",
                name = "Data Analyst / BI-аналитик (SQL / Power BI)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 550000, to = 800000, currency = "KZT"),
                employer = EmployerInfo(name = "Halyk Bank", logoUrl = "local://halyk"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Data+Analyst+Halyk",
                descriptionPreview = "Обязанности:\n• Построение аналитических дашбордов в Power BI и Tableau\n• Написание сложных SQL-запросов и анализ воронок\n\nТребования:\n• Уверенное знание SQL и Excel/Google Sheets\n• Опыт работы с Power BI или Tableau от 1 года\n\nУсловия:\n• Гибрид в Алматы\n• Стабильный оклад + годовой бонус",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_14",
                name = "Стажёр-разработчик (Android / Backend)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 250000, to = 350000, currency = "KZT"),
                employer = EmployerInfo(name = "Freedom Holding", logoUrl = "local://freedom"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Стажер+IT+Алматы",
                descriptionPreview = "Обязанности:\n• Участие в разработке учебных и боевых задач под руководством ментора\n• Написание кода на Kotlin/Java, фикс багов и тесты\n\nТребования:\n• Базовые знания алгоритмов, ООП, Git и SQL\n• Желание развиваться в мобильной или backend-разработке\n\nУсловия:\n• Оплачиваемая стажировка с возможностью перехода в штат\n• Гибкий график, можно совмещать с учёбой",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_15",
                name = "Специалист технической поддержки (Helpdesk / IT)",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 300000, to = 420000, currency = "KZT"),
                employer = EmployerInfo(name = "Beeline Казахстан", logoUrl = "local://beeline"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Техподдержка+Beeline",
                descriptionPreview = "Обязанности:\n• Первая линия поддержки пользователей и сотрудников\n• Настройка рабочих мест, учётных записей и сетевого оборудования\n\nТребования:\n• Базовые знания Windows/Linux и компьютерных сетей\n• Грамотная речь и готовность помогать пользователям\n\nУсловия:\n• Офис в Астане, сменный/полный график\n• Бесплатное обучение и рост до системного администратора",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_16",
                name = "UX/UI Дизайнер (Figma / Mobile)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 600000, to = 900000, currency = "KZT"),
                employer = EmployerInfo(name = "Jusan Bank", logoUrl = "local://jusan"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=UX+UI+Almaty",
                descriptionPreview = "Обязанности:\n• Проектирование интерфейсов мобильных приложений и веб-сервисов в Figma\n• Поддержка дизайн-системы и проведение UX-исследований\n\nТребования:\n• Портфолио с реальными или учебными кейсами в Figma\n• Понимание гайдлайнов Material Design и Human Interface\n\nУсловия:\n• Гибридный график в Алматы\n• Комфортный офис и творческая команда",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_17",
                name = "Менеджер по продажам B2B",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 400000, to = 750000, currency = "KZT"),
                employer = EmployerInfo(name = "Kolesa Group", logoUrl = "local://kolesa"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Менеджер+по+продажам+Алматы",
                descriptionPreview = "Обязанности:\n• Привлечение корпоративных клиентов B2B и проведение переговоров\n• Ведение сделок в CRM и выполнение плана продаж\n\nТребования:\n• Навыки делового общения и презентации продукта\n• Опыт в продажах будет преимуществом (обучаем с нуля)\n\nУсловия:\n• Оклад + прозрачный процент от продаж\n• Официальное оформление, офис в Алматы",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_18",
                name = "Бухгалтер (1С:Бухгалтерия 8.3)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 380000, to = 520000, currency = "KZT"),
                employer = EmployerInfo(name = "Halyk Bank", logoUrl = "local://halyk"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Бухгалтер+Алматы",
                descriptionPreview = "Обязанности:\n• Ведение первичной бухгалтерской документации и счетов-фактур\n• Сверки с контрагентами, расчёт заработной платы в 1С 8.3\n\nТребования:\n• Опыт работы бухгалтером от 1 года\n• Знание 1С:Бухгалтерия 8.3 и налогового законодательства РК\n\nУсловия:\n• График 5/2, офис в центре Алматы\n• Стабильная зарплата и соцпакет",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_19",
                name = "Водитель-курьер (Kaspi Postomat)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 350000, to = 550000, currency = "KZT"),
                employer = EmployerInfo(name = "Kaspi.kz", logoUrl = "local://kaspi"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Водитель+Kaspi",
                descriptionPreview = "Обязанности:\n• Доставка посылок в ячейки Kaspi Postomat и клиентам по городу\n• Работа через мобильное приложение курьера\n\nТребования:\n• Наличие водительских прав категории B и стаж вождения от 1 года\n• Ответственность и пунктуальность\n\nУсловия:\n• Своевременные выплаты 2 раза в месяц\n• Удобные маршруты по районам Алматы",
                workFormat = "Разъездной формат"
            ),
            VacancyItem(
                id = "kz_20",
                name = "Продавец-консультант / Кассир",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 260000, to = 360000, currency = "KZT"),
                employer = EmployerInfo(name = "Beeline Казахстан", logoUrl = "local://beeline"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Продавец+консультант",
                descriptionPreview = "Обязанности:\n• Консультация клиентов в салоне связи по тарифам и устройствам\n• Оформление SIM-карт и проведение кассовых операций\n\nТребования:\n• Коммуникабельность и доброжелательность\n• Опыт не требуется — проводим обучение на старте\n\nУсловия:\n• Сменный график 2/2 в Астане\n• Оклад + бонусы за подключения и продажи",
                workFormat = "Офлайн • Сменный график"
            ),
            VacancyItem(
                id = "kz_21",
                name = "HR-менеджер / IT-рекрутер",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 450000, to = 700000, currency = "KZT"),
                employer = EmployerInfo(name = "EPAM Kazakhstan", logoUrl = "local://epam"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=HR+рекрутер+Алматы",
                descriptionPreview = "Обязанности:\n• Поиск и отбор IT-специалистов (разработчики, QA, аналитики)\n• Проведение первичных интервью и сопровождение онбординга\n\nТребования:\n• Опыт в рекрутинге от 1 года, понимание IT-стеков\n• Навыки работы с hh.kz, LinkedIn и Telegram\n\nУсловия:\n• Гибридный формат, Алматы\n• ДМС и корпоративный английский",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_22",
                name = "Lead System Architect (Высоконагруженные системы)",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 1800000, to = 2500000, currency = "KZT"),
                employer = EmployerInfo(name = "Freedom Holding", logoUrl = "local://freedom"),
                experience = ExperienceInfo(id = "moreThan6", name = "Более 6 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=System+Architect",
                descriptionPreview = "Обязанности:\n• Проектирование архитектуры высоконагруженных финансовых систем\n• Техническое лидерство и стандартизация микросервисов\n\nТребования:\n• Опыт проектирования распределённых систем от 6 лет\n• Глубокая экспертиза в Kafka, PostgreSQL, Kubernetes и облаках\n\nУсловия:\n• Гибрид в Алматы, высокий уровень компенсации\n• Опционная программа и ДМС для семьи",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kz_23",
                name = "Golang-разработчик (Микросервисы)",
                area = AreaInfo(name = "Астана"),
                salary = SalaryInfo(from = 1100000, to = 1650000, currency = "KZT"),
                employer = EmployerInfo(name = "Chocofamily", logoUrl = "local://choco"),
                experience = ExperienceInfo(id = "between3And6", name = "От 3 до 6 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Golang+Казахстан",
                descriptionPreview = "Обязанности:\n• Разработка высокопроизводительных микросервисов на Golang\n• Интеграция через gRPC, Kafka и PostgreSQL\n\nТребования:\n• Опыт коммерческой разработки на Go от 2–3 лет\n• Знание конкурентности, профилирования и Docker\n\nУсловия:\n• Полностью удалённая работа или офис в Астане\n• Сильная инженерная команда",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "kz_24",
                name = "Специалист по информационной безопасности",
                area = AreaInfo(name = "Алматы"),
                salary = SalaryInfo(from = 900000, to = 1400000, currency = "KZT"),
                employer = EmployerInfo(name = "Jusan Bank", logoUrl = "local://jusan"),
                experience = ExperienceInfo(id = "between3And6", name = "От 3 до 6 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Информационная+безопасность",
                descriptionPreview = "Обязанности:\n• Аудит безопасности банковской инфраструктуры и веб-приложений\n• Мониторинг инцидентов в SIEM и тестирование на проникновение\n\nТребования:\n• Опыт в ИБ от 2–3 лет, знание OWASP Top 10 и сетей\n• Опыт работы со сканерами уязвимостей и SIEM\n\nУсловия:\n• Офис в Алматы, официальное оформление\n• Оплата сертификаций (OSCP/CEH) и ДМС",
                workFormat = "Офлайн (Офис)"
            )
        )

        val cisExtra = listOf(
            VacancyItem(
                id = "ru_1",
                name = "Android-разработчик (Kotlin)",
                area = AreaInfo(name = "Москва"),
                salary = SalaryInfo(from = 220000, to = 340000, currency = "RUB"),
                employer = EmployerInfo(name = "Яндекс"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.ru/search/vacancy?text=Android+Москва",
                descriptionPreview = "Обязанности:\n• Разработка клиентских фич на Kotlin и XML/Compose\n• Оптимизация производительности и покрытие тестами\n\nТребования:\n• Опыт разработки под Android от 1.5 лет\n• Знание Kotlin, Coroutines, Clean Architecture\n\nУсловия:\n• Гибрид или удалёнка, офис в Москве\n• ДМС, премии и питание",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "ru_2",
                name = "Python Backend-разработчик (FastAPI)",
                area = AreaInfo(name = "Санкт-Петербург"),
                salary = SalaryInfo(from = 180000, to = 280000, currency = "RUB"),
                employer = EmployerInfo(name = "Ozon Tech"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.ru/search/vacancy?text=Python+Ozon",
                descriptionPreview = "Обязанности:\n• Разработка микросервисов e-commerce на Python\n• Работа с PostgreSQL, Kafka и Redis\n\nТребования:\n• Опыт на Python от 1 года, SQL, Docker\n\nУсловия:\n• Удалённый формат или офис в Санкт-Петербурге\n• ДМС и техника для работы",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "ru_3",
                name = "Системный аналитик (SQL / REST API)",
                area = AreaInfo(name = "Москва"),
                salary = SalaryInfo(from = 190000, to = 270000, currency = "RUB"),
                employer = EmployerInfo(name = "Т-Банк"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.ru/search/vacancy?text=Системный+аналитик+Москва",
                descriptionPreview = "Обязанности:\n• Проектирование API и интеграций между сервисами\n• Написание технических заданий и SQL-запросов\n\nТребования:\n• Опыт системного анализа от 1 года, REST, SQL, BPMN\n\nУсловия:\n• Удалённо по РФ или офис в Москве",
                workFormat = "Онлайн (Удалённо)"
            ),
            VacancyItem(
                id = "ru_4",
                name = "SQL-разработчик / Data Engineer",
                area = AreaInfo(name = "Казань"),
                salary = SalaryInfo(from = 150000, to = 230000, currency = "RUB"),
                employer = EmployerInfo(name = "СберТех"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.ru/search/vacancy?text=SQL+Казань",
                descriptionPreview = "Обязанности:\n• Оптимизация SQL-запросов и построение витрин данных\n• Поддержка ETL-процессов\n\nТребования:\n• Уверенное знание PostgreSQL, Python, Airflow\n\nУсловия:\n• Офис в Казани или гибрид, ДМС",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "ru_5",
                name = "QA Engineer (Тестировщик)",
                area = AreaInfo(name = "Екатеринбург"),
                salary = SalaryInfo(from = 90000, to = 140000, currency = "RUB"),
                employer = EmployerInfo(name = "СКБ Контур"),
                experience = ExperienceInfo(id = "noExperience", name = "Нет опыта"),
                alternateUrl = "https://hh.ru/search/vacancy?text=QA+Екатеринбург",
                descriptionPreview = "Обязанности:\n• Ручное тестирование веб-сервисов и API\n\nТребования:\n• Понимание клиент-серверной архитектуры, SQL, Postman\n\nУсловия:\n• Менторство, официальное оформление, ДМС",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "by_1",
                name = "Java / Kotlin Backend Developer",
                area = AreaInfo(name = "Минск"),
                salary = SalaryInfo(from = 3500, to = 5500, currency = "BYN"),
                employer = EmployerInfo(name = "EPAM Беларусь"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://rabota.by/search/vacancy?text=Kotlin+Минск",
                descriptionPreview = "Обязанности:\n• Разработка корпоративных сервисов на Java/Kotlin\n\nТребования:\n• Опыт от 1 года, Spring Boot, SQL, Git\n\nУсловия:\n• Гибрид или удалённо, Минск",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "by_2",
                name = "Frontend-разработчик (React / TypeScript)",
                area = AreaInfo(name = "Минск"),
                salary = SalaryInfo(from = 3000, to = 4800, currency = "BYN"),
                employer = EmployerInfo(name = "Белтелеком IT"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://rabota.by/search/vacancy?text=Frontend+Минск",
                descriptionPreview = "Обязанности:\n• Разработка SPA-интерфейсов на React и TypeScript\n\nТребования:\n• Опыт с React, REST API, Git от 1 года\n\nУсловия:\n• Офис в Минске, социальный пакет",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "uz_1",
                name = "Android-разработчик (Fintech)",
                area = AreaInfo(name = "Ташкент"),
                salary = SalaryInfo(from = 1500, to = 2500, currency = "USD"),
                employer = EmployerInfo(name = "Payme / TBC Uzbekistan"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.uz/search/vacancy?text=Android+Ташкент",
                descriptionPreview = "Обязанности:\n• Развитие платёжного Android-приложения на Kotlin\n\nТребования:\n• Опыт на Kotlin от 1.5 лет, MVVM, Retrofit\n\nУсловия:\n• Современный офис в центре Ташкента",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "uz_2",
                name = "Data Analyst (SQL / Python)",
                area = AreaInfo(name = "Ташкент"),
                salary = SalaryInfo(from = 1200, to = 2000, currency = "USD"),
                employer = EmployerInfo(name = "Uzum Tech"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.uz/search/vacancy?text=Analyst+Ташкент",
                descriptionPreview = "Обязанности:\n• Анализ продуктовых и e-commerce метрик\n\nТребования:\n• SQL, Python (Pandas), Power BI / Tableau\n\nУсловия:\n• Гибридный график, Ташкент",
                workFormat = "Гибрид"
            ),
            VacancyItem(
                id = "kg_1",
                name = "Backend-разработчик (Python / Django)",
                area = AreaInfo(name = "Бишкек"),
                salary = SalaryInfo(from = 80000, to = 140000, currency = "KGS"),
                employer = EmployerInfo(name = "MBank Кыргызстан"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Python+Бишкек&area=48",
                descriptionPreview = "Обязанности:\n• Разработка банковских API и платёжных интеграций\n\nТребования:\n• Python, Django/FastAPI, PostgreSQL, Docker\n\nУсловия:\n• Офис в Бишкеке, обучение и бонусы",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_25",
                name = "Менеджер проектов (IT / Digital)",
                area = AreaInfo(name = "Шымкент"),
                salary = SalaryInfo(from = 450000, to = 650000, currency = "KZT"),
                employer = EmployerInfo(name = "Kazakhtelecom Digital"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Менеджер+Шымкент",
                descriptionPreview = "Обязанности:\n• Ведение IT-проектов, контроль сроков и команды\n\nТребования:\n• Опыт управления проектами от 1 года, Agile/Scrum\n\nУсловия:\n• Офис в Шымкенте, официальное оформление",
                workFormat = "Офлайн (Офис)"
            ),
            VacancyItem(
                id = "kz_26",
                name = "Системный администратор",
                area = AreaInfo(name = "Караганда"),
                salary = SalaryInfo(from = 380000, to = 550000, currency = "KZT"),
                employer = EmployerInfo(name = "Qarmet IT"),
                experience = ExperienceInfo(id = "between1And3", name = "От 1 года до 3 лет"),
                alternateUrl = "https://hh.kz/search/vacancy?text=Системный+администратор+Караганда",
                descriptionPreview = "Обязанности:\n• Поддержка серверов Windows/Linux и корпоративной сети\n\nТребования:\n• Знание Active Directory, сетей TCP/IP, Linux\n\nУсловия:\n• Полный рабочий день в Караганде, соцпакет",
                workFormat = "Офлайн (Офис)"
            )
        )

        val allSeed = localKz + cisExtra
        if (!seededToSupabase) {
            seededToSupabase = true
            saveVacanciesToSupabase(allSeed)
        }
        val supabaseItems = runCatching { fetchVacanciesFromSupabase() }.getOrDefault(emptyList())
        val combined = (allSeed + supabaseItems.filter { !it.employer?.name.isNullOrBlank() && it.employer?.name != "Компания" }).distinctBy { it.id }
        val q = query.trim().lowercase()

        val filtered = combined.filter { item ->
            val matchQ = matchesQueryBilingual(item, q)
            val matchExp = experienceId.isNullOrBlank() || item.experience?.id == experienceId
            val areaLower = item.area?.name.orEmpty().lowercase()
            val matchRegion = when (region.id) {
                "160", "159", "205", "153", "40" -> areaLower.contains("алматы") || areaLower.contains("астана") || areaLower.contains("шымкент") || areaLower.contains("караганд") || areaLower.contains("казахстан")
                "1", "2", "3", "4", "88", "113" -> areaLower.contains("москв") || areaLower.contains("петербург") || areaLower.contains("казан") || areaLower.contains("екатеринбург") || areaLower.contains("новосибирск") || areaLower.contains("росс")
                "16", "1002" -> areaLower.contains("минск") || areaLower.contains("беларус")
                "97", "2759" -> areaLower.contains("ташкент") || areaLower.contains("узбекист")
                "48" -> areaLower.contains("бишкек") || areaLower.contains("кыргыз")
                else -> true
            }
            matchQ && matchExp && matchRegion
        }

        val cityWord = region.name.substringBefore(" (").trim()
        val sorted = when (orderBy) {
            "salary_desc" -> filtered.sortedByDescending { it.salary?.to ?: it.salary?.from ?: 0 }
            "salary_asc" -> filtered.sortedBy { it.salary?.from ?: it.salary?.to ?: Int.MAX_VALUE }
            else -> filtered.sortedByDescending {
                it.area?.name?.contains(cityWord, ignoreCase = true) == true
            }
        }
        return sorted
    }

    private fun matchesQueryBilingual(item: VacancyItem, q: String): Boolean {
        if (q.isBlank()) return true
        val haystack = buildString {
            append(item.name).append(' ')
            append(item.employer?.name.orEmpty()).append(' ')
            append(item.descriptionPreview.orEmpty()).append(' ')
            append(item.area?.name.orEmpty()).append(' ')
            append(item.workFormat.orEmpty()).append(' ')
            append(item.experience?.name.orEmpty())
        }.lowercase()

        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        return tokens.all { token ->
            val variants = expandTokenSynonyms(token)
            variants.any { haystack.contains(it) }
        }
    }

    private fun expandTokenSynonyms(token: String): List<String> {
        val list = mutableListOf(token)
        when {
            token.startsWith("sys") || token.startsWith("систем") -> {
                list.add("system")
                list.add("систем")
            }
            token.contains("android") || token.contains("андроид") -> {
                list.add("android")
                list.add("kotlin")
                list.add("мобильн")
            }
            token.contains("python") || token.contains("питон") -> {
                list.add("python")
                list.add("django")
                list.add("fastapi")
            }
            token.contains("удален") || token.contains("удалён") || token == "remote" -> {
                list.add("удален")
                list.add("удалён")
                list.add("remote")
                list.add("онлайн")
            }
            token.contains("опыт") || token.contains("junior") || token.contains("стаж") -> {
                list.add("нет опыта")
                list.add("стажёр")
                list.add("junior")
                list.add("intern")
            }
            token.contains("менедж") || token.contains("manager") -> {
                list.add("менеджер")
                list.add("manager")
            }
            token.contains("водител") || token.contains("driver") -> {
                list.add("водитель")
                list.add("driver")
                list.add("курьер")
            }
            token.contains("бухгалт") || token.contains("account") -> {
                list.add("бухгалтер")
                list.add("accountant")
            }
            token.contains("аналит") || token.contains("analyst") -> {
                list.add("аналитик")
                list.add("analyst")
                list.add("data")
            }
        }
        return list.distinct()
    }

    private fun fetchGlobalJobs(
        query: String,
        region: RegionOption
    ): VacancySearchResponse {
        val collected = LinkedHashMap<String, VacancyItem>()
        val cleanQuery = query.trim()

        // 1. Remotive API (открытый JSON без ключа)
        val remotiveUrls = buildList {
            if (cleanQuery.isNotBlank() && cleanQuery.all { it.code < 128 }) {
                add("https://remotive.com/api/remote-jobs?search=${URLEncoder.encode(cleanQuery, "UTF-8")}&limit=50")
            }
            add("https://remotive.com/api/remote-jobs?limit=100")
        }

        for (url in remotiveUrls) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "JobVibeAndroid/1.6")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val root = JsonParser.parseString(body).asJsonObject
                    val jobs = root.getAsJsonArray("jobs") ?: return@use
                    jobs.forEach { el ->
                        val obj = el.asJsonObject
                        val id = obj.get("id")?.asString ?: return@forEach
                        val title = obj.get("title")?.asString ?: return@forEach
                        val company = obj.get("company_name")?.asString ?: ""
                        val location = obj.get("candidate_required_location")?.asString ?: "Worldwide"
                        val link = obj.get("url")?.asString ?: "https://remotive.com"
                        val desc = obj.get("description")?.asString
                        val logo = safeStr(obj, "company_logo")

                        if (region.id == "global_us" && !location.contains("USA", true) && !location.contains("America", true) && !location.contains("Worldwide", true)) {
                            return@forEach
                        }
                        if (region.id == "global_eu" && !location.contains("Europe", true) && !location.contains("EU", true) && !location.contains("Worldwide", true)) {
                            return@forEach
                        }

                        val item = VacancyItem(
                            id = "rem_$id",
                            name = title,
                            area = AreaInfo(name = location),
                            employer = EmployerInfo(name = company, logoUrl = logo),
                            experience = ExperienceInfo(id = "between1And3", name = "Remote / Global"),
                            alternateUrl = link,
                            descriptionPreview = formatHtmlToCleanText(desc.orEmpty()).take(2200),
                            workFormat = "Онлайн (Удалённо)"
                        )
                        if (cleanQuery.isBlank() || matchesQueryBilingual(item, cleanQuery.lowercase())) {
                            collected.putIfAbsent(item.id, item)
                        }
                    }
                }
            }
            if (collected.size >= 30) break
        }

        // 2. Arbeitnow API (второй открытый JSON без ключа для расширения базы)
        if (collected.size < 120) {
            for (arbPage in 1..2) {
                runCatching {
                    val req = Request.Builder()
                        .url("https://www.arbeitnow.com/api/job-board-api?page=$arbPage")
                    .header("User-Agent", "JobVibeAndroid/1.6")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    val root = JsonParser.parseString(body).asJsonObject
                    val data = root.getAsJsonArray("data") ?: return@use
                    data.forEach { el ->
                        val obj = el.asJsonObject
                        val slug = obj.get("slug")?.asString ?: return@forEach
                        val title = obj.get("title")?.asString ?: return@forEach
                        val company = obj.get("company_name")?.asString ?: ""
                        val location = obj.get("location")?.asString ?: "Europe / Remote"
                        val link = obj.get("url")?.asString ?: "https://www.arbeitnow.com"
                        val desc = obj.get("description")?.asString
                        val remote = obj.get("remote")?.asBoolean ?: false

                        if (region.id == "global_us" && !remote) return@forEach

                        val item = VacancyItem(
                            id = "arb_$slug",
                            name = title,
                            area = AreaInfo(name = location),
                            employer = EmployerInfo(name = company),
                            experience = ExperienceInfo(id = "between1And3", name = "Remote / Europe"),
                            alternateUrl = link,
                            descriptionPreview = formatHtmlToCleanText(desc.orEmpty()).take(2200),
                            workFormat = if (remote) "Онлайн (Удалённо)" else "Офлайн / Релокация"
                        )
                        if (cleanQuery.isBlank() || matchesQueryBilingual(item, cleanQuery.lowercase())) {
                            collected.putIfAbsent(item.id, item)
                        }
                    }
                }
                }
            }
        }

        val list = collected.values.toList()
        return VacancySearchResponse(
            found = list.size,
            pages = 1,
            page = 0,
            items = list
        )
    }

    private fun unescapeHtmlEntities(input: String): String {
        if (!input.contains("&")) return input
        return input
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    private fun extractInitialStateJson(html: String): JsonObject? {
        val idIdx = html.indexOf("HH-Lux-InitialState")
        if (idIdx == -1) return null
        val tagEnd = html.indexOf(">", idIdx)
        if (tagEnd == -1) return null
        val endTemplate = html.indexOf("</template>", tagEnd + 1)
        if (endTemplate == -1) return null
        val raw = html.substring(tagEnd + 1, endTemplate).trim()
        val unescaped = if (raw.startsWith("{")) raw else unescapeHtmlEntities(raw)
        return runCatching { JsonParser.parseString(unescaped).asJsonObject }.getOrNull()
            ?: runCatching { JsonParser.parseString(unescapeHtmlEntities(raw)).asJsonObject }.getOrNull()
    }

    private fun parseHhInitialState(html: String, currentPage: Int): VacancySearchResponse? {
        val root = extractInitialStateJson(html) ?: return null
        val vacancySearch = root.getAsJsonObject("vacancySearchResult") ?: return null

        val totalFound = safeInt(vacancySearch, "totalResults") ?: 0
        val pagingObj = if (vacancySearch.has("paging") && vacancySearch.get("paging").isJsonObject) vacancySearch.getAsJsonObject("paging") else null
        val lastPageObj = if (pagingObj != null && pagingObj.has("lastPage") && pagingObj.get("lastPage").isJsonObject) pagingObj.getAsJsonObject("lastPage") else null
        val lastPage = lastPageObj?.let { safeInt(it, "page") } ?: 0
        val parsedPages = (lastPage + 1).coerceAtLeast(1)

        val vacArray = if (vacancySearch.has("vacancies") && vacancySearch.get("vacancies").isJsonArray) vacancySearch.getAsJsonArray("vacancies") else null
        if (vacArray == null) return VacancySearchResponse(
            found = totalFound,
            pages = parsedPages,
            page = currentPage,
            items = emptyList()
        )

        val items = vacArray.mapNotNull { el ->
            if (!el.isJsonObject) return@mapNotNull null
            val obj = el.asJsonObject
            val id = safeStr(obj, "vacancyId") ?: return@mapNotNull null
            val name = safeStr(obj, "name") ?: return@mapNotNull null

            val areaName = obj.str("area", "name")
            var companyName = listOf(
                obj.str("company", "name"),
                obj.str("company", "visibleName"),
                obj.str("company", "title"),
                obj.str("employer", "name"),
                obj.str("employer", "visibleName"),
                obj.str("hiringOrganization", "name"),
                safeStr(obj, "companyName").orEmpty(),
                obj.str("brand", "name")
            ).firstOrNull { it.isNotBlank() && it != "Компания" }.orEmpty()
            if (companyName.isBlank()) {
                val idIdx = html.indexOf("/vacancy/$id")
                if (idIdx != -1) {
                    val cardEnd = (idIdx + 4500).coerceAtMost(html.length)
                    companyName = extractEmployerFromHtmlChunk(html.substring(idIdx, cardEnd))
                }
            }
            val expName = obj.str("workExperience", "name")
            val expId = obj.str("workExperience", "id")
            val compObj = when {
                obj.has("compensation") && obj.get("compensation").isJsonObject -> obj.getAsJsonObject("compensation")
                obj.has("salaryRange") && obj.get("salaryRange").isJsonObject -> obj.getAsJsonObject("salaryRange")
                obj.has("salary") && obj.get("salary").isJsonObject -> obj.getAsJsonObject("salary")
                else -> null
            }
            val salary = parseCompensation(compObj)
            val link = obj.str("links", "desktop").ifBlank { "https://hh.kz/vacancy/$id" }

            val snippetObj = obj.getAsJsonObject("snippet")
            val reqTxt = snippetObj?.get("requirement")?.asString?.let { formatHtmlToCleanText(it) }.orEmpty()
            val respTxt = snippetObj?.get("responsibility")?.asString?.let { formatHtmlToCleanText(it) }.orEmpty()
            val preview = listOf(respTxt, reqTxt).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null }
            val workFormat = parseWorkFormat(obj, "$name ${preview.orEmpty()}")

            VacancyItem(
                id = id,
                name = name,
                area = AreaInfo(name = areaName),
                salary = salary,
                employer = EmployerInfo(name = companyName, logoUrl = extractLogoUrl(obj)),
                experience = ExperienceInfo(id = expId, name = expName),
                alternateUrl = link,
                descriptionPreview = preview,
                workFormat = workFormat
            )
        }

        val pageSize = items.size.coerceAtLeast(20)
        val computedPages = if (totalFound > 0) ((totalFound + pageSize - 1) / pageSize) else 1
        val totalPages = maxOf(parsedPages, computedPages).coerceAtLeast(1)

        return VacancySearchResponse(
            found = totalFound,
            pages = totalPages,
            page = currentPage,
            items = items
        )
    }

    private fun parseHhHtmlCardsFallback(html: String, domain: String, currentPage: Int): VacancySearchResponse? {
        if (html.isBlank()) return null
        val linkRegex = Regex("<a[^>]*href=\"(https?://[^\"]*/vacancy/(\\d+)[^\"]*)\"[^>]*>([^<]{3,120})</a>")
        val seen = LinkedHashMap<String, VacancyItem>()
        val areaRegex = Regex("data-qa=\"vacancy-serp__vacancy-address\"[^>]*>(.*?)</(?:span|div|p)>", RegexOption.DOT_MATCHES_ALL)
        linkRegex.findAll(html).forEach { m ->
            val url = m.groupValues[1]
            val id = m.groupValues[2]
            val rawTitle = formatHtmlToCleanText(m.groupValues[3]).trim()
            if (rawTitle.length >= 3 && !seen.containsKey(id)) {
                val sliceEnd = (m.range.last + 4500).coerceAtMost(html.length)
                val chunk = html.substring(m.range.last, sliceEnd)
                val empName = extractEmployerFromHtmlChunk(chunk)
                val areaName = areaRegex.find(chunk)?.groupValues?.getOrNull(1)
                    ?.let { formatHtmlToCleanText(it).trim() }
                    ?.takeIf { it.isNotBlank() }
                    ?: "hh"
                seen[id] = VacancyItem(
                    id = id,
                    name = rawTitle,
                    area = AreaInfo(name = areaName),
                    employer = EmployerInfo(name = empName),
                    experience = ExperienceInfo(name = "Уточняется"),
                    alternateUrl = if (url.startsWith("http")) url else "$domain/vacancy/$id",
                    workFormat = "Офлайн / Онлайн"
                )
            }
        }
        val items = seen.values.toList()
        if (items.isEmpty()) return null
        return VacancySearchResponse(
            found = items.size,
            pages = 1,
            page = currentPage,
            items = items
        )
    }

    private suspend fun enrichMissingEmployers(items: List<VacancyItem>): List<VacancyItem> = coroutineScope {
        val missingIndices = items.indices.filter { idx ->
            items[idx].employer?.name.isNullOrBlank() && items[idx].id.all { it.isDigit() }
        }.take(20)
        if (missingIndices.isEmpty()) return@coroutineScope items

        val fetched = missingIndices.map { idx ->
            async(Dispatchers.IO) {
                val item = items[idx]
                val detail = runCatching { fetchVacancyDetailFromApi(item.id, item) }.getOrNull()
                    ?: runCatching { fetchVacancyDetailFromWeb(item.id, item) }.getOrNull()
                idx to detail?.employer
            }
        }.awaitAll().toMap()

        items.mapIndexed { idx, item ->
            val emp = fetched[idx]
            if (emp != null && emp.name.isNotBlank() && emp.name != "Компания") {
                item.copy(employer = emp)
            } else {
                item
            }
        }
    }

    private fun extractEmployerFromHtmlChunk(chunk: String): String {
        val noMedia = chunk
            .replace(Regex("(?is)<svg[^>]*>.*?</svg>"), " ")
            .replace(Regex("(?is)<img[^>]*>"), " ")
        val patterns = listOf(
            Regex("data-qa=\"vacancy-company-name\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            Regex("data-qa=\"vacancy-company-name\"[^>]*>(.*?)</(?:span|div)>", RegexOption.DOT_MATCHES_ALL),
            Regex("data-qa=\"vacancy-serp__vacancy-employer\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            Regex("data-qa=\"vacancy-serp__vacancy-employer\"[^>]*>(.*?)</(?:span|div|p)>", RegexOption.DOT_MATCHES_ALL),
            Regex("href=\"[^\"]*/employer/\\d+[^\"]*\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL),
            Regex("\"hiringOrganization\"\\s*:\\s*\\{[^}]*?\"name\"\\s*:\\s*\"([^\"]{2,100})\"", RegexOption.DOT_MATCHES_ALL)
        )
        for (regex in patterns) {
            for (m in regex.findAll(noMedia)) {
                val raw = m.groupValues.getOrNull(1) ?: continue
                val cleaned = formatHtmlToCleanText(raw)
                    .replace("\uFFFC", "")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (cleaned.isNotBlank() && cleaned != "Компания") {
                    return cleaned
                }
            }
        }
        return ""
    }

    private fun fetchFromHhPublicApi(
        query: String,
        region: RegionOption,
        experienceId: String?,
        orderBy: String,
        page: Int
    ): VacancySearchResponse? {
        val encodedText = URLEncoder.encode(query.trim(), "UTF-8")
        val areaPart = if (!region.id.isNullOrBlank()) "&area=${region.id}" else "&area=40"
        val expPart = if (!experienceId.isNullOrBlank()) "&experience=$experienceId" else ""
        val orderPart = if (orderBy.isNotBlank()) "&order_by=$orderBy" else ""
        val apiHosts = if (region.id in listOf("1", "2", "3", "4", "88", "113")) {
            listOf("https://api.hh.ru")
        } else {
            listOf("https://api.hh.ru", "https://api.hh.kz")
        }
        for (apiHost in apiHosts) {
            val url = "$apiHost/vacancies?text=$encodedText$areaPart$expPart$orderPart&per_page=20&page=$page"
            val req = Request.Builder()
                .url(url)
                .header("HH-User-Agent", "JobVibe/1.0 (contact@jobvibe.app)")
                .header("User-Agent", "JobVibe/1.0 (contact@jobvibe.app)")
                .header("Accept", "application/json")
                .build()

            val parsed = runCatching {
                client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return@use null
            val root = JsonParser.parseString(body).asJsonObject
            val arr = root.getAsJsonArray("items") ?: return@use null
            val totalFound = safeInt(root, "found") ?: arr.size()
            val totalPages = (safeInt(root, "pages") ?: 1).coerceAtLeast(1)
            val currentPage = safeInt(root, "page") ?: page

            val items = arr.mapNotNull { el ->
                if (!el.isJsonObject) return@mapNotNull null
                val obj = el.asJsonObject
                val id = safeStr(obj, "id") ?: return@mapNotNull null
                val name = safeStr(obj, "name") ?: return@mapNotNull null
                val areaName = obj.str("area", "name").ifBlank { region.name }
                val empObj = if (obj.has("employer") && obj.get("employer").isJsonObject) obj.getAsJsonObject("employer") else null
                val empName = empObj?.let { safeStr(it, "name") }?.takeIf { it.isNotBlank() && it != "Компания" } ?: ""
                val expObj = if (obj.has("experience") && obj.get("experience").isJsonObject) obj.getAsJsonObject("experience") else null
                val expId = expObj?.let { safeStr(it, "id") } ?: ""
                val expName = expObj?.let { safeStr(it, "name") } ?: ""
                val salObj = if (obj.has("salary") && obj.get("salary").isJsonObject) obj.getAsJsonObject("salary") else null
                val salary = parseCompensation(salObj)
                val link = safeStr(obj, "alternate_url") ?: "https://hh.kz/vacancy/$id"
                val snippetObj = if (obj.has("snippet") && obj.get("snippet").isJsonObject) obj.getAsJsonObject("snippet") else null
                val respTxt = snippetObj?.let { safeStr(it, "responsibility") }?.let { formatHtmlToCleanText(it) }.orEmpty()
                val reqTxt = snippetObj?.let { safeStr(it, "requirement") }?.let { formatHtmlToCleanText(it) }.orEmpty()
                val preview = listOf(respTxt, reqTxt).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null }
                val workFormat = parseWorkFormat(obj, "$name ${preview.orEmpty()}")

                VacancyItem(
                    id = id,
                    name = name,
                    area = AreaInfo(name = areaName),
                    salary = salary,
                    employer = EmployerInfo(name = empName, logoUrl = extractLogoUrl(obj)),
                    experience = ExperienceInfo(id = expId, name = expName),
                    alternateUrl = link,
                    descriptionPreview = preview,
                    workFormat = workFormat
                )
            }

            VacancySearchResponse(
                found = totalFound,
                pages = totalPages,
                page = currentPage,
                items = items
            )
                }
            }.getOrNull()
            if (parsed != null && parsed.items.isNotEmpty()) return parsed
        }
        return null
    }

    private fun fetchVacancyDetailFromApi(
        vacancyId: String,
        fallbackItem: VacancyItem?
    ): VacancyDetailResponse? {
        val req = Request.Builder()
            .url("https://api.hh.ru/vacancies/$vacancyId")
            .header("HH-User-Agent", "JobVibe/1.0 (contact@jobvibe.app)")
            .header("User-Agent", "JobVibe/1.0 (contact@jobvibe.app)")
            .header("Accept", "application/json")
            .build()

        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return@use null
            val obj = JsonParser.parseString(body).asJsonObject
            val rawDesc = safeStr(obj, "description").orEmpty()
            val cleanDesc = formatHtmlToCleanText(rawDesc).ifBlank {
                fallbackItem?.descriptionPreview.orEmpty()
            }
            val skills = mutableListOf<KeySkill>()
            if (obj.has("key_skills") && obj.get("key_skills").isJsonArray) {
                obj.getAsJsonArray("key_skills").forEach { el ->
                    if (el.isJsonObject) {
                        safeStr(el.asJsonObject, "name")?.let { skills.add(KeySkill(it)) }
                    }
                }
            }
            val empObj = if (obj.has("employer") && obj.get("employer").isJsonObject) obj.getAsJsonObject("employer") else null
            val empName = empObj?.let { safeStr(it, "name") }?.takeIf { it.isNotBlank() && it != "Компания" }
                ?: fallbackItem?.employer?.name.orEmpty()
            val salObj = if (obj.has("salary") && obj.get("salary").isJsonObject) obj.getAsJsonObject("salary") else null
            val salary = parseCompensation(salObj) ?: fallbackItem?.salary
            val areaName = obj.str("area", "name").ifBlank { fallbackItem?.area?.name.orEmpty() }
            val expObj = if (obj.has("experience") && obj.get("experience").isJsonObject) obj.getAsJsonObject("experience") else null
            val expName = expObj?.let { safeStr(it, "name") } ?: fallbackItem?.experience?.name.orEmpty()
            val expId = expObj?.let { safeStr(it, "id") } ?: fallbackItem?.experience?.id.orEmpty()
            val link = safeStr(obj, "alternate_url") ?: fallbackItem?.alternateUrl ?: "https://hh.kz/vacancy/$vacancyId"
            val wf = parseWorkFormat(obj, "${safeStr(obj, "name").orEmpty()} $cleanDesc")

            VacancyDetailResponse(
                id = vacancyId,
                name = safeStr(obj, "name") ?: fallbackItem?.name ?: "Вакансия",
                description = cleanDesc,
                area = if (areaName.isNotBlank()) AreaInfo(name = areaName) else null,
                salary = salary,
                employer = EmployerInfo(name = empName, logoUrl = extractLogoUrl(obj) ?: fallbackItem?.employer?.logoUrl),
                experience = if (expName.isNotBlank()) ExperienceInfo(id = expId, name = expName) else null,
                keySkills = skills,
                alternateUrl = link,
                workFormat = wf
            )
        }
    }

    private fun parseWorkFormat(obj: JsonObject, extraText: String): String {
        val parts = mutableListOf<String>()
        if (obj.has("workFormats") && obj.get("workFormats").isJsonArray) {
            obj.getAsJsonArray("workFormats").forEach { el ->
                val txt = if (el.isJsonObject) el.asJsonObject.get("name")?.asString else el.asString
                if (!txt.isNullOrBlank()) parts.add(txt)
            }
        }
        if (obj.has("workFormat") && obj.get("workFormat").isJsonArray) {
            obj.getAsJsonArray("workFormat").forEach { el ->
                val txt = if (el.isJsonObject) el.asJsonObject.get("name")?.asString else el.asString
                if (!txt.isNullOrBlank()) parts.add(txt)
            }
        }
        obj.getAsJsonObject("schedule")?.get("name")?.asString?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        obj.getAsJsonObject("workScheduleByDays")?.get("name")?.asString?.takeIf { it.isNotBlank() }?.let { parts.add(it) }

        val combined = (parts.joinToString(" ") + " " + extraText).lowercase()
        return when {
            combined.contains("гибрид") || combined.contains("hybrid") -> "Гибрид"
            combined.contains("удален") || combined.contains("удалён") || combined.contains("remote") || combined.contains("онлайн") -> "Онлайн (Удалённо)"
            combined.contains("разъезд") -> "Разъездной формат"
            combined.contains("вахт") -> "Вахтовый метод"
            combined.contains("сменн") -> "Офлайн • Сменный график"
            combined.contains("гибк") -> "Гибкий график"
            combined.contains("на месте") || combined.contains("офис") || combined.contains("полн") -> "Офлайн (Офис)"
            parts.isNotEmpty() -> parts.first()
            else -> "Офлайн (Офис)"
        }
    }

    private fun extractLogoUrl(obj: JsonObject): String? {
        val candidates = listOf("company", "employer")
        for (key in candidates) {
            if (!obj.has(key) || obj.get(key).isJsonNull || !obj.get(key).isJsonObject) continue
            val sub = obj.getAsJsonObject(key)
            safeStr(sub, "logoUrl")?.let { return it }
            safeStr(sub, "logo")?.let { return it }
            for (logosKey in listOf("logoUrls", "logo_urls", "logos")) {
                if (sub.has(logosKey) && !sub.get(logosKey).isJsonNull && sub.get(logosKey).isJsonObject) {
                    val logos = sub.getAsJsonObject(logosKey)
                    for (sizeKey in listOf("240", "original", "90", "medium", "small")) {
                        safeStr(logos, sizeKey)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    private fun safeStr(obj: JsonObject, key: String): String? {
        if (!obj.has(key) || obj.get(key).isJsonNull) return null
        return runCatching { obj.get(key).asString }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    private fun safeInt(obj: JsonObject, key: String): Int? {
        if (!obj.has(key) || obj.get(key).isJsonNull) return null
        return runCatching { obj.get(key).asInt }.getOrNull()
    }

    private fun JsonObject.str(objKey: String, fieldKey: String): String {
        if (!has(objKey) || get(objKey).isJsonNull || !get(objKey).isJsonObject) return ""
        val sub = getAsJsonObject(objKey)
        if (!sub.has(fieldKey) || sub.get(fieldKey).isJsonNull) return ""
        return runCatching { sub.get(fieldKey).asString }.getOrDefault("")
    }

    private fun parseCompensation(comp: JsonObject?): SalaryInfo? {
        if (comp == null) return null
        if (comp.has("noCompensation") && !comp.get("noCompensation").isJsonNull && runCatching { comp.get("noCompensation").asBoolean }.getOrDefault(false)) {
            return null
        }
        val from = if (comp.has("from") && !comp.get("from").isJsonNull) runCatching { comp.get("from").asDouble.toInt() }.getOrNull() else null
        val to = if (comp.has("to") && !comp.get("to").isJsonNull) runCatching { comp.get("to").asDouble.toInt() }.getOrNull() else null
        val cur = when {
            comp.has("currencyCode") && !comp.get("currencyCode").isJsonNull -> runCatching { comp.get("currencyCode").asString }.getOrNull()
            comp.has("currency") && !comp.get("currency").isJsonNull -> runCatching { comp.get("currency").asString }.getOrNull()
            else -> null
        }
        if (from == null && to == null) return null
        return SalaryInfo(from = from, to = to, currency = cur)
    }

    suspend fun fetchVacancyDetailFromWeb(
        vacancyId: String,
        fallbackItem: VacancyItem?
    ): VacancyDetailResponse = withContext(Dispatchers.IO) {
        val apiDetail = runCatching { fetchVacancyDetailFromApi(vacancyId, fallbackItem) }.getOrNull()
        if (apiDetail != null && !apiDetail.description.isNullOrBlank()) {
            return@withContext apiDetail
        }
        val targetUrl = fallbackItem?.alternateUrl?.takeIf { it.startsWith("http") }
            ?: "https://hh.kz/vacancy/$vacancyId"

        val req = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", desktopUserAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
            .build()

        val html = runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) "" else resp.body?.string().orEmpty()
            }
        }.getOrDefault("")

        var descHtml = extractBalancedDiv(html, "data-qa=\"vacancy-description\"")
        val skills = mutableListOf<KeySkill>()
        var parsedWorkFormat = fallbackItem?.workFormat
        var parsedSalary = fallbackItem?.salary
        var parsedCompany = fallbackItem?.employer

        val root = extractInitialStateJson(html)
        val vacView = root?.getAsJsonObject("vacancyView")
        if (vacView != null) {
            if (descHtml.isBlank()) {
                descHtml = vacView.get("description")?.asString.orEmpty()
            }
            if (vacView.has("keySkills") && vacView.get("keySkills").isJsonArray) {
                vacView.getAsJsonArray("keySkills").forEach { sk ->
                    val skName = if (sk.isJsonObject) sk.asJsonObject.get("name")?.asString else sk.asString
                    if (!skName.isNullOrBlank()) skills.add(KeySkill(skName))
                }
            }
            parsedWorkFormat = parseWorkFormat(vacView, fallbackItem?.name.orEmpty())
            if (parsedSalary == null) {
                parsedSalary = parseCompensation(vacView.getAsJsonObject("compensation"))
            }
            val compObj = if (vacView.has("company") && vacView.get("company").isJsonObject) vacView.getAsJsonObject("company") else null
            val empObj = if (vacView.has("employer") && vacView.get("employer").isJsonObject) vacView.getAsJsonObject("employer") else null
            val compName = listOfNotNull(
                compObj?.let { safeStr(it, "name") },
                compObj?.let { safeStr(it, "visibleName") },
                empObj?.let { safeStr(it, "name") },
                extractEmployerFromHtmlChunk(html).takeIf { it.isNotBlank() }
            ).firstOrNull { it.isNotBlank() && it != "Компания" }
            val compLogo = extractLogoUrl(vacView) ?: fallbackItem?.employer?.logoUrl
            if (!compName.isNullOrBlank()) {
                parsedCompany = EmployerInfo(name = compName, logoUrl = compLogo)
            } else if (compLogo != null && parsedCompany != null) {
                parsedCompany = parsedCompany.copy(logoUrl = compLogo)
            }
        }

        val cleanText = formatHtmlToCleanText(
            descHtml.ifBlank { fallbackItem?.descriptionPreview.orEmpty() }
        ).ifBlank {
            "Откройте вакансию в браузере ниже, чтобы посмотреть полное описание и откликнуться."
        }

        VacancyDetailResponse(
            id = vacancyId,
            name = fallbackItem?.name ?: "Вакансия",
            description = cleanText,
            area = fallbackItem?.area,
            salary = parsedSalary,
            employer = parsedCompany,
            experience = fallbackItem?.experience,
            keySkills = skills,
            alternateUrl = targetUrl,
            workFormat = parsedWorkFormat
        )
    }

    private fun extractBalancedDiv(html: String, marker: String): String {
        val startAttr = html.indexOf(marker)
        if (startAttr == -1) return ""
        val openEnd = html.indexOf(">", startAttr)
        if (openEnd == -1) return ""
        var depth = 1
        var pos = openEnd + 1
        while (pos < html.length && depth > 0) {
            val nextOpen = html.indexOf("<div", pos, ignoreCase = true)
            val nextClose = html.indexOf("</div>", pos, ignoreCase = true)
            if (nextClose == -1) break
            if (nextOpen != -1 && nextOpen < nextClose) {
                depth++
                pos = nextOpen + 4
            } else {
                depth--
                if (depth == 0) {
                    return html.substring(openEnd + 1, nextClose)
                }
                pos = nextClose + 6
            }
        }
        return ""
    }

    private fun formatHtmlToCleanText(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        if (!rawHtml.contains("<") && !rawHtml.contains("&")) {
            return rawHtml
                .replace("\r\n", "\n")
                .replace('\u00A0', ' ')
                .lines()
                .map { it.trim().replace(Regex("\\s{2,}"), " ") }
                .joinToString("\n")
                .replace(Regex("\n{3,}"), "\n\n")
                .trim()
        }
        val prepped = rawHtml
            .replace(Regex("(?is)<svg[^>]*>.*?</svg>"), "")
            .replace(Regex("(?is)<img[^>]*>"), "")
            .replace(Regex("(?i)<(strong|b)[^>]*>"), "<br><br><b>")
            .replace(Regex("(?i)</(strong|b)>"), "</b><br>")
            .replace(Regex("(?i)<h[1-6][^>]*>"), "<br><br><b>")
            .replace(Regex("(?i)</h[1-6]>"), "</b><br>")
            .replace(Regex("(?i)<li[^>]*>"), "<br><br>• ")
            .replace(Regex("(?i)</li>"), "")
            .replace(Regex("(?i)<(ul|ol)[^>]*>"), "<br>")
            .replace(Regex("(?i)</(ul|ol|p|div)>"), "<br><br>")
            .replace(Regex("(?i)<p[^>]*>"), "")
        val decoded = Html.fromHtml(prepped, Html.FROM_HTML_MODE_LEGACY).toString()
        return decoded
            .replace("\uFFFC", "")
            .replace('\u00A0', ' ')
            .lines()
            .map { it.trim().replace(Regex("\\s{2,}"), " ") }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    suspend fun fetchVacanciesFromRss(
        query: String,
        areaId: String?,
        experienceId: String?,
        domain: String = "https://hh.kz",
        areaNameFallback: String = "Алматы"
    ): List<VacancyItem> = withContext(Dispatchers.IO) {
        val encodedText = URLEncoder.encode(query, "UTF-8")
        val areaPart = if (!areaId.isNullOrBlank()) "&area=$areaId" else ""
        val expPart = if (!experienceId.isNullOrBlank()) "&experience=$experienceId" else ""
        val url = "$domain/search/vacancy/rss?text=$encodedText$areaPart$expPart"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", desktopUserAgent)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("RSS HTTP ${response.code}")
            }
            val xml = response.body?.string().orEmpty()
            parseRss(xml, experienceId, areaNameFallback)
        }
    }

    private fun parseRssSalary(raw: String?): SalaryInfo? {
        if (raw.isNullOrBlank() || raw.contains("не указан", true)) return null
        val nums = Regex("\\d[\\d\\s]{2,}").findAll(raw)
            .mapNotNull { it.value.replace(Regex("\\s+"), "").toIntOrNull() }
            .toList()
        if (nums.isEmpty()) return null
        val cur = when {
            raw.contains("KZT", true) || raw.contains("тенге", true) || raw.contains("₸") -> "KZT"
            raw.contains("USD", true) || raw.contains("$") -> "USD"
            raw.contains("EUR", true) || raw.contains("€") -> "EUR"
            else -> "RUB"
        }
        return when {
            raw.contains("от", true) && nums.size == 1 -> SalaryInfo(from = nums[0], currency = cur)
            raw.contains("до", true) && nums.size == 1 -> SalaryInfo(to = nums[0], currency = cur)
            nums.size >= 2 -> SalaryInfo(from = nums[0], to = nums[1], currency = cur)
            else -> SalaryInfo(from = nums[0], currency = cur)
        }
    }

    private fun parseRss(xml: String, experienceId: String?, areaNameFallback: String = "Алматы"): List<VacancyItem> {
        if (xml.isBlank()) return emptyList()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml.trim().removePrefix("\uFEFF")))

        val items = mutableListOf<VacancyItem>()
        var insideItem = false
        var title = ""
        var link = ""
        var desc = ""
        var pubDate = ""
        var author = ""
        var index = 0

        val expLabel = AppPresets.experienceLevels.find { it.first == experienceId }?.second ?: "Любой опыт"

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (parser.name.lowercase()) {
                        "item" -> {
                            insideItem = true
                            title = ""
                            link = ""
                            desc = ""
                            pubDate = ""
                            author = ""
                        }
                        "title" -> if (insideItem) title = parser.nextText().trim()
                        "link" -> if (insideItem) link = parser.nextText().trim()
                        "description" -> if (insideItem) desc = parser.nextText().trim()
                        "pubdate" -> if (insideItem) pubDate = parser.nextText().trim()
                        "author", "dc:creator" -> if (insideItem) author = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true) && insideItem) {
                        insideItem = false
                        if (title.isNotBlank()) {
                            val cleanDesc = formatHtmlToCleanText(desc)
                            val employerMatch = Regex("(?:Работодатель|Компания):\\s*([^\\n]+)").find(cleanDesc)?.groupValues?.getOrNull(1)?.trim()
                                ?: Regex("\\s+в\\s+([A-ZА-ЯЁ][^,\\n]{2,35})$").find(title)?.groupValues?.getOrNull(1)?.trim()
                            val salaryMatch = Regex("Зарплата:\\s*([^\\n]+)").find(cleanDesc)?.groupValues?.getOrNull(1)?.trim()
                                ?: Regex("((?:от|до)?\\s*\\d[\\d\\s]{2,}(?:\\s*[-–—до]+\\s*\\d[\\d\\s]{2,})?\\s*(?:KZT|RUB|RUR|USD|EUR|тенге|руб|₸|₽|\\$))", RegexOption.IGNORE_CASE)
                                    .find("$title\n$cleanDesc")?.groupValues?.getOrNull(1)?.trim()
                            val parsedRssSalary = parseRssSalary(salaryMatch)
                            val idFromLink = link.substringAfterLast("/").substringBefore("?").ifBlank { "rss_${index++}" }

                            val wf = when {
                                cleanDesc.contains("удален", true) || cleanDesc.contains("удалён", true) -> "Онлайн (Удалённо)"
                                cleanDesc.contains("гибрид", true) -> "Гибрид"
                                else -> "Офлайн (Офис)"
                            }

                            items.add(
                                VacancyItem(
                                    id = idFromLink,
                                    name = title,
                                    area = AreaInfo(name = areaNameFallback),
                                    employer = EmployerInfo(name = employerMatch ?: author.ifBlank { "" }),
                                    salary = parsedRssSalary,
                                    experience = ExperienceInfo(id = experienceId ?: "", name = expLabel),
                                    alternateUrl = link,
                                    publishedAt = pubDate,
                                    descriptionPreview = listOfNotNull(salaryMatch?.let { "Зарплата: $it" }, cleanDesc).joinToString("\n\n"),
                                    workFormat = wf
                                )
                            )
                            index++
                        }
                    }
                }
            }
            eventType = parser.next()
        }
        return items
    }

    private fun fetchVacanciesFromSupabase(): List<VacancyItem> {
        val req = Request.Builder()
            .url("$supabaseUrl/rest/v1/vacancies?select=*&limit=500")
            .header("apikey", supabaseKey)
            .header("Authorization", "Bearer $supabaseKey")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use emptyList()
            val body = resp.body?.string().orEmpty()
            val arr = JsonParser.parseString(body).asJsonArray
            arr.mapNotNull { el ->
                val obj = el.asJsonObject
                val id = safeStr(obj, "id") ?: return@mapNotNull null
                val title = safeStr(obj, "title") ?: return@mapNotNull null
                val company = safeStr(obj, "company_name")?.takeIf { it != "Компания" } ?: ""
                val logo = safeStr(obj, "logo_url")
                val area = safeStr(obj, "area_name") ?: "Алматы"
                val salFrom = safeInt(obj, "salary_from")
                val salTo = safeInt(obj, "salary_to")
                val salCur = safeStr(obj, "salary_currency") ?: "KZT"
                val expId = safeStr(obj, "experience_id") ?: ""
                val expName = safeStr(obj, "experience_name") ?: ""
                val fmt = safeStr(obj, "work_format") ?: "Офлайн (Офис)"
                val desc = safeStr(obj, "description")
                val url = safeStr(obj, "alternate_url") ?: "https://hh.kz"

                VacancyItem(
                    id = id,
                    name = title,
                    area = AreaInfo(name = area),
                    salary = if (salFrom != null || salTo != null) SalaryInfo(from = salFrom, to = salTo, currency = salCur) else null,
                    employer = EmployerInfo(name = company, logoUrl = logo),
                    experience = if (expName.isNotBlank()) ExperienceInfo(id = expId, name = expName) else null,
                    alternateUrl = url,
                    descriptionPreview = desc,
                    workFormat = fmt
                )
            }
        }
    }

    private fun saveVacanciesToSupabase(items: List<VacancyItem>) {
        if (items.isEmpty()) return
        runCatching {
            val arr = JsonArray()
            items.take(100).forEach { item ->
                val obj = JsonObject().apply {
                    addProperty("id", item.id)
                    addProperty("title", item.name)
                    addProperty("company_name", item.employer?.name ?: "")
                    addProperty("logo_url", item.employer?.logoUrl ?: "")
                    addProperty("area_name", item.area?.name ?: "")
                    item.salary?.from?.let { addProperty("salary_from", it) }
                    item.salary?.to?.let { addProperty("salary_to", it) }
                    item.salary?.currency?.let { addProperty("salary_currency", it) }
                    addProperty("experience_id", item.experience?.id ?: "")
                    addProperty("experience_name", item.experience?.name ?: "")
                    addProperty("work_format", item.workFormat ?: "")
                    addProperty("description", item.descriptionPreview ?: "")
                    addProperty("alternate_url", item.alternateUrl)
                }
                arr.add(obj)
            }
            val req = Request.Builder()
                .url("$supabaseUrl/rest/v1/vacancies")
                .header("apikey", supabaseKey)
                .header("Authorization", "Bearer $supabaseKey")
                .header("Content-Type", "application/json")
                .header("Prefer", "resolution=merge-duplicates")
                .post(arr.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().close()
        }
    }
}
