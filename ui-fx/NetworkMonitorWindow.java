import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import presenter.NetworkMonitorPresenter;
import presenter.NetworkMonitorPresenter.Health;
import presenter.NetworkMonitorPresenter.ReportWindow;
import presenter.UserMessages;

import java.awt.Desktop;
import java.nio.file.Path;
import java.util.function.Supplier;

/**
 * T26: "Network Monitor" window, a thin view over {@link NetworkMonitorPresenter}. Closing it only hides it; the
 * monitor keeps running until Stop or until the viewer exits. Slow actions run on a background {@link Task}.
 */
final class NetworkMonitorWindow {

    private static final Duration REFRESH = Duration.seconds(5);

    private final NetworkMonitorPresenter presenter;
    private Stage stage;
    private Timeline refresh;
    private Button startButton;
    private Button stopButton;
    private Button speedButton;
    private Button reportButton;
    private Button openReportButton;
    private Label statusLabel;
    private Label verdictLabel;
    private Label speedLabel;
    private Label messageLabel;
    private GridPane grid;
    private ListView<String> events;
    private ChoiceBox<ReportWindow> reportWindow;
    private Path lastReport;
    private boolean busy;

    NetworkMonitorWindow(NetworkMonitorPresenter presenter) {
        this.presenter = presenter;
    }

    /** Opens the window, or brings it to the front if it is already open. */
    void show(Window owner) {
        if (stage == null) {
            build(owner);
        }
        refresh.play();
        refreshView();
        stage.show();
        stage.toFront();
    }

    private void build(Window owner) {
        startButton = new Button("Start");
        startButton.setOnAction(e -> runInBackground(presenter::start));
        stopButton = new Button("Stop");
        stopButton.setOnAction(e -> runInBackground(presenter::stop));
        statusLabel = new Label();
        HBox controls = new HBox(8, startButton, stopButton, statusLabel);

        verdictLabel = new Label();
        verdictLabel.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;");

        grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(4);
        TitledPane latest = new TitledPane("Latest round", grid);
        latest.setCollapsible(false);

        events = new ListView<>();
        events.setPrefHeight(140);
        events.setPlaceholder(new Label("No open events"));
        TitledPane open = new TitledPane("Open events", events);
        open.setCollapsible(false);

        speedButton = new Button("Run speed test");
        speedButton.setOnAction(e -> runInBackground(presenter::runSpeedTest));
        speedLabel = new Label();
        HBox speed = new HBox(8, speedButton, speedLabel);

        reportWindow = new ChoiceBox<>();
        reportWindow.getItems().setAll(ReportWindow.values());
        reportWindow.setValue(ReportWindow.LAST_24H);
        reportButton = new Button("Generate ISP report");
        reportButton.setOnAction(e -> generateReport());
        openReportButton = new Button("Open report");
        openReportButton.setDisable(true);
        openReportButton.setOnAction(e -> openReport());
        HBox report = new HBox(8, new Label("ISP evidence report:"), reportWindow, reportButton, openReportButton);

        messageLabel = new Label();
        messageLabel.setWrapText(true);
        Label warnings = new Label(String.join("\n", presenter.configWarnings()));
        warnings.setWrapText(true);
        warnings.setStyle("-fx-text-fill: #b26a00;");
        warnings.setManaged(!presenter.configWarnings().isEmpty());
        warnings.setVisible(!presenter.configWarnings().isEmpty());

        VBox root = new VBox(10, controls, verdictLabel, latest, open, speed, report, messageLabel, warnings);
        root.setPadding(new Insets(12));
        VBox.setVgrow(open, Priority.ALWAYS);

        refresh = new Timeline(new KeyFrame(REFRESH, e -> refreshView()));
        refresh.setCycleCount(Timeline.INDEFINITE);

        stage = new Stage();
        stage.initOwner(owner);
        stage.setTitle("NetPackSys - Network Monitor");
        stage.setScene(new Scene(root, 760, 640));
        stage.setOnHidden(e -> refresh.stop());   // monitoring continues; only the view stops refreshing
    }

    private void refreshView() {
        boolean running = presenter.running();
        startButton.setDisable(busy || running);
        stopButton.setDisable(busy || !running);
        speedButton.setDisable(busy);
        reportButton.setDisable(busy);
        statusLabel.setText(presenter.statusText());
        verdictLabel.setText(presenter.verdict());
        verdictLabel.setTextFill(color(presenter.verdictHealth()));
        speedLabel.setText(presenter.lastSpeedText());

        grid.getChildren().clear();
        int row = 0;
        for (NetworkMonitorPresenter.StatusLine line : presenter.statusLines()) {
            Label dot = new Label("●");
            dot.setTextFill(color(line.health()));
            grid.addRow(row++, dot, new Label(line.label()), new Label(line.value()));
        }
        events.getItems().setAll(presenter.eventRows());
    }

    private void generateReport() {
        ReportWindow window = reportWindow.getValue();
        runInBackground(() -> {
            NetworkMonitorPresenter.ReportOutcome outcome = presenter.generateReport(window);
            if (outcome.file() != null) {
                Platform.runLater(() -> {
                    lastReport = outcome.file();
                    openReportButton.setDisable(false);
                });
            }
            return outcome.message();
        });
    }

    private void openReport() {
        try {
            if (lastReport != null && Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(lastReport.toFile());
            }
        } catch (Exception e) {
            showMessage(UserMessages.fromException(UserMessages.Operation.OPEN_EXTERNAL, e));
        }
    }

    private void runInBackground(Supplier<UserMessages.UserMessage> action) {
        busy = true;
        refreshView();
        Task<UserMessages.UserMessage> task = new Task<>() {
            @Override
            protected UserMessages.UserMessage call() {
                return action.get();
            }
        };
        task.setOnSucceeded(e -> finish(task.getValue()));
        task.setOnFailed(e -> finish(UserMessages.fromException(UserMessages.Operation.STARTUP, task.getException())));
        Thread worker = new Thread(task, "nps-monitor-ui-task");
        worker.setDaemon(true);
        worker.start();
    }

    private void finish(UserMessages.UserMessage message) {
        busy = false;
        showMessage(message);
        refreshView();
    }

    private void showMessage(UserMessages.UserMessage msg) {
        String text = msg.title() + (msg.what().isEmpty() ? "" : ": " + msg.what())
                + (msg.hint().isEmpty() ? "" : "\n" + msg.hint());
        messageLabel.setText(text);
        messageLabel.setTextFill(switch (msg.level()) {
            case ERROR -> Color.web("#c62828");
            case WARNING -> Color.web("#b26a00");
            case SUCCESS -> Color.web("#2e7d32");
            case INFO -> Color.web("#555555");
        });
    }

    private static Color color(Health health) {
        return switch (health) {
            case OK -> Color.web("#2e7d32");
            case DEGRADED -> Color.web("#b26a00");
            case DOWN -> Color.web("#c62828");
            case UNKNOWN -> Color.web("#777777");
        };
    }
}
