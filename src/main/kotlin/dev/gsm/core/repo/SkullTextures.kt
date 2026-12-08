package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import java.util.Base64

class SkullTextures internal constructor(
    private val hashes: Map<String, String>,
    private val rawTextures: Map<String, String> = emptyMap(),
) {
    fun hash(key: String): String? = hashes[key]

    fun texture(key: String): String? = rawTextures[key]

    fun matches(key: String, textureHash: String?): Boolean = textureHash != null && hashes[key] == textureHash

    companion object {
        private val textureUrl = Regex("""textures\.minecraft\.net/texture/([0-9a-fA-F]+)""")

        fun parse(content: String): SkullTextures {
            val raw = JsonFiles.compactJson.decodeFromString<Map<String, String>>(content)
            val hashes = HashMap<String, String>()
            val textures = HashMap<String, String>()
            for ((key, texture) in raw) {
                val hash = textureHash(texture) ?: continue
                hashes[key] = hash
                textures[key] = canonicalTexture(hash)
            }
            require(hashes.isNotEmpty()) { "No skull textures" }
            return SkullTextures(hashes, textures)
        }

        fun canonicalTexture(hash: String): String {
            val json = """{"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/$hash"}}}"""
            return Base64.getEncoder().encodeToString(json.toByteArray())
        }

        fun normalizeBase64(base64: String): String =
            textureHash(base64)?.let(::canonicalTexture) ?: base64

        fun textureHash(base64: String): String? {
            val decoded = try {
                Base64.getMimeDecoder().decode(base64.trim()).decodeToString()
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
