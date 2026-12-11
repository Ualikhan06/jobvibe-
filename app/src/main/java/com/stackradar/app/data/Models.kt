package com.stackradar.app.data

import com.google.gson.annotations.SerializedName

data class VacancySearchResponse(
    val found: Int = 0,
    val pages: Int = 0,
    val page: Int = 0,
    val items: List<VacancyItem> = emptyList()
)

data class VacancyItem(
    val id: String,
    val name: String,
    val area: AreaInfo? = null,
    val salary: SalaryInfo? = null,
    val employer: EmployerInfo? = null,
    val experience: ExperienceInfo? = null,
    @SerializedName("alternate_url") val alternateUrl: String = "",
    @SerializedName("published_at") val publishedAt: String = "",
    val descriptionPreview: String? = null,
    val workFormat: String? = null
)

data class VacancyDetailResponse(
    val id: String,
    val name: String,
    val description: String? = null,
    val area: AreaInfo? = null,
    val salary: SalaryInfo? = null,
    val employer: EmployerInfo? = null,
    val experience: ExperienceInfo? = null,
    @SerializedName("key_skills") val keySkills: List<KeySkill> = emptyList(),
    @SerializedName("alternate_url") val alternateUrl: String = "",
    val workFormat: String? = null,
    val schedule: ScheduleInfo? = null
)

data class ScheduleInfo(
    val id: String = "",
    val name: String = ""
)

data class KeySkill(
    val name: String = ""
)

data class AreaInfo(
    val id: String = "",
    val name: String = ""
)

data class SalaryInfo(
    val from: Int? = null,
    val to: Int? = null,
    val currency: String? = null
)

data class EmployerInfo(
    val id: String? = null,
    val name: String = "",
    val logoUrl: String? = null
)

data class ExperienceInfo(
    val id: String = "",
    val name: String = ""
)

data class RegionOption(
    val id: String?,
    val name: String,
    val isGlobal: Boolean = false
)

data class SortOption(
    val id: String,
    val label: String
)

data class ExperienceBucket(
    val id: String,
    val label: String,
    val count: Int
)

data class LearningResource(
    val title: String,
    val subtitle: String,
    val url: String
)

data class LearningPlan(
    val skills: List<String>,
    val freeResources: List<LearningResource>,
    val paidResources: List<LearningResource>
)

data class TopCompany(
    val name: String,
    val subtitle: String,
    val searchQuery: String,
    val initials: String,
    val logoUrl: String
)

object AppPresets {
    val topCompanies = listOf(
        TopCompany("Kaspi.kz", "Финтех и e-commerce", "Kaspi", "K", "local://kaspi"),
        TopCompany("Kolesa Group", "IT-продукты • Алматы", "Kolesa", "KG", "local://kolesa"),
        TopCompany("Halyk Bank", "Банкинг и технологии", "Halyk", "HB", "local://halyk"),
        TopCompany("Freedom Holding", "Финтех и инвестиции", "Freedom", "FH", "local://freedom"),
        TopCompany("Beeline Казахстан", "Телеком и Digital", "Beeline", "B", "local://beeline"),
        TopCompany("Chocofamily", "E-commerce сервисы", "Choco", "CF", "local://choco"),
        TopCompany("Jusan Bank", "Финансы и IT", "Jusan", "JB", "local://jusan"),
        TopCompany("EPAM Kazakhstan", "Международное IT", "EPAM", "EP", "local://epam")
    )

    val regions = listOf(
        RegionOption("160", "Алматы (Казахстан)"),
        RegionOption("159", "Астана (Казахстан)"),
        RegionOption("205", "Шымкент (Казахстан)"),
        RegionOption("153", "Караганда (Казахстан)"),
        RegionOption("40", "Весь Казахстан"),
        RegionOption("1", "Москва (Россия)"),
        RegionOption("2", "Санкт-Петербург (Россия)"),
        RegionOption("4", "Новосибирск (Россия)"),
        RegionOption("3", "Екатеринбург (Россия)"),
        RegionOption("88", "Казань (Россия)"),
        RegionOption("113", "Вся Россия"),
        RegionOption("1002", "Минск (Беларусь)"),
        RegionOption("16", "Вся Беларусь"),
        RegionOption("97", "Ташкент (Узбекистан)"),
        RegionOption("2759", "Весь Узбекистан"),
        RegionOption("48", "Бишкек (Кыргызстан)")
    )

    val sortOptions = listOf(
        SortOption("publication_time", "Сначала новые"),
        SortOption("relevance", "По соответствию"),
        SortOption("salary_desc", "Зарплата: выше"),
        SortOption("salary_asc", "Зарплата: ниже")
    )

    val experienceLevels = listOf(
        "noExperience" to "Нет опыта",
        "between1And3" to "1–3 года",
        "between3And6" to "3–6 лет",
        "moreThan6" to "Более 6 лет"
    )

