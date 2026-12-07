package pokerbrain.ui;

import javafx.fxml.FXML;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import pokerbrain.I18n;
import pokerbrain.Settings;

// Écran des réglages : langue, tapis de départ, longueur des niveaux de tournoi, vitesse des bots.
public class SettingsController {

    @FXML private ComboBox<String> languageCombo;
    @FXML private Spinner<Integer> cashStackSpinner;
    @FXML private Spinner<Integer> tournamentStackSpinner;
    @FXML private Spinner<Integer> levelSpinner;
    @FXML private Slider           speedSlider;
    @FXML private Label            speedLabel;
    @FXML private CheckBox         equityCheck;
    @FXML private Label            savedLabel;

    @FXML
    public void initialize() {
        languageCombo.getItems().addAll("Français", "English");
        cashStackSpinner.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(
            Settings.CASH_STACK_MIN, Settings.CASH_STACK_MAX, 100, 10));
        tournamentStackSpinner.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(
            Settings.TOURNEY_STACK_MIN, Settings.TOURNEY_STACK_MAX, 50, 5));
        levelSpinner.setValueFactory(new SpinnerValueFactory.IntegerSpinnerValueFactory(
            Settings.LEVEL_MIN, Settings.LEVEL_MAX, 10, 1));
        speedSlider.valueProperty().addListener((o, a, v) -> showSpeed());
        show(Settings.get());
    }

    private void show(Settings s) {
        languageCombo.getSelectionModel().select(s.language() == Settings.Language.EN ? 1 : 0);
        cashStackSpinner.getValueFactory().setValue(s.cashStackBB());
        tournamentStackSpinner.getValueFactory().setValue(s.tournamentStackBB());
        levelSpinner.getValueFactory().setValue(s.handsPerLevel());
        speedSlider.setValue(s.botSpeed());
        equityCheck.setSelected(s.showEquity());
        showSpeed();
    }

    private void showSpeed() {
        speedLabel.setText(String.format(I18n.locale(), "×%.2f", speedSlider.getValue()));
    }

    @FXML
    private void onSave() {
        Settings s = Settings.get();
        Settings.Language before = s.language();
        // Une valeur tapée au clavier n'est prise en compte qu'à la validation du champ
        commit(cashStackSpinner);
        commit(tournamentStackSpinner);
        commit(levelSpinner);
        s.setCashStackBB(cashStackSpinner.getValue());
        s.setTournamentStackBB(tournamentStackSpinner.getValue());
        s.setHandsPerLevel(levelSpinner.getValue());
        s.setBotSpeed(speedSlider.getValue());
        s.setShowEquity(equityCheck.isSelected());
        Settings.Language after = languageCombo.getSelectionModel().getSelectedIndex() == 1
            ? Settings.Language.EN : Settings.Language.FR;
        s.setLanguage(after);
        s.save();
        if (after != before) {
            // Recharge l'écran dans la nouvelle langue
            MainController.goToSettings();
            return;
        }
        savedLabel.setText(I18n.t("settings.saved"));
    }

    @FXML
    private void onReset() {
        Settings defaults = Settings.load(java.nio.file.Path.of("/nonexistent"));
        show(defaults);
        savedLabel.setText(I18n.t("settings.resetDone"));
    }

    private static void commit(Spinner<Integer> spinner) {
        try {
            int v = Integer.parseInt(spinner.getEditor().getText().trim());
            spinner.getValueFactory().setValue(v);
        } catch (NumberFormatException e) {
            spinner.getEditor().setText(String.valueOf(spinner.getValue()));
        }
    }

    @FXML private void onBackToMenu() { MainController.goToMenu(); }
}
