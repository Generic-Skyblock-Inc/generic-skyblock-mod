package dev.gsm.core.repo

import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import java.util.Base64

class SkullTextures internal constructor(private val hashes: Map<String, String>) {
    fun hash(key: String): String? = hashes[key]

    fun matches(key: String, textureHash: String?): Boolean = textureHash != null && hashes[key] == textureHash

    companion object {
        private val textureUrl = Regex("""textures\.minecraft\.net/texture/([0-9a-fA-F]+)""")

        fun parse(content: String): SkullTextures {
            val raw = SkyHanniRepo.json.decodeFromString<Map<String, String>>(content)
            val hashes = raw.mapNotNull { (key, texture) -> textureHash(texture)?.let { key to it } }.toMap()
            require(hashes.isNotEmpty()) { "No skull textures" }
            return SkullTextures(hashes)
        }

        fun textureHash(base64: String): String? {
            val decoded = try {
                Base64.getDecoder().decode(base64.trim()).decodeToString()
            } catch (_: IllegalArgumentException) {
                return null
            }
            return textureUrl.find(decoded)?.groupValues?.get(1)?.lowercase()
        }

        fun headTextureHash(entity: LivingEntity): String? = itemTextureHash(entity.getItemBySlot(EquipmentSlot.HEAD))

        fun itemTextureHash(stack: ItemStack): String? {
            if (stack.isEmpty) return null
            val profile = stack.get(DataComponents.PROFILE)?.partialProfile() ?: return null
            return profile.properties().get("textures").firstNotNullOfOrNull { textureHash(it.value()) }
        }
    }
}
