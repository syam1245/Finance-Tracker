package com.naseeb.salestracker.ui

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.InputFilter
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
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.naseeb.salestracker.R
import com.naseeb.salestracker.databinding.FragmentAddEntryBinding
import com.naseeb.salestracker.data.model.DateFormats
import com.naseeb.salestracker.data.model.SaleItem
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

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
    private var currentModelSuggestionCategory: String? = null
    private var currentModelSuggestionEntries: List<com.naseeb.salestracker.data.model.SalesEntry>? = null
    private val financeEditTextMap = mutableMapOf<String, TextInputEditText>()
    private var editingSaleItemId: String? = null
    private var hasObservedFormId = false
    private var observedFormId: String? = null
    private var appliedFocusedKey: String? = null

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

        setupShopDropdown()
        setupDatePicker()
        setupFixedTextWatchers()
        listOf(binding.etItemQuantity, binding.etItemUnitValue, binding.etCdCount, binding.etMobileCount)
            .forEach(::enforceDigitsOnly)
        setupSaleItemEntry()
        setupAutoScroll()
        setupButtons()

        observeEvents()
        observeUiState()
    }

    private fun setupShopDropdown() {
        binding.actvShopName.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position) as String
            viewModel.updateShop(selected)
            binding.actvItemCategory.requestFocus()
            smoothScrollToFocusedView(binding.actvItemCategory)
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

    private fun setupSaleItemEntry() {
        val categories = listOf(SaleItem.CATEGORY_MOBILE, SaleItem.CATEGORY_CD)
        binding.actvItemCategory.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, categories))
        binding.actvItemCategory.setText(SaleItem.CATEGORY_MOBILE, false)
        binding.togglePaymentMethod.check(R.id.btnReadyCash)
        binding.togglePaymentMethod.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val isFinance = checkedId == R.id.btnFinance
                binding.tilFinanceProvider.visibility = if (isFinance) View.VISIBLE else View.GONE
                if (!isFinance) binding.actvFinanceProvider.setText("", false)
            }
        }
        val dismissKeyboardOnPaymentTap = View.OnClickListener {
            dismissKeyboardAndClearFocus()
            val target = if (binding.togglePaymentMethod.checkedButtonId == R.id.btnFinance) {
                binding.tilFinanceProvider
            } else {
                binding.btnAddSaleItem
            }
            smoothScrollToFocusedView(target)
        }
        binding.btnReadyCash.setOnClickListener(dismissKeyboardOnPaymentTap)
        binding.btnFinance.setOnClickListener(dismissKeyboardOnPaymentTap)
        binding.etItemUnitValue.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                dismissKeyboardAndClearFocus()
                true
            } else {
                false
            }
        }
        binding.actvItemCategory.setOnItemClickListener { _, _, _, _ ->
            configureModelSuggestions(binding.actvItemCategory.text?.toString().orEmpty(), viewModel.uiState.value.allEntries)
        }
        binding.etItemModel.setOnItemClickListener { parent, _, position, _ ->
            val selected = parent.getItemAtPosition(position).toString()
            binding.etItemModel.setText(selected, false)
            binding.etItemModel.setSelection(selected.length)
        }
        binding.etItemModel.filters = binding.etItemModel.filters + InputFilter { source, start, end, _, _, _ ->
            val filtered = buildString {
                for (index in start until end) {
                    val character = source[index]
                    if (!character.isISOControl()) append(character)
                }
            }
            if (filtered.length == end - start) null else filtered
        }
        binding.btnAddSaleItem.setOnClickListener { saveEditorItem() }
    }

    private fun configureModelSuggestions(category: String, entries: List<com.naseeb.salestracker.data.model.SalesEntry>) {
        val modelInput: MaterialAutoCompleteTextView = binding.etItemModel
        if (category == currentModelSuggestionCategory && entries === currentModelSuggestionEntries) return
        currentModelSuggestionCategory = category
        currentModelSuggestionEntries = entries
        val suggestions = SaleModelSuggestions.forCategory(category, entries)
        if (suggestions.isEmpty()) {
            modelInput.setAdapter(null)
            return
        }
        modelInput.threshold = 1
        modelInput.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, suggestions))
    }

    private fun buildValidatedEditorItem(): SaleItem? {
        val model = binding.etItemModel.text?.toString()?.trim().orEmpty()
        val quantity = binding.etItemQuantity.text?.toString()?.toIntOrNull()
        val value = binding.etItemUnitValue.text?.toString()?.toLongOrNull()
        val finance = binding.togglePaymentMethod.checkedButtonId == R.id.btnFinance
        val provider = binding.actvFinanceProvider.text?.toString()?.trim().orEmpty()
        if (model.isBlank() || quantity == null || quantity <= 0 || value == null || value < 0 || (finance && provider.isBlank())) {
            binding.etItemModel.error = if (model.isBlank()) getString(R.string.error_model_required) else null
            binding.etItemQuantity.error = if (quantity == null || quantity <= 0) getString(R.string.error_quantity_positive) else null
            binding.etItemUnitValue.error = if (value == null || value < 0) getString(R.string.error_unit_value) else null
            binding.actvFinanceProvider.error = if (finance && provider.isBlank()) getString(R.string.error_finance_provider) else null
            return null
        }
        return SaleItem(
            id = editingSaleItemId ?: UUID.randomUUID().toString(),
            category = binding.actvItemCategory.text?.toString()?.trim().orEmpty(),
            modelName = model,
            quantity = quantity,
            unitSaleValue = value,
            paymentMethod = if (finance) SaleItem.PAYMENT_FINANCE else SaleItem.PAYMENT_READY_CASH,
            financeProvider = if (finance) provider else null
        )
    }

    private fun saveEditorItem() {
        val item = buildValidatedEditorItem() ?: return
        if (editingSaleItemId == null) viewModel.addSaleItem(item) else viewModel.updateSaleItem(item)
        resetSaleItemEditor()
    }

    private fun populateEditorForItem(item: SaleItem, scrollToField: Boolean = true) {
        editingSaleItemId = item.id
        binding.actvItemCategory.setText(item.category, false)
        configureModelSuggestions(item.category, viewModel.uiState.value.allEntries)
        binding.etItemModel.setText(item.modelName)
        binding.etItemQuantity.setText(item.quantity.toString())
        binding.etItemUnitValue.setText(item.unitSaleValue.toString())
        val isFinance = item.paymentMethod == SaleItem.PAYMENT_FINANCE
        binding.togglePaymentMethod.check(if (isFinance) R.id.btnFinance else R.id.btnReadyCash)
        binding.actvFinanceProvider.setText(item.financeProvider.orEmpty(), false)
        binding.btnAddSaleItem.setText(R.string.action_update_item)
        if (scrollToField) {
            smoothScrollToFocusedView(binding.etItemModel)
        }
    }

    private fun resetSaleItemEditor() {
        editingSaleItemId = null
        appliedFocusedKey = null
        binding.btnAddSaleItem.setText(R.string.action_add_item)
        binding.etItemModel.error = null
        binding.etItemQuantity.error = null
        binding.etItemUnitValue.error = null
        binding.actvFinanceProvider.error = null
        binding.etItemModel.setText("")
        binding.etItemQuantity.setText("1")
        binding.etItemUnitValue.setText("")
        binding.actvFinanceProvider.setText("", false)
        binding.actvItemCategory.setText(SaleItem.CATEGORY_MOBILE, false)
        configureModelSuggestions(SaleItem.CATEGORY_MOBILE, viewModel.uiState.value.allEntries)
        binding.togglePaymentMethod.check(R.id.btnReadyCash)
    }

    private fun renderSaleItems(items: List<SaleItem>, financeOptions: List<String>, focusedItemId: String?) {
        if (financeOptions != currentRenderedProviderOptions) {
            binding.actvFinanceProvider.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, financeOptions))
            currentRenderedProviderOptions = financeOptions.toList()
        }
        val visibleItems = if (focusedItemId != null) {
            items.filter { it.id == focusedItemId }
        } else {
            items
        }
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
            val details = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (8 * density).toInt()
                }
                textSize = 13.5f
                setTextColor(textMainColor)
                text = buildString {
                    append("${item.quantity} × ${item.modelName} · ₹${item.unitSaleValue}")
                    append(" · ${item.paymentMethod}")
                    item.financeProvider?.let { append(" · $it") }
                }
            }
            val edit = android.widget.ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize)
                setImageResource(R.drawable.ic_edit)
                contentDescription = context.getString(R.string.action_edit_item_description, item.modelName)
                setBackgroundResource(rippleAttr.resourceId)
                scaleType = android.widget.ImageView.ScaleType.CENTER
                setOnClickListener {
                    populateEditorForItem(item, scrollToField = true)
                }
            }
            val delete = android.widget.ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(buttonSize, buttonSize)
                setImageResource(R.drawable.ic_delete)
                contentDescription = context.getString(R.string.action_remove_item_description, item.modelName)
                setBackgroundResource(rippleAttr.resourceId)
                scaleType = android.widget.ImageView.ScaleType.CENTER
                setOnClickListener {
                    if (editingSaleItemId == item.id) {
                        resetSaleItemEditor()
                    }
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
            binding.etCdCount,
            binding.etMobileCount,
            binding.actvItemCategory,
            binding.etItemModel,
            binding.etItemQuantity,
            binding.etItemUnitValue,
            binding.actvFinanceProvider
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
            val focusedItemId = viewModel.uiState.value.formState.focusedItemId
            if (focusedItemId != null && editingSaleItemId == focusedItemId) {
                val updated = buildValidatedEditorItem() ?: return@setOnClickListener
                viewModel.updateSaleItem(updated)
                resetSaleItemEditor()
                hideKeyboard()
                activity?.currentFocus?.clearFocus()
                binding.root.clearFocus()
                viewModel.submitEntry()
                return@setOnClickListener
            }
            val itemEditorHasUnsavedValues = binding.etItemModel.text?.isNotBlank() == true ||
                binding.etItemUnitValue.text?.isNotBlank() == true ||
                (binding.etItemQuantity.text?.toString() != "1" && binding.etItemQuantity.text?.isNotBlank() == true) ||
                (binding.togglePaymentMethod.checkedButtonId == R.id.btnFinance && binding.actvFinanceProvider.text?.isNotBlank() == true)
            if (editingSaleItemId != null || itemEditorHasUnsavedValues) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle(R.string.dialog_unsaved_item_title)
                    .setMessage(R.string.dialog_unsaved_item_message)
                    .setPositiveButton(R.string.action_ok, null)
                    .show()
                return@setOnClickListener
            }
            hideKeyboard()
            activity?.currentFocus?.clearFocus()
            binding.root.clearFocus()
            viewModel.submitEntry()
        }

        binding.btnCancelEdit.setOnClickListener {
            hideKeyboard()
            resetSaleItemEditor()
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
                        resetSaleItemEditor()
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
        val allEntries: List<com.naseeb.salestracker.data.model.SalesEntry>,
        val matchingExistingEntry: com.naseeb.salestracker.data.model.SalesEntry?,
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
                        val currentFocusKey = form.focusedItemId?.let { "${form.id}:$it" }
                        if (hasObservedFormId && (observedFormId != form.id || (currentFocusKey != null && appliedFocusedKey != currentFocusKey))) {
                            resetSaleItemEditor()
                        }
                        observedFormId = form.id
                        hasObservedFormId = true
                        isUpdatingFromViewModel = true

                        updateShopDropdown(subState.shopList)
                        buildFinanceFields(subState.financeOptions)
                        renderSaleItems(form.items, subState.financeOptions, form.focusedItemId)
                        configureModelSuggestions(binding.actvItemCategory.text?.toString().orEmpty(), subState.allEntries)

                        if (currentFocusKey != null && appliedFocusedKey != currentFocusKey) {
                            form.items.firstOrNull { it.id == form.focusedItemId }?.let { targetItem ->
                                appliedFocusedKey = currentFocusKey
                                populateEditorForItem(targetItem, scrollToField = true)
                            }
                        }

                        setTextIfDifferent(binding.etEntryDate, DateFormats.formatForDisplay(form.date))
                        setTextIfDifferent(binding.actvShopName, form.shop)
                        setTextIfDifferent(binding.etCdCount, form.cd)
                        setTextIfDifferent(binding.etMobileCount, form.mobile)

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
                        val cdCount = form.items.filter { it.category == SaleItem.CATEGORY_CD }.sumOf { it.quantity }
                        val mobileCount = form.items.filter { it.category == SaleItem.CATEGORY_MOBILE }.sumOf { it.quantity }
                        binding.tvSummaryUnits.text = if (form.items.isEmpty() && legacyEntry) {
                            getString(R.string.summary_legacy_units, form.cd.ifBlank { "0" }, form.mobile.ifBlank { "0" }, form.totalCount)
                        } else getString(R.string.summary_units, cdCount, mobileCount, form.totalCount)
                        binding.tvSummaryCash.text = getString(R.string.summary_ready_cash, form.readyCashCount)
                        binding.tvSummaryFinance.text = getString(R.string.summary_finance, form.totalFinance)
                        val providerOptions = (subState.financeOptions + form.items.mapNotNull { it.financeProvider } + form.financeMap.keys)
                            .distinctBy { it.trim().lowercase() }
                        val providerCounts = providerOptions.mapNotNull { provider ->
                            val count = if (form.items.isNotEmpty()) form.financeCount(provider)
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
        currentModelSuggestionCategory = null
        currentModelSuggestionEntries = null
        hasObservedFormId = false
        appliedFocusedKey = null
        _binding = null
    }
}
