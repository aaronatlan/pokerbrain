package pokerbrain.ui;

import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import pokerbrain.Log;
import pokerbrain.lab.PushFoldAgent;
import pokerbrain.solver.HandClass;
import pokerbrain.solver.PushFoldSolver;

// Affiche l'équilibre push/fold en tête-à-tête sous forme de deux grilles 13×13.
public class SolverController {

    @FXML private Slider    stackSlider;
    @FXML private Label     stackLabel;
    @FXML private Label     summaryLabel;
    @FXML private Label     pushTitle;
    @FXML private Label     callTitle;
    @FXML private GridPane  pushGrid;
    @FXML private GridPane  callGrid;

    private final Label[] pushCells = new Label[HandClass.COUNT];
    private final Label[] callCells = new Label[HandClass.COUNT];
    private double requested = -1;

    @FXML
    public void initialize() {
        buildGrid(pushGrid, pushCells);
        buildGrid(callGrid, callCells);
        stackSlider.valueProperty().addListener((obs, o, v) -> refresh());
        refresh();
    }

    private static void buildGrid(GridPane grid, Label[] cells) {
        for (int i = 0; i < HandClass.COUNT; i++) {
            Label cell = new Label(HandClass.label(i));
            cell.setMinSize(34, 26);
            cell.setPrefSize(34, 26);
            cell.setAlignment(javafx.geometry.Pos.CENTER);
            cells[i] = cell;
            grid.add(cell, i % 13, i / 13);
        }
    }

    private void refresh() {
        double stack = Math.round(stackSlider.getValue() * 2) / 2.0;
        stackLabel.setText(String.format("%.1f BB", stack));
        if (stack == requested) return;
        requested = stack;
        Task<PushFoldSolver.Strategy> task = new Task<>() {
            @Override protected PushFoldSolver.Strategy call() {
                return PushFoldAgent.strategy(stack);
            }
        };
        task.setOnSucceeded(e -> {
            if (stack == requested) show(task.getValue());
        });
        task.setOnFailed(e -> Log.warn("Solver", "Résolution impossible", task.getException()));
        Thread t = new Thread(task, "solver");
        t.setDaemon(true);
        t.start();
    }

    private void show(PushFoldSolver.Strategy s) {
        pushTitle.setText(String.format("Petite blinde : tapis (%.1f %% des mains)", 100 * s.pushFrequency()));
        callTitle.setText(String.format("Grosse blinde : paie le tapis (%.1f %%)", 100 * s.callFrequency()));
        summaryLabel.setText(String.format("Gain de la SB : %+.3f BB/main  |  exploitabilité : %.4f mBB/main",
            s.sbValue(), s.exploitability() * 1000));
        paint(pushCells, s.push(), "#2ecc71");
        paint(callCells, s.call(), "#3498db");
    }

    private static void paint(Label[] cells, double[] freq, String color) {
        for (int i = 0; i < cells.length; i++) {
            double f = freq[i];
            // Remplissage horizontal proportionnel à la fréquence
            String fill = f >= 0.995 ? color
                : f <= 0.005 ? "#16301f"
                : String.format(java.util.Locale.ROOT,
                    "linear-gradient(to right, %s 0%%, %s %.0f%%, #16301f %.0f%%, #16301f 100%%)",
                    color, color, f * 100, f * 100);
            cells[i].setStyle("-fx-background-color: " + fill + "; -fx-background-radius: 3px;"
                + "-fx-text-fill: " + (f > 0.5 ? "#0a2e18" : "#8fa89a") + "; -fx-font-size: 10px; -fx-font-weight: bold;");
            cells[i].setTooltip(new Tooltip(String.format("%s : %.0f %%", HandClass.label(i), 100 * f)));
        }
    }

    @FXML private void onBackToMenu() { MainController.goToMenu(); }
}
