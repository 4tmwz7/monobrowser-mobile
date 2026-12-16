package com.voluene.monobrowser.settings

/**
 * Where the Settings screen is asked to open: a category, or one row in it ([item] wins over [category]).
 * [openItem] opens the row's own screen instead of pointing at the row (only the device pairing has such a link).
 */
data class SettingsTarget(val category: SettingsCategory, val item: SettingsItem? = null, val openItem: Boolean = false) {
    companion object {
        fun of(item: SettingsItem) = SettingsTarget(SettingsStructure.categoryOf(item), item)

        val AD_BLOCKING = SettingsTarget(SettingsCategory.ADBLOCK)
        val DEVICES = SettingsTarget(SettingsCategory.DEVICES)
        val PAIRING = SettingsTarget(SettingsCategory.DEVICES, SettingsItem.DEVICES_PAIR, openItem = true)
    }
}

/**
 * What a [SettingsTarget] means for the screen: the category, the row whose sub-page has to be open ([subPage]), the
 * row to scroll to and highlight, and whether the pairing page goes on top.
 */
data class SettingsDestination(
    val category: SettingsCategory,
    val subPage: SettingsItem? = null,
    val highlight: SettingsItem? = null,
    val pairing: Boolean = false,
)

object SettingsLinks {
    fun resolve(target: SettingsTarget): SettingsDestination {
        val item = target.item ?: return SettingsDestination(target.category)
        val pairing = target.openItem && item == SettingsItem.DEVICES_PAIR
        return SettingsDestination(
            SettingsStructure.categoryOf(item),
            subPage = SettingsStructure.parentOf(item),
            highlight = item.takeUnless { pairing },
            pairing = pairing,
        )
    }
}
