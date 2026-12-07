package pokerbrain.lab;

import pokerbrain.engine.PokerGame;
import pokerbrain.model.game.*;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PreflopEquity;
import pokerbrain.solver.RangeEquity;

import java.util.*;

/**
 * Agent qui modélise ses adversaires et s'y adapte.
 *
 * Préflop : il joue comme son agent de base, mais vole les blindes plus souvent
 * quand les joueurs restant à parler sont serrés.
 *
 * Postflop : la range de chaque adversaire est estimée à partir de ses statistiques
 * (ses meilleures mains à hauteur de son PFR s'il a relancé préflop, de son VPIP sinon),
 * puis l'équité est calculée contre ces ranges. Ensuite :
 *   - pas de mise à payer : value bet (plus fin et plus gros contre un joueur qui ne se couche pas),
 *     bluff seulement si les adversaires se couchent assez souvent pour le rentabiliser ;
 *   - mise à payer : comparaison avec la cote du pot, corrigée selon l'agressivité du miseur
 *     (on paie plus large contre un joueur qui mise tout le temps, plus serré contre un passif).
 */
public final class AdaptiveAgent implements Agent {

    private static final int EQUITY_ITERATIONS = 1500;

    private final String selfId;
    private final Agent base;
    private final OpponentModel model;
    private final RangeEquity rangeEquity;
    private final PreflopEquity preflop;
    private final SplittableRandom rng;
    private final boolean learning;

    public AdaptiveAgent(String selfId, Agent base, int[] lookupTable, long seed) {
        this(selfId, base, lookupTable, seed, true);
    }

    /**
     * @param learning false pour figer le modèle sur ses valeurs a priori
     *                 (sert d'ablation : même logique de jeu, sans lecture des adversaires)
     */
    public AdaptiveAgent(String selfId, Agent base, int[] lookupTable, long seed, boolean learning) {
        this.selfId = selfId;
        this.base = base;
        this.model = new OpponentModel(selfId);
        this.rangeEquity = new RangeEquity(lookupTable, seed);
        this.preflop = PreflopEquity.load();
        this.rng = new SplittableRandom(seed ^ 0x9E3779B97F4A7C15L);
        this.learning = learning;
    }

    @Override
    public String name() {
        return learning ? "Adaptatif" : "Adaptatif sans modèle";
    }

    public OpponentModel model() {
        return model;
    }

    @Override
    public void handFinished(PokerGame game) {
        if (learning) model.record(game);
    }

    @Override
    public Action decide(PokerGame game, Player me) {
        if (game.getCurrentRound() == BettingRound.PREFLOP) {
            Action steal = trySteal(game, me);
            return steal != null ? steal : base.decide(game, me);
        }
        return postflop(game, me);
    }

    // ── Préflop : vol de blindes contre des joueurs serrés ───────────────────

    private Action trySteal(PokerGame game, Player me) {
        Position pos = me.getPosition();
        if (pos != Position.BTN && pos != Position.CO && pos != Position.SB) return null;
        boolean unopened = game.getHandHistory().stream()
            .noneMatch(a -> a.getType() != ActionType.FOLD);
        if (!unopened || !game.getValidActions().contains(ActionType.RAISE)) return null;

        List<Player> behind = opponentsInHand(game, me);
        if (behind.isEmpty()) return null;
        double avgVpip = behind.stream().mapToDouble(p -> model.of(p.getId()).vpip()).average().orElse(1);
        if (avgVpip >= 0.25) return null;

        int hand = HandClass.of(me.getHoleCards().get(0), me.getHoleCards().get(1));
        if (preflop.topRange(0.45)[hand] <= rng.nextDouble()) return null;
        int target = Math.max(game.getMinRaiseTo(), (int) Math.round(2.5 * game.getBigBlind()));
        return raiseTo(game, me, target);
    }

    // ── Postflop ────────────────────────────────────────────────────────────

