package com.stackradar.app.ui

import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.TextUtils
import android.webkit.WebView
import android.webkit.WebViewClient

data class ResumeData(
    val fullName: String = "Алишер Садыков",
    val role: String = "Специалист",
    val city: String = "Алматы",
    val age: String = "",
    val phone: String = "+7 700 000 00 00",
    val email: String = "email@example.com",
    val social: String = "@username",
    val desiredSalary: String = "",
    val summary: String = "",
    val company: String = "",
    val period: String = "2023 — н.в.",
    val position: String = "",
    val achievements: String = "",
    val education: String = "",
    val courses: String = "",
    val languages: String = "Русский (Свободно), Английский (B1)",
    val skills: String = "",
    val about: String = ""
)

object ResumePdfHelper {

    private fun esc(text: String): String = TextUtils.htmlEncode(text.trim())

    fun buildResumeHtml(data: ResumeData): String {
        val initials = data.fullName
            .split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifBlank { "JV" }

        val skillsHtml = data.skills
            .split(",", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("") { "<li>${esc(it)}</li>" }

        val langsHtml = data.languages
            .split(",", "\n")
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("") { "<div class='lang-item'>${esc(it)}</div>" }

        val achHtml = data.achievements
            .split("\n")
            .map { it.trim().removePrefix("•").removePrefix("-").trim() }
            .filter { it.isNotBlank() }
            .joinToString("") { "<li>${esc(it)}</li>" }

        val salaryBlock = if (data.desiredSalary.isNotBlank()) {
            "<div class='side-label'>Желаемая зарплата:</div><div class='side-val'>${esc(data.desiredSalary)}</div>"
        } else ""

        val agePart = if (data.age.isNotBlank()) " &nbsp;•&nbsp; Возраст: ${esc(data.age)}" else ""

        return """
        <!DOCTYPE html>
        <html lang="ru">
        <head>
        <meta charset="UTF-8">
        <meta name="viewport" content="width=device-width, initial-scale=1.0">
        <style>
          * { box-sizing: border-box; margin: 0; padding: 0; }
          body { font-family: 'Roboto', 'Arial', sans-serif; color: #1e293b; background: #fff; font-size: 11px; line-height: 1.45; }
          .page { display: flex; width: 100%; min-height: 100vh; }
          .sidebar { width: 34%; background: #0a4275; color: #ffffff; padding: 22px 16px; }
          .main { width: 66%; padding: 24px 22px; background: #ffffff; }
          .avatar { width: 78px; height: 78px; border-radius: 10px; background: rgba(255,255,255,0.16); border: 2px solid rgba(255,255,255,0.45); display: flex; align-items: center; justify-content: center; font-size: 26px; font-weight: 800; letter-spacing: 1px; margin: 0 auto 18px auto; }
          .side-title { font-size: 11px; font-weight: 800; letter-spacing: 0.8px; text-transform: uppercase; border-bottom: 1px solid rgba(255,255,255,0.28); padding-bottom: 4px; margin: 16px 0 8px 0; }
          .side-val { font-size: 10.5px; color: #e2e8f0; margin-bottom: 5px; word-break: break-word; }
          .side-label { font-size: 9.5px; color: #93c5fd; margin-top: 8px; }
          .lang-item { font-size: 10.5px; margin-bottom: 5px; color: #f1f5f9; }
          .side-list { padding-left: 14px; }
          .side-list li { margin-bottom: 4px; font-size: 10.5px; color: #f1f5f9; }
          .name { font-size: 19px; font-weight: 800; color: #0f172a; text-transform: uppercase; letter-spacing: 0.5px; }
          .role { font-size: 12px; font-weight: 700; color: #0a4275; text-transform: uppercase; margin-top: 3px; }
          .meta { font-size: 10.5px; color: #475569; margin: 6px 0 10px 0; }
          .summary { font-size: 10.8px; color: #334155; margin-bottom: 14px; }
          .sec-title { font-size: 11.5px; font-weight: 800; color: #0a4275; text-transform: uppercase; border-bottom: 1.5px solid #cbd5e1; padding-bottom: 4px; margin: 14px 0 10px 0; }
          .exp-row { display: flex; gap: 12px; margin-bottom: 10px; }
          .exp-date { width: 74px; font-size: 10px; color: #64748b; flex-shrink: 0; }
          .exp-body { flex: 1; }
          .exp-comp { font-size: 11.5px; font-weight: 700; color: #0f172a; }
          .exp-pos { font-size: 10.5px; font-style: italic; color: #334155; margin-bottom: 4px; }
          .exp-list { padding-left: 15px; }
          .exp-list li { margin-bottom: 3px; font-size: 10.5px; color: #334155; }
        </style>
        </head>
        <body>
          <div class="page">
            <aside class="sidebar">
              <div class="avatar">${esc(initials)}</div>
              <div class="side-title">Контакты</div>
              ${if (data.phone.isNotBlank()) "<div class='side-val'>☎ ${esc(data.phone)}</div>" else ""}
              ${if (data.email.isNotBlank()) "<div class='side-val'>✉ ${esc(data.email)}</div>" else ""}
              ${if (data.social.isNotBlank()) "<div class='side-val'>🔗 ${esc(data.social)}</div>" else ""}
              $salaryBlock

              ${if (langsHtml.isNotBlank()) "<div class='side-title'>Языки</div>$langsHtml" else ""}
              ${if (skillsHtml.isNotBlank()) "<div class='side-title'>Навыки</div><ul class='side-list'>$skillsHtml</ul>" else ""}
            </aside>
            <main class="main">
              <div class="name">${esc(data.fullName)}</div>
              <div class="role">${esc(data.role)}</div>
              <div class="meta">📍 ${esc(data.city)}$agePart</div>
              ${if (data.summary.isNotBlank()) "<div class='summary'>${esc(data.summary)}</div>" else ""}

              ${if (data.company.isNotBlank() || achHtml.isNotBlank()) """
              <div class="sec-title">Опыт работы</div>
              <div class="exp-row">
                <div class="exp-date">${esc(data.period)}</div>
                <div class="exp-body">
                  <div class="exp-comp">${esc(data.company.ifBlank { "Последнее место работы" })}</div>
                  <div class="exp-pos">${esc(data.position.ifBlank { data.role })}</div>
                  ${if (achHtml.isNotBlank()) "<ul class='exp-list'>$achHtml</ul>" else ""}
                </div>
              </div>
              """ else ""}

              ${if (data.education.isNotBlank()) """
              <div class="sec-title">Образование</div>
              <div class="summary">${esc(data.education)}</div>
              """ else ""}

              ${if (data.courses.isNotBlank()) """
              <div class="sec-title">Курсы</div>
              <div class="summary">${esc(data.courses)}</div>
              """ else ""}

              ${if (data.about.isNotBlank()) """
              <div class="sec-title">О себе</div>
              <div class="summary">${esc(data.about)}</div>
              """ else ""}
            </main>
          </div>
        </body>
        </html>
        """.trimIndent()
    }

    fun exportResumeToPdf(context: Context, data: ResumeData) {
        val webView = WebView(context)
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
                val jobName = "JobVibe_Resume_${data.fullName.replace(" ", "_")}"
                val adapter = webView.createPrintDocumentAdapter(jobName)
                printManager.print(
                    jobName,
                    adapter,
                    PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                        .build()
                )
            }
        }
        webView.loadDataWithBaseURL(null, buildResumeHtml(data), "text/html", "UTF-8", null)
    }
}
