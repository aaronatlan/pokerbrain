package pokerbrain.bot;

import pokerbrain.model.core.Card;
import pokerbrain.model.core.Rank;
import pokerbrain.engine.PokerGame;
import pokerbrain.engine.Tournament;
import pokerbrain.model.game.*;
import pokerbrain.simulator.MonteCarloEngine;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PushFoldSolver;

import java.util.*;

/**
 * Bot de poker configurable par profil (heatmap preflop + parametres postflop).
 *
 * DECISION PREFLOP :
 *   1. Consulter la heatmap du profil pour la position courante
 *   2. La heatmap retourne FOLD / CALL / RAISE
 *   3. Adapter l'action aux actions légales (validActions)
 *
 * DECISION POSTFLOP :
 *   1. Estimer l'équité via Monte Carlo (si engine disponible) ou fallback 0.5
 *   2. Face à une mise : comparer équité vs cote du pot -> call/fold/raise
 *   3. Sans mise : c-bet / value-bet / bluff selon paramètres du profil
 *
 * EN TOURNOI ({@link #setIcm}) :
 *   Les décisions où tout le tapis est en jeu passent par l'ICM ({@link IcmPlay}) :
 *   push/fold d'équilibre ICM en petite blinde (et en grosse blinde face à son tapis) quand
 *   les tapis sont courts, équité nécessaire calculée en ICM face à une grosse mise ou un tapis,
 *   ouverture à tapis sous 10 BB. Le reste du jeu ne change pas.
 *
 * CONSTRUCTION DES ACTIONS :
 *   buildAction() est le point de sécurité : si l'action voulue n'est pas
 *   dans validActions, elle tombe en cascade vers un fallback (CHECK > FOLD).
 */
public class Bot {
    private final String playerId;
    private final BotProfile profile;
    private final Random rng;
    private final MonteCarloEngine engine;
    private final int mcIterations;

    // Itérations Monte Carlo par défaut pour l'estimation d'équité
    public static final int DEFAULT_MC_ITERATIONS = 10000;

    // Seuil d'équité pour value-bet
    private static final double VALUE_BET_THRESHOLD = 0.62;

    // Seuil sous lequel on considère la main faible (eligible bluff)
    private static final double BLUFF_EQUITY_MAX = 0.30;

    // Réduction du barrel frequency sur les streets suivantes
    private static final double TURN_BARREL_FACTOR  = 0.65;
    private static final double RIVER_BARREL_FACTOR = 0.45;

    //Constructeurs

    //Constructeur sans Monte Carlo engine - equity estimée à 0.5 au cas où
    public Bot(String playerId, BotProfile profile) {
        this(playerId, profile, null);
    }

    //Constructeur normal 
    public Bot(String playerId, BotProfile profile, MonteCarloEngine engine) {
        this(playerId, profile, engine, new Random().nextLong(), DEFAULT_MC_ITERATIONS);
    }

    /** Constructeur reproductible : graine fixée et nombre d'itérations Monte Carlo choisi. */
    public Bot(String playerId, BotProfile profile, MonteCarloEngine engine, long seed, int mcIterations) {
        if (playerId == null || playerId.isEmpty()) {
            throw new IllegalArgumentException("playerId ne peut pas être null ou vide");
        }
        if (profile == null) {
            throw new IllegalArgumentException("profile ne peut pas être null");
        }
        this.playerId = playerId;
        this.profile = profile;
        this.engine = engine;
        this.rng = new Random(seed);
        this.mcIterations = Math.max(100, mcIterations);
    }

    // Relance minimale légale (montant total) pour la décision en cours
    private int minRaiseTo;

    // Tournoi en cours, ou null hors tournoi (le bot joue alors en jetons)
    private volatile IcmContext icm;

    /** Active le jeu ICM pour un tournoi (null pour revenir au jeu en jetons). */
    public void setIcm(IcmContext icm) {
        this.icm = icm;
    }

    public IcmContext getIcm() {
        return icm;
    }

