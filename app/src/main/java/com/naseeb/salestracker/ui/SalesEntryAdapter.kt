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

data class SalesTableRow(
    val entry: SalesEntry,
    val item: SaleItem?,
    val rowId: String
)

class SalesEntryAdapter(
    private val onEditClick: (SalesEntry, SaleItem?) -> Unit,
    private val onDeleteClick: (SalesEntry, SaleItem?) -> Unit,
    private val onDetailClick: (SalesEntry) -> Unit
) : ListAdapter<SalesTableRow, SalesEntryAdapter.ViewHolder>(DiffCallback) {

    var financeOptions: List<String> = emptyList()

    private var colorWhite: Int? = null
    private var colorAlt: Int? = null
    private var colorPrimaryDark: Int? = null
    private var colorAccentDark: Int? = null
    private var colorMuted: Int? = null
    private var colWidthPx: Int? = null

    class ViewHolder(val binding: ItemSalesEntryBinding) : RecyclerView.ViewHolder(binding.root)

    fun submitEntries(entries: List<SalesEntry>) {
        val rows = entries.flatMap { entry ->
            if (entry.items.isEmpty()) {
                listOf(SalesTableRow(entry = entry, item = null, rowId = entry.id))
            } else {
                entry.items.mapIndexed { index, saleItem ->
                    SalesTableRow(
                        entry = entry,
                        item = saleItem,
                        rowId = "${entry.id}:${saleItem.id}:$index"
                    )
                }
            }
        }
        submitList(rows)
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
                val row = getItem(pos)
                onEditClick(row.entry, row.item)
            }
        }

        binding.btnDelete.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < itemCount) {
                val row = getItem(pos)
                onDeleteClick(row.entry, row.item)
            }
        }

        binding.tvShop.setOnClickListener {
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < itemCount) {
                onDetailClick(getItem(pos).entry)
            }
        }

        return holder
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val row = getItem(position)
        val entry = row.entry
        val item = row.item
        val binding = holder.binding
        val context = holder.itemView.context

        // Alternating row background with cached color ints
        val white = colorWhite ?: ContextCompat.getColor(context, R.color.white).also { colorWhite = it }
        val alt = colorAlt ?: ContextCompat.getColor(context, R.color.table_row_alt).also { colorAlt = it }
        val primaryDark = colorPrimaryDark ?: ContextCompat.getColor(context, R.color.primary_dark).also { colorPrimaryDark = it }
        val accentDark = colorAccentDark ?: ContextCompat.getColor(context, R.color.accent_dark).also { colorAccentDark = it }
        val muted = colorMuted ?: ContextCompat.getColor(context, R.color.text_muted).also { colorMuted = it }
        binding.rowLayout.setBackgroundColor(if (position % 2 == 0) white else alt)

        binding.tvDate.text = DateFormats.formatForDisplay(entry.date)
        binding.tvShop.text = entry.shop

        if (item != null) {
            binding.tvCategory.text = item.category
            binding.tvModel.text = item.modelName
            binding.tvTotalCount.text = item.quantity.toString()
            binding.tvUnitCost.text = "₹${IndianCurrencyFormatter.format(item.unitSaleValue)}"

            val isFinance = item.paymentMethod == SaleItem.PAYMENT_FINANCE
            binding.tvPayment.text = if (isFinance) {
                item.financeProvider?.takeIf { it.isNotBlank() } ?: SaleItem.PAYMENT_FINANCE
            } else {
                SaleItem.PAYMENT_READY_CASH
            }
            binding.tvPayment.setTextColor(if (isFinance) accentDark else primaryDark)

            binding.tvCd.text = if (item.category.equals(SaleItem.CATEGORY_CD, ignoreCase = true)) item.quantity.toString() else "0"
            binding.tvMobile.text = if (item.category.equals(SaleItem.CATEGORY_MOBILE, ignoreCase = true)) item.quantity.toString() else "0"
            binding.tvReadyCash.text = if (!isFinance) item.quantity.toString() else "0"
            binding.tvTotalFinance.text = if (isFinance) item.quantity.toString() else "0"
        } else {
            binding.tvCategory.text = "Legacy"
            binding.tvModel.text = "Count-only"
            binding.tvTotalCount.text = entry.totalCount.toString()
            binding.tvUnitCost.text = "—"
            binding.tvPayment.text = if (entry.totalFinance > 0) "Finance (${entry.totalFinance})" else "—"
            binding.tvPayment.setTextColor(muted)
            binding.tvCd.text = entry.cd.toString()
            binding.tvMobile.text = entry.mobile.toString()
            binding.tvReadyCash.text = "0"
            binding.tvTotalFinance.text = entry.totalFinance.toString()
        }

        // Efficient view recycling for dynamic finance columns (Zero destructive layout thrashing)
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
            tv.text = if (item != null) {
                if (item.paymentMethod == SaleItem.PAYMENT_FINANCE &&
                    item.financeProvider.equals(opt, ignoreCase = true)
                ) item.quantity.toString() else "0"
            } else {
                entry.getFinanceValue(opt).toString()
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<SalesTableRow>() {
        override fun areItemsTheSame(oldItem: SalesTableRow, newItem: SalesTableRow): Boolean {
            return oldItem.rowId == newItem.rowId
        }

        override fun areContentsTheSame(oldItem: SalesTableRow, newItem: SalesTableRow): Boolean {
            return oldItem == newItem
        }
    }
}
