package com.band10.cutter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.band10.cutter.databinding.ItemSlicePreviewBinding
import java.util.Locale

class SlicePreviewAdapter(
    private val onItemClick: (Int, ProcessedSlice) -> Unit,
) : RecyclerView.Adapter<SlicePreviewAdapter.ViewHolder>() {

    private var items: List<ProcessedSlice> = emptyList()

    fun submitList(newItems: List<ProcessedSlice>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSlicePreviewBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.bind(position, item, onItemClick)
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(
        private val binding: ItemSlicePreviewBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(
            position: Int,
            item: ProcessedSlice,
            onItemClick: (Int, ProcessedSlice) -> Unit,
        ) {
            binding.imgThumb.setImageBitmap(item.bitmap)
            val kb = (item.jpegBytes.size + 1023) / 1024
            binding.txtPageLabel.text = String.format(
                Locale.US,
                "第 %d 张 (%d/%d)",
                position + 1,
                item.pageIndex + 1,
                item.totalPages
            )
            binding.txtSizeInfo.text = String.format(
                Locale.US,
                "%d×%d · %d KB",
                item.width,
                item.height,
                kb
            )
            binding.root.setOnClickListener { onItemClick(position, item) }
        }
    }
}
