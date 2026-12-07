package pokerbrain;

import java.util.Locale;
import java.util.MissingResourceException;
import java.util.ResourceBundle;

/**
 * Textes de l'interface en français ou en anglais ({@code pokerbrain/i18n/messages*.properties}).
 *
 * {@link #t(String, Object...)} formate avec {@link String#format} dans la langue choisie :
 * les virgules décimales suivent la langue (12,5 % en français, 12.5% en anglais).
 * Une clé absente s'affiche entre crochets plutôt que de faire planter l'écran.
 */
public final class I18n {

    private static final String BUNDLE = "pokerbrain.i18n.messages";
    private static volatile ResourceBundle bundle;
    private static volatile Locale forced;

    private I18n() {}

    /** Langue imposée (tests, outils en ligne de commande) ; null pour suivre les réglages. */
    public static void force(Locale locale) {
        forced = locale;
        reload();
    }

    public static synchronized void reload() {
        bundle = null;
    }

    public static Locale locale() {
        Locale f = forced;
        if (f != null) return f;
        // -Dpokerbrain.lang=en|fr l'emporte sur les réglages (tests, captures d'écran)
        String prop = System.getProperty("pokerbrain.lang");
        if (prop != null && !prop.isBlank()) return Locale.forLanguageTag(prop);
        return Settings.get().language().locale;
    }

    public static ResourceBundle bundle() {
        ResourceBundle b = bundle;
        if (b == null) {
            synchronized (I18n.class) {
                if (bundle == null) {
                    Locale l = locale();
                    // messages_fr et messages_en existent tous les deux : la langue du système
                    // n'intervient jamais (pas de Control personnalisé possible dans un module nommé)
                    bundle = ResourceBundle.getBundle(BUNDLE, l);
                }
                b = bundle;
            }
        }
        return b;
    }

    public static String t(String key, Object... args) {
        String pattern;
        try {
            pattern = bundle().getString(key);
        } catch (MissingResourceException e) {
            Log.warn("Texte manquant : " + key);
            return "[" + key + "]";
        }
        return args.length == 0 ? pattern : String.format(locale(), pattern, args);
    }

    public static boolean english() {
        return locale().getLanguage().equals("en");
    }
}