    //Point d'entrée : retourne l'action que le bot décide de jouer.
    public Action decide(BettingRound round, Player me, List<Card> board,
                         int totalPot, int currentBetLevel, int bigBlind,
                         List<ActionType> validActions, int nbAdversaires) {
        return decide(round, me, board, totalPot, currentBetLevel, bigBlind, validActions,
                      nbAdversaires, currentBetLevel + bigBlind);
    }

    /**
     * Point d'entrée complet.
     * @param minRaiseTo relance minimale légale (total à atteindre), voir PokerGame.getMinRaiseTo()
     */
    public synchronized Action decide(BettingRound round, Player me, List<Card> board,
                         int totalPot, int currentBetLevel, int bigBlind,
                         List<ActionType> validActions, int nbAdversaires, int minRaiseTo) {
        if (validActions == null || validActions.isEmpty()) {
            throw new IllegalArgumentException("Aucune action valide");
        }
        this.minRaiseTo = minRaiseTo;

        IcmContext context = this.icm;
        if (context != null) {
            Action a = decideIcm(context, round, me, board, totalPot, currentBetLevel, bigBlind,
                                 validActions, nbAdversaires);
            if (a != null) return a;
        }

        if (round == BettingRound.PREFLOP) {
            return decidePreflopFromHeatmap(me, currentBetLevel, bigBlind, round, validActions);
        } else {
            return decidePostflop(me, board, totalPot, currentBetLevel, bigBlind, round, validActions, nbAdversaires);
        }
    }

    //Décision en Preflop par lecture de la heatmap
    private Action decidePreflopFromHeatmap(Player me, int currentBetLevel,
                                             int bigBlind, BettingRound round,
                                             List<ActionType> valid) {
        List<Card> hole = me.getHoleCards();
        Card c1 = hole.get(0);
        Card c2 = hole.get(1);
        boolean isSuited = c1.getSuit() == c2.getSuit();
        Position pos = me.getPosition();

        // Lire l'action dans la heatmap
        ActionType heatmapAction = profile.getRangeFor(pos)
                .getAction(c1.getRank(), c2.getRank(), isSuited);

        switch (heatmapAction) {
            case FOLD:
                // La main est nulle -> CHECK si possible, sinon FOLD
                if (valid.contains(ActionType.CHECK)) {
                    return buildAction(me, ActionType.CHECK, valid, 0, round);
                }
                return buildAction(me, ActionType.FOLD, valid, 0, round);

            case CALL:
                // Main correcte : CHECK si c'est gratuit, sinon CALL (tapis si le call coûte tout)
                if (valid.contains(ActionType.CHECK)) {
                    return buildAction(me, ActionType.CHECK, valid, 0, round);
                }
                return buildAction(me, ActionType.CALL, valid, 0, round);

            case RAISE:
                boolean facingRaise = currentBetLevel > bigBlind;

                if (!facingRaise) {
                    // Personne n'a relancé -> open raise (relance de l'option en BB)
                    int openSize = (int)(bigBlind * profile.getOpenRaiseMultiplier());
                    return buildAction(me, ActionType.RAISE, valid, openSize, round);
                }
                // Face à une relance -> 3-bet si main premium, sinon call
                if (isPremium(c1.getRank(), c2.getRank(), isSuited)) {
                    return buildAction(me, ActionType.RAISE, valid, currentBetLevel * 3, round);
                }
                if (valid.contains(ActionType.CALL) || valid.contains(ActionType.ALL_IN)) {
                    return buildAction(me, ActionType.CALL, valid, 0, round);
                }
                // Fallback : CHECK ou FOLD
                if (valid.contains(ActionType.CHECK)) {
                    return buildAction(me, ActionType.CHECK, valid, 0, round);
                }
                return buildAction(me, ActionType.FOLD, valid, 0, round);

            default:
                return buildAction(me, ActionType.FOLD, valid, 0, round);
        }
    }

