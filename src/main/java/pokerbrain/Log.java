package pokerbrain;

/**
 * Journalisation minimale.
 * Les messages de debug ne s'affichent qu'avec -Dpokerbrain.debug=true,
 * les avertissements vont toujours sur la sortie d'erreur.
 */
public final class Log {

    private static final boolean DEBUG = Boolean.getBoolean("pokerbrain.debug");

    private Log() {}

    public static boolean isDebug() {
        return DEBUG;
    }

    public static void debug(String message) {
        if (DEBUG) {
            System.out.println(message);
        }
    }

    public static void warn(String message) {
        System.err.println(message);
    }

    public static void debug(String tag, String message) {
        if (DEBUG) {
            System.out.println("[" + tag + "] " + message);
        }
    }

    public static void warn(String tag, String message) {
        System.err.println("[" + tag + "] " + message);
    }

    public static void warn(String tag, String message, Throwable t) {
        System.err.println("[" + tag + "] " + message + " : " + t);
        if (DEBUG) {
            t.printStackTrace();
        }
    }
}
