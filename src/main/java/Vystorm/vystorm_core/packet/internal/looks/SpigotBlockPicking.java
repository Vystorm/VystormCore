package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.packet.internal.view.ViewerSlot;
import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/** Reads coordinates on Netty and schedules each pick for validation on the server thread. */
final class SpigotBlockPicking {
    private final Class<?> packet = Class.forName("net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket");
    private final Method pos = packet.getMethod("pos");
    private final Method x = pos.getReturnType().getMethod("getX"), y = pos.getReturnType().getMethod("getY"),
            z = pos.getReturnType().getMethod("getZ");
    private final Plugin core;
    private final BlockPicking picks;

    SpigotBlockPicking(Plugin core, BlockPicking picks) throws ReflectiveOperationException {
        this.core = core;
        this.picks = picks;
    }

    boolean read(ViewerSlot viewer, Object msg, io.netty.channel.ChannelHandlerContext ctx) throws ReflectiveOperationException {
        if (!packet.isInstance(msg)) return false;
        var world = viewer.state.layer();
        Object at = pos.invoke(msg);
        int bx = (int)x.invoke(at), by = (int)y.invoke(at), bz = (int)z.invoke(at);
        try {
            Vystorm.vystorm_core.schedule.TaskGroup.of(core, "looks").entity(viewer.player, () -> {
                if (viewer.state.layer() != world || picks.pick(viewer.player, world.world(), bx, by, bz)) return;
                ctx.executor().execute(() -> {
                    if (ctx.channel().isActive() && viewer.state.layer() == world) ctx.fireChannelRead(msg);
                });
            });
        } catch (org.bukkit.plugin.IllegalPluginAccessException disabled) {
            return false;
        }
        return true;
    }
}
