package Vystorm.vystorm_core.web.sites;

import Vystorm.vystorm_core.web.internal.sites.SiteAdmin;
import Vystorm.vystorm_core.web.internal.sites.SiteStore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SiteAdminTest {
    @TempDir Path dir;

    private SiteAdmin admin() {
        SiteStore store = new SiteStore(dir.resolve("web/sites.yml"), Clock.systemUTC());
        return new SiteAdmin(store, (key, args) -> Component.text(key + Arrays.toString(args)));
    }

    private static String plain(List<Component> lines) {
        return String.join("\n", lines.stream().map(c -> PlainTextComponentSerializer.plainText().serialize(c)).toList());
    }

    @Test
    void addShowsTheSecretOnceAndListNever() {
        SiteAdmin admin = admin();
        String added = plain(admin.run(new String[] {"sites", "add", "shop", "https://shop.example.net/v", "My", "Shop"}));
        assertTrue(added.contains("web.sites.added"), added);
        assertTrue(added.contains("web.sites.secret"), added);
        String secret = added.substring(added.indexOf("web.sites.secret[") + "web.sites.secret[".length(), added.indexOf("]", added.indexOf("web.sites.secret[")));
        String listed = plain(admin.run(new String[] {"sites", "list"}));
        assertTrue(listed.contains("shop") && listed.contains("My Shop"), listed);
        assertFalse(listed.contains(secret.replace("secret, ", "")), "list never shows the secret");
    }

    @Test
    void secretLineCopiesOnClick() {
        var lines = admin().run(new String[] {"sites", "add", "shop", "https://e.net/"});
        assertTrue(lines.stream().anyMatch(c -> c.clickEvent() != null
                && c.clickEvent().action() == net.kyori.adventure.text.event.ClickEvent.Action.COPY_TO_CLIPBOARD));
    }

    @Test
    void errorsAreMessagesNotExceptions() {
        SiteAdmin admin = admin();
        assertTrue(plain(admin.run(new String[] {"sites", "add", "Bad Id", "https://e.net/"})).contains("web.sites.error"));
        assertTrue(plain(admin.run(new String[] {"sites", "add", "x", "http://e.net/"})).contains("web.sites.error"));
        assertTrue(plain(admin.run(new String[] {"sites", "remove", "nope"})).contains("web.sites.unknown"));
        assertTrue(plain(admin.run(new String[] {"sites", "rotate", "nope"})).contains("web.sites.unknown"));
        assertTrue(plain(admin.run(new String[] {"sites", "kem", "nope", "AAAA"})).contains("web.sites.unknown"));
        assertTrue(plain(admin.run(new String[] {"sites"})).contains("web.sites.usage"));
    }

    @Test
    void rotateAndRemove() {
        SiteAdmin admin = admin();
        admin.run(new String[] {"sites", "add", "shop", "https://e.net/"});
        String rotated = plain(admin.run(new String[] {"sites", "rotate", "shop"}));
        assertTrue(rotated.contains("web.sites.rotated") && rotated.contains("web.sites.secret"), rotated);
        assertTrue(plain(admin.run(new String[] {"sites", "remove", "shop"})).contains("web.sites.removed"));
        assertTrue(plain(admin.run(new String[] {"sites", "list"})).contains("web.sites.list-empty"));
    }

    @Test
    void listSaysWhenTheKemKeyIsInactive() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Vystorm.vystorm_core.web.internal.sites.PostQuantum.available(), "needs ML-KEM to store a key");
        SiteStore store = new SiteStore(dir.resolve("web/sites.yml"), Clock.systemUTC());
        store.create("shop", "Shop", java.net.URI.create("https://e.net/"));
        store.setKemKey("shop", Vystorm.vystorm_core.web.internal.sites.PostQuantum.kemKeyPair().getPublic().getEncoded());
        store.create("plain", "Plain", java.net.URI.create("https://e.net/"));
        java.util.function.BiFunction<String, Object[], Component> text = (key, args) -> Component.text(key + Arrays.toString(args));
        String java21 = plain(new SiteAdmin(store, text, () -> false).run(new String[] {"sites", "list"}));
        assertTrue(java21.contains("web.sites.pq-inactive"), java21);
        assertTrue(java21.contains("web.sites.pq-off"), java21);
        String java25 = plain(new SiteAdmin(store, text, () -> true).run(new String[] {"sites", "list"}));
        assertTrue(java25.contains("web.sites.pq-active") && !java25.contains("pq-inactive"), java25);
    }

    @Test
    void consoleGetsTheSecretAsAFileNotAsText() throws Exception {
        SiteStore store = new SiteStore(dir.resolve("web/sites.yml"), Clock.systemUTC());
        SiteAdmin admin = new SiteAdmin(store, (key, args) -> Component.text(key + Arrays.toString(args)), () -> false);
        String out = plain(admin.run(new String[] {"sites", "add", "shop", "https://e.net/"}, true));
        byte[] secret = store.keys("shop").orElseThrow().secret();
        String b64 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        assertFalse(out.contains(b64), "the console log never sees the secret: " + out);
        assertTrue(out.contains("web.sites.secret-file"), out);
        Path file = dir.resolve("web/secret-shop.txt");
        assertTrue(java.nio.file.Files.readString(file).contains(b64));
        if (java.nio.file.Files.getFileStore(file).supportsFileAttributeView("posix"))
            assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"), java.nio.file.Files.getPosixFilePermissions(file));
        String rotated = plain(admin.run(new String[] {"sites", "rotate", "shop"}, true));
        String b64new = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(store.keys("shop").orElseThrow().secret());
        assertFalse(rotated.contains(b64new), rotated);
        assertTrue(java.nio.file.Files.readString(file).contains(b64new));
    }

    @Test
    void capabilityAndManagerEntry() throws Exception {
        assertEquals("0.90.0", Vystorm.vystorm_core.CoreApi.capabilities().get("web-sites"));
        var sites = Vystorm.vystorm_core.web.WebInterface.class.getMethod("sites");
        assertTrue(sites.isDefault());
        assertEquals(Vystorm.vystorm_core.web.WebSitesInterface.class, sites.getReturnType());
    }

    @Test
    void givenSite_whenCommandsReleasedQueuedSwitchedAndRemoved_thenStoreFollowsAndTemplateKeptWhole() {
        SiteStore store = new SiteStore(dir.resolve("web/sites.yml"), Clock.systemUTC());
        var commands = new Vystorm.vystorm_core.web.internal.sites.SiteCommandStore(dir.resolve("web/site-commands.yml"));
        SiteAdmin admin = new SiteAdmin(store, commands, (key, args) -> Component.text(key + Arrays.toString(args)));
        admin.run(new String[] {"sites", "add", "shop", "https://e.net/"});
        String added = plain(admin.run(new String[] {"sites", "commands", "shop", "add", "reward", "/give", "{player}", "diamond", "{amount}"}));
        assertTrue(added.contains("web.sites.commands-added"), added);
        assertEquals("give {player} diamond {amount}", commands.get("shop", "reward").orElseThrow().template());
        admin.run(new String[] {"sites", "commands", "shop", "queue", "reward", "on"});
        assertTrue(commands.get("shop", "reward").orElseThrow().queue());
        String listed = plain(admin.run(new String[] {"sites", "commands", "shop", "list"}));
        assertTrue(listed.contains("reward") && listed.contains("give {player} diamond {amount}"), listed);
        admin.run(new String[] {"sites", "commands", "shop", "off"});
        assertFalse(commands.enabled("shop"));
        admin.run(new String[] {"sites", "commands", "shop", "on"});
        assertTrue(commands.enabled("shop"));
        assertTrue(plain(admin.run(new String[] {"sites", "commands", "nope", "list"})).contains("web.sites.unknown"));
        assertTrue(plain(admin.run(new String[] {"sites", "commands", "shop", "add", "x", "say", "{Bad Name}"})).contains("web.sites.error"));
        admin.run(new String[] {"sites", "commands", "shop", "remove", "reward"});
        assertTrue(commands.get("shop", "reward").isEmpty());
        admin.run(new String[] {"sites", "commands", "shop", "add", "hello", "say", "hi"});
        admin.run(new String[] {"sites", "remove", "shop"});
        assertTrue(commands.list("shop").isEmpty(), "a removed site keeps no commands");
    }
}
