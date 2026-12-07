package pokerbrain.engine;

import java.util.*;
import pokerbrain.model.core.*;
import pokerbrain.model.game.*;

/*
 * Gère les contributions du tour en cours et les side pots.
 * Un joueur ALL_IN ne peut gagner que la part du pot à laquelle il a contribué :
 * pour chaque palier d'all-in on crée un pot avec les joueurs éligibles.
 *
 * Exemple :
 *   A (stack 100) ALL IN, B (stack 300) ALL IN, C (stack 500) ALL IN
 *   -> pot de 300 (100 x 3) pour A, B et C
 *   -> pot de 400 (200 x 2) pour B et C
 *   -> les 200 restants de C ne sont payés par personne : ils lui reviennent
 *
 * Le gestionnaire tient aussi le compte de ce que chaque joueur récupère du pot
 * pendant la main (gains + mises non payées rendues), via getCollected().
 */
public class PotManager {
	// montant investi par chaque joueur dans le tour en cours
	private final Map<Player, Integer> roundContributions;

	// side pots déjà constitués (au moins 2 joueurs éligibles)
	private final List<SidePot> finalisedPots;

	// jetons récupérés par chaque joueur depuis le début de la main
	private final Map<Player, Integer> collected;

	public PotManager() {
		this.roundContributions = new LinkedHashMap<>();
		this.finalisedPots      = new ArrayList<>();
		this.collected          = new LinkedHashMap<>();
	}

	// Enregistrer une mise
	public void addBet(Player player, int amount) {
		if (player == null) {
			throw new IllegalArgumentException("Player ne peut pas etre null");
		}
		if (amount <= 0) {
			throw new IllegalArgumentException("Amount doit etre positif : " + amount);
		}
		player.removeFromStack(amount);
		this.roundContributions.merge(player, amount, Integer::sum);
		player.setCurrentBet(this.roundContributions.get(player));
	}

	public void addBlind(Player player, int amount) {
		if (amount > 0) {
			addBet(player, amount);
		}
	}

	/**
	 * Clôt le tour en cours : transforme les contributions en pots.
	 * @param nonFoldedPlayers joueurs encore en lice (actifs ou all-in)
	 */
	public void collectBets(List<Player> nonFoldedPlayers) {
		if (nonFoldedPlayers == null || nonFoldedPlayers.isEmpty() || this.roundContributions.isEmpty()) {
			resetRound(nonFoldedPlayers);
			return;
		}
		// Paliers : contributions des joueurs all-in de ce tour, par ordre croissant
		List<Integer> caps = new ArrayList<>();
		for (Player p : this.roundContributions.keySet()) {
			if (p.isAllIn() && nonFoldedPlayers.contains(p)) {
				caps.add(this.roundContributions.get(p));
			}
		}
		Collections.sort(caps);

		int alreadyTaken = 0;
		for (int cap : caps) {
			if (cap <= alreadyTaken) {
				continue;
			}
			int potAmount = 0;
			for (int c : this.roundContributions.values()) {
				potAmount += Math.min(c, cap) - Math.min(c, alreadyTaken);
			}
			if (potAmount > 0) {
				awardOrRegister(eligibleAbove(nonFoldedPlayers, alreadyTaken), potAmount);
			}
			alreadyTaken = cap;
		}

		// Reste au-dessus du dernier palier
		int mainAmount = 0;
		for (int c : this.roundContributions.values()) {
			mainAmount += Math.max(0, c - alreadyTaken);
		}
		if (mainAmount > 0) {
			awardOrRegister(eligibleAbove(nonFoldedPlayers, alreadyTaken), mainAmount);
		}
		resetRound(nonFoldedPlayers);
	}

	private void resetRound(List<Player> players) {
		// Les joueurs couchés pendant le tour ont aussi une mise à remettre à zéro
		for (Player p : this.roundContributions.keySet()) {
			p.setCurrentBet(0);
		}
		this.roundContributions.clear();
		if (players != null) {
			for (Player p : players) {
				p.setCurrentBet(0);
			}
		}
	}

	// 1 seul éligible : le montant lui revient directement (mise non payée).
	// Sinon : side pot à attribuer au showdown.
	private void awardOrRegister(List<Player> eligible, int amount) {
		if (eligible.isEmpty()) {
			return;
		}
		if (eligible.size() == 1) {
			credit(eligible.get(0), amount);
		} else {
			this.finalisedPots.add(new SidePot(amount, eligible));
		}
	}

