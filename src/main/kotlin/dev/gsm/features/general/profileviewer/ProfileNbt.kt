package dev.gsm.features.general.profileviewer

import dev.gsm.core.skyblock.SkyBlockItemData
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtAccounter
import net.minecraft.nbt.NbtException
import net.minecraft.nbt.NbtIo
import net.minecraft.nbt.ReportedNbtException
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Base64

internal data class LegacyItem(
    val skyBlockId: String?,
    val count: Int,
    val name: String,
    val lore: List<String>,
    val extra: CompoundTag,
    val skullTexture: String?,
    val color: Int?,
    val glint: Boolean,
    val legacyItemId: Int? = null,
)

internal sealed interface DecodedInventory {
    data class Items(val slots: List<LegacyItem?>) : DecodedInventory
    data class Unreadable(val reason: String) : DecodedInventory
}

internal object ProfileNbt {
    private const val MAX_NBT_BYTES = 16L * 1024 * 1024

    fun decode(encoded: String): DecodedInventory {
        val bytes = try {
            Base64.getMimeDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return DecodedInventory.Unreadable("bad base64")
        }
        return decode(bytes)
    }

    fun decode(bytes: ByteArray): DecodedInventory {
        val root = try {
            NbtIo.readCompressed(ByteArrayInputStream(bytes), NbtAccounter.create(MAX_NBT_BYTES))
        } catch (_: IOException) {
            return DecodedInventory.Unreadable("bad nbt")
        } catch (_: NbtException) {
            return DecodedInventory.Unreadable("bad nbt")
        } catch (_: ReportedNbtException) {
            return DecodedInventory.Unreadable("bad nbt")
        }
        val list = root.getListOrEmpty("i")
        SkyBlockItemData.id(root)?.let { return DecodedInventory.Items(listOf(bareItem(it, root))) }
        return DecodedInventory.Items((0 until list.size).map { index -> list.getCompound(index).orElse(null)?.let(::item) })
    }

    private fun bareItem(id: String, extra: CompoundTag) =
        LegacyItem(id, 1, "", emptyList(), extra, skullTexture = null, color = null, glint = false)

    fun item(tag: CompoundTag): LegacyItem? {
        if (tag.isEmpty) return null
        val data = tag.getCompoundOrEmpty("tag")
        val display = data.getCompoundOrEmpty("display")
        val loreTag = display.getListOrEmpty("Lore")
        val extra = data.getCompoundOrEmpty("ExtraAttributes")
        return LegacyItem(
            skyBlockId = SkyBlockItemData.id(extra),
            count = tag.getByteOr("Count", 1).toInt().coerceAtLeast(1),
            name = display.getStringOr("Name", ""),
            lore = (0 until loreTag.size).mapNotNull { loreTag.getString(it).orElse(null) },
            extra = extra,
            skullTexture = skullTexture(data),
            color = display.getInt("color").orElse(null),
            glint = data.contains("ench"),
            legacyItemId = tag.getShort("id").orElse(null)?.toInt()?.takeIf { it > 0 },
        )
    }

    private fun skullTexture(data: CompoundTag): String? {
        val textures = data.getCompoundOrEmpty("SkullOwner").getCompoundOrEmpty("Properties").getListOrEmpty("textures")
        if (textures.isEmpty()) return null
        return textures.getCompound(0).orElse(null)?.getString("Value")?.orElse(null)?.takeIf(String::isNotBlank)
    }
}
