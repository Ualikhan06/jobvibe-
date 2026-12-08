package com.stackradar.app.data

import android.text.Html
import android.util.Xml
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URLEncoder

class HhRssRepository {

    private val client = OkHttpClient.Builder().build()

    private val desktopUserAgent =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    suspend fun fetchVacanciesPage(
        query: String,
        region: RegionOption,
        experienceId: String?,
        orderBy: String = "publication_time",
        page: Int = 0
    ): VacancySearchResponse = withContext(Dispatchers.IO) {
        if (region.isGlobal) {
            return@withContext fetchGlobalJobs(query, region)
        }

        val encodedText = URLEncoder.encode(query, "UTF-8")
        val areaPart = if (!region.id.isNullOrBlank()) "&area=${region.id}" else ""
        val expPart = if (!experienceId.isNullOrBlank()) "&experience=$experienceId" else ""
        val orderPart = "&order_by=$orderBy"
        val pagePart = "&page=$page&items_on_page=50"

        val webUrl = "https://hh.kz/search/vacancy?text=$encodedText$areaPart$expPart$orderPart$pagePart"
        val webReq = Request.Builder()
            .url(webUrl)
            .header("User-Agent", desktopUserAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.8")
            .build()

        val webResult = runCatching {
            client.newCall(webReq).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val html = response.body?.string().orEmpty()
                parseHhInitialState(html, page)
            }
        }.getOrNull()

        if (webResult != null && (webResult.items.isNotEmpty() || webResult.found > 0)) {
            return@withContext webResult
        }

        val rssItems = fetchVacanciesFromRss(query, region.id, experienceId)
        VacancySearchResponse(
            found = rssItems.size,
            pages = 1,
            page = 0,
            items = rssItems
        )
    }

