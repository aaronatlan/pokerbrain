package pokerbrain.analyser.leaks;

import pokerbrain.I18n;
import pokerbrain.analyser.statistics.PlayerStatistics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Détecte les fuites de jeu en comparant les statistiques d'un joueur aux seuils d'un profil TAG optimal
 *
 * SEUILS TAG OPTIMAL (référence 6-max) :
 *   VPIP  : 20-25%
 *   PFR   : 16-22%
 *   AF    : 2.5-3.5
 *   WTSD  : 25-32%
 *   WSD   : 50-55%
 *  
 *  50 mains minimum pour une analyse fiable sinon less résultats sont trop bruités et un avertissement est ajouté
 */

public class LeakDetector {
	private static final int MIN_HANDS = 50;
	 // Seuils TAG optimal
    private static final double VPIP_MIN = 20.0;
    private static final double VPIP_MAX = 25.0;
    private static final double PFR_MIN = 16.0;
    private static final double PFR_MAX = 22.0;
    private static final double AF_MIN = 2.5;
    private static final double AF_MAX = 3.5;
    private static final double WTSD_MIN = 25.0;
    private static final double WTSD_MAX = 32.0;
    private static final double WSD_MIN = 50.0;
    
    //analyser les stats et retourner les fuites detectées par sévérité
    public static List<Leak> detect(PlayerStatistics stats){
    	List<Leak> leaks = new ArrayList<>();
    	if (stats.getHandsPlayed() < MIN_HANDS) {
            leaks.add(new Leak(LeakSeverity.INFO, I18n.t("leak.sample"), stats.getHandsPlayed(), MIN_HANDS, I18n.t("leak.1", stats.getHandsPlayed()), I18n.t("leak.2", MIN_HANDS)));
        }
    	
    	//Analyse VPIP
    	double vpip = stats.getVPIP();
        if (vpip > 40) {
        	leaks.add(new Leak(LeakSeverity.CRITICAL, "VPIP", vpip, VPIP_MAX, I18n.t("leak.3"), I18n.t("leak.4")));
        } else if (vpip > VPIP_MAX) {
            leaks.add(new Leak(LeakSeverity.WARNING, "VPIP", vpip, VPIP_MAX, I18n.t("leak.5"), I18n.t("leak.6")));
        } else if (vpip < 15) {
            leaks.add(new Leak(LeakSeverity.WARNING, "VPIP", vpip, VPIP_MIN, I18n.t("leak.7"), I18n.t("leak.8")));
        }

        //PFR 
        double pfr = stats.getPFR();
        if (pfr < 8) {
            leaks.add(new Leak(LeakSeverity.CRITICAL, "PFR", pfr, PFR_MIN, I18n.t("leak.9"), I18n.t("leak.10")));
        } else if (pfr < PFR_MIN) {
            leaks.add(new Leak(LeakSeverity.WARNING, "PFR", pfr, PFR_MIN, I18n.t("leak.11"), I18n.t("leak.12")));
        } else if (pfr > 30) {
            leaks.add(new Leak(LeakSeverity.WARNING, "PFR", pfr, PFR_MAX, I18n.t("leak.13"), I18n.t("leak.14")));
        }

        //Gap VPIP-PFR
        double gap = vpip - pfr;
        if (gap > 10) {
            leaks.add(new Leak(LeakSeverity.WARNING, "VPIP-PFR Gap", gap, 5.0, I18n.t("leak.15"), I18n.t("leak.16")));
        }

        //AF (seulement avec assez d'actions postflop pour que le ratio ait un sens)
        double af = stats.getAF();
        boolean enoughPostflop = stats.getCallCount() + stats.getAgressiveCount() >= 10;
        if (!enoughPostflop) {
            // pas d'alerte AF
        } else if (af < 1.0) {
            leaks.add(new Leak(LeakSeverity.CRITICAL, "AF", af, AF_MIN, I18n.t("leak.17"), I18n.t("leak.18")));
        } else if (af < AF_MIN) {
            leaks.add(new Leak(LeakSeverity.WARNING, "AF", af, AF_MIN, I18n.t("leak.19"), I18n.t("leak.20")));
        } else if (af > 5.0) {
            leaks.add(new Leak(LeakSeverity.WARNING, "AF", af, AF_MAX, I18n.t("leak.21"), I18n.t("leak.22")));
        }

        //WTSD
        double wtsd = stats.getWTSD();
        if (wtsd > 40 && stats.getHandsPlayed() >= MIN_HANDS) {
            leaks.add(new Leak(LeakSeverity.WARNING, "WTSD", wtsd, WTSD_MAX, I18n.t("leak.23"), I18n.t("leak.24")));
        } else if (wtsd < 20 && stats.getHandsPlayed() >= MIN_HANDS) {
            leaks.add(new Leak(LeakSeverity.INFO, "WTSD", wtsd, WTSD_MIN, I18n.t("leak.25"), I18n.t("leak.26")));
        }

        //WSD
        double wsd = stats.getWSD();
        if (wsd < 45 && stats.getWentToShowDown() >= 10) {
            leaks.add(new Leak(LeakSeverity.WARNING, "WSD", wsd, WSD_MIN, I18n.t("leak.27"), I18n.t("leak.28")));
        }

        // Trier par sévérité décroissante
        Collections.sort(leaks);
        return leaks;
    }
}
