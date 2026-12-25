package dev.gsm.features.general.profileviewer

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.obj
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal data class MiningTree(
    val levels: Map<String, Int>,
    val disabled: Set<String>,
    val ability: String?,
    val tokensSpent: Int,
)

internal enum class CrystalState { MISSING, FOUND, PLACED }

internal data class CrystalStats(val name: String, val state: CrystalState, val found: Int, val placed: Int)

internal data class ForgeItem(val slot: Int, val id: String, val startedAt: Long)

internal data class GlaciteStats(val fossils: List<String>, val fossilDust: Long, val corpses: Map<String, Int>, val mineshafts: Int)

internal data class MiningStats(
    val tree: MiningTree? = null,
    val powderLeft: MiningPowder? = null,
    val crystals: List<CrystalStats> = emptyList(),
    val forge: List<ForgeItem> = emptyList(),
    val glacite: GlaciteStats? = null,
    val commissionTier: Int = 0,
)

internal data class JacobStats(
    val contests: Int,
    val medals: Map<String, Int>,
    val personalBests: Map<Crop, Long>,
    val brackets: Map<Crop, String>,
    val perks: Map<String, Int>,
)

internal data class ComposterStats(val organicMatter: Double, val fuel: Double, val compost: Int, val upgrades: Map<String, Int>)

internal data class GardenStats(
    val experience: Double,
    val collected: Map<Crop, Long>,
    val cropUpgrades: Map<Crop, Int>,
    val plots: Int,
    val offersAccepted: Int,
    val uniqueVisitors: Int,
    val visits: Int,
    val upgrades: Map<String, Int>,
    val composter: ComposterStats?,
)

internal data class FarmingStats(
    val garden: GardenStats? = null,
    val jacob: JacobStats? = null,
    val copper: Long? = null,
    val chips: Map<String, Int> = emptyMap(),
    val analyzedCrops: Int = 0,
)

internal enum class Timecharm(val key: String, val label: String) {
    SUPREME("wyldly_supreme", "Supreme Timecharm"),
    MIRRORED("mirrored", "mrahcemiT esrevrorriM"),
    CHICKEN("chicken_n_egg", "Chicken N Egg Timecharm"),
    CITIZEN("citizen", "SkyBlock Citizen Timecharm"),
    LIVING("lazy_living", "Living Timecharm"),
    GLOBULATE("slime", "Globulate Timecharm"),
    VAMPIRIC("vampiric", "Vampiric Timecharm"),
    CELESTIAL("mountain", "Celestial Timecharm"),
}

internal enum class CagedEye(val key: String, val label: String) {
    DREADFARM("dreadfarm", "The Intruder"),
    WIZARD_TOWER("wizard_tower", "The Gill-Man"),
    PLAZA("plaza", "The Baba Yaga"),
    FISHERMAN_HUT("fisherman_hut", "The Bankster"),
    COLOSSEUM("colosseum", "The Gooey"),
    CASTLE("castle", "The Prince"),
    MOUNTAINTOP("mountaintop", "The 7th Sin"),
}

internal data class SecuredCharm(val securedAt: Long, val visits: Int)

internal data class RiftStats(
    val motes: Double?,
    val lifetimeMotes: Double?,
    val moteOrbs: Int,
    val visits: Int,
    val timecharms: Map<Timecharm, SecuredCharm>,
    val enigmaSouls: Int,
    val eyes: Set<CagedEye>,
    val cats: Int,
    val burgers: Int,
) {
    companion object {
        const val ENIGMA_SOULS = 52
        const val CATS = 9
        const val BURGERS = 5
    }
}

internal object ProgressParser {
    private const val COMMISSION_PREFIX = "commission_milestone_reward_mining_xp_tier_"
    private const val TOGGLE_PREFIX = "toggle_"
    private const val MIN_CONTEST_CROPS = 100
    private val brackets = listOf("bronze", "silver", "gold", "platinum", "diamond")

