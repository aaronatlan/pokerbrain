package pokerbrain.engine;

import pokerbrain.model.core.*;
import pokerbrain.model.game.*;
import java.util.*;

/**
 * Orchestrateur principal d'une partie de Texas Hold'em (2-10 joueurs).
 *
 * Cycle d'une main :
 *   startNewHand() -> [preflop] -> dealFlop() -> [flop] -> dealTurn() -> [turn]
 *   -> dealRiver() -> [river] -> showdown()
 *
 * Chaque round d'enchères suit la boucle :
 *   while (!game.isRoundComplete()) {
 *       List<ActionType> valid = game.getValidActions();
 *       game.applyAction(chosen, amount);
 *   }
 *
 * La main se termine d'elle-même (isHandOver() devient vrai) quand :
 *   - un seul joueur n'est pas couché : il remporte tous les pots ;
 *   - le tour est fini et au plus un joueur peut encore miser (all-in) :
 *     le board est complété et le showdown est résolu automatiquement.
 * Dans tous les cas getHandWinnings() donne ce que chaque joueur a récupéré.
 */
public class PokerGame {

	// Config
	private int smallBlind;
	private int bigBlind;

	// Composants
	private final List<Player>      players;
	private PositionManager         positionManager;
	private final DealerEngine      dealerEngine;
	private final PotManager        potManager;

	// Etat de la main en cours
	private BettingRound           currentRound;
	private BettingRoundManager    roundManager;
	private List<Action>           handHistory = new ArrayList<>();
	private boolean                handOver;
	private boolean                wentToShowdown;
	private Player                 dealer;       // joueur au bouton
	private final Map<Player, Integer> startingStacks = new LinkedHashMap<>();
	private final Map<Player, Integer> blindsPosted   = new LinkedHashMap<>();

	public PokerGame(List<Player> players, int smallBlind, int bigBlind) {
		this(players, smallBlind, bigBlind, new Deck());
	}

	/** Constructeur avec deck fourni (deck à graine fixe pour des tests reproductibles). */
	public PokerGame(List<Player> players, int smallBlind, int bigBlind, Deck deck) {
		if (players == null || players.isEmpty()) {
			throw new IllegalArgumentException("Players ne peut pas être null");
		}
		if (players.size() < 2 || players.size() > 10) {
			throw new IllegalArgumentException(
				"Nombre de joueurs invalide : " + players.size() + " (attendu 2-10)");
		}
		if (smallBlind <= 0 || bigBlind <= 0 || bigBlind < smallBlind) {
			throw new IllegalArgumentException("Blindes invalides : SB=" + smallBlind + " BB=" + bigBlind);
		}
		this.players         = new ArrayList<>(players);
		this.smallBlind      = smallBlind;
		this.bigBlind        = bigBlind;
		this.positionManager = new PositionManager(players.size());
		this.dealerEngine    = new DealerEngine(deck);
		this.potManager      = new PotManager();
		this.handOver        = true;
	}

	/**
	 * Change les blindes entre deux mains (niveaux d'un tournoi).
	 *
	 * @throws IllegalStateException si une main est en cours
	 */
	public void setBlinds(int smallBlind, int bigBlind) {
		if (!this.handOver) {
			throw new IllegalStateException("Les blindes ne changent qu'entre deux mains");
		}
		if (smallBlind <= 0 || bigBlind <= 0 || bigBlind < smallBlind) {
			throw new IllegalArgumentException("Blindes invalides : SB=" + smallBlind + " BB=" + bigBlind);
		}
		this.smallBlind = smallBlind;
		this.bigBlind = bigBlind;
	}

	/**
	 * Démarre une nouvelle main : bouton, positions, cartes, blindes.
	 */
	public void startNewHand() {
		if (!this.handOver) {
			throw new IllegalStateException("La main précédente n'est pas terminée");
		}

		this.potManager.reset();
		this.dealerEngine.reset();
		this.handHistory    = new ArrayList<>();
		this.handOver       = false;
		this.wentToShowdown = false;
		this.startingStacks.clear();
		this.blindsPosted.clear();

		// Joueurs encore en jeu (stack > 0), dans l'ordre des sièges
		List<Player> activePlayers = new ArrayList<>();
		for (Player p : this.players) {
			p.resetForNewHand();
			if (p.getStack() > 0) {
				activePlayers.add(p);
			} else {
				p.setStatus(PlayerStatus.OUT);
			}
		}
		if (activePlayers.size() < 2) {
			this.handOver = true;
			throw new IllegalStateException("Pas assez de joueurs avec des jetons");
		}
		for (Player p : activePlayers) {
			this.startingStacks.put(p, p.getStack());
		}

		if (activePlayers.size() != this.positionManager.getPlayerCount()) {
			this.positionManager = new PositionManager(activePlayers.size());
		}

		// Rotation du bouton : prochain joueur encore en jeu après l'ancien bouton
		this.dealer = nextDealer(activePlayers);
		int dealerIdx = activePlayers.indexOf(this.dealer);

		List<Player> fromDealer = new ArrayList<>();
		for (int i = 0; i < activePlayers.size(); i++) {
			fromDealer.add(activePlayers.get((dealerIdx + i) % activePlayers.size()));
		}

		this.positionManager.assignPositions(fromDealer);
		for (int i = 0; i < fromDealer.size(); i++) {
			fromDealer.get(i).setSeat(i);
		}

		this.dealerEngine.dealHoleCards(this.positionManager.getPostflopOrder(fromDealer));
		postBlinds(fromDealer);

		startBettingRound(BettingRound.PREFLOP, this.positionManager.getPreflopOrder(fromDealer), this.bigBlind);
		checkEndOfHand();
	}

