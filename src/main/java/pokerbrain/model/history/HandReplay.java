package pokerbrain.model.history;

import pokerbrain.model.core.Card;
import pokerbrain.model.game.Action;
import pokerbrain.model.game.ActionType;
import pokerbrain.model.game.BettingRound;
import pokerbrain.model.game.Position;

import java.util.*;

/**
 * Rejoue une main enregistrée à partir de ses seules actions et de l'état initial
 * des joueurs (stacks de début de main, positions, cartes).
 *
 * Pour chaque action, donne le contexte AU MOMENT où elle a été jouée : pot, niveau
 * de mise du tour, montant déjà misé par le joueur, board visible, adversaires encore
 * en lice, nombre de relances avant elle.
 *
 * Fonctionne aussi bien pour une main jouée dans la session que pour une main relue
 * depuis le disque, et ne dépend jamais des objets Player mutables de la partie.
 */
public final class HandReplay {

    /** Contexte d'une action, avant qu'elle soit jouée. */
    public record Context(
        int actionIndex,
        String playerId,
        BettingRound round,
        List<Card> board,
        int potBefore,
        int betLevelBefore,
        int contributionBefore,
        int stackBefore,
        int opponentsInHand,
        int raisesBefore) {

        /** Montant que le joueur doit payer pour suivre. */
        public int toCall() {
            return Math.max(0, betLevelBefore - contributionBefore);
        }

        public boolean facingBet() {
            return toCall() > 0;
        }
    }

    private final Hand hand;
    private final List<Context> contexts = new ArrayList<>();
    private final Map<String, Integer> blinds = new LinkedHashMap<>();
    private final Map<String, Integer> invested = new LinkedHashMap<>();
    private final Set<String> folded = new HashSet<>();

    public HandReplay(Hand hand) {
        this.hand = Objects.requireNonNull(hand);
        replay();
    }

    private void replay() {
        List<PlayerState> states = hand.getInitialStates();
        Map<String, Integer> stacks = new HashMap<>();
        for (PlayerState ps : states) {
            stacks.put(ps.getId(), ps.getStack());
            invested.put(ps.getId(), 0);
        }

        // Blindes : SB et BB, ou BTN + BB en tête-à-tête
        boolean headsUp = states.size() == 2;
        for (PlayerState ps : states) {
            int blind = 0;
            Position pos = ps.getPosition();
            if (pos == Position.SB || (headsUp && pos == Position.BTN)) blind = hand.getSmallBlind();
            if (pos == Position.BB) blind = hand.getBigBlind();
            blind = Math.min(blind, ps.getStack());
            if (blind > 0) {
                blinds.put(ps.getId(), blind);
                stacks.merge(ps.getId(), -blind, Integer::sum);
                invested.merge(ps.getId(), blind, Integer::sum);
            }
        }

        int pot = blinds.values().stream().mapToInt(Integer::intValue).sum();
        Map<String, Integer> contrib = new HashMap<>(blinds);
        int betLevel = contrib.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        BettingRound round = BettingRound.PREFLOP;
        int raises = 0;

        List<Action> actions = hand.getActions();
        for (int i = 0; i < actions.size(); i++) {
            Action a = actions.get(i);
            String id = a.getPlayer().getId();
            if (a.getRound() != round) {
                round = a.getRound();
                contrib.clear();
                betLevel = 0;
                raises = 0;
            }
            int opponents = 0;
            for (PlayerState ps : states) {
                if (!ps.getId().equals(id) && !folded.contains(ps.getId())) opponents++;
            }
            contexts.add(new Context(i, id, round, boardFor(round), pot,
                betLevel, contrib.getOrDefault(id, 0), stacks.getOrDefault(id, 0),
                opponents, raises));

            int amount = a.getAmount();
            if (amount > 0) {
                contrib.merge(id, amount, Integer::sum);
                stacks.merge(id, -amount, Integer::sum);
                invested.merge(id, amount, Integer::sum);
                pot += amount;
                int newContribution = contrib.get(id);
                if (newContribution > betLevel) {
                    if (a.getType().isAgressive()) raises++;
                    betLevel = newContribution;
                }
            }
            if (a.getType() == ActionType.FOLD) {
                folded.add(id);
            }
        }
    }

    /** Board visible pendant un tour donné. */
    public List<Card> boardFor(BettingRound round) {
        int n = switch (round) {
            case PREFLOP -> 0;
            case FLOP -> 3;
            case TURN -> 4;
            case RIVER -> 5;
        };
        List<Card> board = hand.getBoard();
        return List.copyOf(board.subList(0, Math.min(n, board.size())));
    }

    public Context contextAt(int actionIndex) {
        return contexts.get(actionIndex);
    }

    public List<Context> getContexts() {
        return Collections.unmodifiableList(contexts);
    }

    /** Blinde postée par un joueur (0 s'il n'en a pas posté). */
    public int blindOf(String playerId) {
        return blinds.getOrDefault(playerId, 0);
    }

    /** Total mis dans le pot par un joueur (blindes comprises). */
    public int investedBy(String playerId) {
        return invested.getOrDefault(playerId, 0);
    }

    /** Résultat net de la main pour un joueur : jetons récupérés - jetons mis. */
    public int netResult(String playerId) {
        return hand.getWinnings().getOrDefault(playerId, 0) - investedBy(playerId);
    }

    public boolean hasFolded(String playerId) {
        return folded.contains(playerId);
    }

    /** Vrai si la main s'est terminée par un showdown (au moins deux joueurs non couchés). */
    public boolean wentToShowdown() {
        long remaining = hand.getInitialStates().stream()
            .filter(ps -> !folded.contains(ps.getId())).count();
        return remaining >= 2;
    }

    public Optional<PlayerState> initialState(String playerId) {
        return hand.getInitialStates().stream().filter(ps -> ps.getId().equals(playerId)).findFirst();
    }
}
