package pokerbrain.ui;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import pokerbrain.bot.Bot;
import pokerbrain.engine.PokerGame;
import pokerbrain.model.core.Card;
import pokerbrain.model.game.*;
import pokerbrain.AppContext;
import pokerbrain.Log;
import pokerbrain.engine.HandEvaluator;
import pokerbrain.simulator.MonteCarloEngine;
import pokerbrain.model.history.HandRecord;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/*
 * Répartition des sièges autour de la table (héro toujours en bas) :
 *
 *   2j :        [top: 1]
 *   3j :        [top: 2]
 *   4j : [L:1]  [top: 2]
 *   5j : [L:1]  [top: 2]  [R:1]
 *   6j : [L:1]  [top: 3]  [R:1]
 *   7j : [L:1]  [top: 3]  [R:1]  [bot:1]
 *   8j : [L:1]  [top: 3]  [R:1]  [bot:2]
 */
public class GameController {

    @FXML private Label  roundLabel;
    @FXML private Label  potLabel;

    @FXML private HBox   topRow;
    @FXML private VBox   leftSlot;
    @FXML private HBox   communityRow;
    @FXML private VBox   potContainer;
    @FXML private VBox   rightSlot;
    @FXML private HBox   bottomRow;
    @FXML private VBox   heroSlot;
    @FXML private VBox   timelineContainer;

    @FXML private Button foldButton;
    @FXML private Button checkCallButton;
    @FXML private Button raiseButton;
    @FXML private Slider raiseSlider;
    @FXML private Label  raiseAmountLabel;


    private PlayerView     hero;
    private PotView        potView;
    private CardView[]     communityCards;
    private ActionTimeline timeline;

    // État de la partie
    private PokerGame          game;
    private Map<String, Bot>   botsByPlayerId = new HashMap<>();
    private Map<String, PlayerView> playerViews = new HashMap<>();
    private int heroPlayerIndex;
    private int smallBlind;
    private int bigBlind;
    private int handNumber;
    private boolean closed;
    private Label equityLabel;
    private HandRecord currentRecord;

    @FXML
    public void initialize() {
        communityCards = new CardView[5];
        for (int i = 0; i < 5; i++) {
            communityCards[i] = new CardView();
            communityCards[i].showEmpty();
            communityRow.getChildren().add(communityCards[i]);
        }

        potView = new PotView();
        potContainer.getChildren().add(potView);

        equityLabel = new Label();
        equityLabel.setStyle("-fx-text-fill: #7fcf9f; -fx-font-size: 14px; -fx-font-weight: bold;");
        potContainer.getChildren().add(equityLabel);

        timeline = new ActionTimeline();
        timelineContainer.getChildren().add(timeline);

        raiseSlider.valueProperty().addListener((obs, oldVal, newVal) -> {
            int v = (int) Math.round(newVal.doubleValue());
            raiseAmountLabel.setText(v <= 0 ? "" : v + " jetons");
        });

        disableActions();
    }

    // ── Point d'entrée depuis MenuController ─────────────────────────────────

    public void initGame(List<Player> players, int heroIndex, List<Bot> gameBots,
                         int sb, int bb) {
        this.smallBlind      = sb;
        this.bigBlind        = bb;
        this.heroPlayerIndex = heroIndex;
        for (Bot b : gameBots) botsByPlayerId.put(b.getPlayerId(), b);

        this.game = new PokerGame(players, sb, bb);
        loadPlayers(players, heroIndex);
        startNewHand();
    }

    // ── Chargement initial de la table ────────────────────────────────────────

    public void loadPlayers(List<Player> players, int heroIndex) {
        if (players.size() < 2 || players.size() > 8)
            throw new IllegalArgumentException("Le nombre de joueurs doit être entre 2 et 8.");

        clearAllSlots();
        playerViews.clear();

        hero = new PlayerView();
        hero.setPlayer(players.get(heroIndex));
        heroSlot.getChildren().add(hero);
        playerViews.put(players.get(heroIndex).getId(), hero);

        List<Player> opponents = new ArrayList<>(players);
        opponents.remove(heroIndex);
        distributeOpponents(opponents);
    }

