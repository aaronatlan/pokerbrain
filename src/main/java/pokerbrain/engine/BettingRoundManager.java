package pokerbrain.engine;

import pokerbrain.model.game.*;
import java.util.*;

/**
 * Gère un tour d'enchères complet (montants en jetons entiers).
 *
 * Règles appliquées :
 *   - Un tour est terminé quand chaque joueur encore actif (ni couché, ni all-in)
 *     a parlé ET a égalisé la plus haute mise. Un joueur actif qui fait face à une
 *     mise doit toujours pouvoir répondre, même s'il est le dernier joueur actif
 *     (cas typique : tête-à-tête où l'adversaire vient de faire tapis).
 *   - S'il ne reste qu'un joueur actif et qu'il n'a rien à payer, le tour est fini :
 *     il n'a plus personne contre qui miser.
 *   - Min-raise = niveau de mise + dernière relance complète (au moins la BB).
 *   - Un all-in qui ne constitue pas une relance complète ne modifie pas le
 *     min-raise et ne rouvre pas les enchères pour ceux qui ont déjà égalisé ;
 *     ceux-ci doivent simplement payer le complément ou se coucher.
 */
public class BettingRoundManager {

    private final BettingRound round;
    private final PotManager   potManager;
    private final int          bigBlind;

    private List<Player> players;
    private int          currentIndex;
    private boolean      roundComplete;
    private int          currentBetLevel;
    private int          lastRaiseAmount; // taille de la dernière relance complète

    public BettingRoundManager(BettingRound round, PotManager potManager, int bigBlind) {
        this.round      = Objects.requireNonNull(round);
        this.potManager = Objects.requireNonNull(potManager);
        this.bigBlind   = bigBlind;
    }

    /**
     * Démarre le tour.
     * @param orderedPlayers joueurs dans l'ordre de parole
     * @param currentBet     niveau de mise de départ (BB preflop, 0 postflop)
     */
    public void start(List<Player> orderedPlayers, int currentBet) {
        Objects.requireNonNull(orderedPlayers, "Players ne peut pas être null");
        this.players         = new ArrayList<>(orderedPlayers);
        this.currentBetLevel = Math.max(currentBet, this.potManager.getHighestBet());
        this.lastRaiseAmount = this.bigBlind;
        for (Player p : this.players) {
            p.setHasActed(false);
        }
        this.roundComplete = false;
        this.currentIndex  = 0;
        if (isRoundComplete()) {
            this.roundComplete = true;
        } else {
            this.currentIndex = nextToAct(-1);
        }
    }

    // Traitement d'une action du joueur courant
    public Action processAction(ActionType type, int amount) {
        if (this.roundComplete) {
            throw new IllegalStateException("Le round " + this.round + " est déjà terminé");
        }

        Player current = getCurrentPlayer();
        validateAction(current, type);

        int actualAmount = 0;

        switch (type) {
            case FOLD:
                current.setStatus(PlayerStatus.FOLDED);
                break;

            case CHECK:
                break;

            case CALL: {
                actualAmount = Math.min(this.potManager.getCallAmount(current), current.getStack());
                this.potManager.addBet(current, actualAmount);
                break;
            }

            case BET: {
                if (amount < this.bigBlind) {
                    throw new IllegalArgumentException(
                        "Bet minimum = big blind (" + this.bigBlind + "), reçu : " + amount);
                }
                actualAmount = Math.min(amount, current.getStack());
                this.potManager.addBet(current, actualAmount);
                applyNewBetLevel();
                break;
            }

            case RAISE: {
                // amount = montant total à atteindre ("raise to")
                int minRaiseTo = getMinRaiseTo();
                if (amount < minRaiseTo) {
                    throw new IllegalArgumentException(
                        "Raise minimum à " + minRaiseTo + ", reçu : " + amount);
                }
                int alreadyIn = this.potManager.getContribution(current);
                actualAmount = Math.min(amount - alreadyIn, current.getStack());
                this.potManager.addBet(current, actualAmount);
                applyNewBetLevel();
                break;
            }

            case ALL_IN: {
                actualAmount = current.getStack();
                this.potManager.addBet(current, actualAmount);
                applyNewBetLevel();
                break;
            }
        }

        current.setHasActed(true);
        Action action = type.involvesMoney()
            ? new Action(current, type, actualAmount, this.round)
            : new Action(current, type, this.round);
        advance();
        return action;
    }