    fun mining(member: JsonObject): MiningStats? {
        val core = member.obj("mining_core")
        val tree = member.obj("skill_tree")
        if (core == null && tree == null) return null
        val slot = tree?.obj("selected_skill_tree_slot")?.number("mining")?.toInt()?.takeIf { it > 1 }
        val suffix = slot?.let { "_$it" }.orEmpty()
        return MiningStats(
            tree = tree?.let { miningTree(it, suffix) },
            powderLeft = core?.let { powder(it) { total, name -> total - (it.number("powder_spent_$name$suffix")?.toLong() ?: 0L) } },
            crystals = core?.obj("crystals").orEmpty().mapNotNull { (key, value) -> (value as? JsonObject)?.let { crystal(key, it) } },
            forge = forge(member.obj("forge")?.obj("forge_processes")),
            glacite = member.obj("glacite_player_data")?.let(::glacite),
            commissionTier = (member.obj("objectives")?.get("tutorial") as? JsonArray)?.texts()
                ?.mapNotNull { it.substringAfter(COMMISSION_PREFIX, "").toIntOrNull() }?.maxOrNull() ?: 0,
        )
    }

    fun powder(core: JsonObject, amount: (total: Long, name: String) -> Long = { total, _ -> total }): MiningPowder? {
        fun of(name: String): Long {
            val collected = core.number("powder_$name")?.toLong() ?: 0L
            val spent = core.number("powder_spent_$name")?.toLong() ?: 0L
            return amount(if (collected >= spent) collected else collected + spent, name).coerceAtLeast(0L)
        }
        return MiningPowder(of("mithril"), of("gemstone"), of("glacite")).takeIf { it.total > 0 }
    }

    private fun miningTree(tree: JsonObject, suffix: String): MiningTree? {
        val nodes = tree.obj("nodes")?.obj("mining$suffix") ?: return null
        return MiningTree(
            levels = nodes.counts().mapValues { it.value.toInt() }.filterValues { it > 0 },
            disabled = nodes.keys.filter { it.startsWith(TOGGLE_PREFIX) && nodes.flag(it) == false }
                .mapTo(mutableSetOf()) { it.removePrefix(TOGGLE_PREFIX) },
            ability = tree.obj("selected_ability")?.text("mining$suffix"),
            tokensSpent = tree.obj("tokens_spent")?.number("mountain$suffix")?.toInt() ?: 0,
        )
    }

    private fun crystal(key: String, crystal: JsonObject) = CrystalStats(
        name = ProfileText.titleCase(key.removeSuffix("_crystal")),
        state = CrystalState.entries.firstOrNull { it.name == crystal.text("state") } ?: CrystalState.MISSING,
        found = crystal.number("total_found")?.toInt() ?: 0,
        placed = crystal.number("total_placed")?.toInt() ?: 0,
    )

    private fun forge(processes: JsonObject?): List<ForgeItem> = processes.orEmpty().values
        .flatMap { (it as? JsonObject).orEmpty().entries }
        .mapNotNull { (key, value) ->
            val process = value as? JsonObject ?: return@mapNotNull null
            ForgeItem(
                slot = process.number("slot")?.toInt() ?: key.toIntOrNull() ?: return@mapNotNull null,
                id = process.text("id") ?: return@mapNotNull null,
                startedAt = process.number("startTime")?.toLong() ?: return@mapNotNull null,
            )
        }.sortedBy { it.slot }

    private fun glacite(glacite: JsonObject) = GlaciteStats(
        fossils = (glacite["fossils_donated"] as? JsonArray)?.texts().orEmpty().map(ProfileText::titleCase),
        fossilDust = glacite.number("fossil_dust")?.toLong() ?: 0L,
        corpses = glacite.obj("corpses_looted")?.counts().orEmpty().mapValues { it.value.toInt() },
        mineshafts = glacite.number("mineshafts_entered")?.toInt() ?: 0,
    )

    fun farming(profile: JsonObject, member: JsonObject): FarmingStats? {
        val player = member.obj("garden_player_data")
        val stats = FarmingStats(
            garden = profile.obj("garden")?.let(::garden),
            jacob = member.obj("jacobs_contest")?.let(::jacob),
            copper = player?.number("copper")?.toLong(),
            chips = member.obj("player_data")?.obj("garden_chips")?.counts().orEmpty().mapValues { it.value.toInt() },
            analyzedCrops = (player?.get("analyzed_greenhouse_crops") as? JsonArray)?.size ?: 0,
        )
        return stats.takeIf { it != FarmingStats() }
    }

