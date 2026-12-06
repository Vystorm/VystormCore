package Vystorm.vystorm_core.quest.internal;

import Vystorm.vystorm_core.compat.ItemCompat;
import Vystorm.vystorm_core.compat.PlatformCompat;
import java.util.*;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/** The prepared debit commits with quest progress. A matching player-data receipt acknowledges the charge. */
final class BoardInventoryDebit implements QuestService.BoardDebit {
    private final NamespacedKey receipt;
    BoardInventoryDebit(Plugin owner) { receipt = new NamespacedKey(owner,"quest_board_receipt"); }

    private static String encode(ItemStack[] items) {
        return Base64.getEncoder().encodeToString(ItemCompat.serialize(items));
    }
    private static ItemStack[] decode(String encoded) {
        return ItemCompat.deserialize(Base64.getDecoder().decode(encoded));
    }
    @Override public void prepare(Player player,YamlConfiguration journal,ItemStack[] before,ItemStack[] after) {
        String original = encode(before);
        String charged = encode(after);
        player.saveData();
        journal.set("board-debit.before",original);
        journal.set("board-debit.after",charged);
        journal.set("board-debit.token",UUID.randomUUID().toString());
    }
    @Override public void apply(Player player,YamlConfiguration journal) {
        var data = player.getPersistentDataContainer();
        String token = journal.getString("board-debit.token");
        if (!token.equals(data.get(receipt,PersistentDataType.STRING))) {
            var actual = player.getInventory().getStorageContents();
            var before = decode(journal.getString("board-debit.before"));
            var after = decode(journal.getString("board-debit.after"));
            if (actual.length != before.length || actual.length != after.length)
                throw new IllegalStateException("Quest board inventory size changed; reconcile "+token);
            for (int i = 0; i < actual.length; i++) {
                if (same(before[i],after[i])) continue;
                if (!same(actual[i],before[i])) throw new IllegalStateException("Quest board slot changed; reconcile "+token);
                actual[i] = after[i];
            }
            player.getInventory().setStorageContents(actual);
            data.set(receipt,PersistentDataType.STRING,token);
        }
        player.saveData();
    }
    private static boolean same(ItemStack a,ItemStack b) {
        if (a == null || PlatformCompat.isEmpty(a)) return b == null || PlatformCompat.isEmpty(b);
        return a.equals(b);
    }
}
