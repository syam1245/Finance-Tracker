package com.naseeb.salestracker.ui

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.naseeb.salestracker.R
import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry
import com.naseeb.salestracker.databinding.FragmentAddEntryBinding
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@AndroidEntryPoint
class AddEntryFragment : Fragment() {

    private var _binding: FragmentAddEntryBinding? = null
    private val binding get() = _binding!!

    private val viewModel: SalesViewModel by activityViewModels()

    private var isUpdatingFromViewModel = false
    private var isScrollingToTop = false
    private var currentRenderedFinanceOptions: List<String> = emptyList()
    private var currentRenderedShops: List<String> = emptyList()
    private var currentRenderedSaleItems: List<SaleItem>? = null
    private var currentRenderedProviderOptions: List<String> = emptyList()
    private var currentModelSuggestionEntries: List<SalesEntry>? = null
    private val financeEditTextMap = mutableMapOf<String, TextInputEditText>()

    private data class SaleRowViews(
        val category: String,
        val tilQty: TextInputLayout,
        val etQty: TextInputEditText,
        val tilCost: TextInputLayout,
        val etCost: TextInputEditText,
        val tilFinance: TextInputLayout,
        val actvFinance: AutoCompleteTextView,
        val tilModel: TextInputLayout,
        val etModel: MaterialAutoCompleteTextView,
        val btnClear: MaterialButton,
        val tvPreview: TextView
    )

    private lateinit var mobileRow: SaleRowViews
    private lateinit var cdRow: SaleRowViews

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAddEntryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        mobileRow = SaleRowViews(
            category = SaleItem.CATEGORY_MOBILE,
            tilQty = binding.tilMobileRowQty,
            etQty = binding.etMobileRowQty,
            tilCost = binding.tilMobileRowCost,
            etCost = binding.etMobileRowCost,
            tilFinance = binding.tilMobileRowFinance,
            actvFinance = binding.actvMobileRowFinance,
            tilModel = binding.tilMobileRowModel,
            etModel = binding.etMobileRowModel,
            btnClear = binding.btnClearMobileRow,
            tvPreview = binding.tvMobileRowPreview
        )
        cdRow = SaleRowViews(
            category = SaleItem.CATEGORY_CD,
            tilQty = binding.tilCdRowQty,
            etQty = binding.etCdRowQty,
            tilCost = binding.tilCdRowCost,
            etCost = binding.etCdRowCost,
            tilFinance = binding.tilCdRowFinance,
            actvFinance = binding.actvCdRowFinance,
            tilModel = binding.tilCdRowModel,
            etModel = binding.etCdRowModel,
            btnClear = binding.btnClearCdRow,
            tvPreview = binding.tvCdRowPreview
        )

        setupShopDropdown()
        setupDatePicker()
        setupFixedTextWatchers()
        listOf(binding.etMobileRowQty, binding.etMobileRowCost, binding.etCdRowQty, binding.etCdRowCost, binding.etCdCount, binding.etMobileCount)
            .forEach(::enforceDigitsOnly)
        setupSaleRow(mobileRow, isLastRow = false)
        setupSaleRow(cdRow, isLastRow = true)
        setupAutoScroll()
        setupButtons()

