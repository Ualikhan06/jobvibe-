package com.stackradar.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.google.gson.JsonParser
import com.stackradar.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object CompanyLogoLoader {

    private const val SUPABASE_URL = "https://tidgmaxrmkkdhxzkljno.supabase.co"
    private const val SUPABASE_KEY = "sb_publishable_muZgzlRBFgGcvSRKUOBVQw_4GxoOewv"

    private val cache = LruCache<String, Bitmap>(120)
    private val failedKeys = ConcurrentHashMap.newKeySet<String>()
    private val supabaseLogos = ConcurrentHashMap<String, String>()
    @Volatile
    private var supabaseLoaded = false

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val palette = listOf(
        Color.parseColor("#EBF1FF") to Color.parseColor("#1D5BF2"),
        Color.parseColor("#E7F7F0") to Color.parseColor("#0D9F6E"),
        Color.parseColor("#FEF3C7") to Color.parseColor("#B45309"),
        Color.parseColor("#F3E8FF") to Color.parseColor("#7E22CE"),
        Color.parseColor("#E0F2FE") to Color.parseColor("#0369A1"),
        Color.parseColor("#FCE7F3") to Color.parseColor("#BE185D"),
        Color.parseColor("#FFE4E6") to Color.parseColor("#BE123C"),
        Color.parseColor("#ECFCCB") to Color.parseColor("#3F6212")
    )

    private val knownDomains = mapOf(
        "kaspi" to "kaspi.kz",
        "kolesa" to "kolesa.kz",
        "krisha" to "krisha.kz",
        "halyk" to "halykbank.kz",
        "freedom" to "ffin.kz",
        "beeline" to "beeline.kz",
        "choco" to "choco.kz",
        "jusan" to "jusan.kz",
        "epam" to "epam.com",
        "air astana" to "airastana.com",
        "kazakhtelecom" to "telecom.kz",
        "казахтелеком" to "telecom.kz",
        "bi group" to "bi.group",
        "magnum" to "magnum.kz",
        "kcell" to "kcell.kz",
        "tele2" to "tele2.kz",
        "forte" to "forte.kz",
        "bereke" to "berekebank.kz",
        "yandex" to "yandex.kz",
        "яндекс" to "yandex.kz",
        "ozon" to "ozon.ru",
        "wildberries" to "wildberries.ru",
        "sber" to "sberbank.ru",
        "сбер" to "sberbank.ru",
        "tinkoff" to "tbank.ru",
        "тинькофф" to "tbank.ru",
        "vk" to "vk.com",
        "indrive" to "indrive.com",
        "1fit" to "1fit.app",
        "aviata" to "aviata.kz",
        "arbuz" to "arbuz.kz",
        "technodom" to "technodom.kz",
        "sulpak" to "sulpak.kz",
        "mechta" to "mechta.kz",
        "olx" to "olx.kz",
        "2gis" to "2gis.kz"
    )

    fun bindAvatar(
        imageView: ImageView,
        initialsView: TextView,
        companyName: String?,
        logoUrl: String?,
        cornerRadiusPx: Float = 24f
    ) {
        val cleanName = companyName?.trim().orEmpty()
        val initials = buildInitials(cleanName)
        val (bgColor, fgColor) = palette[abs(cleanName.lowercase().hashCode()) % palette.size]

        initialsView.text = initials
        initialsView.setTextColor(fgColor)
        initialsView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(bgColor)
        }

        val localRes = resolveLocalDrawable(cleanName, logoUrl)
        if (localRes != null) {
            imageView.setImageResource(localRes)
            imageView.visibility = View.VISIBLE
            initialsView.visibility = View.GONE
        } else {
            initialsView.visibility = View.VISIBLE
            imageView.visibility = View.GONE
            imageView.setImageDrawable(null)
        }

        val cacheKey = "${cleanName.lowercase()}|${logoUrl.orEmpty()}"
        if (cleanName.isBlank() && logoUrl.isNullOrBlank()) {
            imageView.tag = null
            return
        }

        imageView.tag = cacheKey
        cache.get(cacheKey)?.let { cached ->
            imageView.setImageBitmap(cached)
            imageView.visibility = View.VISIBLE
            initialsView.visibility = View.GONE
            return
        }
        if (failedKeys.contains(cacheKey)) return

        CoroutineScope(Dispatchers.IO).launch {
            ensureSupabaseLogosLoaded()

            val candidates = buildLogoCandidates(cleanName, logoUrl)
            var loadedBmp: Bitmap? = null
            for (candidateUrl in candidates) {
                val bmp = downloadBitmap(candidateUrl)
                if (bmp != null && bmp.width >= 16 && bmp.height >= 16) {
                    loadedBmp = bmp
                    break
                }
            }

            if (loadedBmp != null) {
                cache.put(cacheKey, loadedBmp)
                withContext(Dispatchers.Main) {
                    if (imageView.tag == cacheKey) {
                        imageView.setImageBitmap(loadedBmp)
                        imageView.visibility = View.VISIBLE
                        initialsView.visibility = View.GONE
                    }
                }
            } else {
                failedKeys.add(cacheKey)
            }
        }
    }

    private fun ensureSupabaseLogosLoaded() {
        if (supabaseLoaded) return
        synchronized(this) {
            if (supabaseLoaded) return
            runCatching {
                val req = Request.Builder()
                    .url("$SUPABASE_URL/rest/v1/company_logos?select=company_name,logo_url")
                    .header("apikey", SUPABASE_KEY)
                    .header("Authorization", "Bearer $SUPABASE_KEY")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body?.string().orEmpty()
                        val arr = JsonParser.parseString(body).asJsonArray
                        arr.forEach { el ->
                            val obj = el.asJsonObject
                            val name = obj.get("company_name")?.asString?.trim()?.lowercase()
                            val url = obj.get("logo_url")?.asString?.trim()
                            if (!name.isNullOrBlank() && !url.isNullOrBlank()) {
                                supabaseLogos[name] = url
                            }
                        }
                    }
                }
            }
            supabaseLoaded = true
        }
    }

    private fun buildLogoCandidates(companyName: String, logoUrl: String?): List<String> {
        val urls = LinkedHashSet<String>()
        val lower = companyName.lowercase()

        // 1. Из таблицы Supabase company_logos (если пользователь добавил логотип в БД)
        supabaseLogos.entries.firstOrNull { (k, _) ->
            lower == k || lower.contains(k) || k.contains(lower)
        }?.value?.let { urls.add(it) }

        // 2. Прямой URL от hh.kz / Remotive
        if (!logoUrl.isNullOrBlank() && logoUrl.startsWith("http") && !logoUrl.contains("s2/favicons")) {
            urls.add(logoUrl)
        }

        // 3. Поиск домена компании и загрузка реального логотипа через Clearbit / DuckDuckGo / Favicons
        val domain = resolveDomain(lower)
        if (domain != null) {
            urls.add("https://logo.clearbit.com/$domain?size=128")
            urls.add("https://icons.duckduckgo.com/ip3/$domain.ico")
            urls.add("https://www.google.com/s2/favicons?domain=$domain&sz=128")
        }

        return urls.toList()
    }

    private fun resolveDomain(lowerName: String): String? {
        if (lowerName.isBlank() || lowerName == "компания" || lowerName == "работодатель hh") return null
        knownDomains.entries.firstOrNull { (key, _) -> lowerName.contains(key) }?.let { return it.value }

        // Только если в самом названии компании уже указан домен (например, "Example.kz")
        val domainMatch = Regex("\\b([a-z0-9-]+\\.(?:kz|ru|com|io|org|net|ai|app|dev))\\b").find(lowerName)
        return domainMatch?.groupValues?.getOrNull(1)
    }

    private fun downloadBitmap(url: String): Bitmap? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("svg") || contentType.contains("html")) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        }.getOrNull()
    }

    private fun resolveLocalDrawable(companyName: String, logoUrl: String?): Int? {
        when (logoUrl?.lowercase()?.trim()) {
            "local://kaspi" -> return R.drawable.logo_kaspi
            "local://kolesa" -> return R.drawable.logo_kolesa
            "local://halyk" -> return R.drawable.logo_halyk
            "local://freedom" -> return R.drawable.logo_freedom
            "local://beeline" -> return R.drawable.logo_beeline
            "local://choco" -> return R.drawable.logo_choco
            "local://jusan" -> return R.drawable.logo_jusan
            "local://epam" -> return R.drawable.logo_epam
        }

        val lowerName = companyName.lowercase()
        val isGenericFavicon = logoUrl.isNullOrBlank() || logoUrl.contains("google.com/s2/favicons")
        if (!isGenericFavicon && logoUrl?.startsWith("http") == true) return null

        return when {
            lowerName.contains("kaspi") || lowerName.contains("каспи") -> R.drawable.logo_kaspi
            lowerName.contains("kolesa") || lowerName.contains("колеса") || lowerName.contains("krisha") -> R.drawable.logo_kolesa
            lowerName.contains("halyk") || lowerName.contains("халык") -> R.drawable.logo_halyk
            lowerName.contains("freedom") || lowerName.contains("фридом") || lowerName.contains("ffin") -> R.drawable.logo_freedom
            lowerName.contains("beeline") || lowerName.contains("билайн") -> R.drawable.logo_beeline
            lowerName.contains("choco") || lowerName.contains("чоко") -> R.drawable.logo_choco
            lowerName.contains("jusan") || lowerName.contains("жусан") -> R.drawable.logo_jusan
            lowerName.contains("epam") || lowerName.contains("епам") -> R.drawable.logo_epam
            else -> null
        }
    }

    private fun buildInitials(name: String): String {
        if (name.isBlank()) return "К"
        val words = name.replace(Regex("[^\\p{L}\\p{Nd}\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        return when {
            words.size >= 2 -> "${words[0].first().uppercaseChar()}${words[1].first().uppercaseChar()}"
            words.size == 1 -> words[0].take(2).uppercase()
            else -> "К"
        }
    }
}
