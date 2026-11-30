package dev.gsm.core.event

import io.netty.channel.Channel
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import net.minecraft.client.Minecraft
import net.minecraft.network.Connection
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket
import org.slf4j.Logger

internal typealias ParticlePacketListener = (packet: ClientboundLevelParticlesPacket, isCurrent: () -> Boolean) -> Unit

internal class ParticlePacketTap(private val logger: Logger, private val purpose: String) {
    private class Attachment(val channel: Channel, val handler: ChannelInboundHandlerAdapter)

    @Volatile
    private var attachment: Attachment? = null
    private var attempted = false

    fun attach(client: Minecraft, listener: ParticlePacketListener) {
        if (attempted) return
        val connection = client.connection?.connection ?: return
        attempted = true
        try {
            val channel = Connection::class.java.getDeclaredField("channel").apply { isAccessible = true }.get(connection) as? Channel
                ?: error("Missing $purpose connection channel")
            val target = channel.pipeline().context(connection)?.name() ?: error("Missing $purpose packet handler")
            attach(channel, target, listener)
        } catch (failure: ReflectiveOperationException) {
            logger.warn("Could not observe $purpose packets", failure)
        } catch (failure: IllegalStateException) {
            logger.warn("Could not attach the $purpose listener", failure)
        } catch (failure: NoSuchElementException) {
            logger.debug("The connection closed before the $purpose listener was attached", failure)
        }
    }

    fun attach(channel: Channel, beforeHandler: String, listener: ParticlePacketListener) {
        detach()
        attempted = true
        val handler = ForwardingHandler(listener)
        channel.pipeline().addBefore(beforeHandler, null, handler)
        attachment = Attachment(channel, handler)
    }

    fun detach() {
        attempted = false
        val current = attachment ?: return
        attachment = null
        if (current.channel.isOpen) {
            current.channel.eventLoop().execute {
                val pipeline = current.channel.pipeline()
                if (pipeline.context(current.handler) != null) pipeline.remove(current.handler)
            }
        }
    }

    private inner class ForwardingHandler(private val listener: ParticlePacketListener) : ChannelInboundHandlerAdapter() {
        private val isCurrent = { attachment?.handler === this }
        private var reportedFailure = false

        override fun channelRead(context: ChannelHandlerContext, message: Any) {
            if (isCurrent()) {
                try {
                    when (message) {
                        is ClientboundLevelParticlesPacket -> listener(message, isCurrent)
                        is ClientboundBundlePacket -> for (packet in message.subPackets()) {
                            if (packet is ClientboundLevelParticlesPacket) listener(packet, isCurrent)
                        }
                    }
                } catch (failure: Exception) {
                    report(failure)
                }
            }
            context.fireChannelRead(message)
        }

        private fun report(failure: Exception) {
            if (reportedFailure) {
                logger.debug("Could not read a $purpose particle packet", failure)
            } else {
                reportedFailure = true
                logger.warn("Could not read a $purpose particle packet", failure)
            }
        }
    }
}
