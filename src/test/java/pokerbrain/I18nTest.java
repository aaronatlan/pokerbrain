package pokerbrain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Les deux langues ont les mêmes clés, les mêmes paramètres, et chaque clé utilisée existe. */
public class I18nTest {

    private static final Path RES = Path.of("src/main/resources/pokerbrain/i18n");
    private static final Pattern FORMAT = Pattern.compile("%[-+ 0,(#]*\\d*(?:\\.\\d+)?([a-zA-Z%])");

    private static Properties load(String lang) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(RES.resolve("messages_" + lang + ".properties"), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    private static List<String> conversions(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = FORMAT.matcher(s);
        while (m.find()) if (!m.group(1).equals("%") && !m.group(1).equals("n")) out.add(m.group(1));
        return out;
    }

    @Test
    void bothLanguagesHaveTheSameKeysAndArguments() throws IOException {
        Properties fr = load("fr"), en = load("en");
        assertEquals(fr.stringPropertyNames(), en.stringPropertyNames());
        for (String k : fr.stringPropertyNames()) {
            assertEquals(conversions(fr.getProperty(k)), conversions(en.getProperty(k)), k);
            assertFalse(en.getProperty(k).isBlank(), k);
        }
    }

    @Test
    void everyKeyUsedInTheCodeExists() throws IOException {
        Set<String> keys = load("fr").stringPropertyNames();
        Pattern java = Pattern.compile("I18n\\.t\\(\"([a-zA-Z0-9_.]*[a-zA-Z0-9_])\"");
        Pattern fxml = Pattern.compile("=\"%([a-zA-Z0-9_.]+)\"");
        List<String> missing = new ArrayList<>();
        int used = 0;
        try (Stream<Path> files = Files.walk(Path.of("src/main"))) {
            for (Path f : files.filter(Files::isRegularFile).toList()) {
                String name = f.toString();
                Pattern pat = name.endsWith(".java") ? java : name.endsWith(".fxml") ? fxml : null;
                if (pat == null) continue;
                Matcher m = pat.matcher(Files.readString(f));
                while (m.find()) {
                    used++;
                    if (!keys.contains(m.group(1))) missing.add(f.getFileName() + ": " + m.group(1));
                }
            }
        }
        assertTrue(used > 100, "les textes passent par I18n");
        assertEquals(List.of(), missing);
    }

    @Test
    void formatsInBothLanguages() {
        try {
            I18n.force(Locale.ENGLISH);
            assertEquals("Equity: 12.5%", I18n.t("game.equity", 12.5));
            assertEquals("Full house", pokerbrain.model.core.HandType.FULL_HOUSE.localizedName());
            I18n.force(Locale.FRENCH);
            assertEquals("Équité : 12,5 %", I18n.t("game.equity", 12.5));
            assertEquals("Full", pokerbrain.model.core.HandType.FULL_HOUSE.localizedName());
            assertEquals("[no.such.key]", I18n.t("no.such.key"));
            // Clés construites à partir des noms d'énumération
            for (pokerbrain.model.core.HandType t : pokerbrain.model.core.HandType.values())
                assertFalse(t.localizedName().startsWith("["), t.name());
            for (pokerbrain.analyser.leaks.LeakSeverity v : pokerbrain.analyser.leaks.LeakSeverity.values())
                assertFalse(v.getLabel().startsWith("["), v.name());
        } finally {
            I18n.force(null);
        }
    }
}
