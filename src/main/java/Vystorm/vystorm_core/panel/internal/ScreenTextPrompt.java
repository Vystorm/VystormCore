package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.compat.dialog.*;
import Vystorm.vystorm_core.lang.Localization;
import java.util.List;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

public final class ScreenTextPrompt {
    private ScreenTextPrompt() {}
    public static void open(Plugin owner, Player player, Component title, Component label, String initial,
                            int maxLength, Consumer<String> submit, Runnable cancel) {
        var lang = Localization.get().core();
        DialogInput field = DialogInput.text("value", label).initial(initial).maxLength(Math.clamp(maxLength,1,256)).width(300).build();
        DialogButton apply = new DialogButton(lang.component(player, "panel.dialog.apply"), (p, response) -> {
            String text = response.getText("value");
            if (text != null) submit.accept(text);
            else cancel.run();
        });
        PanelScreens.typingDialogs(Vystorm.vystorm_core.main.getApi().dialogs()).open(owner, player,
                new DialogRequest(title, List.of(), List.of(field), List.of(apply), Player::isOnline, cancel,
                        lang.plain(player, "panel.dialog.close"), 2));
    }
}
