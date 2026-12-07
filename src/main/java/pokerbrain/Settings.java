package pokerbrain;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * Réglages de l'application, enregistrés dans {@code ~/.pokerbrain/settings.properties}.
 * Une valeur absente ou invalide reprend sa valeur par défaut.
 */
public final class Settings {

    public enum Language {
        FR(Locale.FRENCH), EN(Locale.ENGLISH);
        public final Locale locale;
        Language(Locale l) { this.locale = l; }
    }

    public static final int CASH_STACK_MIN = 20, CASH_STACK_MAX = 300;
    public static final int TOURNEY_STACK_MIN = 10, TOURNEY_STACK_MAX = 200;
    public static final int LEVEL_MIN = 3, LEVEL_MAX = 50;

    private Language language = Language.FR;
    private int cashStackBB = 100;
    private int tournamentStackBB = 50;
    private int handsPerLevel = 10;
    private boolean showEquity = true;
    private double botSpeed = 1.0;   // 0,5 = deux fois plus lent, 2 = deux fois plus rapide

    private final Path file;
    private static Settings instance;

    Settings(Path file) {
        this.file = file;
    }

    /** Réglages de l'utilisateur (chargés une seule fois). */
    public static synchronized Settings get() {
        if (instance == null) {
            Path home = Path.of(System.getProperty("user.home"), ".pokerbrain", "settings.properties");
            instance = load(home);
        }
        return instance;
    }

    public static Settings load(Path file) {
        Settings s = new Settings(file);
        if (!Files.isRegularFile(file)) return s;
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            Log.warn("Réglages illisibles, valeurs par défaut : " + e.getMessage());
            return s;
        }
        try { s.language = Language.valueOf(p.getProperty("language", "FR").toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ignored) { }
        s.cashStackBB = clamp(intProp(p, "cash.stackBB", s.cashStackBB), CASH_STACK_MIN, CASH_STACK_MAX);
        s.tournamentStackBB = clamp(intProp(p, "tournament.stackBB", s.tournamentStackBB), TOURNEY_STACK_MIN, TOURNEY_STACK_MAX);
        s.handsPerLevel = clamp(intProp(p, "tournament.handsPerLevel", s.handsPerLevel), LEVEL_MIN, LEVEL_MAX);
        s.showEquity = Boolean.parseBoolean(p.getProperty("game.showEquity", "true"));
        try { s.botSpeed = Math.max(0.25, Math.min(4, Double.parseDouble(p.getProperty("game.botSpeed", "1")))); }
        catch (NumberFormatException ignored) { }
        return s;
    }

    public void save() {
        Properties p = new Properties();
        p.setProperty("language", language.name());
        p.setProperty("cash.stackBB", Integer.toString(cashStackBB));
        p.setProperty("tournament.stackBB", Integer.toString(tournamentStackBB));
        p.setProperty("tournament.handsPerLevel", Integer.toString(handsPerLevel));
        p.setProperty("game.showEquity", Boolean.toString(showEquity));
        p.setProperty("game.botSpeed", Double.toString(botSpeed));
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                p.store(w, "PokerBrain");
            }
        } catch (IOException e) {
            Log.warn("Réglages non enregistrés : " + e.getMessage());
        }
    }

    private static int intProp(Properties p, String key, int def) {
        try { return Integer.parseInt(p.getProperty(key, Integer.toString(def)).trim()); }
        catch (NumberFormatException e) { return def; }
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    public Language language()            { return language; }
    public int cashStackBB()              { return cashStackBB; }
    public int tournamentStackBB()        { return tournamentStackBB; }
    public int handsPerLevel()            { return handsPerLevel; }
    public boolean showEquity()           { return showEquity; }
    public double botSpeed()              { return botSpeed; }

    public void setLanguage(Language l)        { this.language = l; I18n.reload(); }
    public void setCashStackBB(int v)          { this.cashStackBB = clamp(v, CASH_STACK_MIN, CASH_STACK_MAX); }
    public void setTournamentStackBB(int v)    { this.tournamentStackBB = clamp(v, TOURNEY_STACK_MIN, TOURNEY_STACK_MAX); }
    public void setHandsPerLevel(int v)        { this.handsPerLevel = clamp(v, LEVEL_MIN, LEVEL_MAX); }
    public void setShowEquity(boolean v)       { this.showEquity = v; }
    public void setBotSpeed(double v)          { this.botSpeed = Math.max(0.25, Math.min(4, v)); }
}
