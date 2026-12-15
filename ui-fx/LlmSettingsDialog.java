import core.llm.LlmConfig.Provider;
import javafx.concurrent.Task;
import javafx.event.ActionEvent;
import javafx.geometry.Insets;
import javafx.scene.control.*;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;
import presenter.LlmSettings;
import presenter.LlmSettingsPresenter;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** "LLM settings" dialog: thin view over {@link LlmSettingsPresenter}, which holds all the logic. */
final class LlmSettingsDialog {

    private final LlmSettingsPresenter presenter;
    private final Path configFile;

    private final ComboBox<Provider> providerBox = new ComboBox<>();
    private final ComboBox<String> modelBox = new ComboBox<>();
    private final TextField urlField = new TextField();
    private final Label urlLabel = new Label();
    private final ComboBox<String> keyEnvBox = new ComboBox<>();
    private final Label keyStatusLabel = new Label();
    private final ComboBox<String> effortBox = new ComboBox<>();
    private final Spinner<Integer> timeoutSpinner = new Spinner<>(1, 600, LlmSettingsPresenter.DEFAULT_TIMEOUT_SECONDS, 10);
    private final Spinner<Integer> attemptsSpinner = new Spinner<>(1, 10, LlmSettingsPresenter.DEFAULT_MAX_ATTEMPTS);
    private final Label messageLabel = new Label();

    LlmSettingsDialog(LlmSettingsPresenter presenter, Path configFile) {
        this.presenter = presenter;
        this.configFile = configFile;
    }

    /** Shows the dialog; returns true when the settings were saved (T13i: the viewer then rebuilds its Ask client). */
    boolean show(Window owner) {
        LlmSettings initial;
        try {
            initial = presenter.load(configFile);
        } catch (IOException e) {
            initial = presenter.fromDefaults();
            setMessage("Could not read " + configFile.getFileName() + "; showing defaults.", false);
        }

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("LLM Settings");
        dialog.setHeaderText("Choose the language model used for questions about the capture");
        ButtonType saveType = new ButtonType("Save", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveType, ButtonType.CANCEL);

        providerBox.getItems().setAll(presenter.providers());
        providerBox.setConverter(new StringConverter<>() {
            @Override
            public String toString(Provider p) {
                return p == null ? "" : LlmSettingsPresenter.providerLabel(p);
            }

            @Override
            public Provider fromString(String s) {
                return null;
            }
        });
        modelBox.setEditable(true);
        modelBox.setPrefWidth(320);
        effortBox.getItems().setAll(presenter.reasoningEffortChoices());
        timeoutSpinner.setEditable(true);
        attemptsSpinner.setEditable(true);
        keyStatusLabel.setWrapText(true);
        messageLabel.setWrapText(true);

        applyToControls(initial);
        providerBox.valueProperty().addListener((obs, old, p) -> onProviderChanged(p));
        keyEnvBox.valueProperty().addListener((obs, old, v) -> refreshKeyStatus());

        Button testButton = new Button("Test connection");
        testButton.setOnAction(e -> runTest(testButton));

        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        // Labels keep their full width; a long key-variable list shrinks in the second column instead.
        ColumnConstraints labelColumn = new ColumnConstraints();
        labelColumn.setMinWidth(Region.USE_PREF_SIZE);
        ColumnConstraints fieldColumn = new ColumnConstraints();
        fieldColumn.setMinWidth(0);
        fieldColumn.setHgrow(Priority.ALWAYS);
        grid.getColumnConstraints().addAll(labelColumn, fieldColumn);
        keyEnvBox.setMaxWidth(Double.MAX_VALUE);
        grid.addRow(0, new Label("Provider:"), providerBox);
        grid.addRow(1, new Label("Model:"), modelBox);
        grid.addRow(2, urlLabel, urlField);
        grid.addRow(3, new Label("API key variable:"), keyEnvBox);
        grid.add(keyStatusLabel, 1, 4);
        grid.addRow(5, new Label("Reasoning effort:"), effortBox);
        grid.addRow(6, new Label("Timeout (seconds):"), timeoutSpinner);
        grid.addRow(7, new Label("Attempts on rate limit:"), attemptsSpinner);

        VBox content = new VBox(10, new Label("Settings file: " + configFile.toAbsolutePath().normalize()), grid);
        List<String> overrides = presenter.envOverrides();
        if (!overrides.isEmpty()) {
            Label warn = new Label("Environment variables take precedence:\n" + String.join("\n", overrides));
            warn.setWrapText(true);
            warn.setStyle("-fx-text-fill: #b26a00;");
            content.getChildren().add(warn);
        }
        content.getChildren().add(new HBox(10, testButton, messageLabel));
        content.setPadding(new Insets(10));
        content.setPrefWidth(560);
        dialog.getDialogPane().setContent(content);

        Button saveButton = (Button) dialog.getDialogPane().lookupButton(saveType);
        saveButton.addEventFilter(ActionEvent.ACTION, event -> {
            if (!trySave()) {
                event.consume(); // keep the dialog open so the user can fix the problem
            }
        });

        return dialog.showAndWait().filter(saveType::equals).isPresent();
    }

