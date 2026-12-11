package com.stackradar.app.ui

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.stackradar.app.R
import com.stackradar.app.data.LearningResource
import com.stackradar.app.databinding.ItemLearningResourceBinding

class LearningAdapter(
    private val onOpenUrl: (String) -> Unit
) : RecyclerView.Adapter<LearningAdapter.LearningViewHolder>() {

    private var items: List<LearningResource> = emptyList()
    private var isPaidMode: Boolean = false

    fun submitList(list: List<LearningResource>, isPaid: Boolean) {
        items = list
        isPaidMode = isPaid
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LearningViewHolder {
        val binding = ItemLearningResourceBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return LearningViewHolder(binding)
    }

    override fun onBindViewHolder(holder: LearningViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class LearningViewHolder(
        private val binding: ItemLearningResourceBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(res: LearningResource) {
            val ctx = binding.root.context
            binding.tvCourseTitle.text = res.title
            binding.tvCourseSubtitle.text = res.subtitle

            if (isPaidMode) {
                binding.vCourseAccent.setBackgroundColor(ContextCompat.getColor(ctx, R.color.jv_primary))
            } else {
                binding.vCourseAccent.setBackgroundColor(Color.parseColor("#00B4D8"))
            }

            binding.root.setOnClickListener { onOpenUrl(res.url) }
        }
    }
}
