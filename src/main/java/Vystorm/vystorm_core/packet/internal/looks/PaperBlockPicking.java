package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import org.bukkit.block.Block;
import org.bukkit.event.Cancellable;
import org.bukkit.event.player.PlayerEvent;

/** Loaded only on servers providing the Paper pick event. */
final class PaperBlockPicking {
    static void start(BlockPicking picks) {
        try {
            var type = Class.forName("io.papermc.paper.event.player.PlayerPickBlockEvent").asSubclass(PlayerEvent.class);
            var getBlock = type.getMethod("getBlock");
            main.getApi().priority().stages().handle(main.getPlugin(), type, EventStage.ACT, event -> {
                if (picks.empty()) return;
                try {
                    var block = (Block)getBlock.invoke(event);
                    if (picks.pick(event.getPlayer(), block.getWorld().getUID(), block.getX(), block.getY(), block.getZ()))
                        ((Cancellable)event).setCancelled(true);
                } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            });
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }
}
