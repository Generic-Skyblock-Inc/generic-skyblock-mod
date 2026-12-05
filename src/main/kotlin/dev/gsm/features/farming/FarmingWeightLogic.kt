package dev.gsm.features.farming

import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmPvClient
import dev.gsm.core.net.GsmPvResponse
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.net.SkyBlockProfiles
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.general.profileviewer.ProfileLoader
import dev.gsm.util.obj
import dev.gsm.util.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.EnumMap

internal object FarmingWeightLogic {
    enum class Medal(val weight: Double) { GOLD(0.25), PLATINUM(0.5), DIAMOND(0.75) }

    data class Profile(
        val collections: Map<Crop, Long>,
        val farmingXp: Double,
        val levelCap: Int,
        val anitaLevel: Int,
        val medalsNewestFirst: List<Medal>,
        val tier12Minions: Int,
    )

    data class Bonus(val farmingLevel: Double, val anita: Double, val medals: Double, val minions: Double) {
        val total: Double get() = farmingLevel + anita + medals + minions
    }

    data class Weight(val crops: Map<Crop, Double>, val bonus: Bonus) {
        val cropTotal: Double get() = crops.values.sum()
        val total: Double get() = cropTotal + bonus.total
    }

    sealed interface Lookup {
        data class Found(val profile: Profile) : Lookup
        data object ProfileMissing : Lookup
        data object CollectionsHidden : Lookup
    }

    const val MAX_MEDALS = 1_000
    private const val FARMING_50_XP = 55_172_425.0
    private const val FARMING_60_XP = 111_672_425.0
    private const val FARMING_50_BONUS = 100.0
    private const val FARMING_60_BONUS = 250.0
    private const val MAX_LEVEL_CAP = 10
    private const val ANITA_WEIGHT_PER_LEVEL = 2.0
    private const val MINION_WEIGHT = 5.0

    private val factors = EnumMap<Crop, Double>(Crop::class.java).apply {
        put(Crop.WHEAT, 100_000.0)
        put(Crop.CARROT, 300_000.0)
        put(Crop.POTATO, 298_328.17)
        put(Crop.CANE, 198_885.45)
        put(Crop.NETHER_WART, 248_606.81)
        put(Crop.PUMPKIN, 99_236.12)
        put(Crop.MELON, 488_435.88)
        put(Crop.MUSHROOM, 90_944.27)
        put(Crop.COCOA, 276_733.75)
        put(Crop.CACTUS, 178_730.65)
        put(Crop.MOONFLOWER, 200_000.0)
        put(Crop.SUNFLOWER, 200_000.0)
        put(Crop.WILD_ROSE, 200_000.0)
    }

    private val collectionIds = Crop.entries.associateWith { if (it == Crop.MUSHROOM) "MUSHROOM_COLLECTION" else it.marketId }

    private val tier12Minions = setOf(
        "WHEAT_12", "CARROT_12", "POTATO_12", "PUMPKIN_12", "MELON_12", "MUSHROOM_12", "COCOA_12", "CACTUS_12",
        "SUGAR_CANE_12", "NETHER_WARTS_12",
    )

    private val contestKey = Regex("""^(\d+):(\d+)_(\d+):.+$""")

    fun factor(crop: Crop): Double = factors.getValue(crop)