    /**
     * Met à jour le niveau de mise après une mise / relance / all-in.
     * Une relance complète rouvre les enchères ; une relance incomplète (all-in court)
     * oblige seulement les autres à payer le complément.
     */
    private void applyNewBetLevel() {
        int newHighest = this.potManager.getHighestBet();
        if (newHighest <= this.currentBetLevel) {
            return; // all-in qui ne dépasse pas la mise courante : simple call
        }
        int increment = newHighest - this.currentBetLevel;
        this.currentBetLevel = newHighest;
        if (increment >= this.lastRaiseAmount) {
            this.lastRaiseAmount = increment;
            reopenAction(this.currentIndex);
        }
        // relance incomplète : les joueurs qui doivent payer le complément sont
        // rappelés par needsToAct() puisque leur montant à payer est > 0
    }

    // Navigation
    private void advance() {
        if (isRoundComplete()) {
            this.roundComplete = true;
            return;
        }
        int next = nextToAct(this.currentIndex);
        if (next < 0) {
            this.roundComplete = true;
        } else {
            this.currentIndex = next;
        }
    }

    // Prochain joueur (après l'indice from) qui doit encore parler, -1 s'il n'y en a pas
    private int nextToAct(int from) {
        int n = this.players.size();
        for (int i = 1; i <= n; i++) {
            int idx = ((from + i) % n + n) % n;
            if (needsToAct(this.players.get(idx))) {
                return idx;
            }
        }
        return -1;
    }

    private boolean needsToAct(Player p) {
        return p.isActive() && (!p.hasActed() || this.potManager.getCallAmount(p) > 0);
    }

    private void reopenAction(int aggressorIdx) {
        for (int i = 0; i < this.players.size(); i++) {
            if (i != aggressorIdx && this.players.get(i).isActive()) {
                this.players.get(i).setHasActed(false);
            }
        }
    }

    // Validation
    private void validateAction(Player player, ActionType type) {
        List<ActionType> valid = getValidActions(player);
        if (!valid.contains(type)) {
            throw new IllegalArgumentException(
                "Action invalide " + type + " pour " + player.getName()
                + ". Actions valides : " + valid);
        }
    }

    public List<ActionType> getValidActions(Player player) {
        List<ActionType> valid = new ArrayList<>();
        if (!player.isActive()) return valid;

        int callAmount = this.potManager.getCallAmount(player);
        int stack      = player.getStack();
        int alreadyIn  = this.potManager.getContribution(player);
        boolean someoneCanRespond = this.players.stream()
            .anyMatch(p -> p != player && p.isActive());

        valid.add(ActionType.FOLD);
        if (callAmount == 0) {
            valid.add(ActionType.CHECK);
        }
        if (callAmount > 0 && stack > callAmount) {
            valid.add(ActionType.CALL);
        }
        if (this.currentBetLevel == 0 && someoneCanRespond && stack > this.bigBlind) {
            valid.add(ActionType.BET);
        }
        if (this.currentBetLevel > 0 && someoneCanRespond
                && stack + alreadyIn > getMinRaiseTo()) {
            valid.add(ActionType.RAISE);
        }
        if (stack > 0 && (someoneCanRespond || callAmount > 0)) {
            valid.add(ActionType.ALL_IN);
        }
        return valid;
    }

    // Fin de round
    private boolean isRoundComplete() {
        long nonFolded = this.players.stream().filter(p -> p.isActive() || p.isAllIn()).count();
        if (nonFolded <= 1) return true;

        List<Player> active = this.players.stream().filter(Player::isActive).toList();
        if (active.isEmpty()) return true;
        // Un seul joueur actif sans rien à payer : personne contre qui miser
        if (active.size() == 1 && this.potManager.getCallAmount(active.get(0)) == 0) return true;

        for (Player p : active) {
            if (needsToAct(p)) return false;
        }
        return true;
    }

    // Getters
    public Player getCurrentPlayer() {
        if (this.roundComplete) {
            throw new IllegalStateException("Le round est terminé");
        }
        return this.players.get(this.currentIndex);
    }

    public boolean isComplete() {
        return this.roundComplete;
    }

    public BettingRound getRound() {
        return this.round;
    }

    public int getCurrentBetLevel() {
        return this.currentBetLevel;
    }

    public List<Player> getActivePlayers() {
        List<Player> active = new ArrayList<>();
        for (Player p : this.players) {
            if (p.isActive() || p.isAllIn()) active.add(p);
        }
        return active;
    }

    /**
     * Montant minimum pour un raise légal (total à atteindre, pas le delta).
     * Formule : currentBetLevel + max(dernière relance complète, BB).
     */
    public int getMinRaiseTo() {
        return this.currentBetLevel + Math.max(this.lastRaiseAmount, this.bigBlind);
    }
}
