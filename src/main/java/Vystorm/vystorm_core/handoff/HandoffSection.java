package Vystorm.vystorm_core.handoff;

import org.bukkit.entity.Player;

import java.util.function.Function;

/**
 * One plugin's part of a player's network data (one row per player in {@code vcore_player_data}). Get it from
 * {@link PlayerHandoff#register}; set the two handlers once in {@code onEnable}.
 *
 * <p>Both handlers run on the player's thread (the main thread on Paper, Purpur and Spigot).
 *
 * @param <T> section value type
 * @since 0.88.0
 */
public interface HandoffSection<T> {
    /** Called with the player's data once this server owns him, before your own join handlers run. */
    @FunctionalInterface
    interface LoadHandler<T> {
        /**
         * @param player the joining (or already online) player
         * @param data   the stored value, or {@code null} for {@link LoadSource#LOCAL} and {@link LoadSource#FIRST_JOIN}
         * @param source why it is called
         */
        void load(Player player, T data, LoadSource source);
    }

    /** Owning plugin's name in lower case. */
    String owner();

    /** Section key ({@code [a-z0-9_.-]{1,64}}). */
    String key();

    /** Schema number of the values this plugin writes now. */
    int schema();

    /** Sets the load handler (replaces an earlier one). */
    HandoffSection<T> onLoad(LoadHandler<T> handler);

    /**
     * Sets the snapshot taken when the player is saved (autosave of dirty sections, server switch, quit, stop).
     * Return a copy of the current value; {@code null} means "nothing to write" and keeps the stored row.
     */
    HandoffSection<T> onSave(Function<Player, T> snapshot);

    /** Marks the section of this player as changed, so the next autosave writes it. Any thread. */
    void dirty(Player player);
}
