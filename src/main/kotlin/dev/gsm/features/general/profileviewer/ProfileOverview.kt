package dev.gsm.features.general.profileviewer

import dev.gsm.core.config.Setting

internal data class ProfileDestination(val page: ProfilePage, val inventory: InventoryKind? = null)

internal enum class OverviewStat(val label: String, val destination: ProfileDestination?, val shownByDefault: Boolean = true) {
    NETWORTH("Networth", ProfileDestination(ProfilePage.NETWORTH)),
    SKILL_AVERAGE("Skill Average", ProfileDestination(ProfilePage.SKILLS)),
    CATACOMBS("Catacombs", ProfileDestination(ProfilePage.DUNGEONS)),
    MAGICAL_POWER("Magical Power", ProfileDestination(ProfilePage.INVENTORY, InventoryKind.ACCESSORIES)),
    SLAYER_XP("Slayer XP", ProfileDestination(ProfilePage.SLAYERS)),
    COLLECTIONS("Collections", ProfileDestination(ProfilePage.COLLECTIONS)),
    FAIRY_SOULS("Fairy Souls", null, shownByDefault = false),
    PURSE("Purse", ProfileDestination(ProfilePage.NETWORTH), shownByDefault = false),
    PETS("Pets", ProfileDestination(ProfilePage.PETS), shownByDefault = false),
    HOTM("HOTM", ProfileDestination(ProfilePage.MINING), shownByDefault = false),
    SECRETS("Secrets", ProfileDestination(ProfilePage.DUNGEONS), shownByDefault = false),
    KUUDRA("Kuudra", null, shownByDefault = false),
}

internal enum class OverviewCard(val label: String, val destination: ProfileDestination?) {
    ACTIVE_PET("Active Pet", ProfileDestination(ProfilePage.PETS)),
    MINING("Mining", ProfileDestination(ProfilePage.MINING)),
    HOTBAR("Hotbar", ProfileDestination(ProfilePage.INVENTORY, InventoryKind.INVENTORY)),
    CRIMSON("Crimson Isle", null),
}

internal class OverviewLayout(
    private val stats: Setting<Set<String>>,
    private val cards: Setting<Set<String>>,
) {
    fun shows(stat: OverviewStat): Boolean = stat.label in stats.value

    fun shows(card: OverviewCard): Boolean = card.label in cards.value

    fun toggle(stat: OverviewStat) {
        stats.value = flipped(stats.value, stat.label)
    }

    fun toggle(card: OverviewCard) {
        cards.value = flipped(cards.value, card.label)
    }

    private fun flipped(shown: Set<String>, label: String): Set<String> =
        if (label in shown) shown - label else shown + label
}
