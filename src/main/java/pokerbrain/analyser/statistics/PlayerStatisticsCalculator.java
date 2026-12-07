package pokerbrain.analyser.statistics;

import pokerbrain.model.game.*;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.HandReplay;
import pokerbrain.model.history.PlayerState;

import java.util.*;

/**
 * Calcule les statistiques d'un joueur à partir d'une liste de mains.
 *
 * RÈGLES DE COMPTAGE :
 *   VPIP  : CALL, RAISE, BET ou ALL_IN preflop (le check de la BB ne compte pas)
 *   PFR   : action agressive preflop
 *   3-Bet : occasion = le joueur parle preflop après exactement une relance adverse ;
 *           réussite = il relance à ce moment-là
 *   AF    : (BET + RAISE + ALL_IN) / CALL, postflop uniquement
 *   WTSD  : showdowns / mains où le joueur a vu le flop
 *   W$SD  : showdowns avec un résultat net positif / showdowns
 *   Gains : jetons récupérés - jetons mis (blindes comprises)
 */
public class PlayerStatisticsCalculator {

	private PlayerStatisticsCalculator() {}

	public static PlayerStatistics calculate(List<Hand> hands, String playerId, int bigBlind) {
		String playerName = playerId;
		int handsPlayed = 0, vpipCount = 0, pfrCount = 0;
		int aggressiveCount = 0, callCount = 0, sawFlop = 0;
		int wentToShowdown = 0, wonAtShowdown = 0;
		int threeBetOpp = 0, threeBetCount = 0;
		// Résultat ramené à la grosse blinde de référence : des mains à des limites différentes
		// (cash en centimes, tournoi en jetons) restent comparables en BB
		double net = 0;

		for (Hand hand : hands) {
			Optional<PlayerState> me = hand.getInitialStates().stream()
				.filter(ps -> ps.getId().equals(playerId)).findFirst();
			if (me.isEmpty()) continue;
			playerName = me.get().getName();
			handsPlayed++;

			HandReplay replay = new HandReplay(hand);
			boolean didVPIP = false, didPFR = false, foldedPreflop = false, threeBetSeen = false;

			List<Action> actions = hand.getActions();
			for (int i = 0; i < actions.size(); i++) {
				Action action = actions.get(i);
				if (!action.getPlayer().getId().equals(playerId)) continue;
				ActionType type = action.getType();
				BettingRound round = action.getRound();

				if (round == BettingRound.PREFLOP) {
					if (type == ActionType.CALL || type == ActionType.RAISE
							|| type == ActionType.BET || type == ActionType.ALL_IN) {
						didVPIP = true;
					}
					if (type.isAgressive()) didPFR = true;
					if (type == ActionType.FOLD) foldedPreflop = true;

					if (!threeBetSeen && replay.contextAt(i).raisesBefore() == 1) {
						threeBetSeen = true;
						threeBetOpp++;
						if (type.isAgressive()) threeBetCount++;
					}
				} else {
					if (type.isAgressive()) aggressiveCount++;
					if (type == ActionType.CALL) callCount++;
				}
			}
			if (didVPIP) vpipCount++;
			if (didPFR) pfrCount++;

			boolean sawTheFlop = !foldedPreflop && hand.getBoard().size() >= 3;
			if (sawTheFlop) sawFlop++;

			int result = replay.netResult(playerId);
			int handBB = hand.getBigBlind() > 0 ? hand.getBigBlind() : bigBlind;
			net += result * (double) bigBlind / handBB;

			if (!replay.hasFolded(playerId) && replay.wentToShowdown()) {
				wentToShowdown++;
				if (result > 0) wonAtShowdown++;
			}
		}

		return new PlayerStatistics(playerId, playerName, handsPlayed, vpipCount, pfrCount,
			callCount, aggressiveCount, sawFlop, wentToShowdown, wonAtShowdown,
			threeBetOpp, threeBetCount, (int) Math.round(net), bigBlind);
	}
}