    private Action postflop(PokerGame game, Player me) {
        List<Player> opponents = opponentsInHand(game, me);
        if (opponents.isEmpty()) return check(game, me);

        Set<String> preflopRaisers = new HashSet<>();
        for (Action a : game.getHandHistory()) {
            if (a.getRound() == BettingRound.PREFLOP
                && (a.getType() == ActionType.RAISE || a.getType() == ActionType.ALL_IN || a.getType() == ActionType.BET)) {
                preflopRaisers.add(a.getPlayer().getId());
            }
        }
        List<double[]> ranges = new ArrayList<>();
        for (Player o : opponents) {
            OpponentModel.Stats s = model.of(o.getId());
            double width = preflopRaisers.contains(o.getId()) ? s.pfr() : s.vpip();
            ranges.add(preflop.topRange(Math.max(0.05, Math.min(1, width))));
        }
        double eq = rangeEquity.equity(me.getHoleCards(), game.getBoard(), ranges, EQUITY_ITERATIONS);

        int toCall = game.getCallAmount();
        int pot = game.getTotalPot();
        List<ActionType> valid = game.getValidActions();

        if (toCall == 0) {
            boolean stations = opponents.stream().allMatch(o -> model.of(o.getId()).foldToBet() < 0.35);
            double valueThreshold = stations ? 0.55 : 0.62;
            if (eq >= valueThreshold) {
                return bet(game, me, stations ? 0.9 : 0.6);
            }
            if (eq < 0.40) {
                // Un bluff de 60 % du pot est rentable si tout le monde se couche plus de 37,5 % du temps
                double allFold = 1;
                for (Player o : opponents) allFold *= model.of(o.getId()).foldToBet();
                if (allFold > 0.47 && rng.nextDouble() < Math.min(0.8, (allFold - 0.375) * 3)) {
                    return bet(game, me, 0.6);
                }
            }
            return check(game, me);
        }

        double required = toCall / (double) (pot + toCall);
        Player bettor = lastAggressor(game);
        if (bettor != null && bettor != me) {
            double af = model.of(bettor.getId()).aggression();
            if (af > 2.5) required -= 0.06;
            else if (af < 0.8) required += 0.08;
        }
        if (eq > 0.78 && valid.contains(ActionType.RAISE)) {
            return raiseTo(game, me, 3 * game.getCurrentBetLevel());
        }
        if (eq >= required) {
            if (valid.contains(ActionType.CALL)) return new Action(me, ActionType.CALL, toCall, game.getCurrentRound());
            if (valid.contains(ActionType.ALL_IN)) return allIn(game, me);
        }
        return valid.contains(ActionType.CHECK) ? check(game, me) : new Action(me, ActionType.FOLD, game.getCurrentRound());
    }

    // ── Outils ──────────────────────────────────────────────────────────────

    private static List<Player> opponentsInHand(PokerGame game, Player me) {
        List<Player> out = new ArrayList<>();
        for (Player p : game.getStartingStacks().keySet()) {
            if (p != me && !p.isFolded() && !p.isOut()) out.add(p);
        }
        return out;
    }

    private static Player lastAggressor(PokerGame game) {
        List<Action> h = game.getHandHistory();
        for (int i = h.size() - 1; i >= 0; i--) {
            Action a = h.get(i);
            if (a.getRound() != game.getCurrentRound()) break;
            ActionType t = a.getType();
            if (t == ActionType.BET || t == ActionType.RAISE || t == ActionType.ALL_IN) return a.getPlayer();
        }
        return null;
    }

    private static Action check(PokerGame game, Player me) {
        return game.getValidActions().contains(ActionType.CHECK)
            ? new Action(me, ActionType.CHECK, game.getCurrentRound())
            : new Action(me, ActionType.FOLD, game.getCurrentRound());
    }

    private static Action allIn(PokerGame game, Player me) {
        return new Action(me, ActionType.ALL_IN, me.getStack(), game.getCurrentRound());
    }

    private static Action bet(PokerGame game, Player me, double potFraction) {
        List<ActionType> valid = game.getValidActions();
        int amount = Math.max(game.getBigBlind(), (int) Math.round(game.getTotalPot() * potFraction));
        if (amount >= me.getStack()) {
            return valid.contains(ActionType.ALL_IN) ? allIn(game, me) : check(game, me);
        }
        if (valid.contains(ActionType.BET)) return new Action(me, ActionType.BET, amount, game.getCurrentRound());
        return check(game, me);
    }

    private static Action raiseTo(PokerGame game, Player me, int target) {
        List<ActionType> valid = game.getValidActions();
        int to = Math.max(game.getMinRaiseTo(), target);
        if (to - game.getContribution(me) >= me.getStack()) {
            return valid.contains(ActionType.ALL_IN) ? allIn(game, me) : check(game, me);
        }
        if (valid.contains(ActionType.RAISE)) return new Action(me, ActionType.RAISE, to, game.getCurrentRound());
        return valid.contains(ActionType.CALL)
            ? new Action(me, ActionType.CALL, game.getCallAmount(), game.getCurrentRound())
            : check(game, me);
    }
}