        observeEvents()
        observeUiState()
    }

    private fun setupShopDropdown() {
        binding.actvShopName.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position) as String
            viewModel.updateShop(selected)
            binding.etMobileRowQty.requestFocus()
            smoothScrollToFocusedView(binding.etMobileRowQty)
        }

        binding.actvShopName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!isUpdatingFromViewModel) {
                    viewModel.updateShop(s?.toString() ?: "")
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupSaleRow(row: SaleRowViews, isLastRow: Boolean) {
        row.etQty.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                row.etQty.error = null
                if (!isUpdatingFromViewModel) {
                    viewModel.updateRowDraft(row.category, quantity = s?.toString().orEmpty())
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        row.etCost.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                row.etCost.error = null
                if (!isUpdatingFromViewModel) {
                    viewModel.updateRowDraft(row.category, cost = s?.toString().orEmpty())
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        row.actvFinance.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position)?.toString().orEmpty()
            row.actvFinance.error = null
            if (!isUpdatingFromViewModel) {
                viewModel.updateRowDraft(row.category, financeProvider = selected)
            }
            row.etModel.requestFocus()
            smoothScrollToFocusedView(row.etModel)
        }

        row.etModel.filters = row.etModel.filters + InputFilter { source, start, end, _, _, _ ->
            val filtered = buildString {
                for (index in start until end) {
                    val character = source[index]
                    if (!character.isISOControl()) append(character)
                }
            }
            if (filtered.length == end - start) null else filtered
        }

        row.etModel.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!isUpdatingFromViewModel) {
                    viewModel.updateRowDraft(row.category, modelName = s?.toString().orEmpty())
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        row.etModel.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position).toString()
            row.etModel.setText(selected, false)
            row.etModel.setSelection(selected.length)
            if (!isUpdatingFromViewModel) {
                viewModel.updateRowDraft(row.category, modelName = selected)
            }
        }

        if (isLastRow) {
            row.etModel.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    dismissKeyboardAndClearFocus()
                    true
                } else {
                    false
                }
            }
        }

        row.btnClear.setOnClickListener {
            clearRowErrors(row)
            viewModel.clearRowDraft(row.category)
        }
    }

    private fun clearRowErrors(row: SaleRowViews) {
        row.etQty.error = null
        row.etCost.error = null
        row.actvFinance.error = null
    }

    private fun validateRow(row: SaleRowViews, draft: SaleRowDraft): Boolean {
        if (!draft.hasAnyInput && draft.editingItemId == null) {
            clearRowErrors(row)
            return true
        }
        val qty = draft.quantity.trim().toIntOrNull()
        val trimmedCost = draft.cost.trim()
        val cost = if (trimmedCost.isEmpty()) 0L else trimmedCost.toLongOrNull()
        val qtyInvalid = qty == null || qty <= 0 || qty > 999_999
        val costInvalid = cost == null || cost < 0L || cost > 999_999_999L
        row.etQty.error = if (qtyInvalid) getString(R.string.error_quantity_positive) else null
        row.etCost.error = if (costInvalid) getString(R.string.error_unit_value) else null
        if (qtyInvalid) {
            row.etQty.requestFocus()
            smoothScrollToFocusedView(row.etQty)
            return false
        }
        if (costInvalid) {
            row.etCost.requestFocus()
            smoothScrollToFocusedView(row.etCost)
            return false
        }
        return true
    }

    private fun configureModelSuggestions(entries: List<SalesEntry>) {
        if (entries === currentModelSuggestionEntries) return
        currentModelSuggestionEntries = entries
        applySuggestionsToField(mobileRow.etModel, SaleModelSuggestions.forCategory(SaleItem.CATEGORY_MOBILE, entries))
        applySuggestionsToField(cdRow.etModel, SaleModelSuggestions.forCategory(SaleItem.CATEGORY_CD, entries))
    }

    private fun applySuggestionsToField(field: MaterialAutoCompleteTextView, suggestions: List<String>) {
        if (suggestions.isEmpty()) {
            field.setAdapter(null)
            return
        }
        field.threshold = 1
        field.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, suggestions))
    }

    private fun renderSaleRow(row: SaleRowViews, draft: SaleRowDraft) {
        setTextIfDifferent(row.etQty, draft.quantity)
        setTextIfDifferent(row.etCost, draft.cost)
        setTextIfDifferent(row.actvFinance, draft.financeProvider)
        setTextIfDifferent(row.etModel, draft.modelName)

        row.btnClear.visibility = if (draft.hasAnyInput || draft.editingItemId != null) View.VISIBLE else View.INVISIBLE

        val previewItem = draft.toSaleItemOrNull(row.category)
        if (previewItem != null) {
            val paymentLabel = previewItem.financeProvider ?: SaleItem.PAYMENT_READY_CASH
            val unitFormatted = IndianCurrencyFormatter.format(previewItem.unitSaleValue)
            val totalFormatted = IndianCurrencyFormatter.format(previewItem.lineTotal)
            row.tvPreview.text = "${previewItem.quantity} × ₹$unitFormatted = ₹$totalFormatted · $paymentLabel"
            row.tvPreview.visibility = View.VISIBLE
        } else {
            row.tvPreview.visibility = View.GONE
        }
    }

    private fun renderFinanceRowAdapters(financeOptions: List<String>) {
        val sortedOptions = financeOptions.sortedWith(String.CASE_INSENSITIVE_ORDER)
        if (sortedOptions == currentRenderedProviderOptions) return
        currentRenderedProviderOptions = sortedOptions
        val mobileAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, sortedOptions)
        val cdAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, sortedOptions)
        mobileRow.actvFinance.setAdapter(mobileAdapter)
        cdRow.actvFinance.setAdapter(cdAdapter)
    }

    private fun renderSaleItems(form: FormState) {
        val activeEditingIds = setOfNotNull(form.mobileDraft.editingItemId, form.cdDraft.editingItemId)
        val visibleItems = (if (form.focusedItemId != null) {
            form.items.filter { it.id == form.focusedItemId }
        } else {
            form.items
        }).filterNot { it.id in activeEditingIds }

        if (visibleItems == currentRenderedSaleItems) return
        currentRenderedSaleItems = visibleItems.toList()
        binding.llSaleItems.removeAllViews()
        val context = requireContext()
        val density = resources.displayMetrics.density
        val buttonSize = (36 * density).toInt()
        val rowPadV = (8 * density).toInt()
        val listTopPad = if (visibleItems.isNotEmpty()) (8 * density).toInt() else 0
        binding.llSaleItems.setPadding(0, listTopPad, 0, 0)
        val rippleAttr = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, rippleAttr, true)
        val textMainColor = androidx.core.content.ContextCompat.getColor(context, R.color.text_main)
        for (item in visibleItems) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, rowPadV, 0, rowPadV)
            }
            val itemTitle = if (item.modelName.isNotBlank()) "${item.category} (${item.modelName})" else item.category
            val itemLabelForA11y = item.modelName.ifBlank { item.category }
            val details = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * density).toInt()
                }
                textSize = 13.5f
                setTextColor(textMainColor)
                text = buildString {
                    append("${item.quantity} × $itemTitle · ₹${IndianCurrencyFormatter.format(item.unitSaleValue)}")
                    append(" · ${item.paymentMethod}")
                    item.financeProvider?.let { append(" · $it") }
                }
            }
            val edit = android.widget.ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize)
                setImageResource(R.drawable.ic_edit)
                contentDescription = context.getString(R.string.action_edit_item_description, itemLabelForA11y)
                setBackgroundResource(rippleAttr.resourceId)
                scaleType = android.widget.ImageView.ScaleType.CENTER
                setOnClickListener {
                    viewModel.startEditingRowItem(item)
                    val targetRow = if (item.category == SaleItem.CATEGORY_MOBILE) mobileRow else cdRow
                    targetRow.etQty.requestFocus()
                    smoothScrollToFocusedView(targetRow.etQty)
                }
            }
            val delete = android.widget.ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize)
                setImageResource(R.drawable.ic_delete)
                contentDescription = context.getString(R.string.action_remove_item_description, itemLabelForA11y)
                setBackgroundResource(rippleAttr.resourceId)
                scaleType = android.widget.ImageView.ScaleType.CENTER
                setOnClickListener {
                    viewModel.removeSaleItem(item.id)
                }
            }
            row.addView(details)
            row.addView(edit)
            row.addView(delete)
            binding.llSaleItems.addView(row)
        }
    }

    private fun updateShopDropdown(shops: List<String>) {
        if (shops == currentRenderedShops) return
        currentRenderedShops = shops.toList()
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, shops)
        binding.actvShopName.setAdapter(adapter)
    }

    private fun setupDatePicker() {
        val clickListener = View.OnClickListener {
            showDatePicker()
        }
        binding.etEntryDate.setOnClickListener(clickListener)
        binding.tilEntryDate.setOnClickListener(clickListener)
        binding.tilEntryDate.setEndIconOnClickListener(clickListener)
    }

    private fun showDatePicker() {
        val currentDateStr = viewModel.uiState.value.formState.date
        val initialEpoch = try {
            val localDate = LocalDate.parse(currentDateStr, DateTimeFormatter.ISO_LOCAL_DATE)
            localDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        } catch (_: Exception) {
            MaterialDatePicker.todayInUtcMilliseconds()
        }

        val datePicker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.label_entry_date)
            .setSelection(initialEpoch)
            .build()

        datePicker.addOnPositiveButtonClickListener { selection ->
            val date = Instant.ofEpochMilli(selection)
                .atZone(ZoneOffset.UTC)
                .toLocalDate()
                .format(DateTimeFormatter.ISO_LOCAL_DATE)
            viewModel.updateDate(date)
            binding.actvShopName.requestFocus()
            smoothScrollToFocusedView(binding.actvShopName)
        }

        datePicker.show(childFragmentManager, "DATE_PICKER")
    }

    private fun setupFixedTextWatchers() {
        fun createWatcher(updateAction: (String) -> Unit) = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!isUpdatingFromViewModel) {
                    updateAction(s?.toString() ?: "")
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        }

        binding.etCdCount.addTextChangedListener(createWatcher { viewModel.updateCd(it) })
        binding.etMobileCount.addTextChangedListener(createWatcher { viewModel.updateMobile(it) })
    }

    private fun enforceDigitsOnly(editText: EditText) {
        editText.keyListener = DigitsKeyListener.getInstance("0123456789")
        editText.filters = editText.filters + InputFilter { source, start, end, _, _, _ ->
            val filtered = buildString {
                for (index in start until end) {
                    val character = source[index]
                    if (character in '0'..'9') append(character)
                }
            }
            if (filtered.length == end - start) null else filtered
        }
    }

    private fun buildFinanceFields(options: List<String>) {
        if (options == currentRenderedFinanceOptions && binding.llFinanceContainer.childCount > 0) return
        currentRenderedFinanceOptions = options.toList()
        financeEditTextMap.clear()
        binding.llFinanceContainer.removeAllViews()

        val context = requireContext()
        val density = resources.displayMetrics.density

        for (i in options.indices step 2) {
            val rowLayout = LinearLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (i > 0) topMargin = (8 * density).toInt()
                }
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
            }

            val opt1 = options[i]
            val til1 = createFinanceTil(context, opt1, isRight = false, hasSibling = (i + 1 < options.size))
            val et1 = til1.editText as TextInputEditText
            financeEditTextMap[opt1] = et1
            rowLayout.addView(til1)

            if (i + 1 < options.size) {
                val opt2 = options[i + 1]
                val til2 = createFinanceTil(context, opt2, isRight = true, hasSibling = true)
                val et2 = til2.editText as TextInputEditText
                financeEditTextMap[opt2] = et2
                rowLayout.addView(til2)
            }

            binding.llFinanceContainer.addView(rowLayout)
        }

        setupAutoScroll()
    }

    private fun createFinanceTil(
        context: Context,
        optionName: String,
        isRight: Boolean,
        hasSibling: Boolean
    ): TextInputLayout {
        val density = resources.displayMetrics.density
        val til = TextInputLayout(
            ContextThemeWrapper(context, R.style.Widget_SalesTracker_TextInputLayout_Curved)
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                if (!isRight && hasSibling) {
                    marginEnd = (8 * density).toInt()
                }
            }
            hint = optionName
        }

        val et = TextInputEditText(til.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            inputType = InputType.TYPE_CLASS_NUMBER
            keyListener = DigitsKeyListener.getInstance("0123456789")
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_NEXT
        }

        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!isUpdatingFromViewModel) {
                    viewModel.updateFinance(optionName, s?.toString() ?: "")
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        til.addView(et)
        return til
    }

    private fun setupAutoScroll() {
        val inputViews = mutableListOf<View>(
            binding.actvShopName,
            binding.etMobileRowQty,
            binding.etMobileRowCost,
            binding.actvMobileRowFinance,
            binding.etMobileRowModel,
            binding.etCdRowQty,
            binding.etCdRowCost,
            binding.actvCdRowFinance,
            binding.etCdRowModel,
            binding.etCdCount,
            binding.etMobileCount
        )
        val financeViews = currentRenderedFinanceOptions.mapNotNull { financeEditTextMap[it] }
        inputViews.addAll(financeViews)

        for (input in inputViews) {
            input.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    smoothScrollToFocusedView(v)
                }
            }
            input.setOnClickListener { v ->
                smoothScrollToFocusedView(v)
            }
        }

        financeViews.lastOrNull()?.let { lastEt ->
            lastEt.imeOptions = EditorInfo.IME_ACTION_DONE
            lastEt.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    hideKeyboard()
                    lastEt.clearFocus()
                    true
                } else {
                    false
                }
            }
        }

        binding.nestedScrollView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (isScrollingToTop) return@addOnLayoutChangeListener
            val focused = binding.nestedScrollView.findFocus()
            if (focused is EditText && _binding != null) {
                val targetView = findParentInputLayout(focused) ?: focused
                if (!targetView.isAttachedToWindow || !binding.nestedScrollView.isAttachedToWindow) return@addOnLayoutChangeListener
                val rect = Rect()
                try {
                    targetView.getDrawingRect(rect)
                    binding.nestedScrollView.offsetDescendantRectToMyCoords(targetView, rect)
                } catch (_: IllegalArgumentException) {
                    return@addOnLayoutChangeListener
                }
                val visibleHeight = binding.nestedScrollView.height
                if (rect.bottom > binding.nestedScrollView.scrollY + visibleHeight ||
                    rect.top < binding.nestedScrollView.scrollY
                ) {
                    smoothScrollToFocusedView(focused)
                }
            }
        }
    }

    private fun findParentInputLayout(view: View): View? {
        var current: View? = view
        while (current != null) {
            if (current is TextInputLayout) {
                return current
            }
            current = current.parent as? View
        }
        return null
    }

    private fun smoothScrollToFocusedView(view: View) {
        val scrollView = _binding?.nestedScrollView ?: return
        scrollView.postDelayed({
            if (_binding == null || isScrollingToTop || !isAdded) return@postDelayed
            val currentScrollView = _binding?.nestedScrollView ?: return@postDelayed
            if (!currentScrollView.isAttachedToWindow || !view.isAttachedToWindow) return@postDelayed
            val targetView = findParentInputLayout(view) ?: view
            if (!targetView.isAttachedToWindow) return@postDelayed
            val rect = Rect()
            try {
                targetView.getDrawingRect(rect)
                currentScrollView.offsetDescendantRectToMyCoords(targetView, rect)
            } catch (_: IllegalArgumentException) {
                return@postDelayed
            }
            val offset = (32 * resources.displayMetrics.density).toInt()
            val targetY = (rect.top - offset).coerceAtLeast(0)
            currentScrollView.smoothScrollTo(0, targetY)
        }, 150)
    }

    private fun setupButtons() {
        binding.btnSubmit.setOnClickListener {
            val form = viewModel.uiState.value.formState
            val legacyEntry = form.isEditing && form.items.isEmpty()
            if (!legacyEntry) {
                if (!validateRow(mobileRow, form.mobileDraft)) return@setOnClickListener
                if (!validateRow(cdRow, form.cdDraft)) return@setOnClickListener
                if (form.effectiveItems.isEmpty()) {
                    viewModel.notifyWarning(getString(R.string.error_enter_item_to_save))
                    mobileRow.etQty.requestFocus()
                    smoothScrollToFocusedView(mobileRow.etQty)
                    return@setOnClickListener
                }
            }
            dismissKeyboardAndClearFocus()
            viewModel.submitEntry()
        }

        binding.btnCancelEdit.setOnClickListener {
            hideKeyboard()
            clearRowErrors(mobileRow)
            clearRowErrors(cdRow)
            viewModel.cancelEdit()
        }
    }

    private fun dismissKeyboardAndClearFocus() {
        hideKeyboard()
        activity?.currentFocus?.clearFocus()
        binding.root.clearFocus()
    }

    private fun hideKeyboard() {
        val w = activity?.window ?: return
        WindowCompat.getInsetsController(w, binding.root).hide(WindowInsetsCompat.Type.ime())
    }

    private fun observeEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.events.collect { event ->
                    if (event is UiEvent.ScrollToTop) {
                        clearRowErrors(mobileRow)
                        clearRowErrors(cdRow)
                        isScrollingToTop = true
                        hideKeyboard()
                        activity?.currentFocus?.clearFocus()
                        binding.root.clearFocus()
                        binding.nestedScrollView.clearFocus()
                        binding.nestedScrollView.scrollTo(0, 0)
                        binding.nestedScrollView.post {
                            binding.nestedScrollView.smoothScrollTo(0, 0)
                        }
                        binding.nestedScrollView.postDelayed({
                            if (_binding != null) {
                                binding.nestedScrollView.scrollTo(0, 0)
                                isScrollingToTop = false
                            }
                        }, 250)
                    }
                }
            }
        }
    }

    private data class FormSubState(
        val formState: FormState,
        val shopList: List<String>,
        val financeOptions: List<String>,
        val allEntries: List<SalesEntry>,
        val matchingExistingEntry: SalesEntry?,
        val showCalculatedSummary: Boolean
    )

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState
                    .map {
                        FormSubState(
                            it.formState,
                            it.shopList,
                            it.financeOptions,
                            it.allEntries,
                            it.matchingExistingEntry,
                            it.showCalculatedSummary
                        )
                    }
                    .distinctUntilChanged()
                    .collect { subState ->
                        val form = subState.formState
                        isUpdatingFromViewModel = true

                        updateShopDropdown(subState.shopList)
                        buildFinanceFields(subState.financeOptions)
                        renderFinanceRowAdapters(subState.financeOptions)
                        configureModelSuggestions(subState.allEntries)

                        setTextIfDifferent(binding.etEntryDate, DateFormats.formatForDisplay(form.date))
                        setTextIfDifferent(binding.actvShopName, form.shop)
                        setTextIfDifferent(binding.etCdCount, form.cd)
                        setTextIfDifferent(binding.etMobileCount, form.mobile)

                        renderSaleRow(mobileRow, form.mobileDraft)
                        renderSaleRow(cdRow, form.cdDraft)
                        renderSaleItems(form)

                        for (opt in subState.financeOptions) {
                            val strVal = form.financeMap[opt] ?: ""
                            financeEditTextMap[opt]?.let { et ->
                                setTextIfDifferent(et, strVal)
                            }
                        }

                        binding.etTotalCount.setText(form.totalCount.toString())
                        binding.etTotalFinance.setText(form.totalFinance.toString())
                        val legacyEntry = form.isEditing && form.items.isEmpty()
                        binding.cardSaleItems.visibility = if (legacyEntry) View.GONE else View.VISIBLE
                        binding.cardCalculatedSummary.visibility =
                            if (!legacyEntry && subState.showCalculatedSummary) View.VISIBLE else View.GONE
                        binding.cardLegacyUnits.visibility = if (legacyEntry) View.VISIBLE else View.GONE
                        binding.cardLegacyFinance.visibility = if (legacyEntry) View.VISIBLE else View.GONE

                        val effectiveItems = form.effectiveItems
                        val cdCount = effectiveItems.filter { it.category == SaleItem.CATEGORY_CD }.sumOf { it.quantity }
                        val mobileCount = effectiveItems.filter { it.category == SaleItem.CATEGORY_MOBILE }.sumOf { it.quantity }
                        binding.tvSummaryUnits.text = if (effectiveItems.isEmpty() && legacyEntry) {
                            getString(R.string.summary_legacy_units, form.cd.ifBlank { "0" }, form.mobile.ifBlank { "0" }, form.totalCount)
                        } else {
                            getString(R.string.summary_units, cdCount, mobileCount, form.totalCount)
                        }
                        binding.tvSummaryCash.text = getString(R.string.summary_ready_cash, form.readyCashCount)
                        binding.tvSummaryFinance.text = getString(R.string.summary_finance, form.totalFinance)
                        val providerOptions = (subState.financeOptions + effectiveItems.mapNotNull { it.financeProvider } + form.financeMap.keys)
                            .distinctBy { it.trim().lowercase() }
                            .sortedWith(String.CASE_INSENSITIVE_ORDER)
                        val providerCounts = providerOptions.mapNotNull { provider ->
                            val count = if (effectiveItems.isNotEmpty()) form.financeCount(provider)
                            else form.financeMap[provider]?.toIntOrNull() ?: 0
                            if (count > 0) "$provider $count" else null
                        }
                        binding.tvSummaryProviders.text = getString(R.string.summary_provider_counts, providerCounts.joinToString().ifBlank { "—" })
                        val salesValue = IndianCurrencyFormatter.format(form.totalSalesValue)
                        binding.tvSummaryValue.text = getString(R.string.summary_sales_value, salesValue)

                        val existingMatch = subState.matchingExistingEntry
                        if (existingMatch != null) {
                            binding.cardExistingRecordBanner.visibility = View.VISIBLE
                            binding.tvExistingRecordInfo.text = if (existingMatch.items.isNotEmpty()) {
                                getString(
                                    R.string.banner_existing_itemized,
                                    existingMatch.items.size,
                                    IndianCurrencyFormatter.format(existingMatch.totalSalesValue)
                                )
                            } else {
                                getString(R.string.banner_existing_legacy)
                            }
                            binding.btnLoadExistingRecord.setOnClickListener {
                                hideKeyboard()
                                viewModel.editEntry(existingMatch)
                            }
                        } else {
                            binding.cardExistingRecordBanner.visibility = View.GONE
                        }

                        if (form.isEditing) {
                            binding.btnSubmit.setText(R.string.btn_update_entry)
                            binding.btnSubmit.setIconResource(R.drawable.ic_edit)
                            binding.btnCancelEdit.visibility = View.VISIBLE
                        } else {
                            binding.btnSubmit.setText(R.string.btn_commit_entry)
                            binding.btnSubmit.setIconResource(R.drawable.ic_check)
                            binding.btnCancelEdit.visibility = View.GONE
                        }

                        isUpdatingFromViewModel = false
                    }
            }
        }
    }

    private fun setTextIfDifferent(view: EditText, text: String) {
        if (view.text.toString() != text) {
            if (view is AutoCompleteTextView) {
                view.setText(text, false)
            } else {
                view.setText(text)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        currentRenderedFinanceOptions = emptyList()
        currentRenderedProviderOptions = emptyList()
        currentRenderedShops = emptyList()
        currentRenderedSaleItems = null
        currentModelSuggestionEntries = null
        _binding = null
    }
}
