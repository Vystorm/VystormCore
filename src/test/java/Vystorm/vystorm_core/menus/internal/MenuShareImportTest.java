package Vystorm.vystorm_core.menus.internal;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MenuShareImportTest {
    private static final String CODE = "abcdefghijklmnopqrstuv";
    private static final String DOC = """
        {"format":"vystorm-menu","version":1,"id":"market","widgets":[
          {"id":"buy","type":"button","rightClick":{"actions":[{"command":"say bought","run":"console"}]}}]}
        """;
    private static String envelope(String doc) {
        return "{\"role\":\"pull\",\"kind\":\"menu\",\"images\":[],\"id\":\"" + CODE + "\",\"document\":" + doc + "}";
    }

    @Test void reviewsParsedCommandsIncludingLegacySenderSpelling() throws Exception {
        var menu = MenuShareImport.document(CODE, envelope(DOC));
        assertEquals("market", menu.parsed().id());
        assertEquals(-1, menu.revision());
        String current = envelope(DOC).replace("\"role\":", "\"conditionalDelete\":true,\"revision\":7,\"role\":");
        assertEquals(7, MenuShareImport.document(CODE, current).revision());
        assertTrue(MenuShareImport.commands(menu.parsed()).getFirst().contains("buy/rightClick"));
        assertTrue(MenuShareImport.commands(menu.parsed()).getFirst().contains("say bought"));
    }

    @Test void aFullFolderKeepsExistingFiles(@TempDir Path dir) throws Exception {
        for (int i = 0; i < FileMenuService.MAX_FILES; i++) Files.createFile(dir.resolve("other-" + i + ".json"));
        var doc = MenuShareImport.document(CODE, envelope(DOC));
        String confirmation = doc.confirmation(dir);
        assertThrows(java.io.IOException.class, () -> doc.install(dir, confirmation));
        assertFalse(Files.exists(dir.resolve("market.json")));
    }

    @Test void refusesWrongRoleKindIdentityAndInvalidMenu() {
        for (String invalid : new String[]{envelope(DOC).replace("\"pull\"", "\"edit\""), envelope(DOC).replace("\"menu\"", "\"board\""),
                envelope(DOC).replace(CODE,"different"), envelope(DOC.replace("market", "../outside")), envelope(DOC).replace("[]", "[{}]")})
            assertThrows(Exception.class, () -> MenuShareImport.document(CODE, invalid));
        assertThrows(Exception.class, () -> MenuShareImport.endpoint("http://example.invalid", CODE));
        assertThrows(Exception.class, () -> MenuShareImport.endpoint("https://example.invalid", "../bad"));
    }

    @Test void confirmationBindsRemoteDocumentAndExistingLocalFile(@TempDir Path dir) throws Exception {
        var menu = MenuShareImport.document(CODE, envelope(DOC));
        String first = menu.confirmation(dir);
        var changed = MenuShareImport.document(CODE, envelope(DOC.replace("say bought","say changed")));
        assertNotEquals(first, changed.confirmation(dir));
        assertThrows(Exception.class, () -> changed.install(dir, first));
        menu.install(dir, first);
        Path path = dir.resolve("market.json");
        assertEquals(menu.json(), Files.readString(path));
        String replace = changed.confirmation(dir);
        Files.writeString(path, "local edit");
        assertThrows(Exception.class, () -> changed.install(dir, replace));
        assertEquals("local edit", Files.readString(path));
        changed.install(dir, changed.confirmation(dir));
        assertEquals(changed.json(), Files.readString(path));
    }
}
