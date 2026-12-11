package com.stackradar.app.ui

import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.stackradar.app.R
import com.stackradar.app.data.SalaryInfo
import com.stackradar.app.data.VacancyItem
import com.stackradar.app.databinding.ItemVacancyBinding

class VacancyAdapter(
    private val onOpenDetail: (VacancyItem) -> Unit,
    @Suppress("UNUSED_PARAMETER") private val onQuickResume: (VacancyItem) -> Unit = {}
) : ListAdapter<VacancyItem, VacancyAdapter.VacancyViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VacancyViewHolder {
        val binding = ItemVacancyBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VacancyViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VacancyViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VacancyViewHolder(
        private val binding: ItemVacancyBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: VacancyItem) {
            val ctx = binding.root.context
            binding.tvVacancyTitle.text = item.name

            val salaryText = formatSalaryText(item.salary)
            if (salaryText != null) {
                binding.tvVacancySalary.text = salaryText
                binding.tvVacancySalary.setTextColor(ContextCompat.getColor(ctx, R.color.jv_text_primary))
            } else {
                binding.tvVacancySalary.text = "З/п не указана"
                binding.tvVacancySalary.setTextColor(ContextCompat.getColor(ctx, R.color.jv_text_secondary))
            }

            val rawExp = item.experience?.name?.takeIf { it.isNotBlank() }
            val expName = when {
                rawExp == null -> null
                rawExp.contains("Нет опыта", true) -> "Без опыта"
                rawExp.contains("1 года до 3", true) || rawExp.contains("1-3", true) -> "Опыт 1–3 года"
                rawExp.contains("3 до 6", true) || rawExp.contains("3-6", true) -> "Опыт 3–6 лет"
                rawExp.contains("Более 6", true) -> "Опыт более 6 лет"
                rawExp.startsWith("Опыт", true) -> rawExp
                else -> "Опыт: $rawExp"
            }
            if (expName != null) {
                binding.tvBadgeExperience.visibility = View.VISIBLE
                binding.tvBadgeExperience.text = expName
            } else {
                binding.tvBadgeExperience.visibility = View.GONE
            }

            val fmtName = item.workFormat?.takeIf { it.isNotBlank() }
            if (fmtName != null) {
                binding.tvBadgeFormat.visibility = View.VISIBLE
                binding.tvBadgeFormat.text = fmtName
                val isRemote = fmtName.contains("Онлайн", ignoreCase = true) || fmtName.contains("Гибрид", ignoreCase = true)
                binding.tvBadgeFormat.setBackgroundResource(if (isRemote) R.drawable.bg_badge_blue else R.drawable.bg_badge_gray)
                binding.tvBadgeFormat.setTextColor(
                    ContextCompat.getColor(ctx, if (isRemote) R.color.jv_primary else R.color.jv_text_primary)
                )
            } else {
                binding.tvBadgeFormat.visibility = View.GONE
            }

            val employerName = item.employer?.name?.replace("\uFFFC", "")?.trim()?.takeIf { it.isNotBlank() && it != "Компания" }
            if (employerName != null) {
                binding.tvEmployer.visibility = View.VISIBLE
                binding.ivVerified.visibility = View.VISIBLE
                binding.tvEmployer.text = employerName
            } else {
                binding.tvEmployer.visibility = View.GONE
                binding.ivVerified.visibility = View.GONE
            }

            binding.tvArea.text = item.area?.name?.takeIf { it.isNotBlank() } ?: "Регион не указан"

            binding.root.setOnClickListener { onOpenDetail(item) }
            binding.btnApplyVacancy.setOnClickListener {
                val url = item.alternateUrl
                if (url.startsWith("http")) {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } else {
                    onOpenDetail(item)
                }
            }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<VacancyItem>() {
            override fun areItemsTheSame(oldItem: VacancyItem, newItem: VacancyItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: VacancyItem, newItem: VacancyItem): Boolean =
                oldItem == newItem
        }

        fun formatSalaryText(salary: SalaryInfo?): String? {
            if (salary == null) return null
            val cur = when (salary.currency?.uppercase()) {
                "RUR", "RUB" -> "₽"
                "KZT" -> "₸"
                "BYN" -> "BYN"
                "UZS" -> "сум"
                "KGS" -> "сом"
                "USD" -> "$"
                "EUR" -> "€"
                else -> salary.currency ?: ""
            }
            fun fmt(n: Int): String = "%,d".format(n).replace(',', ' ')
            return when {
                salary.from != null && salary.to != null -> "${fmt(salary.from)} – ${fmt(salary.to)} $cur"
                salary.from != null -> "от ${fmt(salary.from)} $cur"
                salary.to != null -> "до ${fmt(salary.to)} $cur"
                else -> null
            }
        }
    }
}
