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
import pokerbrain.solver.PushFoldQuiz;
import javafx.scene.control.Button;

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

    @FXML private Label  quizQuestion, quizFeedback, quizScore;
    @FXML private Button quizActButton;
    private PushFoldQuiz quiz;
    private PushFoldQuiz.Question question;
    private boolean busy;

    @FXML
    public void initialize() {
        buildGrid(pushGrid, pushCells);
        buildGrid(callGrid, callCells);
        stackSlider.valueProperty().addListener((obs, o, v) -> refresh());
        refresh();
        quiz = new PushFoldQuiz(new PushFoldSolver(), System.nanoTime(), 3, 20);
        quizScore.setText("Répondez pour voir votre perte moyenne face à l'équilibre.");
        nextQuestion();
    }

    private void nextQuestion() {
        question = quiz.next();
        quizQuestion.setText(String.format("%s, %.1f BB : %s",
            question.smallBlind() ? "Petite blinde, personne n'a joué" : "Grosse blinde, la petite blinde met tapis",
            question.stackBB(), question.handLabel()));
        quizActButton.setText(question.smallBlind() ? "Tapis" : "Payer");
    }

    @FXML private void onQuizAct()  { answer(true); }
    @FXML private void onQuizFold() { answer(false); }

    private void answer(boolean acted) {
        if (busy) return;
        busy = true;
        PushFoldQuiz.Question q = question;
        Task<PushFoldQuiz.Answer> task = new Task<>() {
            @Override protected PushFoldQuiz.Answer call() { return quiz.answer(q, acted); }
        };
        task.setOnSucceeded(e -> {
            busy = false;
            PushFoldQuiz.Answer a = task.getValue();
            String act = q.smallBlind() ? "tapis" : "payer";
            String verdict = a.correct() ? "✓ Bonne réponse." : String.format("✗ Perte de %.2f BB.", a.loss());
            quizFeedback.setText(String.format("%s %s : EV(%s) %+.2f BB, EV(se coucher) %+.2f BB. Équilibre : %s %.0f %% du temps.",
                q.handLabel(), verdict, act, a.evAct(), a.evFold(), act, 100 * a.nashFreq()));
            quizFeedback.setStyle("-fx-text-fill: " + (a.correct() ? "#2ecc71" : "#e67e22") + "; -fx-font-size: 12px;");
            quizScore.setText(String.format("%d réponses%nperte moyenne %.0f mBB par décision",
                quiz.answered(), quiz.averageLossMilliBB()));
            nextQuestion();
        });
        task.setOnFailed(e -> { busy = false; Log.warn("Solver", "Quiz", task.getException()); });
        Thread t = new Thread(task, "quiz");
        t.setDaemon(true);
        t.start();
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