	private Player nextDealer(List<Player> activePlayers) {
		if (this.dealer == null) {
			return activePlayers.get(0);
		}
		int idx = this.players.indexOf(this.dealer);
		for (int i = 1; i <= this.players.size(); i++) {
			Player candidate = this.players.get((idx + i) % this.players.size());
			if (activePlayers.contains(candidate)) {
				return candidate;
			}
		}
		return activePlayers.get(0);
	}

	// Poster SB et BB. En heads-up, le BTN poste la SB.
	private void postBlinds(List<Player> fromDealer) {
		Player sb;
		Player bb;
		if (this.positionManager.isHeadsUp()) {
			sb = fromDealer.get(0);
			bb = fromDealer.get(1);
		} else {
			sb = this.positionManager.getPlayerAtPosition(fromDealer, Position.SB).orElse(null);
			bb = this.positionManager.getPlayerAtPosition(fromDealer, Position.BB).orElse(null);
		}
		if (sb != null) postBlind(sb, this.smallBlind);
		if (bb != null) postBlind(bb, this.bigBlind);
	}

	private void postBlind(Player p, int blind) {
		int amount = Math.min(blind, p.getStack());
		this.potManager.addBlind(p, amount);
		this.blindsPosted.put(p, amount);
	}

	// Progression du board

	public List<Card> dealFlop() {
		assertCanDeal();
		collectAndNextRound();
		List<Card> flop = this.dealerEngine.dealFlop();
		startBettingRound(BettingRound.FLOP, buildPostflopOrder(), 0);
		checkEndOfHand();
		return flop;
	}

	public Card dealTurn() {
		assertCanDeal();
		collectAndNextRound();
		Card turn = this.dealerEngine.dealTurn();
		startBettingRound(BettingRound.TURN, buildPostflopOrder(), 0);
		checkEndOfHand();
		return turn;
	}

	public Card dealRiver() {
		assertCanDeal();
		collectAndNextRound();
		Card river = this.dealerEngine.dealRiver();
		startBettingRound(BettingRound.RIVER, buildPostflopOrder(), 0);
		checkEndOfHand();
		return river;
	}

	// Actions

	public Action applyAction(ActionType type, int amount) {
		if (this.handOver || this.roundManager == null || this.roundManager.isComplete()) {
			throw new IllegalStateException("Aucun round en cours");
		}
		Action action = this.roundManager.processAction(type, amount);
		this.handHistory.add(action);
		checkEndOfHand();
		return action;
	}

	// Raccourci pour FOLD, CHECK, CALL, ALL_IN (pas de montant)
	public Action applyAction(ActionType type) {
		return applyAction(type, 0);
	}

	/**
	 * Showdown après la river : distribue les pots selon HandEvaluator.
	 * Si la main est déjà terminée (fin anticipée), renvoie simplement les gains.
	 */
	public Map<Player, Integer> showdown() {
		if (this.handOver) {
			return getHandWinnings();
		}
		assertRoundComplete();
		if (!this.dealerEngine.isRiverDealt()) {
			throw new IllegalStateException("Le showdown nécessite un board complet");
		}
		resolveShowdown();
		return getHandWinnings();
	}

	/**
	 * Détecte les fins de main anticipées :
	 *   - un seul joueur non couché : il gagne tout ;
	 *   - round terminé avec au plus un joueur capable de miser : board complété + showdown.
	 */
	private void checkEndOfHand() {
		if (this.handOver) return;
		List<Player> inGame = getInGamePlayers();

		if (inGame.size() == 1) {
			Player winner = inGame.get(0);
			this.potManager.collectBets(inGame);
			this.potManager.awardAllTo(winner);
			this.handOver = true;
			return;
		}

		if (this.roundManager != null && this.roundManager.isComplete() && countActivePlayers() <= 1) {
			while (!this.dealerEngine.isRiverDealt()) {
				if (!this.dealerEngine.isFlopDealt()) {
					this.dealerEngine.dealFlop();
				} else if (!this.dealerEngine.isTurnDealt()) {
					this.dealerEngine.dealTurn();
				} else {
					this.dealerEngine.dealRiver();
				}
			}
			resolveShowdown();
		}
	}