	// Joueurs non couchés ayant mis strictement plus que `level` ce tour
	private List<Player> eligibleAbove(List<Player> nonFolded, int level) {
		List<Player> result = new ArrayList<>();
		for (Player p : nonFolded) {
			if (this.roundContributions.getOrDefault(p, 0) > level) {
				result.add(p);
			}
		}
		// Joueurs all-in d'un tour précédent : ils n'ont rien mis ce tour, ils ne sont pas éligibles.
		// Si plus personne n'a misé au-dessus du palier, le pot revient au dernier joueur en lice.
		return result;
	}

	private void credit(Player p, int amount) {
		p.addToStack(amount);
		this.collected.merge(p, amount, Integer::sum);
	}

	/**
	 * Attribue un pot sans showdown : tous les pots vont au dernier joueur en lice.
	 */
	public void awardAllTo(Player winner) {
		for (SidePot sp : this.finalisedPots) {
			credit(winner, sp.getAmount());
		}
		this.finalisedPots.clear();
	}

	/**
	 * Distribution des pots au showdown.
	 * Le jeton résiduel (odd chip) va au gagnant le plus proche de la gauche du bouton.
	 * @return les montants gagnés au showdown par joueur
	 */
	public Map<Player, Integer> awardPots(List<Card> board, List<Player> orderedPlayers) {
		Map<Player, Integer> winnings = new LinkedHashMap<>();

		for (SidePot sidePot : this.finalisedPots) {
			List<Player> winners = findWinners(sidePot.getEligiblePlayers(), board);
			if (winners.isEmpty()) {
				continue;
			}
			int pot     = sidePot.getAmount();
			int share   = pot / winners.size();
			int oddChip = pot % winners.size();

			for (Player winner : winners) {
				credit(winner, share);
				winnings.merge(winner, share, Integer::sum);
			}
			if (oddChip > 0) {
				Player oddWinner = findFirstInOrder(winners, orderedPlayers);
				credit(oddWinner, oddChip);
				winnings.merge(oddWinner, oddChip, Integer::sum);
			}
		}
		this.finalisedPots.clear();
		return winnings;
	}

	private Player findFirstInOrder(List<Player> targets, List<Player> orderedPlayers) {
		for (Player p : orderedPlayers) {
			if (targets.contains(p)) {
				return p;
			}
		}
		return targets.get(0);
	}

	private List<Player> findWinners(List<Player> players, List<Card> board) {
		HandRank bestRank = null;
		List<Player> winners = new ArrayList<>();

		for (Player p : players) {
			List<Card> cards = new ArrayList<>(board);
			cards.addAll(p.getHoleCards());
			HandRank rank = HandEvaluator.evaluateBestHand(cards);
			int cmp = bestRank == null ? 1 : rank.compareTo(bestRank);
			if (cmp > 0) {
				bestRank = rank;
				winners.clear();
				winners.add(p);
			} else if (cmp == 0) {
				winners.add(p);
			}
		}
		return winners;
	}

	// Getters
	public int getTotalPot() {
		int finalised = this.finalisedPots.stream().mapToInt(SidePot::getAmount).sum();
		return finalised + getCurrentRoundTotal();
	}

	public int getCurrentRoundTotal() {
		return this.roundContributions.values().stream().mapToInt(Integer::intValue).sum();
	}

	public List<SidePot> getFinalisedPots() {
		return Collections.unmodifiableList(this.finalisedPots);
	}

	public int getHighestBet() {
		return this.roundContributions.values().stream()
				.mapToInt(Integer::intValue).max().orElse(0);
	}

	public int getContribution(Player player) {
		return this.roundContributions.getOrDefault(player, 0);
	}

	public int getCallAmount(Player player) {
		return Math.max(0, getHighestBet() - getContribution(player));
	}

	/** Jetons récupérés par chaque joueur depuis le début de la main (gains + mises rendues). */
	public Map<Player, Integer> getCollected() {
		return Collections.unmodifiableMap(this.collected);
	}

	public void reset() {
		this.roundContributions.clear();
		this.finalisedPots.clear();
		this.collected.clear();
	}
}
