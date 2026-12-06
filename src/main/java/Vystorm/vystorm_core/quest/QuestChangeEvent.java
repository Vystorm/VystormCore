package Vystorm.vystorm_core.quest;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

public final class QuestChangeEvent extends PlayerEvent {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Quest quest;
    private final QuestState state;
    public QuestChangeEvent(Player player, Quest quest, QuestState state) {
        super(player);
        this.quest = quest;
        this.state = state;
    }
    public Quest quest() { return quest; }
    public QuestState state() { return state; }
    public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
