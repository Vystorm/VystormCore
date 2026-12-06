package Vystorm.vystorm_core.quest;

import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Server-thread quest manager. Providers own their definitions and custom type names. */
public interface QuestInterface {
    void register(Plugin owner, Quest quest);
    void registerType(Plugin owner, String type);
    void release(Plugin owner);
    Collection<Quest> definitions();
    QuestState state(UUID player, String id);
    boolean accept(Player player, String id);
    boolean abandon(Player player, String id);
    boolean track(Player player, String id);
    String tracked(UUID player);
    void advance(Player player, String type, String target, int amount);
    int turnIn(Player player, String id, int objectiveIndex);
    default boolean choose(Player player,String quest,String stage,String destination) { return false; }
    default List<String> parked(UUID player) { return List.of(); }
    /** A provider must atomically record the token with its reward and acknowledge repeated tokens. */
    @FunctionalInterface
    interface RewardReceiver {
        void deliver(Player player,String token,Quest.Reward reward);
    }
    default void rewardReceiver(Plugin owner,RewardReceiver receiver) { throw new UnsupportedOperationException(); }
    boolean reroll(Player player);
    void configure(QuestRules rules);
    QuestRules rules();
}
