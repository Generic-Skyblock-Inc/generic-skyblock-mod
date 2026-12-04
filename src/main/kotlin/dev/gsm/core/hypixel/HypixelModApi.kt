package dev.gsm.core.hypixel

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.minecraft.client.Minecraft
import net.minecraft.network.FriendlyByteBuf
import net.minecraft.network.codec.StreamCodec
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket
import net.minecraft.network.protocol.common.custom.CustomPacketPayload
import net.minecraft.resources.Identifier
import org.slf4j.LoggerFactory

data class HypixelLocation(
    val serverName: String,
    val serverType: String?,
    val lobbyName: String?,
    val mode: String?,
    val map: String?,
) {
    val inSkyBlock: Boolean get() = serverType == SKYBLOCK_SERVER_TYPE

    private companion object {
        const val SKYBLOCK_SERVER_TYPE = "SKYBLOCK"
    }
}

internal sealed interface HypixelPacket {
    data object Hello : HypixelPacket
    data class Location(val location: HypixelLocation) : HypixelPacket
}

internal object HypixelRegisterPayload : CustomPacketPayload {
    private val type = CustomPacketPayload.Type<HypixelRegisterPayload>(HypixelModApi.REGISTER)

    override fun type(): CustomPacketPayload.Type<HypixelRegisterPayload> = type
}

internal class HypixelPayloadCodec<B : FriendlyByteBuf>(
    private val delegate: StreamCodec<B, CustomPacketPayload>,
    private val receive: (HypixelPacket) -> Unit,
) : StreamCodec<B, CustomPacketPayload> {
    override fun decode(input: B): CustomPacketPayload {
        HypixelModApi.peek(input)?.let(receive)
        return delegate.decode(input)
    }

    override fun encode(output: B, value: CustomPacketPayload) {
        if (value !== HypixelRegisterPayload) return delegate.encode(output, value)
        output.writeIdentifier(HypixelModApi.REGISTER)
        HypixelModApi.writeRegister(output)
    }
}

object HypixelModApi {
    internal val HELLO: Identifier = Identifier.fromNamespaceAndPath("hypixel", "hello")
    internal val REGISTER: Identifier = Identifier.fromNamespaceAndPath("hypixel", "register")
    internal val LOCATION: Identifier = Identifier.fromNamespaceAndPath("hyevent", "location")
    private const val REGISTER_VERSION = 1
    private const val LOCATION_VERSION = 1
    private const val MAX_EVENT_ID_LENGTH = 20
    private val logger = LoggerFactory.getLogger(HypixelModApi::class.java)
    private var locationListener: ((HypixelLocation) -> Unit)? = null
    private var registerPending = false

    @JvmStatic
    fun <B : FriendlyByteBuf> wrap(codec: StreamCodec<B, CustomPacketPayload>): StreamCodec<B, CustomPacketPayload> =
        HypixelPayloadCodec(codec) { packet -> Minecraft.getInstance().execute { handle(packet) } }

    internal fun register(onLocation: (HypixelLocation) -> Unit) {
        check(locationListener == null) { "hypixel location listener is already registered" }
        locationListener = onLocation
        ClientPlayConnectionEvents.JOIN.register { _, _, _ -> if (registerPending) sendRegister() }
        ClientPlayConnectionEvents.DISCONNECT.register { _, _ -> registerPending = false }
    }

    internal fun peek(input: FriendlyByteBuf): HypixelPacket? {
        val body = FriendlyByteBuf(input.duplicate())
        val id = body.readIdentifier()
        if (id != HELLO && id != LOCATION) return null
        return try {
            decode(id, body)
        } catch (error: RuntimeException) {
            logger.warn("Ignoring malformed Hypixel mod API payload {}", id, error)
            null
        }
    }

    internal fun decode(id: Identifier, body: FriendlyByteBuf): HypixelPacket? {
        if (id == HELLO) return HypixelPacket.Hello
        if (id != LOCATION) return null
        if (!body.readBoolean()) {
            logger.warn("Hypixel mod API refused location updates with error {}", body.readVarInt())
            return null
        }
        if (body.readVarInt() != LOCATION_VERSION) return null
        return HypixelPacket.Location(HypixelLocation(
            serverName = body.readUtf(),
            serverType = body.readNullable { it.readUtf() },
            lobbyName = body.readNullable { it.readUtf() },
            mode = body.readNullable { it.readUtf() },
            map = body.readNullable { it.readUtf() },
        ))
    }

    internal fun writeRegister(output: FriendlyByteBuf) {
        output.writeVarInt(REGISTER_VERSION)
        output.writeVarInt(1)
        output.writeUtf(LOCATION.toString(), MAX_EVENT_ID_LENGTH)
        output.writeVarInt(LOCATION_VERSION)
    }

    private fun handle(packet: HypixelPacket) {
        when (packet) {
            HypixelPacket.Hello -> sendRegister()
            is HypixelPacket.Location -> locationListener?.invoke(packet.location)
        }
    }

    private fun sendRegister() {
        val connection = Minecraft.getInstance().connection
        registerPending = connection == null
        connection?.send(ServerboundCustomPayloadPacket(HypixelRegisterPayload))
    }
}
