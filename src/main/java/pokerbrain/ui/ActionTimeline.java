package pokerbrain.ui;

import javafx.geometry.Insets;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.VBox;

// Historique scrollable des actions de la main, organisé par street (Preflop, Flop, …).
// Chaque entry reçoit un index entier via setUserData() pour pouvoir être surlignée.
public class ActionTimeline extends VBox {

    private final VBox entriesBox   = new VBox(4);
    private String     currentRound = "";  // dernière street affichée, pour éviter les doublons de header
    private int        entryIndex   = 0;
    private final ScrollPane scroll;
    private boolean    followLatest = true;

    public ActionTimeline() {
        entriesBox.setPadding(new Insets(8));
        entriesBox.setStyle("-fx-background-color: #0a2e18;");

        scroll = new ScrollPane(entriesBox);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(340);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        // -fx-background colore aussi le viewport (sinon blanc sous les entrées)
        scroll.setStyle("-fx-background: #0a2e18; -fx-background-color: #0a2e18; -fx-background-radius: 6px;"
                + " -fx-border-color: #1a5c32; -fx-border-radius: 6px;");
        // En partie : on suit la dernière action. En replay : on suit l'étape surlignée.
        entriesBox.heightProperty().addListener((obs, o, n) -> {
            if (followLatest) scroll.setVvalue(1.0);
        });

        getChildren().add(scroll);
    }

    // Insère un séparateur de street automatiquement lors d'un changement de round
    public void addAction(String round, String player, String action) {
        if (!round.equals(currentRound)) {
            currentRound = round;
            Label header = new Label("── " + round + " ──");
            header.setStyle("-fx-text-fill: #d4af37; -fx-font-size: 11px; -fx-font-weight: bold; -fx-padding: 8 0 2 0;");
            entriesBox.getChildren().add(header);
        }
        Label entry = new Label(player + " : " + action);
        entry.setWrapText(true);
        entry.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        entry.setStyle("-fx-text-fill: #c8d8c8; -fx-font-size: 12px; -fx-padding: 1 0 1 8;");
        entry.setUserData(entryIndex++); // index stocké pour highlight
        entriesBox.getChildren().add(entry);
    }

    public void highlightEntry(int index) {
        followLatest = false;
        for (var node : entriesBox.getChildren()) {
            if (node instanceof Label l && l.getUserData() instanceof Integer idx) {
                if (idx == index) {
                    javafx.application.Platform.runLater(() -> scrollTo(l));
                }
                l.setStyle(idx == index
                    ? "-fx-text-fill: white; -fx-font-size: 12px; -fx-padding: 1 0 1 8; -fx-background-color: #1e5c32; -fx-background-radius: 3px;"
                    : "-fx-text-fill: #c8d8c8; -fx-font-size: 12px; -fx-padding: 1 0 1 8;");
            }
        }
    }

    private void scrollTo(Label l) {
        double content = entriesBox.getHeight();
        double viewport = scroll.getViewportBounds().getHeight();
        if (content <= viewport) return;
        double y = l.getBoundsInParent().getMinY() - viewport / 3;
        scroll.setVvalue(Math.max(0, Math.min(1, y / (content - viewport))));
    }

    public void clear() {
        entriesBox.getChildren().clear();
        currentRound = "";
        entryIndex   = 0;
    }
}
