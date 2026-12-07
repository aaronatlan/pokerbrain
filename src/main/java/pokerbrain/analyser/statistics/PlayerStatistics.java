package pokerbrain.analyser.statistics;

/**
 * Statistiques calculées d'un joueur, immuable.
 *
 * VPIP   = Voluntarily Put money In Pot (hors blindes forcées), en %
 * PFR    = Pre-Flop Raise, en %
 * 3-Bet  = relances face à une première relance preflop, en % des occasions
 * AF     = Aggression Factor postflop = (bets + raises) / calls
 * WTSD   = Went To ShowDown, en % des mains où le joueur a vu le flop
 * W$SD   = Won money at ShowDown, en % des showdowns
 * BB/100 = Big Blinds gagnées par 100 mains (winrate)
 *
 * PROFILS DÉTECTÉS :
 *   NIT  : VPIP < 15  et PFR < 12  -> sélectif et passif
 *   TAG  : VPIP < 25  et PFR > 15  -> Tight-Aggressive
 *   LAG  : VPIP > 30  et PFR > 20  -> Loose-Aggressive
 *   FISH : VPIP > 40  et PFR < 10  -> Calling station
 *   ROCK : VPIP < 20  et AF > 2    -> sélectif et agressif
 */
public class PlayerStatistics {
	private final String playerId;
	private final String playerName;

	// Compteurs bruts
	private final int handsPlayed;
	private final int vpipCount;
	private final int pfrCount;
	private final int callCount;
	private final int agressiveCount;
	private final int sawFlopCount;
	private final int wentToShowDown;
	private final int wonAtShowDown;
	private final int threeBetOpportunities;
	private final int threeBetCount;

	private final int totalWinnings; // résultat net en jetons
	private final int bigBlind;

	public PlayerStatistics(String playerId, String playerName, int handsPlayed, int vpipCount,
			int pfrCount, int callCount, int agressiveCount, int sawFlopCount,
			int wentToShowDown, int wonAtShowDown, int threeBetOpportunities, int threeBetCount,
			int totalWinnings, int bigBlind) {
		this.playerId = playerId;
		this.playerName = playerName;
		this.handsPlayed = handsPlayed;
		this.vpipCount = vpipCount;
		this.pfrCount = pfrCount;
		this.callCount = callCount;
		this.agressiveCount = agressiveCount;
		this.sawFlopCount = sawFlopCount;
		this.wentToShowDown = wentToShowDown;
		this.wonAtShowDown = wonAtShowDown;
		this.threeBetOpportunities = threeBetOpportunities;
		this.threeBetCount = threeBetCount;
		this.totalWinnings = totalWinnings;
		this.bigBlind = bigBlind;
	}

	/** Constructeur simplifié (sans 3-bet ; on considère que les mains VPIP ont vu le flop). */
	public PlayerStatistics(String playerId, String playerName, int handsPlayed, int vpipCount,
			int pfrCount, int callCount, int agressiveCount, int wentToShowDown, int wonAtShowDown,
			int totalWinnings, int bigBlind) {
		this(playerId, playerName, handsPlayed, vpipCount, pfrCount, callCount, agressiveCount,
			vpipCount, wentToShowDown, wonAtShowDown, 0, 0, totalWinnings, bigBlind);
	}

	private static double pct(int count, int total) {
		return total == 0 ? 0.0 : count * 100.0 / total;
	}

	public double getVPIP() {
		return pct(this.vpipCount, this.handsPlayed);
	}

	public double getPFR() {
		return pct(this.pfrCount, this.handsPlayed);
	}

	public double getThreeBet() {
		return pct(this.threeBetCount, this.threeBetOpportunities);
	}

	// Facteur d'agressivité. Sans aucun call, on renvoie le nombre d'actions agressives.
	public double getAF() {
		if (this.callCount == 0) {
			return this.agressiveCount;
		}
		return (double) this.agressiveCount / this.callCount;
	}

	public double getWTSD() {
		return pct(this.wentToShowDown, this.sawFlopCount);
	}

	public double getWSD() {
		return pct(this.wonAtShowDown, this.wentToShowDown);
	}

	// BB/100 = gains nets / BB / mains * 100
	public double getBBPer100() {
		if (this.handsPlayed == 0 || this.bigBlind == 0) {
			return 0.0;
		}
		return (this.totalWinnings * 100.0) / (this.bigBlind * this.handsPlayed);
	}

	/** Résultat net exprimé en big blinds. */
	public double getTotalWinningsInBB() {
		return this.bigBlind == 0 ? 0.0 : (double) this.totalWinnings / this.bigBlind;
	}

	public String getProfile() {
		double vpip = getVPIP();
		double pfr  = getPFR();
		if (vpip < 15 && pfr < 12) return "NIT";
		if (vpip < 25 && pfr > 15) return "TAG";
		if (vpip > 30 && pfr > 20) return "LAG";
		if (vpip > 40 && pfr < 10) return "FISH";
		if (vpip < 20 && getAF() > 2) return "ROCK";
		return "UNKNOWN";
	}

	public String getPlayerId() { return this.playerId; }
	public String getPlayerName() { return this.playerName; }
	public int getHandsPlayed() { return this.handsPlayed; }
	public int getVpipCount() { return this.vpipCount; }
	public int getPfrCount() { return this.pfrCount; }
	public int getAgressiveCount() { return this.agressiveCount; }
	public int getCallCount() { return this.callCount; }
	public int getSawFlopCount() { return this.sawFlopCount; }
	public int getWentToShowDown() { return this.wentToShowDown; }
	public int getWonAtShowDown() { return this.wonAtShowDown; }
	public int getThreeBetOpportunities() { return this.threeBetOpportunities; }
	public int getThreeBetCount() { return this.threeBetCount; }
	public int getTotalWinnings() { return this.totalWinnings; }
	public int getBigBlind() { return this.bigBlind; }

	@Override
	public String toString() {
		return String.format(pokerbrain.I18n.locale(), "%s [%s] VPIP=%.0f%% PFR=%.0f%% 3B=%.0f%% AF=%.1f WTSD=%.0f%% WSD=%.0f%% BB/100=%.1f (%d mains)",
			this.playerName, getProfile(), getVPIP(), getPFR(), getThreeBet(), getAF(),
			getWTSD(), getWSD(), getBBPer100(), this.handsPlayed);
	}
}