    private void distributeOpponents(List<Player> opp) {
        List<PlayerView> top    = new ArrayList<>();
        List<PlayerView> left   = new ArrayList<>();
        List<PlayerView> right  = new ArrayList<>();
        List<PlayerView> bottom = new ArrayList<>();

        switch (opp.size()) {
            case 1 -> top.add(makeView(opp.get(0)));
            case 2 -> { top.add(makeView(opp.get(0))); top.add(makeView(opp.get(1))); }
            case 3 -> { left.add(makeView(opp.get(0))); top.add(makeView(opp.get(1))); top.add(makeView(opp.get(2))); }
            case 4 -> { left.add(makeView(opp.get(0))); top.add(makeView(opp.get(1))); top.add(makeView(opp.get(2))); right.add(makeView(opp.get(3))); }
            case 5 -> { left.add(makeView(opp.get(0))); top.add(makeView(opp.get(1))); top.add(makeView(opp.get(2))); top.add(makeView(opp.get(3))); right.add(makeView(opp.get(4))); }
            case 6 -> { left.add(makeView(opp.get(0))); top.add(makeView(opp.get(1))); top.add(makeView(opp.get(2))); top.add(makeView(opp.get(3))); right.add(makeView(opp.get(4))); bottom.add(makeView(opp.get(5))); }
            case 7 -> { left.add(makeView(opp.get(0))); top.add(makeView(opp.get(1))); top.add(makeView(opp.get(2))); top.add(makeView(opp.get(3))); right.add(makeView(opp.get(4))); bottom.add(makeView(opp.get(5))); bottom.add(makeView(opp.get(6))); }
        }

        top.forEach(v    -> topRow.getChildren().add(v));
        left.forEach(v   -> leftSlot.getChildren().add(v));
        right.forEach(v  -> rightSlot.getChildren().add(v));
        bottom.forEach(v -> bottomRow.getChildren().add(v));
    }

    private PlayerView makeView(Player player) {
        PlayerView view = new PlayerView();
        view.setPlayer(player);
        playerViews.put(player.getId(), view);
        return view;
    }

    private void clearAllSlots() {
        topRow.getChildren().clear();
        leftSlot.getChildren().clear();
        rightSlot.getChildren().clear();
        bottomRow.getChildren().clear();
        heroSlot.getChildren().clear();
    }

    // ── Boucle de jeu ─────────────────────────────────────────────────────────

    private void startNewHand() {
        if (closed) return;
        try {
            handNumber++;
            clearHistory();
            for (CardView cv : communityCards) cv.showEmpty();
            game.startNewHand();
            currentRecord = new HandRecord(game, heroPlayer().getId());
            refreshAllPlayerViews(false);
            updatePotLabel();
            processTurn();
        } catch (Exception e) {
            Log.warn("Game", "Impossible de démarrer une nouvelle main", e);
            MainController.goToMenu();
        }
    }

    // Décide quoi faire selon l'état du jeu : avancer le round, jouer le bot, ou attendre le héros.
    private void processTurn() {
        if (closed) return;
        if (game.isHandOver()) {
            finishHand();
            return;
        }

        updatePotLabel();
        setRound(roundName(game.getCurrentRound()));

        if (game.isRoundComplete()) {
            disableActions();
            later(400, this::advanceRound);
            return;
        }

        Player current = game.getCurrentPlayer();
        highlightCurrentPlayer(current);

        Bot bot = botsByPlayerId.get(current.getId());
        if (bot != null) {
            disableActions();
            later(600, () -> runBotTurn(bot, current));
        } else {
            enableActions(game.getValidActions());
            updateHeroEquity();
        }
    }

    private void advanceRound() {
        try {
            switch (game.getCurrentRound()) {
                case PREFLOP -> game.dealFlop();
                case FLOP    -> game.dealTurn();
                case TURN    -> game.dealRiver();
                case RIVER   -> game.showdown();
            }
            revealBoard();
            refreshAllPlayerViews(false);
            processTurn();
        } catch (Exception e) {
            Log.warn("Game", "Erreur lors du passage au tour suivant", e);
            MainController.goToMenu();
        }
    }