    /**
     * Prise de décision postflop basée sur l'équité MC et les paramètres du profil
     *
     * Logique :
     *   - Face à une mise ->comparer equity vs cote du pot
     *   - Pas de mise -> c-bet / value-bet / bluff selon profil
     *   - Sur turn/river, réduire la fréquence de barrel
     */
    private Action decidePostflop(Player me, List<Card> board, int totalPot,
                                   int currentBetLevel, int bigBlind,
                                   BettingRound round, List<ActionType> valid, int nbAdversaires) {
        double equity = estimateEquity(me, board, nbAdversaires);

        // Facteur de barrel (réduction sur turn/river)
        double barrelFactor = 1.0;
        if (round == BettingRound.TURN) {
            barrelFactor = TURN_BARREL_FACTOR;
        }
        if (round == BettingRound.RIVER) {
            barrelFactor = RIVER_BARREL_FACTOR;
        }

        // Face à une mise dès qu'il y a quelque chose à payer (même si payer = tapis)
        boolean facingBet = currentBetLevel > me.getCurrentBet();

        if (facingBet) {
            //analyse des pots odds
            int callAmount = Math.max(1, Math.min(currentBetLevel - me.getCurrentBet(), me.getStack()));
            double breakEven = PotOddsCalculator.breakEvenEquity(totalPot, callAmount);

            if (equity >= VALUE_BET_THRESHOLD && valid.contains(ActionType.RAISE)) {
                // Équité excellente -> raise pour value
                int raiseSize = (int)(totalPot * profile.getCBetSizingFraction()) + currentBetLevel;
                return buildAction(me, ActionType.RAISE, valid, raiseSize, round);
            }

            if (equity >= breakEven) {
                // Équité suffisante pour call profitablement
                return buildAction(me, ActionType.CALL, valid, 0, round);
            }

            // Equity insuffisante -> fold to raise selon profil
            if (rng.nextDouble() < profile.getFoldToRaisePercent()) {
                return buildAction(me, ActionType.FOLD, valid, 0, round);
            }
            // Parfois call quand même (calling station)
            if (valid.contains(ActionType.CALL)) {
                return buildAction(me, ActionType.CALL, valid, 0, round);
            }
            return buildAction(me, ActionType.FOLD, valid, 0, round);

        } else {
            //Pas de mise : c-bet / value-bet / bluff
            if (equity >= VALUE_BET_THRESHOLD) {
                // Value bet
                if (valid.contains(ActionType.BET)) {
                    int betSize = Math.max(bigBlind,
                        (int)(totalPot * profile.getCBetSizingFraction()));
                    return buildAction(me, ActionType.BET, valid, betSize, round);
                }
            }

            // C-bet (modifié par barrel factor)
            double effectiveCBet = profile.getCBetFrequency() * barrelFactor;
            if (rng.nextDouble() < effectiveCBet && valid.contains(ActionType.BET)) {
                int betSize = Math.max(bigBlind,
                    (int)(totalPot * profile.getCBetSizingFraction()));
                return buildAction(me, ActionType.BET, valid, betSize, round);
            }

            // Bluff occasionnel (main faible)
            if (equity <= BLUFF_EQUITY_MAX
                    && rng.nextDouble() < profile.getBluffFrequency() * barrelFactor
                    && valid.contains(ActionType.BET)) {
                int bluffSize = Math.max(bigBlind, (int)(totalPot * 0.5));
                return buildAction(me, ActionType.BET, valid, bluffSize, round);
            }

            // Sinon check
            if (valid.contains(ActionType.CHECK)) {
                return buildAction(me, ActionType.CHECK, valid, 0, round);
            }
            return buildAction(me, ActionType.FOLD, valid, 0, round);
        }
    }

    // ── Tournoi : décisions ICM ─────────────────────────────────────────────

