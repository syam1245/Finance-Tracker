package com.naseeb.salestracker.ui

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.text.InputFilter
import android.text.InputType
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.button.MaterialButton
import com.naseeb.salestracker.R
import com.naseeb.salestracker.data.csv.CsvCodec
import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.databinding.FragmentSettingsBinding
import com.naseeb.salestracker.databinding.ItemSettingsRowBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@AndroidEntryPoint
class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SalesViewModel by activityViewModels()
    private var isRecycleBinExpanded = false
    private var isUpdatingToggleFromState = false

    private val importCsvLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            val context = context?.applicationContext ?: return@registerForActivityResult
            val state = viewModel.uiState.value
            val knownShops = (state.shopList + viewModel.uiState.value.allEntries.map { it.shop })
                .filter { it.isNotBlank() }
                .distinct()
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val decoded = context.contentResolver.openInputStream(it)?.bufferedReader()?.use { reader ->
                        CsvCodec.decode(reader, knownShops, state.financeOptions)
                    }
                    if (decoded != null) {
                        viewModel.importCsvResult(decoded)
                    } else {
                        viewModel.reportCsvImportReadError()
                    }
                } catch (_: Exception) {
                    viewModel.reportCsvImportReadError()
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupButtons()
        observeUiState()
    }

    private fun setupButtons() {
        binding.llShowCalculatedSummaryRow.setOnClickListener {
            binding.switchShowCalculatedSummary.toggle()
        }

        binding.switchShowCalculatedSummary.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingToggleFromState) {
                viewModel.setShowCalculatedSummary(isChecked)
            }
        }

        binding.btnAddShop.setOnClickListener {
            showAddShopDialog()
        }

        binding.btnAddFinanceOption.setOnClickListener {
            showAddFinanceOptionDialog()
        }

        binding.btnExportCsv.setOnClickListener {
            viewModel.exportAllCsv()
        }

        binding.btnImportCsv.setOnClickListener {
            importCsvLauncher.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
        }

        binding.btnWipeData.setOnClickListener {
            confirmWipe()
        }
        binding.llRecycleBinHeader.setOnClickListener {
            isRecycleBinExpanded = !isRecycleBinExpanded
            updateRecycleBinVisibility()
        }
        binding.btnEmptyRecycleBin.setOnClickListener { confirmEmptyRecycleBin() }

        binding.btnResetDefaults.setOnClickListener {
            confirmResetDefaults()
        }

        binding.btnFooterEntry.setOnClickListener {
            viewModel.selectTab(0)
        }

        binding.btnFooterData.setOnClickListener {
            viewModel.selectTab(1)
        }
    }

    private fun showAddShopDialog() {
        val context = requireContext()
        val til = TextInputLayout(context).apply {
            hint = getString(R.string.hint_shop_name)
        }
        val et = TextInputEditText(til.context).apply {
            configureNameInput(this)
        }
        til.addView(et)

        val container = FrameLayout(context).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 4)
            addView(til)
        }

        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_add_shop_title)
            .setView(container)
            .setPositiveButton(R.string.action_add) { _, _ ->
                val name = et.text?.toString()?.trim().orEmpty()
                if (name.isNotBlank()) {
                    viewModel.addShop(name)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showEditShopDialog(currentName: String) {
        val context = requireContext()
        val til = TextInputLayout(context).apply {
            hint = getString(R.string.hint_shop_name)
        }
        val et = TextInputEditText(til.context).apply {
            setText(currentName)
            setSelection(currentName.length)
            configureNameInput(this)
        }
        til.addView(et)

        val container = FrameLayout(context).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 4)
            addView(til)
        }

        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_edit_shop_title)
            .setView(container)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val newName = et.text?.toString()?.trim().orEmpty()
                if (newName.isNotBlank() && newName != currentName) {
                    viewModel.renameShop(currentName, newName)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmDeleteShop(shopName: String) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_delete_title)
            .setMessage(getString(R.string.dialog_delete_shop_message, shopName))
            .setPositiveButton(R.string.action_delete) { _, _ ->
                viewModel.removeShop(shopName)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showAddFinanceOptionDialog() {
        val context = requireContext()
        val til = TextInputLayout(context).apply {
            hint = getString(R.string.hint_finance_name)
        }
        val et = TextInputEditText(til.context).apply {
            configureNameInput(this)
        }
        til.addView(et)

        val container = FrameLayout(context).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 4)
            addView(til)
        }

        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_add_finance_title)
            .setView(container)
            .setPositiveButton(R.string.action_add) { _, _ ->
                val name = et.text?.toString()?.trim().orEmpty()
                if (name.isNotBlank()) {
                    viewModel.addFinanceOption(name)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showEditFinanceOptionDialog(currentName: String) {
        val context = requireContext()
        val til = TextInputLayout(context).apply {
            hint = getString(R.string.hint_finance_name)
        }
        val et = TextInputEditText(til.context).apply {
            setText(currentName)
            setSelection(currentName.length)
            configureNameInput(this)
        }
        til.addView(et)

        val container = FrameLayout(context).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 4)
            addView(til)
        }

        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_edit_finance_title)
            .setView(container)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val newName = et.text?.toString()?.trim().orEmpty()
                if (newName.isNotBlank() && newName != currentName) {
                    viewModel.renameFinanceOption(currentName, newName)
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun configureNameInput(editText: TextInputEditText) {
        editText.setSingleLine()
        editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        editText.filters = editText.filters + InputFilter { source, start, end, _, _, _ ->
            val filtered = buildString {
                for (index in start until end) {
                    val character = source[index]
                    if (!character.isISOControl()) append(character)
                }
            }
            if (filtered.length == end - start) null else filtered
        }
    }

    private fun confirmDeleteFinanceOption(optionName: String) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_delete_title)
            .setMessage(getString(R.string.dialog_delete_finance_message, optionName))
            .setPositiveButton(R.string.action_delete) { _, _ ->
                viewModel.removeFinanceOption(optionName)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmWipe() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_wipe_title)
            .setMessage(R.string.dialog_wipe_message)
            .setPositiveButton(R.string.action_wipe) { _, _ ->
                viewModel.wipeRecords()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmResetDefaults() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.dialog_reset_defaults_title)
            .setMessage(R.string.dialog_reset_defaults_message)
            .setPositiveButton(R.string.action_confirm) { _, _ ->
                viewModel.resetSettingsToDefaults()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmEmptyRecycleBin() {
        if (viewModel.uiState.value.deletedEntries.isEmpty()) return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.recycle_bin_empty_title)
            .setMessage(R.string.recycle_bin_empty_confirmation)
            .setPositiveButton(R.string.action_delete_all) { _, _ -> viewModel.emptyRecycleBin() }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmPermanentlyDelete(entry: SalesEntry) {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.recycle_bin_delete_title)
            .setMessage(getString(R.string.recycle_bin_delete_confirmation, entry.shop, DateFormats.formatForDisplay(entry.date)))
            .setPositiveButton(R.string.action_delete) { _, _ -> viewModel.permanentlyDeleteEntry(entry.id) }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun updateRecycleBinVisibility() {
        binding.llRecycleBinContent.visibility = if (isRecycleBinExpanded) View.VISIBLE else View.GONE
        binding.tvRecycleBinToggle.setText(
            if (isRecycleBinExpanded) R.string.action_hide_recycle_bin else R.string.action_show_recycle_bin
        )
    }

    private fun renderRecycleBin(entries: List<SalesEntry>) {
        binding.tvRecycleBinTitle.text = getString(R.string.section_recycle_bin_count, entries.size)
        updateRecycleBinVisibility()
        binding.llRecycleBinContainer.removeAllViews()
        binding.tvRecycleBinEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        binding.btnEmptyRecycleBin.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        binding.btnEmptyRecycleBin.isEnabled = entries.isNotEmpty()
        val density = resources.displayMetrics.density
        val actionGap = (4 * density).toInt()
        val cornerPx = (10 * density).toInt()
        val restoreColor = ContextCompat.getColor(requireContext(), R.color.primary_dark)
        val restoreBg = ContextCompat.getColorStateList(requireContext(), R.color.primary_light)
        val dangerColor = ContextCompat.getColor(requireContext(), R.color.danger_dark)
        val dangerBg = ContextCompat.getColorStateList(requireContext(), R.color.danger_light)
        val rowPad = (10 * density).toInt()
        val rowMargin = (8 * density).toInt()
        entries.forEachIndexed { index, entry ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_card_rounded)
                backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.table_row_alt)
                setPadding(rowPad, rowPad, rowPad, rowPad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index < entries.lastIndex) bottomMargin = rowMargin
                }
            }
            val details = TextView(requireContext()).apply {
                text = buildString {
                    append("${DateFormats.formatForDisplay(entry.date)} • ${entry.shop}")
                    if (entry.items.size == 1) {
                        val item = entry.items.first()
                        val itemLabel = item.modelName.ifBlank { item.category }
                        append(" • $itemLabel (${item.quantity})")
                    } else {
                        append(" • ${entry.totalCount} units")
                    }
                    append(" / ")
                    append(if (!entry.hasKnownSalesValue) "—" else "₹${IndianCurrencyFormatter.format(entry.totalSalesValue)}")
                }
                setTextColor(ContextCompat.getColor(requireContext(), R.color.text_main))
                textSize = 13.5f
            }
            val actions = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.END
                setPadding(0, (8 * density).toInt(), 0, 0)
            }
            val restore = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = actionGap
                }
                setText(R.string.action_restore)
                isAllCaps = false
                textSize = 12.5f
                cornerRadius = cornerPx
                backgroundTintList = restoreBg
                setTextColor(restoreColor)
                strokeColor = ContextCompat.getColorStateList(requireContext(), R.color.primary)
                setOnClickListener { viewModel.restoreEntry(entry.id) }
            }
            val delete = MaterialButton(requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = actionGap
                }
                setText(R.string.action_delete_forever)
                isAllCaps = false
                textSize = 12.5f
                cornerRadius = cornerPx
                backgroundTintList = dangerBg
                setTextColor(dangerColor)
                strokeColor = ContextCompat.getColorStateList(requireContext(), R.color.danger)
                setOnClickListener { confirmPermanentlyDelete(entry) }
            }
            actions.addView(restore)
            actions.addView(delete)
            row.addView(details)
            row.addView(actions)
            binding.llRecycleBinContainer.addView(row)
        }
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState
                        .map { it.shopList }
                        .distinctUntilChanged()
                        .collect { shops ->
                            renderShopList(shops)
                        }
                }
                launch {
                    viewModel.uiState
                        .map { it.financeOptions }
                        .distinctUntilChanged()
                        .collect { finances ->
                            renderFinanceList(finances)
                        }
                }
                launch {
                    viewModel.uiState
                        .map { it.deletedEntries }
                        .distinctUntilChanged()
                        .collect { deleted -> renderRecycleBin(deleted) }
                }
                launch {
                    viewModel.uiState
                        .map { it.showCalculatedSummary }
                        .distinctUntilChanged()
                        .collect { showSummary ->
                            isUpdatingToggleFromState = true
                            if (binding.switchShowCalculatedSummary.isChecked != showSummary) {
                                binding.switchShowCalculatedSummary.isChecked = showSummary
                            }
                            isUpdatingToggleFromState = false
                        }
                }
            }
        }
    }

    private fun renderShopList(shops: List<String>) {
        binding.llShopListContainer.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())

        for (i in shops.indices) {
            val shop = shops[i]
            val rowBinding = ItemSettingsRowBinding.inflate(inflater, binding.llShopListContainer, false)
            rowBinding.tvItemTitle.text = shop
            rowBinding.btnEditItem.setOnClickListener {
                showEditShopDialog(shop)
            }
            rowBinding.btnDeleteItem.setOnClickListener {
                confirmDeleteShop(shop)
            }
            binding.llShopListContainer.addView(rowBinding.root)

            if (i < shops.size - 1) {
                val divider = View(requireContext()).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                    setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.card_border))
                }
                binding.llShopListContainer.addView(divider)
            }
        }
    }

    private fun renderFinanceList(options: List<String>) {
        binding.llFinanceListContainer.removeAllViews()
        val inflater = LayoutInflater.from(requireContext())

        for (i in options.indices) {
            val opt = options[i]
            val rowBinding = ItemSettingsRowBinding.inflate(inflater, binding.llFinanceListContainer, false)
            rowBinding.tvItemTitle.text = opt
            rowBinding.btnEditItem.setOnClickListener {
                showEditFinanceOptionDialog(opt)
            }
            rowBinding.btnDeleteItem.setOnClickListener {
                confirmDeleteFinanceOption(opt)
            }
            binding.llFinanceListContainer.addView(rowBinding.root)

            if (i < options.size - 1) {
                val divider = View(requireContext()).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                    setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.card_border))
                }
                binding.llFinanceListContainer.addView(divider)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