    /** Fin de main, quelle que soit la façon dont elle s'est terminée (tout le monde couché, tapis, river). */
    private void finishHand() {
        disableActions();
        revealBoard();
        Map<Player, Integer> winnings = game.getHandWinnings();

        if (currentRecord != null) {
            SessionData.addHand(currentRecord.buildHand(winnings));
            currentRecord = null;
        }

        boolean showdown = game.wentToShowdown();
        refreshAllPlayerViews(showdown);
        // Le pot est déjà distribué : on affiche ce qui vient d'être joué
        int distributed = winnings.values().stream().mapToInt(Integer::intValue).sum();
        potView.setPot(distributed);
        potLabel.setText(distributed + " jetons");

        if (showdown) {
            List<Card> board = game.getBoard();
            for (Player p : game.getPlayers()) {
                if (p.isFolded() || p.isOut() || p.getHoleCards().size() != 2) continue;
                List<Card> seven = new ArrayList<>(board);
                seven.addAll(p.getHoleCards());
                String hand = HandEvaluator.evaluateBestHand(seven).getType().getName();
                addActionToHistory("SHOWDOWN", p.getName(),
                    p.getHoleCards().get(0) + " " + p.getHoleCards().get(1) + " : " + hand);
            }
        }
        for (Map.Entry<Player, Integer> e : winnings.entrySet()) {
            if (e.getValue() > 0) {
                addActionToHistory("FIN", e.getKey().getName(), "Récupère " + e.getValue() + " jetons");
            }
        }

        Player hero = heroPlayer();
        int net = hero.getStack() - game.getStartingStacks().getOrDefault(hero, hero.getStack());
        if (net > 0)      setRound("Vous gagnez " + net + " jetons");
        else if (net < 0) setRound("Vous perdez " + (-net) + " jetons");
        else              setRound("Main terminée");

        long playersWithChips = game.getPlayers().stream().filter(p -> p.getStack() > 0).count();
        boolean heroBusted = hero.getStack() == 0;
        boolean gameOver = heroBusted || playersWithChips < 2;

        later(showdown ? 3500 : 2000, () -> {
            if (!gameOver) {
                startNewHand();
                return;
            }
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            alert.setTitle("Fin de la partie");
            alert.setHeaderText(heroBusted ? "Vous n'avez plus de jetons." : "Vous avez remporté tous les jetons !");
            alert.setContentText("Les mains jouées sont disponibles dans Statistiques et Replay.");
            alert.setOnHidden(ev -> MainController.goToMenu());
            alert.show();
        });
    }

    // ── Bots ──────────────────────────────────────────────────────────────────

    private void runBotTurn(Bot bot, Player current) {
        if (closed) return;
        BettingRound round       = game.getCurrentRound();
        List<Card>   board       = new ArrayList<>(game.getBoard());
        int          totalPot    = game.getTotalPot();
        int          betLevel    = game.getCurrentBetLevel();
        int          minRaiseTo  = game.getMinRaiseTo();
        List<ActionType> valid   = new ArrayList<>(game.getValidActions());
        int activeOpp = (int) game.getPlayers().stream()
            .filter(p -> p != current && !p.isFolded() && !p.isOut())
            .count();

        Task<Action> task = new Task<>() {
            @Override
            protected Action call() {
                return bot.decide(round, current, board, totalPot, betLevel, bigBlind, valid, activeOpp, minRaiseTo);
            }
        };

        task.setOnSucceeded(e -> applyBotAction(task.getValue()));
        task.setOnFailed(e -> {
            Log.warn("Bot", "Erreur de décision pour " + current.getName(), task.getException());
            applyBotAction(null);
        });

        Thread t = new Thread(task, "bot-" + current.getId());
        t.setDaemon(true);
        t.start();
    }

