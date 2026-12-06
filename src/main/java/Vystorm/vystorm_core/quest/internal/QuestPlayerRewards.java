package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.item.RewardPouch;
import Vystorm.vystorm_core.quest.Quest;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** The player save includes XP and its receipt. The Core pouch owns inventory delivery and recovery. */
final class QuestPlayerRewards implements QuestService.PlayerRewards {
    private final Plugin owner;
    private final API api;
    private final NamespacedKey xpReceipt;
    private RewardPouch pouch;

    QuestPlayerRewards(Plugin owner,API api) {
        this.owner = owner;
        this.api = api;
        this.xpReceipt = new NamespacedKey(owner,"quest_xp_receipt");
    }
    @Override public boolean deliver(Player player,String token,Quest.Reward award) {
        if (award.experience() > 0) {
            var data = player.getPersistentDataContainer();
            if (!token.equals(data.get(xpReceipt,PersistentDataType.STRING))) {
                api.player().giveExperience(player,award.experience());
                data.set(xpReceipt,PersistentDataType.STRING,token);
            }
            player.saveData();
        }
        if (award.items().isEmpty()) return true;
        if (pouch == null) {
            try { pouch = api.loot().pouches().open(owner,api,"quests"); }
            catch (Exception failure) { throw new IllegalStateException("Cannot open quest reward pouch",failure); }
        }
        for (var entry : award.items().entrySet()) {
            int remaining = entry.getValue();
            int stackLimit = entry.getKey().getMaxStackSize();
            for (int batch = 0; remaining > 0; batch++) {
                int count = Math.min(remaining,36*stackLimit);
                ItemStack[] stacks = new ItemStack[(count+stackLimit-1)/stackLimit];
                remaining -= count;
                for (int slot = 0; slot < stacks.length; slot++) {
                    int size = Math.min(count,stackLimit);
                    stacks[slot] = new ItemStack(entry.getKey(),size);
                    count -= size;
                }
                String claim = token+"/"+entry.getKey().name()+"/"+batch;
                pouch.credit(player.getUniqueId(),UUID.nameUUIDFromBytes(claim.getBytes(StandardCharsets.UTF_8)).toString(),stacks);
                while (pouch.pending(player.getUniqueId()) > 0)
                    if (pouch.claim(player) != RewardPouch.ClaimResult.DELIVERED) return false;
            }
        }
        return true;
    }
    @Override public void reconnected(Player player) {
        if (pouch != null) pouch.reconnected(player);
    }
}
