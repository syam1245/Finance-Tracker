package com.naseeb.salestracker.ui

import com.naseeb.salestracker.data.model.SaleItem
import com.naseeb.salestracker.data.model.SalesEntry

/** Builds category-aware model/product suggestions from curated Indian & Kerala market defaults plus entry history. */
internal object SaleModelSuggestions {

    val DEFAULT_MOBILE_SUGGESTIONS: List<String> = listOf(
        "Samsung", "Vivo", "Oppo", "Realme", "Redmi", "Xiaomi", "OnePlus", "iPhone", "Apple",
        "Nothing", "Motorola", "Poco", "iQOO", "Infinix", "Tecno", "Lava", "Google Pixel", "Nokia"
    )

    val DEFAULT_CD_SUGGESTIONS: List<String> = listOf(
        // Popular appliances in India & Kerala
        "Washing Machine", "Front Load Washing Machine", "Top Load Washing Machine",
        "Semi Automatic Washing Machine", "Refrigerator", "Fridge", "Single Door Fridge",
        "Double Door Fridge", "Side by Side Fridge", "Deep Freezer", "LED TV", "Smart TV",
        "Google TV", "QLED TV", "TV", "Air Conditioner", "AC", "Split AC", "Inverter AC",
        "Window AC", "Microwave Oven", "Oven", "OTG", "Mixer Grinder", "Mixie", "Wet Grinder",
        "Induction Cooktop", "Gas Stove", "Chimney", "Water Purifier", "Water Heater", "Geyser",
        "Ceiling Fan", "Pedestal Fan", "Table Fan", "Air Cooler", "Dishwasher", "Soundbar",
        "Home Theatre", "Inverter", "Battery", "Voltage Stabilizer", "Stabilizer", "Iron Box",
        "Vacuum Cleaner", "Air Fryer", "Kettle", "Rice Cooker",
        // Popular CD & home appliance brands in Kerala & India
        "LG", "Samsung", "Whirlpool", "Godrej", "Haier", "IFB", "Bosch", "Voltas", "Blue Star",
        "Daikin", "Lloyd", "Carrier", "Panasonic", "Sony", "TCL", "Hisense", "Impex", "BPL",
        "Onida", "Preethi", "Prestige", "Butterfly", "V-Guard", "Havells", "Crompton", "Orient",
        "Bajaj", "Philips", "Kent", "Aquaguard", "Luminous", "Microtek", "Amaron", "Exide"
    )

    fun forCategory(category: String, entries: List<SalesEntry>): List<String> {
        val defaults = when {
            category.equals(SaleItem.CATEGORY_MOBILE, ignoreCase = true) -> DEFAULT_MOBILE_SUGGESTIONS
            category.equals(SaleItem.CATEGORY_CD, ignoreCase = true) -> DEFAULT_CD_SUGGESTIONS
            else -> return emptyList()
        }
        val historical = entries.flatMap { entry ->
            entry.items
                .filter { it.category.equals(category, ignoreCase = true) }
                .map { it.modelName }
        }
        return (defaults + historical)
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy(String::lowercase)
    }
}
