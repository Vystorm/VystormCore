package Vystorm.vystorm_core.screen.menus;

import java.util.List;
import java.util.Locale;

/**
 * Recognises paging and navigation tiles by their name (the languages Vystorm plugins ship plus common words) and by
 * arrow-only names. Pure.
 */
enum Navigation {
    CLOSE("nav.close", List.of("close", "exit", "schließen", "schliessen", "fermer", "chiudi", "fechar", "sair", "закрыть", "выход", "关闭", "退出")),
    PREVIOUS("nav.previous", List.of("previous", "prev page", "last page", "vorherige", "vorheriger", "vorige", "précédent", "précédente", "precedent", "precedente",
            "anterior", "предыдущ", "上一")),
    NEXT("nav.next", List.of("next", "nächste", "nächster", "naechste", "weiter", "suivant", "suivante", "successivo", "successiva", "avanti",
            "próxima", "próximo", "proxima", "proximo",
            "следующ", "далее", "下一")),
    BACK("nav.back", List.of("back", "go back", "return", "main menu", "zurück", "zurueck", "hauptmenü", "retour", "indietro", "voltar", "назад", "返回"));

    final String langKey;
    private final List<String> words;

    Navigation(String langKey, List<String> words) {
        this.langKey = langKey;
        this.words = words;
    }

    /** The navigation kind of a tile, or null for an ordinary tile. {@code material} is the item type's name. */
    static Navigation classify(String material, String plainName) {
        String name = plainName == null ? "" : plainName.strip().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) return null;
        if (name.length() <= 24) {   // "Next quest: Mining for 3 days" is a tile, not a button
            for (Navigation kind : values())
                for (String word : kind.words) if (containsWord(name, word)) return kind;
        }
        String symbols = name.replaceAll("[\\s\\p{IsAlphabetic}\\p{IsDigit}]", "");
        if (!symbols.isEmpty() && symbols.length() == name.replaceAll("\\s", "").length()) {
            if (symbols.matches("[>»→➜➡⇨⏩]+")) return NEXT;
            if (symbols.matches("[<«←⬅⇦⏪]+")) return PREVIOUS;
            if (symbols.matches("[✖✕❌]+")) return CLOSE;
        }
        if (material != null && material.equals("BARRIER") && name.length() <= 12) return CLOSE;
        return null;
    }

    /** Whole-word match for Latin words ("context" and "background" do not count); other scripts match as stems. */
    private static boolean containsWord(String name, String word) {
        int from = 0;
        while (true) {
            int at = name.indexOf(word, from);
            if (at < 0) return false;
            boolean latin = word.chars().allMatch(c -> c < 0x0400);
            int end = at + word.length();
            if (!latin || (at == 0 || !Character.isLetter(name.charAt(at - 1))) && (end >= name.length() || !Character.isLetter(name.charAt(end)))) return true;
            from = at + 1;
        }
    }
}