    fun getLearningPlan(query: String): LearningPlan {
        val key = query.trim().lowercase()
        if (key.isEmpty() || key.length < 2 || !key.any { it.isLetterOrDigit() }) {
            return LearningPlan(
                skills = listOf("Цифровая грамотность", "Деловая переписка", "Английский язык", "Тайм-менеджмент", "Работа с таблицами"),
                freeResources = listOf(
                    LearningResource("Stepik — Бесплатные курсы для старта карьеры", "Большой каталог на русском языке", "https://stepik.org/catalog"),
                    LearningResource("Открытое образование", "Бесплатные курсы от ведущих вузов", "https://openedu.ru/"),
                    LearningResource("Roadmap.sh — Карты профессий", "Пошаговые планы развития в IT и смежных сферах", "https://roadmap.sh/")
                ),
                paidResources = listOf(
                    LearningResource("Coursera — Профессиональные сертификаты", "Обучение от Google, Meta и университетов", "https://www.coursera.org/"),
                    LearningResource("Яндекс Практикум — Выбор профессии", "Курсы с наставниками и практикой", "https://practicum.yandex.ru/")
                )
            )
        }
        return when {
            key.contains("kaspi") || key.contains("каспи") || key.contains("halyk") || key.contains("халык") ||
                key.contains("kolesa") || key.contains("колеса") || key.contains("freedom") || key.contains("фридом") ||
                key.contains("beeline") || key.contains("билайн") || key.contains("choco") || key.contains("чоко") ||
                key.contains("jusan") || key.contains("жусан") || key.contains("epam") || key.contains("епам") -> LearningPlan(
                skills = listOf("Kotlin / Android", "Java / Spring Boot", "Python & SQL", "REST API и микросервисы", "Git и CI/CD", "Продуктовая аналитика"),
                freeResources = listOf(
                    LearningResource("Документация Kotlin — мобильная разработка", "Официальный учебник и практика", "https://kotlinlang.org/docs/home.html"),
                    LearningResource("SQLBolt — Интерактивный тренажёр SQL", "Базы данных и запросы для финтеха и IT", "https://sqlbolt.com/"),
                    LearningResource("Roadmap.sh — Карты IT-профессий", "Планы развития для работы в крупных IT-компаниях", "https://roadmap.sh/")
                ),
                paidResources = listOf(
                    LearningResource("Яндекс Практикум — IT-профессии", "Подготовка к собеседованиям и реальные проекты", "https://practicum.yandex.ru/"),
                    LearningResource("Coursera — Профессиональные сертификаты", "Курсы от Google, Meta и ведущих университетов", "https://www.coursera.org/")
                )
            )
            key.contains("sql") || key.contains("аналит") -> LearningPlan(
                skills = listOf("SELECT, JOIN, GROUP BY", "Оконные функции", "PostgreSQL / MySQL", "Power BI / Tableau", "Python + Pandas"),
                freeResources = listOf(
                    LearningResource("SQLBolt — Интерактивный тренажёр", "Практика запросов прямо в браузере", "https://sqlbolt.com/"),
                    LearningResource("Stepik: Интерактивный тренажёр по SQL", "Бесплатный курс на русском языке", "https://stepik.org/course/63054"),
                    LearningResource("Roadmap.sh: Data Analyst", "Пошаговая карта навыков", "https://roadmap.sh/data-analyst")
                ),
                paidResources = listOf(
                    LearningResource("Яндекс Практикум — Аналитик данных", "С проверкой проектов и наставником", "https://practicum.yandex.ru/data-analyst/"),
                    LearningResource("Coursera: Google Data Analytics", "Международный сертификат (подписка)", "https://www.coursera.org/professional-certificates/google-data-analytics"),
                    LearningResource("Udemy: The Complete SQL Bootcamp", "Видеокурс с практическими задачами", "https://www.udemy.com/topic/sql/")
                )
            )
            key.contains("kotlin") || key.contains("android") -> LearningPlan(
                skills = listOf("Kotlin Core", "Coroutines & Flow", "Jetpack Compose", "Retrofit / Ktor", "Clean Architecture", "Git"),
                freeResources = listOf(
                    LearningResource("Android Basics with Compose (Google)", "Официальный бесплатный курс от Google", "https://developer.android.com/courses/android-basics-compose/course"),
                    LearningResource("Документация Kotlin", "Официальный учебник и песочница", "https://kotlinlang.org/docs/home.html"),
                    LearningResource("Roadmap.sh: Android Developer", "Карта развития мобильного разработчика", "https://roadmap.sh/android")
                ),
                paidResources = listOf(
                    LearningResource("Яндекс Практикум — Android-разработчик", "Портфолио и код-ревью от сеньоров", "https://practicum.yandex.ru/android-developer/"),
                    LearningResource("OTUS — Android Developer", "Углублённый курс для Middle+", "https://otus.ru/lessons/android-developer/"),
                    LearningResource("Udemy: Android & Kotlin Masterclass", "Практические проекты по подписке", "https://www.udemy.com/topic/kotlin/")
                )
            )
            key.contains("py") -> LearningPlan(
                skills = listOf("Python 3", "FastAPI / Django", "PostgreSQL & SQL", "Docker", "Pytest", "Git"),
                freeResources = listOf(
                    LearningResource("Официальный туториал Python", "База языка от создателей", "https://docs.python.org/3/tutorial/"),
                    LearningResource("FastAPI User Guide", "Руководство по современному бэкенду", "https://fastapi.tiangolo.com/tutorial/"),
                    LearningResource("Roadmap.sh: Python Developer", "Пошаговый план изучения", "https://roadmap.sh/python")
                ),
                paidResources = listOf(
                    LearningResource("Hexlet — Python-разработчик", "Много практики и автотестов", "https://ru.hexlet.io/programs/python"),
                    LearningResource("Яндекс Практикум — Python", "Реальные проекты с проверкой", "https://practicum.yandex.ru/backend-developer/"),
                    LearningResource("Coursera: Python for Everybody", "Курс от University of Michigan", "https://www.coursera.org/specializations/python")
                )
            )
            key.contains("react") || key.contains("front") -> LearningPlan(
                skills = listOf("TypeScript", "React Hooks", "Next.js", "Redux / Zustand", "Tailwind CSS", "REST API"),
                freeResources = listOf(
                    LearningResource("React.dev — Официальный курс", "Современный интерактивный учебник", "https://react.dev/learn"),
                    LearningResource("Learn JavaScript (learn.javascript.ru)", "Учебник по JS на русском", "https://learn.javascript.ru/"),
                    LearningResource("Roadmap.sh: React Developer", "Карта навыков фронтенда", "https://roadmap.sh/react")
                ),
                paidResources = listOf(
                    LearningResource("Hexlet — Фронтенд-разработчик", "Сильная база JS + React", "https://ru.hexlet.io/programs/frontend"),
                    LearningResource("Udemy: React — The Complete Guide", "Подробный практический курс", "https://www.udemy.com/topic/react/")
                )
            )
            key.contains("кассир") || key.contains("продавец") || key.contains("охран") || key.contains("водител") || key.contains("менеджер") || key.contains("бухгалтер") -> LearningPlan(
                skills = listOf("Стандарты профессии ($query)", "Работа с клиентами и сервисом", "Профильные программы (1С / POS / CRM)", "Трудовой регламент и отчётность", "Деловое общение"),
                freeResources = listOf(
                    LearningResource("Stepik — Курсы по профессии «$query»", "Бесплатные курсы, 1С и деловые навыки", "https://stepik.org/catalog/search?q=${java.net.URLEncoder.encode(query, "UTF-8")}"),
                    LearningResource("Открытое образование", "Бесплатные курсы от вузов по экономике, праву и сервису", "https://openedu.ru/"),
                    LearningResource("YouTube — Обучение по запросу «$query»", "Практические видеоуроки и разборы", "https://www.youtube.com/results?search_query=${java.net.URLEncoder.encode(query + " обучение", "UTF-8")}")
                ),
                paidResources = listOf(
                    LearningResource("Coursera — Профессиональные программы", "Сертификаты по менеджменту, финансам и сервису", "https://www.coursera.org/search?query=${java.net.URLEncoder.encode(query, "UTF-8")}"),
                    LearningResource("Udemy — Профильные курсы", "Практические видеокурсы по профессии", "https://www.udemy.com/courses/search/?q=${java.net.URLEncoder.encode(query, "UTF-8")}")
                )
            )
            else -> LearningPlan(
                skills = listOf("Основы: $query", "Профильные инструменты", "Практические кейсы", "Подготовка к собеседованию"),
                freeResources = listOf(
                    LearningResource("Stepik — Бесплатные курсы ($query)", "Подборка курсов и тренажёров", "https://stepik.org/catalog/search?q=${java.net.URLEncoder.encode(query, "UTF-8")}"),
                    LearningResource("YouTube — Уроки по «$query»", "Бесплатные видеогайды и разборы", "https://www.youtube.com/results?search_query=${java.net.URLEncoder.encode(query + " курс обучение", "UTF-8")}")
                ),
                paidResources = listOf(
                    LearningResource("Coursera — Курсы по «$query»", "Обучение от ведущих компаний и вузов", "https://www.coursera.org/search?query=${java.net.URLEncoder.encode(query, "UTF-8")}"),
                    LearningResource("Udemy — Практические курсы ($query)", "Видеокурсы с заданиями", "https://www.udemy.com/courses/search/?q=${java.net.URLEncoder.encode(query, "UTF-8")}")
                )
            )
        }
    }
}
