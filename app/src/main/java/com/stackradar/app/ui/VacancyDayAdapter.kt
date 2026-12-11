package com.stackradar.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.stackradar.app.R
import com.stackradar.app.data.VacancyItem
import com.stackradar.app.databinding.ItemVacancyDayBinding

class VacancyDayAdapter(
    private val onOpenDetail: (VacancyItem) -> Unit
) : ListAdapter<VacancyItem, VacancyDayAdapter.DayViewHolder>(DiffCallback) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DayViewHolder {
        val binding = ItemVacancyDayBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return DayViewHolder(binding)
    }

    override fun onBindViewHolder(holder: DayViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class DayViewHolder(
        private val binding: ItemVacancyDayBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(item: VacancyItem) {
            val ctx = binding.root.context
            binding.tvDayTitle.text = item.name

            val salary = VacancyAdapter.formatSalaryText(item.salary)
            if (salary != null) {
                binding.tvDaySalary.text = salary
                binding.tvDaySalary.setTextColor(ContextCompat.getColor(ctx, R.color.jv_accent_green))
            } else {
                binding.tvDaySalary.text = "З/п не указана"
                binding.tvDaySalary.setTextColor(ContextCompat.getColor(ctx, R.color.jv_text_secondary))
            }

            binding.tvDayEmployer.text = listOfNotNull(
                item.employer?.name?.trim()?.takeIf { it.isNotBlank() && it != "Компания" },
                item.area?.name?.trim()?.takeIf { it.isNotBlank() }
            ).joinToString(" • ")

            binding.root.setOnClickListener { onOpenDetail(item) }
        }
    }

    companion object {
        private val DiffCallback = object : DiffUtil.ItemCallback<VacancyItem>() {
            override fun areItemsTheSame(oldItem: VacancyItem, newItem: VacancyItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: VacancyItem, newItem: VacancyItem): Boolean =
                oldItem == newItem
        }
    }
}
