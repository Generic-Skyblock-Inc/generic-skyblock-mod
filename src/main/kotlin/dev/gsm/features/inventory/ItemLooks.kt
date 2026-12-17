package dev.gsm.features.inventory

import dev.gsm.util.SortedMapStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import net.minecraft.ChatFormatting
import net.minecraft.core.RegistryAccess
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.item.equipment.trim.ArmorTrim
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

@Serializable
internal data class ItemLook(
    val name: String? = null,
    val nameColor: Int? = null,
    val dye: Int? = null,
    val trim: ItemTrim? = null,
) {
    val customName: Component? by lazy(LazyThreadSafetyMode.PUBLICATION) { name?.let { ItemNameFormat.parse(it, nameColor) } }

    val isEmpty: Boolean get() = name == null && nameColor == null && dye == null && trim == null

    fun cleaned(): ItemLook? = ItemLook(
        name = name?.let(ItemNameFormat::clean),
        nameColor = nameColor?.takeIf(::isRgb),
        dye = dye?.takeIf(::isRgb),
        trim = trim?.takeIf(ItemTrim::valid),
    ).takeUnless(ItemLook::isEmpty)

    private fun isRgb(color: Int) = color in 0..0xFFFFFF
}

@Serializable
internal data class ItemTrim(val pattern: String, val material: String) {
    @Transient
    private var resolvedFor: RegistryAccess? = null

    @Transient
    private var resolved: ArmorTrim? = null

    fun valid(): Boolean = Identifier.tryParse(pattern) != null && Identifier.tryParse(material) != null

    fun resolve(access: RegistryAccess): ArmorTrim? {
        if (resolvedFor === access) return resolved
        val patternKey = Identifier.tryParse(pattern)?.let { ResourceKey.create(Registries.TRIM_PATTERN, it) }
        val materialKey = Identifier.tryParse(material)?.let { ResourceKey.create(Registries.TRIM_MATERIAL, it) }
        val patternHolder = patternKey?.let { access.lookupOrThrow(Registries.TRIM_PATTERN).get(it).orElse(null) }
        val materialHolder = materialKey?.let { access.lookupOrThrow(Registries.TRIM_MATERIAL).get(it).orElse(null) }
        resolved = if (patternHolder != null && materialHolder != null) ArmorTrim(materialHolder, patternHolder) else null
        resolvedFor = access
        return resolved
    }
}

internal object ItemNameFormat {
    const val MAX_LENGTH = 160
    private val base: Style = Style.EMPTY.withItalic(false).withColor(ChatFormatting.WHITE)

    fun parse(text: String, color: Int? = null): MutableComponent {
        val root = Component.empty().withStyle(color?.let(base::withColor) ?: base)
        var style = Style.EMPTY
        val segment = StringBuilder()
        fun flush() {
            if (segment.isEmpty()) return
            root.append(Component.literal(segment.toString()).withStyle(style))
            segment.setLength(0)
        }
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char == '&' || char == '§') {
                val hex = hexAt(text, index + 1)
                val formatting = text.getOrNull(index + 1)?.let(ChatFormatting::getByCode)
                if (hex != null) {
                    flush()
                    style = Style.EMPTY.withColor(hex)
                    index += 8
                    continue
                }
                if (formatting != null) {
                    flush()
                    style = style.applyLegacyFormat(formatting)
                    index += 2
                    continue
                }
            }
            segment.append(char)
            index++
        }
        flush()
        return root
    }

    fun recolored(plain: String, color: Int): MutableComponent = Component.literal(plain).withStyle(base.withColor(color))

    fun clean(text: String): String? {
        val visible = StringBuilder()
        text.codePoints().filter { !Character.isISOControl(it) && Character.getType(it) != Character.SURROGATE.toInt() }.forEach(visible::appendCodePoint)
        return clip(visible.toString()).takeIf { parse(it).string.isNotBlank() }
    }

    fun clip(text: String): String {
        if (text.length <= MAX_LENGTH) return text
        return text.substring(0, if (Character.isHighSurrogate(text[MAX_LENGTH - 1])) MAX_LENGTH - 1 else MAX_LENGTH)
    }

    private fun hexAt(text: String, at: Int): Int? {
        if (text.getOrNull(at) != '#' || at + 7 > text.length) return null
        val digits = text.substring(at + 1, at + 7)
        if (!digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return digits.toInt(16)
    }
}

internal class ItemLookStore(private val path: Path, private val writer: Executor, private val failed: (IOException) -> Unit) {
    private val data = object : SortedMapStore<ItemLook>(path, "gsm-item-looks-", ItemLook.serializer(), Map<String, ItemLook>::isEmpty) {
        override fun validate(value: Map<String, ItemLook>) = require(value.size <= MAX_ENTRIES) { "Too many customized items" }
    }
    private val pending = AtomicReference<Map<String, ItemLook>?>()

    @Volatile
    var looks: Map<String, ItemLook> = emptyMap()
        private set

    fun load() {
        if (Files.isRegularFile(path) && Files.size(path) > MAX_FILE_BYTES) throw IOException("${path.fileName} is larger than $MAX_FILE_BYTES bytes")
        looks = data.load().mapNotNull { (uuid, look) -> look.cleaned()?.takeIf { ItemProtectionStore.validUuid(uuid) }?.let { uuid to it } }.toMap()
    }

    operator fun get(uuid: String): ItemLook? = looks[uuid]

    fun accepts(uuid: String): Boolean = uuid in looks || looks.size < MAX_ENTRIES

    fun put(uuid: String, look: ItemLook?) {
        require(ItemProtectionStore.validUuid(uuid)) { "Invalid item uuid" }
        val clean = look?.cleaned()
        if (looks[uuid] == clean || clean != null && !accepts(uuid)) return
        looks = if (clean == null) looks - uuid else looks + (uuid to clean)
    }

    fun save() {
        if (pending.getAndSet(looks) != null) return
        writer.execute {
            val snapshot = pending.getAndSet(null) ?: return@execute
            try {
                data.save(snapshot)
            } catch (error: IOException) {
                failed(error)
            }
        }
    }

    companion object {
        const val MAX_ENTRIES = 5000
        const val MAX_FILE_BYTES = 8L * 1024 * 1024
    }
}
