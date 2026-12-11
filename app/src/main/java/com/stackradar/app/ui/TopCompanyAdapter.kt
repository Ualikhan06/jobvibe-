package com.stackradar.app.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.stackradar.app.data.TopCompany
import com.stackradar.app.databinding.ItemTopCompanyBinding

class TopCompanyAdapter(
    private val companies: List<TopCompany>,
    private val onCompanyClick: (TopCompany) -> Unit
) : RecyclerView.Adapter<TopCompanyAdapter.CompanyViewHolder>() {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CompanyViewHolder {
        val binding = ItemTopCompanyBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CompanyViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CompanyViewHolder, position: Int) {
        holder.bind(companies[position])
    }

    override fun getItemCount(): Int = companies.size

    inner class CompanyViewHolder(
        private val binding: ItemTopCompanyBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(company: TopCompany) {
            binding.tvCompanyName.text = company.name
            binding.tvCompanySubtitle.text = company.subtitle
            CompanyLogoLoader.bindAvatar(
                imageView = binding.ivTopCompanyLogo,
                initialsView = binding.tvCompanyInitials,
                companyName = company.name,
                logoUrl = company.logoUrl
            )
            binding.root.setOnClickListener { onCompanyClick(company) }
        }
    }
}