	private void resolveShowdown() {
		List<Player> inGame = getInGamePlayers();
		this.potManager.collectBets(inGame);
		this.potManager.awardPots(this.dealerEngine.getBoard(), buildPostflopOrder());
		this.wentToShowdown = inGame.size() >= 2;
		this.handOver = true;
	}

	// GETTERS

	public List<ActionType> getValidActions() {
		if (this.handOver || this.roundManager == null || this.roundManager.isComplete()) {
			return Collections.emptyList();
		}
		return this.roundManager.getValidActions(this.roundManager.getCurrentPlayer());
	}

	public Player getCurrentPlayer() {
		return this.roundManager.getCurrentPlayer();
	}

	public int getCurrentBetLevel() {
		if (this.roundManager == null) return 0;
		return this.roundManager.getCurrentBetLevel();
	}

	public boolean isRoundComplete() {
		return this.handOver || this.roundManager == null || this.roundManager.isComplete();
	}

	public boolean isHandOver() {
		return this.handOver;
	}

	/** Vrai si la main s'est terminée par un showdown entre au moins deux joueurs. */
	public boolean wentToShowdown() {
		return this.wentToShowdown;
	}

	public BettingRound getCurrentRound() {
		return this.currentRound;
	}

	public List<Card> getBoard() {
		return this.dealerEngine.getBoard();
	}

	public int getTotalPot() {
		return this.potManager.getTotalPot();
	}

	public List<Action> getHandHistory() {
		return Collections.unmodifiableList(this.handHistory);
	}

	public List<Player> getPlayers() {
		return Collections.unmodifiableList(this.players);
	}

	public List<SidePot> getSidePots() {
		return this.potManager.getFinalisedPots();
	}

	public int getSmallBlind() {
		return this.smallBlind;
	}

	public int getBigBlind() {
		return this.bigBlind;
	}

	/** Stacks des joueurs au début de la main, avant les blindes. */
	public Map<Player, Integer> getStartingStacks() {
		return Collections.unmodifiableMap(this.startingStacks);
	}

	/** Blindes effectivement postées dans la main en cours. */
	public Map<Player, Integer> getBlindsPosted() {
		return Collections.unmodifiableMap(this.blindsPosted);
	}

	/** Jetons récupérés par chaque joueur dans la main (pots gagnés + mises non payées rendues). */
	public Map<Player, Integer> getHandWinnings() {
		return new LinkedHashMap<>(this.potManager.getCollected());
	}

	/** Montant minimum légal pour un raise (total à atteindre). */
	public int getMinRaiseTo() {
		if (this.roundManager == null) return this.bigBlind * 2;
		return this.roundManager.getMinRaiseTo();
	}

	public int getCallAmount() {
		if (isRoundComplete()) return 0;
		return this.potManager.getCallAmount(this.roundManager.getCurrentPlayer());
	}

	/** Montant déjà misé par le joueur dans le tour en cours. */
	public int getContribution(Player player) {
		return this.potManager.getContribution(player);
	}

	// Helpers privés
	private void startBettingRound(BettingRound round, List<Player> ordered, int currentBet) {
		this.currentRound = round;
		this.roundManager = new BettingRoundManager(round, this.potManager, this.bigBlind);
		this.roundManager.start(ordered, currentBet);
	}

	private void collectAndNextRound() {
		this.potManager.collectBets(getInGamePlayers());
		for (Player p : this.players) {
			p.setHasActed(false);
		}
	}

	private void assertRoundComplete() {
		if (!isRoundComplete()) {
			throw new IllegalStateException("Le round " + this.currentRound + " n'est pas terminé");
		}
	}

	private void assertCanDeal() {
		if (this.handOver) {
			throw new IllegalStateException("La main est terminée");
		}
		assertRoundComplete();
	}

	/** Ordre postflop (SB -> BB -> ... -> BTN) des joueurs non couchés. */
	private List<Player> buildPostflopOrder() {
		List<Player> inGame = getInGamePlayers();
		List<Player> ordered = new ArrayList<>();
		for (Position pos : Arrays.asList(
				Position.SB, Position.BB,
				Position.UTG, Position.UTG1, Position.UTG2,
				Position.MP, Position.LJ, Position.HJ,
				Position.CO, Position.BTN)) {
			for (Player p : inGame) {
				if (p.getPosition() == pos) {
					ordered.add(p);
					break;
				}
			}
		}
		if (ordered.size() != inGame.size()) {
			ordered = new ArrayList<>(inGame);
		}
		return ordered;
	}

	private List<Player> getInGamePlayers() {
		List<Player> result = new ArrayList<>();
		for (Player p : this.players) {
			if (!p.isOut() && !p.isFolded()) {
				result.add(p);
			}
		}
		return result;
	}

	private long countActivePlayers() {
		return this.players.stream().filter(Player::isActive).count();
	}
}