    /** Décision ICM, ou null quand la situation se joue comme hors tournoi. */
    private Action decideIcm(IcmContext context, BettingRound round, Player me, List<Card> board,
                             int totalPot, int currentBetLevel, int bigBlind,
                             List<ActionType> valid, int nbAdversaires) {
        PokerGame g = context.game().get();
        Tournament t = context.tournament();
        if (g == null || t.playersLeft() < 2 || me.getHoleCards().size() != 2) return null;

        if (round == BettingRound.PREFLOP) {
            List<Card> hole = me.getHoleCards();
            int hand = HandClass.of(hole.get(0), hole.get(1));
            List<Player> seated = IcmPlay.seated(g);
            Player sb = IcmPlay.smallBlind(seated), bb = IcmPlay.bigBlind(seated);
            long inHand = seated.stream().filter(p -> !p.isFolded()).count();

            // Tout le monde s'est couché jusqu'aux blindes : push/fold d'équilibre ICM
            if (sb != null && bb != null && inHand == 2 && !sb.isFolded() && !bb.isFolded()) {
                double eff = IcmPlay.effectiveBB(g, sb, bb);
                if (me == sb && currentBetLevel <= bigBlind && eff <= IcmPlay.PUSH_FOLD_MAX_BB) {
                    PushFoldSolver.Strategy s = IcmPlay.icmStrategy(g, context, seated, sb, bb);
                    return rng.nextDouble() < s.push()[hand]
                        ? buildAction(me, ActionType.ALL_IN, valid, me.getStack(), round)
                        : foldOrCheck(me, valid, round);
                }
                if (me == bb && sb.isAllIn() && eff <= 2 * IcmPlay.PUSH_FOLD_MAX_BB) {
                    PushFoldSolver.Strategy s = IcmPlay.icmStrategy(g, context, seated, sb, bb);
                    return rng.nextDouble() < s.call()[hand]
                        ? buildAction(me, ActionType.CALL, valid, 0, round)
                        : foldOrCheck(me, valid, round);
                }
            }

            // Grosse relance ou tapis : payer seulement avec l'équité exigée par l'ICM
            if (IcmPlay.isBigCall(g, me)) {
                IcmPlay.CallSpot spot = IcmPlay.callSpot(g, context, me);
                if (spot == null) return null;
                double eff = IcmPlay.effectiveBB(g, me, spot.aggressor());
                double equity = IcmPlay.equityVsShove(hand, eff);
                return equity >= spot.requiredEquity()
                    ? buildAction(me, ActionType.CALL, valid, 0, round)
                    : foldOrCheck(me, valid, round);
            }

            // Tapis court sans relance devant : on ouvre à tapis plutôt qu'en petite relance
            if (currentBetLevel <= bigBlind && shortestCoverBB(g, me) <= IcmPlay.SHORT_SHOVE_BB) {
                Card c1 = hole.get(0), c2 = hole.get(1);
                ActionType planned = profile.getRangeFor(me.getPosition())
                    .getAction(c1.getRank(), c2.getRank(), c1.getSuit() == c2.getSuit());
                if (planned == ActionType.RAISE) {
                    return buildAction(me, ActionType.ALL_IN, valid, me.getStack(), round);
                }
            }
            return null;
        }

        // Postflop : face à une mise qui engage le tapis, seuil d'équité ICM
        if (IcmPlay.isBigCall(g, me)) {
            IcmPlay.CallSpot spot = IcmPlay.callSpot(g, context, me);
            if (spot == null) return null;
            double equity = estimateEquity(me, board, nbAdversaires);
            if (equity < spot.requiredEquity()) return foldOrCheck(me, valid, round);
            if (equity >= VALUE_BET_THRESHOLD && valid.contains(ActionType.ALL_IN)) {
                return buildAction(me, ActionType.ALL_IN, valid, me.getStack(), round);
            }
            return buildAction(me, ActionType.CALL, valid, 0, round);
        }
        return null;
    }

    /** Tapis effectif (en BB) face au plus gros tapis encore dans la main. */
    private static double shortestCoverBB(PokerGame g, Player me) {
        int mine = g.getStartingStacks().getOrDefault(me, me.getStack()), biggest = 0;
        for (Player p : IcmPlay.seated(g)) {
            if (p != me && !p.isFolded()) biggest = Math.max(biggest, g.getStartingStacks().get(p));
        }
        return Math.min(mine, biggest) / (double) g.getBigBlind();
    }

    private Action foldOrCheck(Player me, List<ActionType> valid, BettingRound round) {
        if (valid.contains(ActionType.CHECK)) return buildAction(me, ActionType.CHECK, valid, 0, round);
        return buildAction(me, ActionType.FOLD, valid, 0, round);
    }