    fun lookup(root: JsonObject, uuid: String, profileName: String?): Lookup {
        val profile = profileName?.let { SkyBlockProfiles.named(root, it) }
            ?: SkyBlockProfiles.selected(root)
            ?: return Lookup.ProfileMissing
        val memberKey = SkyBlockProfiles.memberKey(uuid)
        val member = profile.obj("members")?.entries?.firstOrNull { SkyBlockProfiles.memberKey(it.key) == memberKey }?.value as? JsonObject
            ?: return Lookup.ProfileMissing
        val collection = member.obj("collection") ?: return Lookup.CollectionsHidden
        val collections = collectionIds.mapValues { (_, id) -> collection.number(id)?.toLong() ?: 0L }
        val playerData = member.obj("player_data")
        val jacob = member.obj("jacobs_contest")
        val perks = jacob?.obj("perks")
        return Lookup.Found(Profile(
            collections = collections,
            farmingXp = playerData?.obj("experience")?.number("SKILL_FARMING") ?: 0.0,
            levelCap = perks?.number("farming_level_cap")?.toInt() ?: 0,
            anitaLevel = perks?.number("double_drops")?.toInt() ?: 0,
            medalsNewestFirst = medals(jacob?.obj("contests")),
            tier12Minions = (playerData?.get("crafted_generators") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.count { it in tier12Minions } ?: 0,
        ))
    }

    fun weight(profile: Profile): Weight = Weight(cropWeights(profile.collections), bonus(profile))

    fun cropWeights(collections: Map<Crop, Long>): Map<Crop, Double> {
        val weights = EnumMap<Crop, Double>(Crop::class.java)
        for (crop in Crop.entries) weights[crop] = (collections[crop] ?: 0L) / factor(crop)
        val total = weights.values.sum()
        if (total <= 0.0) return weights
        val doubleBreak = weights.getValue(Crop.CACTUS) + weights.getValue(Crop.CANE)
        val mushrooms = (collections[Crop.MUSHROOM] ?: 0L).toDouble()
        val mushroomFactor = factor(Crop.MUSHROOM)
        weights[Crop.MUSHROOM] = doubleBreak / total * (mushrooms / (2 * mushroomFactor)) +
            (total - doubleBreak) / total * (mushrooms / mushroomFactor)
        return weights
    }

    fun bonus(profile: Profile): Bonus {
        val farmingLevel = when {
            profile.farmingXp >= FARMING_60_XP && profile.levelCap >= MAX_LEVEL_CAP -> FARMING_60_BONUS
            profile.farmingXp >= FARMING_50_XP -> FARMING_50_BONUS
            else -> 0.0
        }
        return Bonus(
            farmingLevel = farmingLevel,
            anita = profile.anitaLevel * ANITA_WEIGHT_PER_LEVEL,
            medals = profile.medalsNewestFirst.take(MAX_MEDALS).sumOf { it.weight },
            minions = profile.tier12Minions * MINION_WEIGHT,
        )
    }

    suspend fun fetch(
        api: HypixelApi,
        pvClient: GsmPvClient?,
        name: String,
        uuid: String,
        profileName: String?,
    ): ApiResult<Lookup> = load(
        name = name,
        uuid = uuid,
        profileName = profileName,
        fetchGsm = pvClient?.let { client -> { target -> client.profile(target) } },
        hasPersonalKey = { api.keyState() is HypixelKey.State.Present },
        fetchPersonal = {
            when (val result = api.profiles(uuid)) {
                is ApiResult.Ok -> ApiResult.Ok(lookup(result.value, uuid, profileName))
                ApiResult.NoKey -> ApiResult.NoKey
                is ApiResult.Failed -> result
            }
        },
    )

    internal suspend fun load(
        name: String,
        uuid: String,
        profileName: String?,
        fetchGsm: (suspend (String) -> ApiResult<GsmPvResponse>)?,
        hasPersonalKey: () -> Boolean,
        fetchPersonal: suspend () -> ApiResult<Lookup>,
    ): ApiResult<Lookup> {
        if (fetchGsm == null) return if (hasPersonalKey()) fetchPersonal() else ApiResult.NoKey
        return when (val primary = fetchGsm(name)) {
            is ApiResult.Ok -> {
                val root = JsonObject(mapOf("profiles" to primary.value.profiles))
                ApiResult.Ok(lookup(root, primary.value.player.uuid, profileName))
            }
            ApiResult.NoKey -> if (hasPersonalKey()) fetchPersonal() else ApiResult.NoKey
            is ApiResult.Failed -> if (ProfileLoader.shouldFallback(primary) && hasPersonalKey()) fetchPersonal() else primary
        }
    }

    private fun medals(contests: JsonObject?): List<Medal> {
        if (contests == null) return emptyList()
        return contests.entries.mapNotNull { (key, value) ->
            val medal = (value as? JsonObject)?.string("claimed_medal")
                ?.let { name -> Medal.entries.firstOrNull { it.name.equals(name, true) } } ?: return@mapNotNull null
            val day = contestKey.matchEntire(key)?.destructured?.let { (year, month, dayOfMonth) ->
                year.toLong() * 10_000 + month.toLong() * 100 + dayOfMonth.toLong()
            } ?: return@mapNotNull null
            day to medal
        }.sortedWith(compareByDescending<Pair<Long, Medal>> { it.second.weight }.thenByDescending { it.first })
            .map { it.second }
    }

    private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull
        ?.takeIf { it.isFinite() }
}