    private void applyBotAction(Action decision) {
        if (closed) return;
        try {
            if (decision == null) throw new IllegalStateException("aucune décision");
            logAction(applyToGame(decision.getType(), decision.getAmount()));
        } catch (Exception ex) {
            // Décision illégale ou plantage : le bot checke si possible, sinon se couche
            Log.warn("Bot", "Action refusée (" + decision + ") : " + ex.getMessage());
            ActionType fallback = game.getValidActions().contains(ActionType.CHECK) ? ActionType.CHECK : ActionType.FOLD;
            logAction(applyToGame(fallback, 0));
        }
        refreshAllPlayerViews(false);
        updatePotLabel();
        processTurn();
    }

    // ── Actions du héros ──────────────────────────────────────────────────────

    @FXML
    private void onFold() {
        applyHeroAction(ActionType.FOLD, 0);
    }

    @FXML
    private void onCall() {
        List<ActionType> valid = game.getValidActions();
        if (valid.contains(ActionType.CHECK))     applyHeroAction(ActionType.CHECK, 0);
        else if (valid.contains(ActionType.CALL)) applyHeroAction(ActionType.CALL, 0);
        else                                      applyHeroAction(ActionType.ALL_IN, 0);
    }

    @FXML
    private void onRaise() {
        List<ActionType> valid = game.getValidActions();
        int target = (int) Math.round(raiseSlider.getValue());
        boolean atMax = raiseSlider.isDisabled() || target >= (int) Math.round(raiseSlider.getMax());

        if (atMax && valid.contains(ActionType.ALL_IN)) applyHeroAction(ActionType.ALL_IN, 0);
        else if (valid.contains(ActionType.RAISE))      applyHeroAction(ActionType.RAISE, target);
        else if (valid.contains(ActionType.BET))        applyHeroAction(ActionType.BET, target);
        else if (valid.contains(ActionType.ALL_IN))     applyHeroAction(ActionType.ALL_IN, 0);
    }

    @FXML
    private void onBackToMenu() {
        closed = true;
        MainController.goToMenu();
    }

    private void applyHeroAction(ActionType type, int amount) {
        disableActions();
        try {
            logAction(applyToGame(type, amount));
            refreshAllPlayerViews(false);
            updatePotLabel();
            processTurn();
        } catch (Exception ex) {
            Log.warn("Game", "Action refusée : " + ex.getMessage());
            if (!game.isRoundComplete()) enableActions(game.getValidActions());
        }
    }

    private Action applyToGame(ActionType type, int amount) {
        Action result = game.applyAction(type, amount);
        if (currentRecord != null) {
            currentRecord.recordAction(result);
        }
        return result;
    }

    // ── UI helpers ────────────────────────────────────────────────────────────

    private void enableActions(List<ActionType> valid) {
        foldButton.setDisable(!valid.contains(ActionType.FOLD));

        boolean canCheck = valid.contains(ActionType.CHECK);
        boolean canCall  = valid.contains(ActionType.CALL);
        boolean canRaise = valid.contains(ActionType.RAISE);
        boolean canBet   = valid.contains(ActionType.BET);
        boolean canAllIn = valid.contains(ActionType.ALL_IN);
        int callAmt = game.getCallAmount();

        if (canCheck) {
            checkCallButton.setText("Check");
        } else if (canCall) {
            checkCallButton.setText("Call " + callAmt);
        } else if (canAllIn && callAmt > 0) {
            // Pas assez pour suivre : le seul moyen de payer est le tapis
            checkCallButton.setText("Call all-in");
        } else {
            checkCallButton.setText("Call");
        }
        checkCallButton.setDisable(!canCheck && !canCall && !(canAllIn && callAmt > 0));

        Player hero = heroPlayer();
        int max = hero.getStack() + game.getContribution(hero);
        if (canRaise || canBet) {
            int min = canRaise ? game.getMinRaiseTo() : bigBlind;
            min = Math.min(min, max);
            raiseSlider.setDisable(false);
            raiseSlider.setMin(min);
            raiseSlider.setMax(max);
            raiseSlider.setValue(min);
            raiseSlider.setBlockIncrement(bigBlind);
            raiseButton.setText(canRaise ? "Raise" : "Bet");
            raiseButton.setDisable(false);
        } else {
            raiseSlider.setDisable(true);
            raiseAmountLabel.setText(canAllIn ? max + " jetons" : "");
            raiseButton.setText("All-in");
            raiseButton.setDisable(!canAllIn);
        }
    }

