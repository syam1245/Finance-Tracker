package com.naseeb.salestracker.ui

import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.naseeb.salestracker.R
import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.databinding.ItemSalesEntryBinding

class SalesEntryAdapter(
    private val onEditClick: (SalesEntry) -> Unit,
    private val onDeleteClick: (SalesEntry) -> Unit,
    private val onDetailClick: (SalesEntry) -> Unit
) : ListAdapter<SalesEntry, SalesEntryAdapter.ViewHolder>(DiffCallback) {

    var financeOptions: List<String> = emptyList()

    private var colorWhite: Int? = null
    private var colorAlt: Int? = null
    private var colorPrimaryDark: Int? = null
    private var colorMuted: Int? = null
    private var colWidthPx: Int? = null

    class ViewHolder(val binding: ItemSalesEntryBinding) : RecyclerView.ViewHolder(binding.root)

    fun submitEntries(entries: List<SalesEntry>) {
        submitList(entries)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSalesEntryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        val holder = ViewHolder(binding)

        binding.btnEdit.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < itemCount) {
                onEditClick(getItem(pos))
            }
        }

        binding.btnDelete.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < itemCount) {
                onDeleteClick(getItem(pos))
            }
        }

        binding.tvShop.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < itemCount) {
                onDetailClick(getItem(pos))
            }
        }

        return holder
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val entry = getItem(position)
        val binding = holder.binding
        val context = holder.itemView.context

        val white = colorWhite ?: ContextCompat.getColor(context, R.color.white).also { colorWhite = it }
        val alt = colorAlt ?: ContextCompat.getColor(context, R.color.table_row_alt).also { colorAlt = it }
        val primaryDark = colorPrimaryDark ?: ContextCompat.getColor(context, R.color.primary_dark).also { colorPrimaryDark = it }
        val muted = colorMuted ?: ContextCompat.getColor(context, R.color.text_muted).also { colorMuted = it }
        binding.rowLayout.setBackgroundColor(if (position % 2 == 0) white else alt)

        binding.tvDate.text = DateFormats.formatForDisplay(entry.date)
        binding.tvShop.text = entry.shop

        val cdCount = entry.getCategoryCount(SaleItem.CATEGORY_CD)
        val mobileCount = entry.getCategoryCount(SaleItem.CATEGORY_MOBILE)
        val knownValue = entry.hasKnownSalesValue

        binding.tvCd.text = cdCount.toString()
        binding.tvCdCost.text = if (knownValue) "₹${IndianCurrencyFormatter.format(entry.getCategoryCost(SaleItem.CATEGORY_CD))}" else "—"
        binding.tvMobile.text = mobileCount.toString()
        binding.tvMobileCost.text = if (knownValue) "₹${IndianCurrencyFormatter.format(entry.getCategoryCost(SaleItem.CATEGORY_MOBILE))}" else "—"
        binding.tvTotalCount.text = entry.totalCount.toString()
        binding.tvTotalAmount.text = if (knownValue) "₹${IndianCurrencyFormatter.format(entry.totalSalesValue)}" else "—"
        binding.tvTotalAmount.setTextColor(if (knownValue) primaryDark else muted)
        binding.tvReadyCash.text = entry.readyCashCount.toString()
        binding.tvTotalFinance.text = entry.totalFinance.toString()

        val currentChildCount = binding.llRowFinanceColumns.childCount
        val requiredCount = financeOptions.size
        val colWidth = colWidthPx ?: (70 * context.resources.displayMetrics.density).toInt().also { colWidthPx = it }

        if (currentChildCount < requiredCount) {
            for (i in currentChildCount until requiredCount) {
                val tv = TextView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(colWidth, LinearLayout.LayoutParams.WRAP_CONTENT)
                    gravity = Gravity.CENTER
                    setTextColor(ContextCompat.getColor(context, R.color.text_main))
                    textSize = 13f
                }
                binding.llRowFinanceColumns.addView(tv)
            }
        } else if (currentChildCount > requiredCount) {
            binding.llRowFinanceColumns.removeViews(requiredCount, currentChildCount - requiredCount)
        }

        for (i in financeOptions.indices) {
            val tv = binding.llRowFinanceColumns.getChildAt(i) as TextView
            val opt = financeOptions[i]
            tv.text = entry.getFinanceValue(opt).toString()
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<SalesEntry>() {
        override fun areItemsTheSame(oldItem: SalesEntry, newItem: SalesEntry): Boolean = oldItem.id == newItem.id
        override fun areContentsTheSame(oldItem: SalesEntry, newItem: SalesEntry): Boolean = oldItem == newItem
    }
}