    private fun fetchGlobalJobs(
        query: String,
        region: RegionOption
    ): VacancySearchResponse {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://remotive.com/api/remote-jobs?search=$encoded&limit=50"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "JobVibeAndroid/1.5")
            .build()

        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Global API HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            val root = JsonParser.parseString(body).asJsonObject
            val jobs = root.getAsJsonArray("jobs") ?: return@use VacancySearchResponse()

            val mapped = jobs.mapNotNull { el ->
                val obj = el.asJsonObject
                val id = obj.get("id")?.asString ?: return@mapNotNull null
                val title = obj.get("title")?.asString ?: return@mapNotNull null
                val company = obj.get("company_name")?.asString ?: ""
                val location = obj.get("candidate_required_location")?.asString ?: "Worldwide"
                val link = obj.get("url")?.asString ?: "https://remotive.com"
                val desc = obj.get("description")?.asString

                if (region.id == "global_us" && !location.contains("USA", true) && !location.contains("America", true) && !location.contains("Worldwide", true)) {
                    return@mapNotNull null
                }
                if (region.id == "global_eu" && !location.contains("Europe", true) && !location.contains("EU", true) && !location.contains("Worldwide", true)) {
                    return@mapNotNull null
                }

                VacancyItem(
                    id = "rem_$id",
                    name = title,
                    area = AreaInfo(name = location),
                    employer = EmployerInfo(name = company),
                    experience = ExperienceInfo(name = "Remote / Global"),
                    alternateUrl = link,
                    descriptionPreview = desc,
                    workFormat = "Онлайн (Удалённо)"
                )
            }

            VacancySearchResponse(
                found = mapped.size,
                pages = 1,
                page = 0,
                items = mapped
            )
        }
    }

    private fun extractInitialStateJson(html: String): JsonObject? {
        val idIdx = html.indexOf("HH-Lux-InitialState")
        if (idIdx == -1) return null
        val tagEnd = html.indexOf(">", idIdx)
        if (tagEnd == -1) return null
        val endTemplate = html.indexOf("</template>", tagEnd + 1)
        if (endTemplate == -1) return null
        val rawJson = html.substring(tagEnd + 1, endTemplate).trim()
        return runCatching { JsonParser.parseString(rawJson).asJsonObject }.getOrNull()
    }

    private fun parseHhInitialState(html: String, currentPage: Int): VacancySearchResponse? {
        val root = extractInitialStateJson(html) ?: return null
        val vacancySearch = root.getAsJsonObject("vacancySearchResult") ?: return null

        val totalFound = vacancySearch.get("totalResults")?.asInt ?: 0
        val pagingObj = vacancySearch.getAsJsonObject("paging")
        val lastPage = pagingObj?.getAsJsonObject("lastPage")?.get("page")?.asInt ?: 0
        val totalPages = (lastPage + 1).coerceAtLeast(1)

        val vacArray = vacancySearch.getAsJsonArray("vacancies") ?: return VacancySearchResponse(
            found = totalFound,
            pages = totalPages,
            page = currentPage,
            items = emptyList()
        )

        val items = vacArray.mapNotNull { el ->
            val obj = el.asJsonObject
            val id = obj.get("vacancyId")?.asString ?: return@mapNotNull null
            val name = obj.get("name")?.asString ?: return@mapNotNull null

            val areaName = obj.getAsJsonObject("area")?.get("name")?.asString ?: ""
            val companyName = obj.getAsJsonObject("company")?.get("name")?.asString
                ?: obj.getAsJsonObject("employer")?.get("name")?.asString
                ?: ""
            val expName = obj.getAsJsonObject("workExperience")?.get("name")?.asString ?: ""
            val expId = obj.getAsJsonObject("workExperience")?.get("id")?.asString ?: ""
            val compObj = obj.getAsJsonObject("compensation")
            val salary = parseCompensation(compObj)
            val link = obj.getAsJsonObject("links")?.get("desktop")?.asString ?: "https://hh.kz/vacancy/$id"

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
                employer = EmployerInfo(name = companyName),
                experience = ExperienceInfo(id = expId, name = expName),
                alternateUrl = link,
                descriptionPreview = preview,
                workFormat = workFormat
            )
        }

        return VacancySearchResponse(
            found = totalFound,
            pages = totalPages,
            page = currentPage,
            items = items
        )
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

    private fun parseCompensation(comp: JsonObject?): SalaryInfo? {
        if (comp == null || comp.get("noCompensation")?.asBoolean == true) return null
        val from = if (comp.has("from") && !comp.get("from").isJsonNull) comp.get("from").asInt else null
        val to = if (comp.has("to") && !comp.get("to").isJsonNull) comp.get("to").asInt else null
        val cur = if (comp.has("currencyCode") && !comp.get("currencyCode").isJsonNull) comp.get("currencyCode").asString else null
        if (from == null && to == null) return null
        return SalaryInfo(from = from, to = to, currency = cur)
    }

    suspend fun fetchVacancyDetailFromWeb(
        vacancyId: String,
        fallbackItem: VacancyItem?
    ): VacancyDetailResponse = withContext(Dispatchers.IO) {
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
            val compName = vacView.getAsJsonObject("company")?.get("name")?.asString
            if (!compName.isNullOrBlank()) {
                parsedCompany = EmployerInfo(name = compName)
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
        val prepped = rawHtml
            .replace(Regex("(?i)<li[^>]*>"), "\n• ")
            .replace(Regex("(?i)</(p|div|li|h1|h2|h3|h4|ul|ol)>"), "\n")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
        val decoded = Html.fromHtml(prepped, Html.FROM_HTML_MODE_COMPACT).toString()
        return decoded
            .lines()
            .map { it.trim() }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    suspend fun fetchVacanciesFromRss(
        query: String,
        areaId: String?,
        experienceId: String?
    ): List<VacancyItem> = withContext(Dispatchers.IO) {
        val encodedText = URLEncoder.encode(query, "UTF-8")
        val areaPart = if (!areaId.isNullOrBlank()) "&area=$areaId" else ""
        val expPart = if (!experienceId.isNullOrBlank()) "&experience=$experienceId" else ""
        val url = "https://hh.kz/search/vacancy/rss?text=$encodedText$areaPart$expPart"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", desktopUserAgent)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("RSS HTTP ${response.code}")
            }
            val xml = response.body?.string().orEmpty()
            parseRss(xml, experienceId)
        }
    }

    private fun parseRss(xml: String, experienceId: String?): List<VacancyItem> {
        if (xml.isBlank()) return emptyList()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        val items = mutableListOf<VacancyItem>()
        var insideItem = false
        var title = ""
        var link = ""
        var desc = ""
        var pubDate = ""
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
                        }
                        "title" -> if (insideItem) title = parser.nextText().trim()
                        "link" -> if (insideItem) link = parser.nextText().trim()
                        "description" -> if (insideItem) desc = parser.nextText().trim()
                        "pubdate" -> if (insideItem) pubDate = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name.equals("item", ignoreCase = true) && insideItem) {
                        insideItem = false
                        if (title.isNotBlank()) {
                            val cleanDesc = formatHtmlToCleanText(desc)
                            val employerMatch = Regex("Работодатель:\\s*([^\\n]+)").find(cleanDesc)?.groupValues?.getOrNull(1)?.trim()
                            val salaryMatch = Regex("Зарплата:\\s*([^\\n]+)").find(cleanDesc)?.groupValues?.getOrNull(1)?.trim()
                            val idFromLink = link.substringAfterLast("/").substringBefore("?").ifBlank { "rss_${index++}" }

                            val wf = when {
                                cleanDesc.contains("удален", true) || cleanDesc.contains("удалён", true) -> "Онлайн (Удалённо)"
                                cleanDesc.contains("гибрид", true) -> "Гибрид"
                                else -> "Офлайн (Офис)"
                            }

                            items.add(
                                VacancyItem(
                                    id = "${idFromLink}_$index",
                                    name = title,
                                    employer = EmployerInfo(name = employerMatch ?: ""),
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
}
