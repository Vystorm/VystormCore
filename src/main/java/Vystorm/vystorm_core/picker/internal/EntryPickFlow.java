package Vystorm.vystorm_core.picker.internal;

import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.picker.EntryPick;
import Vystorm.vystorm_core.picker.PickEnd;
import Vystorm.vystorm_core.picker.PickFlow;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.PickReturn;
import java.util.List;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/** One running item or registry pick (0.74.0): the pick, where it returns to, the model and how it is shown. Server thread. Core-internal. */
public final class EntryPickFlow implements PickFlow {
    final Plugin owner;
    final Player viewer;
    final EntryPick pick;
    final PickReturn back;
    final EntryPickModel model;
    /** Copies of the stacks of the inventory tab (same order as {@code model.held()}). */
    final List<ItemStack> heldStacks;
    final String token;
    final long startedAt;
    final Consumer<EntryPickFlow> canceller;
    long lastActivity;
    PlayerPickFlow.Route route = PlayerPickFlow.Route.NONE;
    EntryPickChest chest;
    boolean ended;
    PickEnd end;
    Object error;
    boolean handingOver;
    int nativeSession;
    long teleportedAt;
    boolean prompting;

    EntryPickFlow(Plugin owner, Player viewer, EntryPick pick, PickReturn back, EntryPickModel model, List<ItemStack> heldStacks, String token,
                  long now, Consumer<EntryPickFlow> canceller) {
        this.owner = owner;
        this.viewer = viewer;
        this.pick = pick;
        this.back = back;
        this.model = model;
        this.heldStacks = List.copyOf(heldStacks);
        this.token = token;
        this.startedAt = now;
        this.lastActivity = now;
        this.canceller = canceller;
    }

    @Override public Plugin owner() { return owner; }
    @Override public Player viewer() { return viewer; }
    @Override public PickKind kind() { return pick.kind() == RegistryKind.ITEM ? PickKind.ITEM : PickKind.ENTRY; }
    @Override public long startedAt() { return startedAt; }
    @Override public boolean active() { return !ended; }

    @Override public boolean cancel() {
        if (ended) return false;
        canceller.accept(this);
        return true;
    }

    public EntryPickModel model() { return model; }
    public EntryPick pick() { return pick; }
    public PlayerPickFlow.Route route() { return route; }
    public PickEnd end() { return end; }
}
