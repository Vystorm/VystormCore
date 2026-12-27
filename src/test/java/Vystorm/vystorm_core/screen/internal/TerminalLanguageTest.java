package Vystorm.vystorm_core.screen.internal;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalLanguageTest {
    @Test void givenEveryBundle_whenReadDirectly_thenAllKeysExistAndTokensMatch() throws Exception {
        Set<String> keys = Set.of("placeholder","your-inventory","category","search","sort-amount","sort-name","capacity","up","down","previous-actions","next-actions","idle","entry","grid-size","result","recipe-search-empty","recipe-search","craftable","craft-hint","recipe-hint","empty");
        var expected = new HashMap<String,List<String>>();
        for (String code : List.of("en","de","fr","es","it","pt_br","ru","zh_cn","nl","pl","id","ja","ko","tr","vi","el")) {
            try (var in = getClass().getResourceAsStream("/lang/"+code+".yml")) {
                var bundle = new YamlConfiguration();
                bundle.load(new InputStreamReader(Objects.requireNonNull(in),StandardCharsets.UTF_8));
                var section = bundle.getConfigurationSection("screen.terminal");
                assertNotNull(section,code);
                assertEquals(keys,section.getKeys(false),code);
                for (String key : keys) {
                    String value = section.getString(key);
                    assertFalse(value.isBlank(),code+" "+key);
                    var tokens = Pattern.compile("\\{\\w+}").matcher(value).results().map(m -> m.group()).sorted().toList();
                    if (code.equals("en")) expected.put(key,tokens);
                    else assertEquals(expected.get(key),tokens,code+" "+key);
                }
            }
        }
        assertEquals("1,2k",TerminalLayout.amount(1200,TerminalSession.locale("de")));
        assertEquals("1.2k",TerminalLayout.amount(1200,TerminalSession.locale("en")));
        assertEquals(Locale.forLanguageTag("pt-BR"),TerminalSession.locale("pt_br"));
    }
}
