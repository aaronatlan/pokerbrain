package pokerbrain.ui;

import pokerbrain.Log;

import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import pokerbrain.AppContext;
import pokerbrain.analyser.ActionAdvice;
import pokerbrain.analyser.HandAnalyser;
import pokerbrain.model.core.Card;
import pokerbrain.model.game.Action;
import pokerbrain.model.history.HandReplay;
import pokerbrain.model.history.Hand;
import pokerbrain.model.history.PlayerState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ReplayController {

    @FXML private Label stepRoundLabel;
    @FXML private Label stepActionLabel;
    @FXML private Label stepPotLabel;
    @FXML private Label stepCounterLabel;
    @FXML private VBox  timelineContainer;
    @FXML private HBox  replayCommunityRow;
    @FXML private VBox  equityContainer;

    private ActionTimeline timeline;
    private EquityChart    equityChart;
    private CardView[]     communityCards;
    private Label          adviceLabel;
    private CardView heroCard1, heroCard2;

    private Hand               hand;
    private List<Action>       actions;
    private HandReplay         replay;
    private String             resultText = "";
    private Map<Integer, ActionAdvice> adviceMap;
    private int currentStep = 0;

    @FXML
    public void initialize() {
        timeline = new ActionTimeline();
        timelineContainer.getChildren().add(timeline);

        equityChart = new EquityChart();
        equityContainer.getChildren().add(equityChart);

        adviceLabel = new Label();
        adviceLabel.setWrapText(true);
        adviceLabel.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        adviceLabel.setStyle("-fx-text-fill: #c8d8c8; -fx-font-size: 12px; -fx-padding: 8;");
        equityContainer.getChildren().add(adviceLabel);

        communityCards = new CardView[5];
        for (int i = 0; i < 5; i++) {
            communityCards[i] = new CardView();
            communityCards[i].showEmpty();
            replayCommunityRow.getChildren().add(communityCards[i]);
        }
        
        // Cartes du héro
        HBox heroCardsBox = new HBox(6);
        heroCard1 = new CardView();
        heroCard2 = new CardView();
        heroCardsBox.getChildren().addAll(
            new Label("Vos cartes : ") {{ setStyle("-fx-text-fill: #a09070; -fx-font-size: 11px;"); }},
            heroCard1, heroCard2
        );
        equityContainer.getChildren().add(0, heroCardsBox);

        Hand selected = SessionData.getSelectedHand();
        if (selected != null) {
            loadHand(selected);
        } else {
            stepCounterLabel.setText("Aucune main sélectionnée");
            adviceLabel.setText("Jouez une partie puis revenez ici.");
        }
    }

    public void loadHand(Hand h) {
        this.hand    = h;
        this.actions = h.getActions();
        this.replay  = new HandReplay(h);
        this.currentStep = 0;

        Map<String, String> names = new HashMap<>();
        for (PlayerState ps : h.getInitialStates()) {
            names.put(ps.getId(), ps.getName());
        }

        // Cartes du héros
        heroCard1.showBack();
        heroCard2.showBack();
        if (h.getHeroId() != null) {
            replay.initialState(h.getHeroId()).ifPresent(ps -> {
                if (ps.getHoleCards().size() == 2) {
                    heroCard1.showCard(ps.getHoleCards().get(0));
                    heroCard2.showCard(ps.getHoleCards().get(1));
                }
            });
        }

        timeline.clear();
        for (Action a : actions) {
            timeline.addAction(a.getRound().toString(), a.getPlayer().getName(), describe(a));
        }

        adviceMap = new HashMap<>();
        try {
            if (AppContext.isReady()) {
                HandAnalyser analyser = new HandAnalyser(AppContext.getTable());
                for (ActionAdvice adv : analyser.analyse(hand)) {
                    adviceMap.put(adv.getActionIndex(), adv);
                }
            }
        } catch (Exception e) {
            Log.warn("Replay", "Analyse impossible", e);
        }

        // Résultat de la main, affiché à la dernière étape
        StringBuilder result = new StringBuilder("Résultat\n");
        for (Map.Entry<String, Integer> e : h.getWinnings().entrySet()) {
            if (e.getValue() > 0) {
                result.append("  ").append(names.getOrDefault(e.getKey(), e.getKey()))
                      .append(" récupère ").append(e.getValue()).append(" jetons\n");
            }
        }
        if (h.getHeroId() != null) {
            int net = replay.netResult(h.getHeroId());
            result.append(String.format("  Votre bilan : %+d jetons (%+.1f BB)%n",
                net, h.getBigBlind() > 0 ? net / (double) h.getBigBlind() : 0.0));
        }
        if (replay.wentToShowdown()) {
            result.append("\nCartes montrées\n");
            for (PlayerState ps : h.getInitialStates()) {
                if (!replay.hasFolded(ps.getId()) && ps.getHoleCards().size() == 2) {
                    boolean won = h.getWinnings().getOrDefault(ps.getId(), 0) > 0;
                    result.append("  ").append(ps.getName()).append(" : ")
                          .append(ps.getHoleCards().get(0)).append(' ')
                          .append(ps.getHoleCards().get(1))
                          .append(won ? " ★" : "").append('\n');
                }
            }
        } else {
            result.append("\nMain gagnée sans showdown.\n");
        }
        resultText = result.toString().trim();

        if (actions.isEmpty()) {
            stepCounterLabel.setText("Aucune action dans cette main");
            adviceLabel.setText(resultText);
            return;
        }
        showStep(0);
    }

    private static String describe(Action a) {
        return a.getType().involvesMoney() && a.getAmount() > 0
            ? a.getType() + " " + a.getAmount()
            : a.getType().toString();
    }

    private void showStep(int index) {
        if (actions == null || actions.isEmpty() || index < 0 || index >= actions.size()) return;

        Action action = actions.get(index);
        HandReplay.Context ctx = replay.contextAt(index);

        stepRoundLabel.setText(action.getRound().toString());
        stepActionLabel.setText(action.getPlayer().getName() + " : " + describe(action));
        stepPotLabel.setText("Pot : " + ctx.potBefore() + (ctx.toCall() > 0 ? "  |  à payer : " + ctx.toCall() : ""));

        boolean last = index == actions.size() - 1;
        // À la dernière étape on montre tout le board, y compris un éventuel runout après tapis
        List<Card> board = last ? hand.getBoard() : ctx.board();
        for (int i = 0; i < 5; i++) {
            if (i < board.size()) communityCards[i].showCard(board.get(i));
            else                  communityCards[i].showEmpty();
        }

        stepCounterLabel.setText("Étape " + (index + 1) + " / " + actions.size());
        timeline.highlightEntry(index);

        ActionAdvice advice = adviceMap.get(index);
        String text;
        String color;
        if (advice != null) {
            if (advice.getScore() >= 80)      color = "#2ecc71";
            else if (advice.getScore() >= 50) color = "#f39c12";
            else                              color = "#e74c3c";
            text = "Score : " + advice.getScore() + "/100\n" + advice.getReasoning();
            if (advice.getEquity() >= 0) {
                equityChart.setHeroVillain(advice.getEquity() * 100);
            }
        } else {
            color = "#c8d8c8";
            text = "";
        }
        if (last) {
            text = text.isEmpty() ? resultText : text + "\n\n" + resultText;
        }
        adviceLabel.setText(text);
        adviceLabel.setVisible(!text.isEmpty());
        adviceLabel.setStyle("-fx-text-fill: " + (advice == null && last ? "#d4af37" : color)
            + "; -fx-font-size: 12px; -fx-padding: 8;"
            + "-fx-background-color: #0f3020; -fx-background-radius: 6px;");
    }

    @FXML private void onPrevStep()  { if (currentStep > 0) showStep(--currentStep); }
    @FXML private void onNextStep()  { if (actions != null && currentStep < actions.size() - 1) showStep(++currentStep); }
    @FXML private void onGoToStart() { currentStep = 0; showStep(0); }
    @FXML private void onGoToEnd()   { if (actions != null) { currentStep = actions.size() - 1; showStep(currentStep); } }

    @FXML private void onBackToMenu() { MainController.goToMenu(); }
}