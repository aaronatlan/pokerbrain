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
import javafx.scene.control.ComboBox;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import pokerbrain.I18n;

import java.util.Arrays;

// Affiche l'équilibre push/fold en tête-à-tête sous forme de deux grilles 13×13.
public class SolverController {

    @FXML private Slider    stackSlider;
    @FXML private Label     stackLabel;
    @FXML private Label     summaryLabel;
    @FXML private Label     pushTitle;
    @FXML private Label     callTitle;
    @FXML private GridPane  pushGrid;
    @FXML private GridPane  callGrid;
    @FXML private ComboBox<String> modeCombo;
    @FXML private HBox      icmBox;
    @FXML private HBox      stackBox;
    @FXML private TextField stacksField;
    @FXML private TextField payoutsField;
    @FXML private Label     icmError;
    @FXML private Label     noteLabel;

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
        modeCombo.getItems().addAll(I18n.t("solver.mode.chips"), I18n.t("solver.mode.icm"));
        modeCombo.getSelectionModel().select(0);
        modeCombo.valueProperty().addListener((obs, o, v) -> onModeChanged());
        onModeChanged();
        quiz = new PushFoldQuiz(new PushFoldSolver(), System.nanoTime(), 3, 20);
        quizScore.setText(I18n.t("solver.quiz.intro"));
        nextQuestion();
    }

    private void nextQuestion() {
        question = quiz.next();
        quizQuestion.setText(I18n.t("solver.quiz.question",
            I18n.t(question.smallBlind() ? "solver.quiz.sb" : "solver.quiz.bb"),
            question.stackBB(), question.handLabel()));
        quizActButton.setText(I18n.t(question.smallBlind() ? "solver.push" : "solver.call"));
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
            String act = I18n.t(q.smallBlind() ? "solver.pushVerb" : "solver.callVerb");
            String verdict = a.correct() ? I18n.t("solver.quiz.right") : I18n.t("solver.quiz.wrong", a.loss());
            quizFeedback.setText(I18n.t("solver.quiz.feedback",
                q.handLabel(), verdict, act, a.evAct(), a.evFold(), act, 100 * a.nashFreq()));
            quizFeedback.setStyle("-fx-text-fill: " + (a.correct() ? "#2ecc71" : "#e67e22") + "; -fx-font-size: 12px;");
            quizScore.setText(I18n.t("solver.quiz.score", quiz.answered(), quiz.averageLossMilliBB()));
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
        stackLabel.setText(String.format(I18n.locale(), "%.1f BB", stack));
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
        pushTitle.setText(I18n.t("solver.pushTitle", 100 * s.pushFrequency()));
        callTitle.setText(I18n.t("solver.callTitle", 100 * s.callFrequency()));
        if ("%".equals(s.payoffs().unit())) {
            summaryLabel.setText(I18n.t("solver.summary.icm", s.sbValue(), s.exploitability()));
        } else {
            summaryLabel.setText(I18n.t("solver.summary.chips", s.sbValue(), s.exploitability() * 1000));
        }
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
            cells[i].setTooltip(new Tooltip(I18n.t("solver.cellTip", HandClass.label(i), 100 * f)));
        }
    }

    private boolean icmMode() {
        return modeCombo.getSelectionModel().getSelectedIndex() == 1;
    }

    private void onModeChanged() {
        boolean icm = icmMode();
        icmBox.setVisible(icm);
        icmBox.setManaged(icm);
        stackBox.setVisible(!icm);
        stackBox.setManaged(!icm);
        noteLabel.setText(I18n.t(icm ? "solver.note.icm" : "solver.note.chips"));
        requested = -1;
        if (icm) onSolveIcm();
        else refresh();
    }

    /**
     * Résout le spot ICM saisi : tapis de toute la table en BB (le premier est la petite blinde,
     * le second la grosse blinde, les autres se sont couchés) et prix des premières places.
     */
    @FXML
    private void onSolveIcm() {
        double[] stacks, payouts;
        try {
            stacks = parseList(stacksField.getText());
            payouts = parseList(payoutsField.getText());
            if (stacks.length < 2 || stacks.length > 10) throw new IllegalArgumentException(I18n.t("solver.icm.err.players"));
            if (payouts.length == 0) throw new IllegalArgumentException(I18n.t("solver.icm.err.payouts"));
            for (double v : stacks) if (v < 1) throw new IllegalArgumentException(I18n.t("solver.icm.err.stack"));
            for (double v : payouts) if (v < 0) throw new IllegalArgumentException(I18n.t("solver.icm.err.payouts"));
            if (Arrays.stream(payouts).sum() <= 0) throw new IllegalArgumentException(I18n.t("solver.icm.err.payouts"));
        } catch (IllegalArgumentException e) {
            icmError.setText(e instanceof NumberFormatException ? I18n.t("solver.icm.err.number") : e.getMessage());
            return;
        }
        icmError.setText(I18n.t("equity.computing"));
        double eff = Math.min(stacks[0], stacks[1]);
        PushFoldSolver.Payoffs u = PushFoldSolver.Payoffs.icm(stacks, 0, 1, payouts);
        Task<PushFoldSolver.Strategy> task = new Task<>() {
            @Override protected PushFoldSolver.Strategy call() {
                return icmSolver().solve(u, eff, 3000);
            }
        };
        task.setOnSucceeded(e -> {
            icmError.setText("");
            if (icmMode()) show(task.getValue());
        });
        task.setOnFailed(e -> {
            icmError.setText(I18n.t("equity.err.generic", task.getException().getMessage()));
            Log.warn("Solver", "ICM", task.getException());
        });
        Thread t = new Thread(task, "solver-icm");
        t.setDaemon(true);
        t.start();
    }

    private static PushFoldSolver icmSolverInstance;

    private static synchronized PushFoldSolver icmSolver() {
        if (icmSolverInstance == null) icmSolverInstance = new PushFoldSolver();
        return icmSolverInstance;
    }

    private static double[] parseList(String text) {
        // Séparateurs : virgule, point-virgule ou espace ; décimales avec un point
        return Arrays.stream(text.trim().split("[;,\\s]+")).filter(p -> !p.isBlank())
            .mapToDouble(Double::parseDouble).toArray();
    }

    @FXML private void onBackToMenu() { MainController.goToMenu(); }
}