    private fun garden(garden: JsonObject): GardenStats {
        val commissions = garden.obj("commission_data")
        val composter = garden.obj("composter_data")
        return GardenStats(
            experience = garden.number("garden_experience") ?: 0.0,
            collected = garden.obj("resources_collected")?.crops().orEmpty(),
            cropUpgrades = garden.obj("crop_upgrade_levels")?.crops().orEmpty().mapValues { it.value.toInt() },
            plots = (garden["unlocked_plots_ids"] as? JsonArray)?.size ?: 0,
            offersAccepted = commissions?.number("total_completed")?.toInt() ?: 0,
            uniqueVisitors = commissions?.number("unique_npcs_served")?.toInt() ?: 0,
            visits = commissions?.obj("visits")?.counts().orEmpty().values.sum().toInt(),
            upgrades = garden.obj("garden_upgrades")?.counts().orEmpty().mapValues { it.value.toInt() },
            composter = composter?.let {
                ComposterStats(
                    organicMatter = it.number("organic_matter") ?: 0.0,
                    fuel = it.number("fuel_units") ?: 0.0,
                    compost = it.number("compost_items")?.toInt() ?: 0,
                    upgrades = it.obj("upgrades")?.counts().orEmpty().mapValues { upgrade -> upgrade.value.toInt() },
                )
            },
        )
    }

    private fun jacob(jacob: JsonObject): JacobStats {
        val unique = jacob.obj("unique_brackets")
        val stats = jacob.obj("contest_stats")
        val harvests = if (stats != null) emptyList() else jacob.obj("contests").orEmpty().mapNotNull { (contest, value) ->
            (value as? JsonObject)?.number("collected")?.toLong()?.takeIf { it >= MIN_CONTEST_CROPS }?.let { contest.substringAfter(':').substringAfter(':') to it }
        }
        val contestBests = stats?.obj("best")?.counts() ?: harvests.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
        val bests = (contestBests.entries + jacob.obj("personal_bests")?.counts().orEmpty().entries)
            .mapNotNull { (key, amount) -> crop(key)?.let { it to amount } }
        return JacobStats(
            contests = stats?.number("joined")?.toInt() ?: harvests.size,
            medals = jacob.obj("medals_inv")?.counts().orEmpty().mapValues { it.value.toInt() },
            personalBests = bests.groupBy({ it.first }, { it.second }).mapValues { it.value.max() },
            brackets = brackets.flatMap { bracket ->
                (unique?.get(bracket) as? JsonArray)?.texts().orEmpty().mapNotNull { crop(it) }.map { it to bracket }
            }.toMap(),
            perks = jacob.obj("perks")?.counts().orEmpty().mapValues { it.value.toInt() },
        )
    }

    fun rift(member: JsonObject): RiftStats? {
        val rift = member.obj("rift") ?: return null
        val stats = member.obj("player_stats")?.obj("rift")
        val eyes = (rift.obj("wither_cage")?.get("killed_eyes") as? JsonArray)?.texts().orEmpty()
        return RiftStats(
            motes = member.obj("currencies")?.number("motes_purse"),
            lifetimeMotes = stats?.number("lifetime_motes_earned"),
            moteOrbs = stats?.number("motes_orb_pickup")?.toInt() ?: 0,
            visits = stats?.number("visits")?.toInt() ?: 0,
            timecharms = (rift.obj("gallery")?.get("secured_trophies") as? JsonArray).orEmpty().mapNotNull { entry ->
                val trophy = entry as? JsonObject ?: return@mapNotNull null
                val charm = Timecharm.entries.firstOrNull { it.key == trophy.text("type") } ?: return@mapNotNull null
                charm to SecuredCharm(trophy.number("timestamp")?.toLong() ?: 0L, trophy.number("visits")?.toInt() ?: 0)
            }.toMap(),
            enigmaSouls = (rift.obj("enigma")?.get("found_souls") as? JsonArray)?.size ?: 0,
            eyes = CagedEye.entries.filterTo(mutableSetOf()) { it.key in eyes },
            cats = (rift.obj("dead_cats")?.get("found_cats") as? JsonArray)?.size ?: 0,
            burgers = rift.obj("castle")?.number("grubber_stacks")?.toInt() ?: 0,
        )
    }

    private fun crop(key: String): Crop? = when (key) {
        "MUSHROOM_COLLECTION" -> Crop.MUSHROOM
        else -> Crop.entries.firstOrNull { it.marketId == key }
    }

    private fun JsonObject.crops(): Map<Crop, Long> = counts().mapNotNull { (key, amount) -> crop(key)?.let { it to amount } }.toMap()
}
