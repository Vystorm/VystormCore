package Vystorm.vystorm_core._coreMethods.eventRegulator.internal;

import Vystorm.vystorm_core._coreMethods.eventRegulator.ProtectionProbe;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * The probe events behind {@code api.priority().probe()} (0.91.0) and the way they are fired: through Bukkit with a
 * sealer that runs after every other {@code HIGHEST} listener, or through a detached stage registry in tests.
 * Core-internal (package {@code internal}).
 */
public final class ProtectionProbes {
    private static final ProtectionProbes BUKKIT = new ProtectionProbes(ProtectionProbes::callBukkit, ProtectionProbes::item);

    private final Consumer<Event> fire;
    private final Function<Material, ItemStack> items;

    /**
     * @param fire  calls every listener of the event (Bukkit's plugin manager, or a detached stage registry)
     * @param items the item a placement probe holds
     */
    public ProtectionProbes(Consumer<Event> fire, Function<Material, ItemStack> items) {
        this.fire = Objects.requireNonNull(fire, "fire");
        this.items = Objects.requireNonNull(items, "items");
    }

    /** Fires probes through Bukkit. */
    public static ProtectionProbes bukkit() { return BUKKIT; }

    public boolean mayBreak(Player player, Block block) {
        if (player == null || block == null) return false;
        Break probe = new Break(block, player);
        probe.setDropItems(false);
        probe.setExpToDrop(0);
        return ask(probe);
    }

    public boolean mayPlace(Player player, Block block, Material material) {
        if (player == null || block == null || material == null) return false;
        return ask(new Place(block, player, items.apply(material)));
    }

    public boolean mayInteract(Player player, Block block) {
        if (player == null || block == null) return false;
        return ask(new InteractBlock(player, block));
    }

    public boolean mayInteract(Player player, Entity entity) {
        if (player == null || entity == null) return false;
        return ask(new InteractEntity(player, entity));
    }

    private <E extends Event & Sealable> boolean ask(E probe) {
        try { fire.accept(probe); }
        finally { probe.seal(); }
        return probe.allowed();
    }

    /** A placement probe holds this item (stone for blocks without an item); without a server (unit tests) none. */
    private static ItemStack item(Material material) {
        try { return new ItemStack(material.isItem() ? material : Material.STONE); }
        catch (RuntimeException | LinkageError noServer) { return null; }
    }

    // ------------------------------------------------------------------ Bukkit

    /** One sealer per handler list; re-registered before each probe so it is the last HIGHEST listener. */
    private static final Map<Class<? extends Event>, Listener> SEALERS = new ConcurrentHashMap<>();

    private static void callBukkit(Event probe) {
        Class<? extends Event> root = switch (probe) {
            case BlockBreakEvent ignored -> BlockBreakEvent.class;
            case BlockPlaceEvent ignored -> BlockPlaceEvent.class;
            case PlayerInteractEvent ignored -> PlayerInteractEvent.class;
            default -> PlayerInteractEntityEvent.class;
        };
        Plugin core = core();
        if (core != null && core.isEnabled()) {
            Listener sealer = SEALERS.computeIfAbsent(root, ignored -> new Listener() {});
            HandlerList.unregisterAll(sealer);
            Bukkit.getPluginManager().registerEvent(root, sealer, EventPriority.HIGHEST,
                    (listener, event) -> { if (event instanceof Sealable s) s.seal(); }, core, false);
        }
        Bukkit.getPluginManager().callEvent(probe);
    }

    private static Plugin core() {
        try { return Vystorm.vystorm_core.main.getPlugin(); }
        catch (RuntimeException | LinkageError notLoaded) { return null; }
    }

    // ------------------------------------------------------------------ the events

    /** Records the answer and cancels the probe for every listener after it. */
    interface Sealable extends ProtectionProbe {
        void seal();
    }

    static final class Break extends BlockBreakEvent implements Sealable {
        private boolean sealed, denied;
        Break(Block block, Player player) { super(block, player); }
        @Override public Kind probeKind() { return Kind.BREAK; }
        @Override public void seal() { if (sealed) return; denied = isCancelled(); sealed = true; super.setCancelled(true); }
        @Override public void setCancelled(boolean cancel) { if (sealed) { denied |= cancel; return; } super.setCancelled(cancel); }
        @Override public boolean allowed() { return sealed ? !denied : !isCancelled(); }
    }

    static final class Place extends BlockPlaceEvent implements Sealable {
        private boolean sealed, denied;
        Place(Block block, Player player, ItemStack item) {
            super(block, block.getState(), block.getRelative(BlockFace.DOWN), item, player, true, EquipmentSlot.HAND);
        }
        @Override public Kind probeKind() { return Kind.PLACE; }
        @Override public void seal() { if (sealed) return; denied = isCancelled() || !canBuild(); sealed = true; super.setCancelled(true); }
        @Override public void setCancelled(boolean cancel) { if (sealed) { denied |= cancel; return; } super.setCancelled(cancel); }
        @Override public void setBuild(boolean canBuild) { if (sealed) { denied |= !canBuild; return; } super.setBuild(canBuild); }
        @Override public boolean allowed() { return sealed ? !denied : !isCancelled() && canBuild(); }
    }

    static final class InteractBlock extends PlayerInteractEvent implements Sealable {
        private boolean sealed, denied;
        InteractBlock(Player player, Block block) { super(player, Action.RIGHT_CLICK_BLOCK, null, block, BlockFace.UP, EquipmentSlot.HAND); }
        @Override public Kind probeKind() { return Kind.INTERACT_BLOCK; }
        @Override public void seal() {
            if (sealed) return;
            denied = useInteractedBlock() == Result.DENY;
            sealed = true;
            super.setUseInteractedBlock(Result.DENY);
            super.setUseItemInHand(Result.DENY);
        }
        @Override public void setCancelled(boolean cancel) { if (sealed) { denied |= cancel; return; } super.setCancelled(cancel); }
        @Override public void setUseInteractedBlock(Result result) { if (sealed) { denied |= result == Result.DENY; return; } super.setUseInteractedBlock(result); }
        @Override public void setUseItemInHand(Result result) { if (sealed) return; super.setUseItemInHand(result); }
        @Override public boolean allowed() { return sealed ? !denied : useInteractedBlock() != Result.DENY; }
    }

    static final class InteractEntity extends PlayerInteractEntityEvent implements Sealable {
        private boolean sealed, denied;
        InteractEntity(Player player, Entity entity) { super(player, entity, EquipmentSlot.HAND); }
        @Override public Kind probeKind() { return Kind.INTERACT_ENTITY; }
        @Override public void seal() { if (sealed) return; denied = isCancelled(); sealed = true; super.setCancelled(true); }
        @Override public void setCancelled(boolean cancel) { if (sealed) { denied |= cancel; return; } super.setCancelled(cancel); }
        @Override public boolean allowed() { return sealed ? !denied : !isCancelled(); }
    }
}