    //Estimation d'équité
    private double estimateEquity(Player me, List<Card> board, int nbAdversaires) {
        if (engine == null) {
            return 0.5;
        }

        List<Card> hole = me.getHoleCards();
        if (hole.size() != 2) {
            throw new IllegalStateException("Le bot " + playerId + " n'a pas exactement 2 cartes : " + hole.size()
        + ". Bug dans DealerEngine ou Player.clearHoleCards() appelé trop tôt.");
        }

        try {
            MonteCarloEngine.EquityResult result =
                engine.calculateEquity(hole, board, mcIterations, Math.max(1,nbAdversaires));
            return result.equity() / 100.0; // equity() retourne un pourcentage
        } catch (Exception e) {
            return 0.5;
        }
    }

    //Construction d'action sécurisée cad en vérifiant que wantedAction est dans validActions
    private Action buildAction(Player me, ActionType wanted,
                                List<ActionType> valid, int amount,
                                BettingRound round) {
        // Si l'action voulue est directement disponible
        if (valid.contains(wanted)) {
            switch (wanted) {
                case CALL:
                    return new Action(me, ActionType.CALL, Math.max(1, Math.min(amount, me.getStack())), round);
                case BET:
                case RAISE: {
                    // RAISE : montant total à atteindre, jamais sous le minimum légal
                    int target = wanted == ActionType.RAISE ? Math.max(amount, this.minRaiseTo) : amount;
                    // BET : montant ajouté, au moins 1
                    target = Math.max(1, target);
                    int maxTotal = wanted == ActionType.RAISE ? me.getStack() + me.getCurrentBet() : me.getStack();
                    if (target >= maxTotal && valid.contains(ActionType.ALL_IN)) {
                        return new Action(me, ActionType.ALL_IN, me.getStack(), round);
                    }
                    return new Action(me, wanted, Math.min(target, maxTotal), round);
                }
                case ALL_IN:
                    return new Action(me, ActionType.ALL_IN, me.getStack(), round);
                default:
                    return new Action(me, wanted, round);
            }
        }

        // Cascade de fallback
        // Payer quand le call coûte tout le tapis : on fait tapis
        if (wanted == ActionType.CALL && valid.contains(ActionType.ALL_IN)) {
            return new Action(me, ActionType.ALL_IN, me.getStack(), round);
        }
        if (wanted == ActionType.RAISE && valid.contains(ActionType.CALL)) {
            return buildAction(me, ActionType.CALL, valid, 0, round);
        }
        // Relance voulue mais pas assez de jetons pour une relance complète : tapis
        if (wanted == ActionType.RAISE && valid.contains(ActionType.ALL_IN)) {
            return new Action(me, ActionType.ALL_IN, me.getStack(), round);
        }
        if (wanted == ActionType.BET && valid.contains(ActionType.CHECK)) {
            return new Action(me, ActionType.CHECK, round);
        }
        if (valid.contains(ActionType.CHECK)) {
            return new Action(me, ActionType.CHECK, round);
        }
        if (valid.contains(ActionType.FOLD)) {
            return new Action(me, ActionType.FOLD, round);
        }
        // Dernier recours
        if (valid.contains(ActionType.ALL_IN)) {
            return new Action(me, ActionType.ALL_IN, me.getStack(), round);
        }

        //Cas extrememe au cas oùùùù
        throw new IllegalStateException(
            "Aucun fallback trouvé pour " + wanted + " parmi " + valid);
    }

    //Helpers

    //Définit les mains premium : JJ+, AKs, AKo
    private boolean isPremium(Rank r1, Rank r2, boolean isSuited) {
        int h = Math.max(r1.getValue(), r2.getValue());
        int l = Math.min(r1.getValue(), r2.getValue());
        // Paires JJ+
        if (h == l && h >= Rank.JACK.getValue()) {
            return true;
        }
        // AK
        if (h == Rank.ACE.getValue() && l == Rank.KING.getValue()) {
            return true;
        }
        return false;
    }

    //Getters

    public String getPlayerId() { 
        return this.playerId; 
    }
    public BotProfile getProfile() { 
        return this.profile;
    }
}
