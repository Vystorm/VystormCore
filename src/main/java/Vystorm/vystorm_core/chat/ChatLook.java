package Vystorm.vystorm_core.chat;

import Vystorm.vystorm_core.screen.internal.ChatLookPack;
import java.util.Objects;
import java.util.function.Consumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The Vystorm look for the vanilla chat (since 0.83.0). A chat plugin calls {@link #enable} once; Core then adds the
 * pack module {@code vystorm_chat} to its resource pack:
 * <ul>
 *   <li>the chat box (line backgrounds) and the input field are drawn as a Vystorm panel by a GUI shader that only
 *       recognises the chat's own fills (default chat scale and line spacing; other settings keep the vanilla look);</li>
 *   <li>{@link #bar} gives a line a coloured bar at the left edge of the chat box (for example the channel colour);</li>
 *   <li>{@link #chip} draws a tab chip behind a label, with a selected, an unread and a mention state; the unread and
 *       mention chips pulse (Core's text shader, together with the label colours of the chat blink).</li>
 * </ul>
 * Switches: server-wide {@code screens.chat-look} in Core's config.yml (false = the module is never added), per player
 * the setting "Vystorm chat look" in the personal settings (bars and chips; the box colours belong to the pack). Use
 * {@link #shows} before sending bars or chips: players without the pack would see missing glyphs.
 * Plugins check {@code CoreApi.has("chat-look")}.
 */
public final class ChatLook {
    /** The pack module id. */
    public static final String MODULE = ChatLookPack.MODULE;
    /** Personal setting (Core preference) that turns bars and chips off for one player. */
    public static final String PREF = "chat-look";
    /** Inner padding of a chip on each side, in GUI pixels. */
    public static final int CHIP_PAD = 3;
    /** Width of {@link #bar} in GUI pixels (bar 2 px plus a 2 px gap). */
    public static final int BAR_ADVANCE = 4;

    /** Chip states. UNREAD and MENTION pulse with Core's pack. */
    public enum Chip { NORMAL, SELECTED, UNREAD, MENTION }

    static final TextColor CHIP_NORMAL = TextColor.color(0x353C4A), CHIP_SELECTED = TextColor.color(0xB8903F),
            CHIP_UNREAD = TextColor.color(0xF7, 0xC8, 0x03), CHIP_MENTION = TextColor.color(0xF7, 0x50, 0x04);
    private static final Key FONT = Key.key(ChatLookPack.FONT);

    private static volatile boolean enabled;
    private static volatile Consumer<Player> changed = p -> { };
    private static volatile Plugin settingsOwner, packListenerOwner;

    private ChatLook() {}

    /**
     * Adds the chat look module to Core's pack (unless {@code screens.chat-look} is false) and the personal setting.
     * {@code onChange} runs when a player switches the setting and when a player's client has loaded the pack (resend the
     * tab line, which was plain before). Server thread. Returns whether the look is on for this server.
     */
    public static boolean enable(Plugin owner, Consumer<Player> onChange) {
        Objects.requireNonNull(owner, "owner");
        Plugin core = Vystorm.vystorm_core.CoreApi.plugin();
        if (core == null || !core.getConfig().getBoolean("screens.chat-look", true)) { disable(owner); return false; }
        changed = onChange == null ? p -> { } : onChange;
        Vystorm.vystorm_core.pack.ResourcePacks.register(owner, MODULE, ChatLookPack.NAMESPACES, ChatLookPack.packFiles(), 0);
        if (settingsOwner != owner) try {
            settingsOwner = owner; // a reload of the plugin calls enable again; the section stays registered
            var lang = Vystorm.vystorm_core.lang.Localization.get().core();
            Vystorm.vystorm_core.CoreApi.api().ifPresent(api -> api.settings().register(owner,
                    Vystorm.vystorm_core._uiMethods.settings.SettingsSection.player(PREF, lang.ref("qol.chat-look"), lang.ref("qol.chat-look-choice"),
                            java.util.List.of(Vystorm.vystorm_core._uiMethods.settings.Setting.toggle(PREF, lang.ref("qol.chat-look"), lang.ref("qol.chat-look-choice"),
                                    ChatLook::wanted, (p, value) -> {
                                        Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.setBool(core, p, PREF, value);
                                        try { changed.accept(p); } catch (RuntimeException ignored) { /* the plugin's own problem */ }
                                        return null;
                                    })))));
        } catch (RuntimeException | LinkageError settingsMissing) {
            core.getLogger().warning("[ChatLook] personal setting not registered: " + settingsMissing);
        }
        if (packListenerOwner != owner) {
            packListenerOwner = owner;
            // the tab line sent at join comes before the pack; once the pack is there it can be drawn with chips
            org.bukkit.Bukkit.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
                @org.bukkit.event.EventHandler public void loaded(Vystorm.vystorm_core.pack.PackStateChangeEvent event) {
                    if (event.state() != Vystorm.vystorm_core.pack.PackState.LOADED || !enabled || !wanted(event.player())) return;
                    try { changed.accept(event.player()); } catch (RuntimeException ignored) { /* the plugin's own problem */ }
                }
            }, owner);
        }
        enabled = true;
        return true;
    }

    /** Removes the module again (the plugin's own switch was turned off); the pack is rebuilt. Server thread. */
    public static void disable(Plugin owner) {
        enabled = false;
        if (Vystorm.vystorm_core.pack.ResourcePacks.assets().unregister(owner, MODULE)) Vystorm.vystorm_core.pack.ResourcePacks.rebuildSoon();
    }

    /** Whether the look is on for this server (a plugin enabled it and {@code screens.chat-look} is true). */
    public static boolean enabled() { return enabled && Vystorm.vystorm_core.pack.ResourcePacks.assets().hasModule(MODULE); }

    /** The player's personal setting (default on). */
    public static boolean wanted(Player player) {
        Plugin core = Vystorm.vystorm_core.CoreApi.plugin();
        return core == null || Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.bool(core, player, PREF, true);
    }

    /** Bars and chips show for this player: look on, the player's client loaded the pack with the module, setting on. */
    public static boolean shows(Player player) {
        if (!enabled() || !wanted(player)) return false;
        return Vystorm.vystorm_core.pack.ResourcePacks.hasRequiredAssets(player, Vystorm.vystorm_core.pack.AssetRequirement.of(MODULE));
    }

    /**
     * A bar in {@code colour} at the start of the line, the full height of the line. Put it first in the line; the text
     * follows {@link #BAR_ADVANCE} px later. (A bar moved left onto the box edge with a negative space is not drawn by the
     * 26.3 client, so the bar sits at the text start.)
     */
    public static Component bar(TextColor colour) {
        // the bar (2 px, advances 3), then 1 px more: 2 px gap before the text
        String glyphs = ChatLookPack.BAR + ChatLookPack.space(1);
        return noShadow(Component.text(glyphs, Objects.requireNonNull(colour, "colour")).font(FONT));
    }

    /** Width of a chip around a label of {@code labelWidth} px (the label plus padding on both sides). */
    public static int chipWidth(int labelWidth) { return Math.max(0, labelWidth) + 2 * CHIP_PAD; }

    /**
     * A chip: the background ({@link #chipWidth} px), then {@code label} with {@link #CHIP_PAD} px padding. The label
     * keeps its own style and events; {@code labelWidth} is its width in GUI pixels (bold adds 1 per character). The
     * background does not take the label's click, add events to the returned component if the whole chip should click.
     */
    public static Component chip(Component label, int labelWidth, Chip state) {
        int width = chipWidth(labelWidth);
        TextColor tint = switch (state == null ? Chip.NORMAL : state) {
            case NORMAL -> CHIP_NORMAL;
            case SELECTED -> CHIP_SELECTED;
            case UNREAD -> CHIP_UNREAD;
            case MENTION -> CHIP_MENTION;
        };
        Component background = noShadow(Component.text(ChatLookPack.chipPieces(width) + ChatLookPack.space(-width) + ChatLookPack.space(CHIP_PAD), tint).font(FONT));
        Component after = Component.text(ChatLookPack.space(CHIP_PAD)).font(FONT);
        return Component.text().append(background).append(label).append(after).build();
    }

    /** Space glyphs of the chat look font ({@code px} may be negative). */
    public static Component space(int px) { return Component.text(ChatLookPack.space(px)).font(FONT); }

    private static Component noShadow(Component text) {
        try { return Vystorm.vystorm_core.screen.internal.HudShadow.none(text); }
        catch (LinkageError olderApi) { return text; }
    }
}
