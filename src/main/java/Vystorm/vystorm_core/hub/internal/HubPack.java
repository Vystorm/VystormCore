package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.API;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;
import org.bukkit.plugin.Plugin;

final class HubPack {
    static void register(Plugin core, API api) {
        Map<String,byte[]> files = new HashMap<>();
        for (String file : List.of("items/hub.json", "models/item/hub.json", "textures/item/hub.png")) {
            try (var in = Objects.requireNonNull(core.getResource("hub-pack/" + file))) {
                files.put("assets/vystorm_core/" + file, in.readAllBytes());
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
        }
        api.ressource().packs().register(core, "menu-hub", List.of("vystorm_core"), files, 0);
    }
}
