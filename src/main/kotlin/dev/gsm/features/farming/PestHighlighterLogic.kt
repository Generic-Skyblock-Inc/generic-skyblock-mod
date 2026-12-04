package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.cleanText
import java.util.Base64

internal object PestHighlighterLogic {
    enum class Pest(val displayName: String, val crop: Crop?, val textures: Set<String>) {
        FLY("Fly", Crop.WHEAT, setOf("9d90e777826a52461368e26d1b2e19bfa1ba582d602483e545f4124d0f731842")),
        MOSQUITO("Mosquito", Crop.CANE, setOf("52a9fe05bc663efcd12e56a3ccc5ec035bf577b78708548b6f4ffcf1d30eccfe")),
        CRICKET("Cricket", Crop.CARROT, setOf("a24c69f96ce556221e195c8ef2bfad71ebf7f95f5ae914a484a8d0ec21672674")),
        LOCUST("Locust", Crop.POTATO, setOf("4b24a482a32db1ea78fb98060b0c2fa4a373cbd18a68edddeb7419455a59cda9")),
        EARTHWORM("Earthworm", Crop.MELON, setOf(
            "6403ba4027a333d8d2fd32ab59d1cfdbaa7d908d80d2381db2a69cbe65450ad8",
            "fd40aa50905235b628e7379eb31fa45cd41b503f09721db3c437fcee39207dfc",
        )),
        RAT("Rat", Crop.PUMPKIN, setOf("a8abb471db0ab78703011979dc8b40798a941f3a4dec3ec61cbeec2af8cffe8")),
        MOTH("Moth", Crop.COCOA, setOf("65485c4b34e5b5470be94de100e61f7816f81bc5a11dfdf0eccf890172da5d0a")),
        BEETLE("Beetle", Crop.NETHER_WART, setOf("70a1e836bf1968b2eaa4837227a19204f17295d870ee9e754bd6b6d60ddbed3c")),
        MITE("Mite", Crop.CACTUS, setOf("be6baf6431a9daa2ca604d5a3c26e9a761d5952f0817174a4fe0b764616e21ff")),
        SLUG("Slug", Crop.MUSHROOM, setOf("7a79d0fd677b54530961117ef84adc206e2cc5045c1344d61d776bf8ac2fe1ba")),
        FIREFLY("Firefly", Crop.MOONFLOWER, setOf(
            "4ce79e90adf34718f313ec24d6c6135b69b3788c618498446ccc83ca640c0b14",
            "3e52782d7f2aaee8af5ba2928fec7885e94879334c2296bc9e7e2dbc5418e58f",
        )),
        DRAGONFLY("Dragonfly", Crop.SUNFLOWER, setOf("254aff4c0b2dce3a672349cc0ee9e6f3a9deebe4b3556e84611eca250a7821bf")),
        PRAYING_MANTIS("Praying Mantis", Crop.WILD_ROSE, setOf("1e04bb6367caa4e88f5fd0ee80f0745d137a6060223dbbc42a16471fdf64bb83")),
        FIELD_MOUSE("Field Mouse", null, setOf("f379e09252817314bd0b694f7d53b48af2c7fa8499109802a41bb294d2f93e3e")),
        LUNAR_MOTH("Lunar Moth", null, setOf("bee4fcc5aac27bdbb0be210df08b05bca5aebc89bf2821f608a55fd2cf0434be")),
    }

    enum class Highlight { PEST, CONTEST, VINYL }

    enum class StereoMark { CONTEST_VINYL, CONTEST_VINYL_PLAYING }

    data class VinylItem(val id: String?, val lore: List<String>)

    const val STEREO_TITLE = "Stereo Harmony"

    private val byTexture = Pest.entries.flatMap { pest -> pest.textures.map { it to pest } }.toMap()
    private val byName = Pest.entries.associateBy { it.displayName }
    private val texturePattern = Regex("""textures\.minecraft\.net/texture/([a-f0-9]+)""")
    private val nametagPattern = Regex(
        """(?:\[Lv\d+]\s*)?(?:[^\w\s]+\s+)?(\p{L}[\p{L} ]*?)(?:\s+ᛤ)?\s+[\d,.]+[kKmMbB]?(?:/[\d,.]+[kKmMbB]?)?\s*❤""",
    )
    private val vinylPest = Regex("""^When playing, (.+?) Pests.*""")
    private val vinyls = mapOf(
        "VINYL_PRETTY_FLY" to Crop.WHEAT,
        "VINYL_BUZZIN_BEATS" to Crop.CANE,
        "VINYL_CRICKET_CHOIR" to Crop.CARROT,
        "VINYL_CICADA_SYMPHONY" to Crop.POTATO,
        "VINYL_EARTHWORM_ENSEMBLE" to Crop.MELON,
        "VINYL_RODENT_REVOLUTION" to Crop.PUMPKIN,
        "VINYL_WINGS_OF_HARMONY" to Crop.COCOA,
        "VINYL_BEETLE" to Crop.NETHER_WART,
        "VINYL_DYNAMITES" to Crop.CACTUS,
        "VINYL_SLOW_AND_GROOVY" to Crop.MUSHROOM,
        "VINYL_FIREFLY" to Crop.MOONFLOWER,
        "VINYL_IMAGINE_DRAGONFLIES" to Crop.SUNFLOWER,
        "VINYL_PRAY_FOR_ME" to Crop.WILD_ROSE,
    )

    fun pestFromTexture(property: String): Pest? {
        val decoded = try {
            Base64.getDecoder().decode(property.trim()).decodeToString()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val hash = texturePattern.find(decoded)?.groupValues?.get(1) ?: return null
        return byTexture[hash]
    }

    fun pestFromNametag(raw: String): Pest? {
        val name = nametagPattern.matchEntire(cleanText(raw))?.groupValues?.get(1) ?: return null
        return Pest.entries.firstOrNull { it.displayName.equals(name, ignoreCase = true) }
    }

    fun vinylCrop(vinylId: String?): Crop? = vinylId?.let(vinyls::get)

    fun highlight(pest: Pest, contestCrop: Crop?, vinylCrop: Crop?): Highlight = when {
        contestCrop != null -> if (pest.crop == contestCrop) Highlight.CONTEST else Highlight.PEST
        vinylCrop != null && pest.crop == vinylCrop -> Highlight.VINYL
        else -> Highlight.PEST
    }

    fun playingVinyl(items: List<VinylItem>): String? =
        items.firstOrNull { item -> item.lore.any { cleanText(it) == "Click to stop playing!" } }?.id?.takeIf(String::isNotBlank)

    fun stereoMark(lore: List<String>, contestCrop: Crop?): StereoMark? {
        if (contestCrop == null) return null
        val pest = lore.firstNotNullOfOrNull { vinylPest.matchEntire(cleanText(it))?.groupValues?.get(1)?.trim() }
            ?.let(byName::get) ?: return null
        if (pest.crop != contestCrop) return null
        val playing = lore.any { "PLAYING" in cleanText(it) }
        return if (playing) StereoMark.CONTEST_VINYL_PLAYING else StereoMark.CONTEST_VINYL
    }
}