    private void applyToControls(LlmSettings s) {
        providerBox.setValue(s.provider());
        fillProviderLists(s.provider());
        modelBox.setValue(s.model());
        urlField.setText(s.url() == null ? "" : s.url());
        keyEnvBox.setValue(s.apiKeyEnv() == null ? LlmSettingsPresenter.DEFAULT_CHOICE : s.apiKeyEnv());
        effortBox.setValue(s.reasoningEffort() == null ? LlmSettingsPresenter.DEFAULT_CHOICE : s.reasoningEffort());
        timeoutSpinner.getValueFactory().setValue(
                s.timeoutSeconds() == null ? LlmSettingsPresenter.DEFAULT_TIMEOUT_SECONDS : s.timeoutSeconds());
        attemptsSpinner.getValueFactory().setValue(
                s.maxAttempts() == null ? LlmSettingsPresenter.DEFAULT_MAX_ATTEMPTS : s.maxAttempts());
        refreshKeyStatus();
    }

    private void onProviderChanged(Provider p) {
        if (p == null) {
            return;
        }
        String model = presenter.modelAfterProviderChange(p, modelBox.getEditor().getText());
        String keyEnv = keyEnvBox.getValue();
        fillProviderLists(p);
        modelBox.setValue(model);
        keyEnvBox.setValue(keyEnvBox.getItems().contains(keyEnv) ? keyEnv : LlmSettingsPresenter.DEFAULT_CHOICE);
        refreshKeyStatus();
    }

    private void fillProviderLists(Provider p) {
        modelBox.getItems().setAll(presenter.suggestedModels(p));
        keyEnvBox.getItems().setAll(presenter.apiKeyEnvChoices(p));
        urlLabel.setText(presenter.urlRequired(p) ? "Endpoint URL:" : "Endpoint URL (optional):");
        urlField.setPromptText(presenter.urlHint(p));
    }

    private LlmSettings current() {
        return new LlmSettings(providerBox.getValue(), modelBox.getEditor().getText(), urlField.getText(),
                keyEnvBox.getValue(), effortBox.getValue(), timeoutSpinner.getValue(), attemptsSpinner.getValue());
    }

    private void refreshKeyStatus() {
        if (providerBox.getValue() == null) {
            return;
        }
        LlmSettingsPresenter.KeyStatus status = presenter.keyStatus(current());
        keyStatusLabel.setText(status.message());
        keyStatusLabel.setStyle(status.ok() ? "-fx-text-fill: #2e7d32;" : "-fx-text-fill: #b00020;");
    }

    private boolean trySave() {
        LlmSettings s = current();
        List<String> problems = presenter.validate(s);
        if (!problems.isEmpty()) {
            setMessage(String.join(" ", problems), false);
            return false;
        }
        try {
            presenter.save(configFile, s);
            return true;
        } catch (IOException e) {
            setMessage("Could not save to " + configFile.toAbsolutePath().normalize() + ".", false);
            return false;
        }
    }

    private void runTest(Button testButton) {
        LlmSettings s = current();
        testButton.setDisable(true);
        testButton.setTooltip(new Tooltip("Testing the connection…"));
        setMessage("Testing...", true);
        Task<String> task = new Task<>() {
            @Override
            protected String call() {
                return presenter.testConnection(s);
            }
        };
        task.setOnSucceeded(e -> {
            String result = task.getValue();
            setMessage(result, result.startsWith("Connected"));
            testButton.setDisable(false);
            testButton.setTooltip(null);
        });
        task.setOnFailed(e -> {
            setMessage("Test could not run.", false);
            testButton.setDisable(false);
            testButton.setTooltip(null);
        });
        Thread thread = new Thread(task, "llm-connection-test");
        thread.setDaemon(true);
        thread.start();
    }

    private void setMessage(String text, boolean ok) {
        messageLabel.setText(text);
        messageLabel.setStyle(ok ? "-fx-text-fill: #2e7d32;" : "-fx-text-fill: #b00020;");
    }
}
