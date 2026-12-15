package Vystorm.vystorm_core.inbox.internal;

import Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.news.internal.NewsService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Collect both services' join notices in the same server tick. */
public final class JoinReminders {
    private static final java.util.Map<UUID, Player> scheduled = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    private final StringBuilder contents = new StringBuilder();
    private final List<Component> links = new ArrayList<>();

    public void add(String source, String ids, Component link) {
        contents.append(source).append(ids);
        links.add(link);
    }

    static void clear() { scheduled.clear(); }

    public static void schedule(Plugin core, Player player) {
        UUID id = player.getUniqueId();
        if (scheduled.put(id, player) == player) return;
        Vystorm.vystorm_core.schedule.TaskGroup.of(core, "reminders").entityLater(player, 100L, () -> {
            if (scheduled.get(id) != player) return;
            scheduled.remove(id);
            if (!player.isOnline()) return;
            var reminder = new JoinReminders();
            NewsService.collectReminder(player, reminder);
            InboxService.collectReminder(player, reminder);
            reminder.send(core, player);
        });
    }

    public static void snooze(Plugin core, Player player) {
        PlayerPrefs.setNumber(core, player, "reminder-until", System.currentTimeMillis() + java.time.Duration.ofDays(1).toMillis());
        PlayerPrefs.clear(core, player, "join-reminder");
        Vystorm.vystorm_core.lang.Localization.get().core().send(player, "qol.reminders-snoozed");
    }

    void send(Plugin core, Player player) {
        if (PlayerPrefs.number(core, player, "reminder-until", 0) > System.currentTimeMillis()) return;
        String fingerprint = UUID.nameUUIDFromBytes(contents.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        if (fingerprint.equals(PlayerPrefs.text(core, player, "join-reminder", ""))) return;
        if (!links.isEmpty()) {
            Component snooze = Vystorm.vystorm_core.lang.Localization.get().core().component(player, "qol.snooze-day")
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vsettings snooze-reminders"));
            Component line = Component.join(net.kyori.adventure.text.JoinConfiguration.separator(Component.text(" · ")), links);
            PlatformCompat.sendMessage(player, line.append(Component.text(" · ")).append(snooze));
        }
        PlayerPrefs.setText(core, player, "join-reminder", fingerprint);
    }
}