    private void disableActions() {
        foldButton.setDisable(true);
        checkCallButton.setDisable(true);
        raiseButton.setDisable(true);
        raiseSlider.setDisable(true);
        raiseAmountLabel.setText("");
        equityLabel.setText("");
    }

    private Player heroPlayer() {
        return game.getPlayers().get(heroPlayerIndex);
    }

    private int countActiveOpponents() {
        Player hero = heroPlayer();
        return (int) game.getPlayers().stream()
            .filter(p -> p != hero && !p.isFolded() && !p.isOut())
            .count();
    }

    private void updateHeroEquity() {
        List<Card> hole = new ArrayList<>(heroPlayer().getHoleCards());
        if (hole.size() != 2) {
            return;
        }
        List<Card> board = new ArrayList<>(game.getBoard());
        int nbOpp = Math.max(1, countActiveOpponents());
        int hand = handNumber;
        int boardSize = board.size();
        Thread t = new Thread(() -> {
            try {
                MonteCarloEngine.EquityResult result =
                    AppContext.getEngine().calculateEquity(hole, board, 3000, nbOpp);
                double eq = result.equity();
                Platform.runLater(() -> {
                    // Ignore un résultat arrivé après la fin du tour ou de la main
                    if (hand == handNumber && boardSize == game.getBoard().size() && !foldButton.isDisabled()) {
                        equityLabel.setText(String.format("Équité : %.1f%%", eq));
                    }
                });
            } catch (Exception e) {
                Log.warn("Equity", "Calcul impossible", e);
            }
        }, "equity");
        t.setDaemon(true);
        t.start();
    }

    private void refreshAllPlayerViews(boolean revealBotCards) {
        Player hero = heroPlayer();
        for (Player p : game.getPlayers()) {
            PlayerView view = playerViews.get(p.getId());
            if (view == null) continue;
            view.setPlayer(p);
            boolean reveal = revealBotCards && !p.isFolded() && !p.isOut();
            if (p != hero && !reveal) view.hideCards();
            view.setFolded(p.isFolded() || p.isOut());
            view.setActive(false);
        }
    }

    private void highlightCurrentPlayer(Player current) {
        for (Player p : game.getPlayers()) {
            PlayerView view = playerViews.get(p.getId());
            if (view != null)
                view.setActive(current != null && current.getId().equals(p.getId()));
        }
    }

    private void updatePotLabel() {
        int pot = game.getTotalPot();
        potView.setPot(pot);
        potLabel.setText(pot + " jetons");
    }

    private void logAction(Action action) {
        addActionToHistory(
            action.getRound().name(),
            action.getPlayer().getName(),
            formatAction(action)
        );
    }

    private String formatAction(Action action) {
        return switch (action.getType()) {
            case FOLD   -> "Fold";
            case CHECK  -> "Check";
            case CALL   -> "Call " + action.getAmount();
            case BET    -> "Bet " + action.getAmount();
            case RAISE  -> "Raise +" + action.getAmount();
            case ALL_IN -> "All-in " + action.getAmount();
        };
    }

    // ── API publique (appelée depuis l'extérieur ou le FXML) ──────────────────

    private void revealBoard() {
        List<Card> board = game.getBoard();
        for (int i = 0; i < communityCards.length; i++) {
            if (i < board.size()) communityCards[i].showCard(board.get(i));
            else                  communityCards[i].showEmpty();
        }
    }

    private void later(int millis, Runnable action) {
        PauseTransition pause = new PauseTransition(Duration.millis(millis));
        pause.setOnFinished(e -> { if (!closed) action.run(); });
        pause.play();
    }

    private static String roundName(BettingRound round) {
        return switch (round) {
            case PREFLOP -> "Preflop";
            case FLOP    -> "Flop";
            case TURN    -> "Turn";
            case RIVER   -> "River";
        };
    }

    public void setRound(String round)                               { roundLabel.setText(round); }
    public void addActionToHistory(String round, String p, String a) { timeline.addAction(round, p, a); }
    public void clearHistory()                                       { timeline.clear(); }
}
