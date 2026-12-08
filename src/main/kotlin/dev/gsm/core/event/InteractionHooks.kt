package dev.gsm.core.event

import dev.gsm.GsmMod
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import org.slf4j.LoggerFactory

object InteractionHooks {
    private val logger = LoggerFactory.getLogger(InteractionHooks::class.java)
    private var reportedFailure = false

    @JvmStatic
    fun cancelBlockUse(player: LocalPlayer, hand: InteractionHand, hit: BlockHitResult): Boolean {
        if (!GsmMod.events.hasSubscribers<BlockInteractEvent>()) return false
        return postCancellable(GsmMod.events, BlockInteractEvent(player, hand, hit)) { it.cancelled }
    }

    @JvmStatic
    fun cancelEntityInteract(player: Player, entity: Entity, hit: EntityHitResult, hand: InteractionHand): Boolean {
        if (!GsmMod.events.hasSubscribers<EntityInteractEvent>()) return false
        return postCancellable(GsmMod.events, EntityInteractEvent(player, entity, hit, hand)) { it.cancelled }
    }

    @JvmStatic
    fun cancelEntityAttack(player: Player, entity: Entity): Boolean {
        if (!GsmMod.events.hasSubscribers<EntityAttackEvent>()) return false
        return postCancellable(GsmMod.events, EntityAttackEvent(player, entity)) { it.cancelled }
    }

    @JvmStatic
    fun cancelItemUse(player: Player, hand: InteractionHand): Boolean {
        if (!GsmMod.events.hasSubscribers<ItemUseEvent>()) return false
        return postCancellable(GsmMod.events, ItemUseEvent(player, hand)) { it.cancelled }
    }

    @JvmStatic
    fun cancelContainerClick(containerId: Int, slot: Int, button: Int, input: ContainerInput, player: Player): Boolean {
        if (!GsmMod.events.hasSubscribers<ContainerClickEvent>()) return false
        return postCancellable(GsmMod.events, ContainerClickEvent(containerId, slot, button, input, player)) { it.cancelled }
    }

    internal fun <T : GsmEvent> postCancellable(events: EventBus, event: T, cancelled: (T) -> Boolean): Boolean = try {
        events.post(event)
        cancelled(event)
    } catch (failure: Exception) {
        report(event, failure)
        false
    }

    private fun report(event: GsmEvent, failure: Exception) {
        val message = "An interaction handler failed for ${event.javaClass.simpleName}"
        if (reportedFailure) {
            logger.debug(message, failure)
        } else {
            reportedFailure = true
            logger.warn(message, failure)
        }
    }
}
