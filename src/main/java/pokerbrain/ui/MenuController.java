package pokerbrain.ui;

import javafx.fxml.FXML;
import javafx.scene.control.ComboBox;
import javafx.scene.control.ListCell;
import pokerbrain.AppContext;
import pokerbrain.MainApp;
import pokerbrain.bot.Bot;
import pokerbrain.bot.BotProfile;
import pokerbrain.bot.BotProfileFactory;
import pokerbrain.model.game.Player;
import javafx.scene.control.Label;
import pokerbrain.model.history.Hand;

import pokerbrain.I18n;
import pokerbrain.Settings;
import pokerbrain.engine.Tournament;

import java.util.List;
import java.util.ArrayList;

// Contrôleur du menu principal : délègue simplement la navigation à MainController.
public class MenuController {

    // Partie libre : blindes 5/10 ; tournoi : 10/20 au premier niveau
    private static final int SMALL_BLIND = 5;
    private static final int BIG_BLIND   = 10;
    private static final int TOURNAMENT_FIRST_BB = 20;

    /** Mode choisi, gardé d'un retour au menu à l'autre. */
    private static int lastMode = 0;

    @FXML private ComboBox<String> numberOfBots;
    @FXML private ComboBox<String> modeCombo;
    @FXML private ComboBox<String> replayCombo;
    @FXML private Label handsCountLabel;

    // Mains chargées depuis le disque pour le replay
    private List<Hand> availableHands;
    
    @FXML
    public void initialize() {
        // Fond sombre : le texte affiché dans le bouton doit être clair pour rester lisible
        styleButtonCell(numberOfBots);
        styleButtonCell(replayCombo);
        styleButtonCell(modeCombo);
        for (int i = 1; i <= 7; i++)
            numberOfBots.getItems().add(I18n.t(i == 1 ? "menu.bot" : "menu.bots", i));
        numberOfBots.getSelectionModel().select(2); // 3 bots par défaut
        modeCombo.getItems().addAll(I18n.t("menu.mode.cash"), I18n.t("menu.mode.tournament"));
        modeCombo.getSelectionModel().select(lastMode);
        refreshReplayList();
    }

    private static void styleButtonCell(ComboBox<String> combo) {
        combo.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item);
                setStyle("-fx-text-fill: #f0e6c8; -fx-background-color: transparent;");
            }
        });
    }

    private void refreshReplayList() {
        availableHands = SessionData.getAllHands();
        int count = availableHands.size();
        handsCountLabel.setText(I18n.t(count > 1 ? "menu.handsInHistory" : "menu.handInHistory", count));

        replayCombo.getItems().clear();
        if (availableHands.isEmpty()) {
            replayCombo.getItems().add(I18n.t("menu.noHands"));
            replayCombo.getSelectionModel().select(0);
            replayCombo.setDisable(true);
        } else {
            for (int i = availableHands.size() - 1; i >= Math.max(0, availableHands.size() - 50); i--) {
                Hand h = availableHands.get(i);
                String dateStr = h.getDate() != null ? h.getDate().toString().substring(0, 10) : "?";
                String label = "#" + (i + 1) + " [" + dateStr + "] " + h.getActions().size() + " actions";
                if (h.getHeroId() != null) {
                    int net = new pokerbrain.model.history.HandReplay(h).netResult(h.getHeroId());
                    if (net != 0) label += String.format(" (%+d)", net);
                }
                replayCombo.getItems().add(label);
            }
            replayCombo.getSelectionModel().select(0);
            replayCombo.setDisable(false);
        }
    }
    
    @FXML
    private void onPlayGame() {
    	int numBots = numberOfBots.getSelectionModel().getSelectedIndex() + 1;
        boolean tournament = modeCombo.getSelectionModel().getSelectedIndex() == 1;
        lastMode = tournament ? 1 : 0;
        Settings settings = Settings.get();
        int bigBlind = tournament ? TOURNAMENT_FIRST_BB : BIG_BLIND;
        int stack = bigBlind * (tournament ? settings.tournamentStackBB() : settings.cashStackBB());

    	BotProfile[] profiles = {
                BotProfileFactory.createTightAggressive(),
                BotProfileFactory.createCallingStation(),
                BotProfileFactory.createLooseAggressive()
            };
        String[] names = {"Marcel", "Pédro", "Yamato", "Archibald","Leonard","Mehdi","Ivan"};

        //Joueur
        List<Player> players = new ArrayList<>();
        players.add(new Player("hero", I18n.t("game.you"), stack));

        //Bots
        List<Bot> bots = new ArrayList<>();
        for (int i = 0; i < numBots; i++) {
            String id   = "bot-" + (i + 1);
            String name = names[i % names.length] + (i >= 3 ? " " + (i/3 + 1) : "");
            BotProfile prof = profiles[i % profiles.length];
            players.add(new Player(id, name, stack));
            bots.add(new Bot(id, prof, AppContext.getEngine()));
        }

        GameController gc = MainController.goToGame();
        if (gc == null) return;
        if (tournament) {
            gc.initTournament(List.copyOf(players), 0, bots,
                new Tournament(players.size(), TOURNAMENT_FIRST_BB, settings.handsPerLevel()));
        } else {
            gc.initGame(List.copyOf(players), 0, bots, SMALL_BLIND, BIG_BLIND);
        }
    }

    @FXML
    private void onSettings() {
        MainController.goToSettings();
    }

    @FXML
    private void onReplay() {
        if (availableHands == null || availableHands.isEmpty()) return;
        int comboIdx = replayCombo.getSelectionModel().getSelectedIndex();
        int realIdx = availableHands.size() - 1 - comboIdx;
        if (realIdx >= 0 && realIdx < availableHands.size()) {
            SessionData.setSelectedHand(availableHands.get(realIdx));
            MainController.goToReplay();
        }
    }

    @FXML
    private void onLeakAnalyzer() {
        MainController.goToAnalysis();
    }

    @FXML
    private void onSolver() {
        MainController.goToSolver();
    }

    @FXML
    private void onStatistics() {
        MainController.goToStatistics();
    }

    @FXML
    private void onQuit() {
        MainApp.getPrimaryStage().close();
    }
}
