package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.world.level.block.state.BlockState

internal object PacketEvents {
    @JvmStatic
    fun onServerPing(id: Int) {
        if (id == 0 || !GsmMod.events.hasSubscribers<ServerTickEvent>()) return
        GsmMod.events.post(ServerTickEvent)
    }

    @JvmStatic
    fun onPongResponse(sentAtMs: Long) {
        GsmMod.ping.onPongReceived(sentAtMs)
    }

    @JvmStatic
    fun onSoundPacket(packet: ClientboundSoundPacket) {
        if (!GsmMod.events.hasSubscribers<SoundPacketEvent>()) return
        val id = packet.sound.value().location()
        GsmMod.events.post(SoundPacketEvent(id, packet.source, packet.x, packet.y, packet.z, packet.volume, packet.pitch))
    }

    @JvmStatic
    fun hasBlockUpdateSubscribers(): Boolean = GsmMod.events.hasSubscribers<BlockUpdateEvent>()

    @JvmStatic
    fun onBlockUpdate(level: ClientLevel?, pos: BlockPos, newState: BlockState) {
        if (level == null || !GsmMod.events.hasSubscribers<BlockUpdateEvent>()) return
        val immutable = pos.immutable()
        val oldState = level.getBlockState(immutable)
        GsmMod.events.post(BlockUpdateEvent(immutable, oldState, newState))
    }

    @JvmStatic
    fun onServerTeleport(packet: ClientboundPlayerPositionPacket) {
        if (!GsmMod.events.hasSubscribers<ServerTeleportEvent>()) return
        val change = packet.change()
        val pos = change.position()
        GsmMod.events.post(ServerTeleportEvent(pos.x, pos.y, pos.z, change.yRot(), change.xRot(), packet.relatives()))
    }
}
