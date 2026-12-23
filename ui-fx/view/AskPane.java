package view;

import core.llm.query.Role;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import presenter.AskPresenter;
import presenter.UserMessages;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Thin view for the Ask tab: all decisions live in {@link AskPresenter}; this only renders its view model. */
public final class AskPane extends VBox {

    private static final List<String> EXAMPLE_QUESTIONS = List.of(
            "Which hosts contacted port 22?",
            "How many DNS queries happened in the last 10 minutes?",
            "What is the average delay for TCP packets?");

    private final Host host;
    private final AtomicLong generation = new AtomicLong();

    private final ChoiceBox<Role> roleChoice = new ChoiceBox<>(FXCollections.observableArrayList(Role.ANALYST, Role.VIEWER));
    private final TextField questionField = new TextField();
    private final Button askButton = new Button("Ask");
    private final ProgressIndicator busyIndicator = new ProgressIndicator();
    private final Label busyLabel = new Label();
    private final Label disabledLabel = new Label();
    private final VBox resultCard = new VBox(10);
    private final Label badgeLabel = new Label();
    private final Label rejectionLabel = new Label();
    private final Label revisionLabel = new Label();
    private final VBox factsBox = new VBox(4);
    private final Label factsHeader = new Label();
    private final VBox interpretationsBox = new VBox(4);
    private final Label interpretationsHeader = new Label();
    private final VBox insufficientBox = new VBox(4);
    private final Label insufficientHeader = new Label();
    private final Label timingLabel = new Label();
    private final Label tokensLabel = new Label();
    private final TitledPane transparencyPane = new TitledPane();
    private final ScrollPane resultScroll = new ScrollPane();
    private PipelineStrip pipelineStrip;
    private final TextArea queryJsonArea = new TextArea();
    private final TextArea llmRequestsArea = new TextArea();
    private final VBox validationIssuesBox = new VBox(2);
    private final TableView<List<String>> resultTable = new TableView<>();
    private final Label truncatedNote = new Label();

    private boolean privacyConfirmedThisSession;
    private Timeline elapsedTicker;
    private long elapsedSeconds;
    private AskPresenter currentPresenter;

    public AskPane(Host host) {
        super(10);
        this.host = host;
        setPadding(new Insets(10));
        getChildren().addAll(buildTopBar(), buildExampleLinks(), buildBusyBar(), disabledLabel, buildResultArea());
        VBox.setVgrow(getChildren().get(getChildren().size() - 1), Priority.ALWAYS);

        roleChoice.setValue(Role.ANALYST);
        disabledLabel.setVisible(false);
        disabledLabel.getStyleClass().add("hint-label");
        refreshDisabledState();
    }

    private javafx.scene.Node buildTopBar() {
        Label roleLabel = new Label("Role:");
        roleChoice.setTooltip(new Tooltip("Viewer can't see packet payload fields"));

        questionField.setPromptText("Ask about this capture — e.g. Which hosts contacted port 22?");
        HBox.setHgrow(questionField, Priority.ALWAYS);
        questionField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                onAsk();
            }
        });

        askButton.getStyleClass().add("button-primary");
        askButton.setDefaultButton(true);
        askButton.setOnAction(e -> onAsk());

        HBox bar = new HBox(8, roleLabel, roleChoice, questionField, askButton);
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    private javafx.scene.Node buildExampleLinks() {
        HBox box = new HBox(12);
        box.setAlignment(Pos.CENTER_LEFT);
        for (String example : EXAMPLE_QUESTIONS) {
            Hyperlink link = new Hyperlink(example);
            link.setOnAction(e -> questionField.setText(example));
            box.getChildren().add(link);
        }
        return box;
    }

    private javafx.scene.Node buildBusyBar() {
        busyIndicator.setMaxSize(16, 16);
        busyIndicator.setVisible(false);
        HBox box = new HBox(8, busyIndicator, busyLabel);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    private javafx.scene.Node buildResultArea() {
        badgeLabel.getStyleClass().add("badge");
        rejectionLabel.setWrapText(true);
        rejectionLabel.setVisible(false);
        rejectionLabel.managedProperty().bind(rejectionLabel.visibleProperty());

        revisionLabel.setWrapText(true);
        revisionLabel.getStyleClass().add("hint-label");
        revisionLabel.managedProperty().bind(revisionLabel.visibleProperty());

        factsHeader.getStyleClass().add("section-title");
        interpretationsHeader.getStyleClass().add("section-title");
        insufficientHeader.getStyleClass().add("section-title");

        queryJsonArea.setEditable(false);
        queryJsonArea.getStyleClass().add("mono");
        queryJsonArea.setPrefRowCount(4);
        llmRequestsArea.setEditable(false);
        llmRequestsArea.getStyleClass().add("mono");
        llmRequestsArea.setWrapText(true);
        llmRequestsArea.setPrefRowCount(10);
        resultTable.setPlaceholder(new Label("No rows"));
        truncatedNote.getStyleClass().add("hint-label");

        VBox transparencyContent = new VBox(8,
                new Label("Role used:"), roleChoiceReadout(),
                new Label("Sent to the model (model, params, prompt, tokens used):"), llmRequestsArea,
                new Label("Generated query:"), queryJsonArea,
                new Label("Validation notes:"), validationIssuesBox,
                new Label("Result rows:"), resultTable,
                truncatedNote);
        transparencyPane.setText("How this answer was produced");
        transparencyPane.setContent(transparencyContent);
        transparencyPane.setExpanded(false);

        HBox footer = new HBox(10, timingLabel, tokensLabel);
        timingLabel.getStyleClass().add("hint-label");
        tokensLabel.getStyleClass().add("hint-label");

        pipelineStrip = new PipelineStrip(host::animationsOn, this::revealTransparencyPart);
        resultCard.getChildren().addAll(badgeLabel, pipelineStrip, rejectionLabel, revisionLabel,
                factsHeader, factsBox, interpretationsHeader, interpretationsBox,
                insufficientHeader, insufficientBox, transparencyPane, footer);
        resultCard.setVisible(false);

        ScrollPane scroll = resultScroll;
        scroll.setContent(resultCard);
        scroll.setFitToWidth(true);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        return scroll;
    }

    private Label roleChoiceReadout() {
        Label label = new Label();
        label.textProperty().bind(javafx.beans.binding.Bindings.createStringBinding(
                () -> roleChoice.getValue() == null ? "" : roleChoice.getValue().name(), roleChoice.valueProperty()));
        return label;
    }

    /** Call when a new log (or none) is loaded so a pending answer from the old one is discarded, not shown. */
    public void onLogChanged() {
        generation.incrementAndGet();
        resultCard.setVisible(false);
        refreshDisabledState();
    }

    /** T13i: call after the LLM settings were saved. An answer already being fetched keeps its old client and is kept. */
    public void onLlmSettingsChanged() {
        if (!busyIndicator.isVisible()) {
            refreshDisabledState();
        }
    }

    private void refreshDisabledState() {
        if (!host.hasLogLoaded()) {
            String reason = host.noLogReason();
            disabledLabel.setText(reason);
            disabledLabel.setVisible(true);
            askButton.setDisable(true);
            askButton.setTooltip(new Tooltip(reason));
            return;
        }
        String configError = host.llmConfigError();
        if (configError != null) {
            disabledLabel.setText(configError);
            disabledLabel.setVisible(true);
            askButton.setDisable(true);
            askButton.setTooltip(new Tooltip(configError));
            return;
        }
        disabledLabel.setVisible(false);
        askButton.setDisable(false);
        askButton.setTooltip(null);
    }

    private void onAsk() {
        refreshDisabledState();
        if (askButton.isDisabled()) {
            return;
        }
        String question = questionField.getText();
        if (question == null || question.isBlank()) {
            return;
        }
        if (roleChoice.getValue() == Role.ANALYST && !confirmPrivacyIfNeeded()) {
            return;
        }

        long myGeneration = generation.get();
        AskPresenter presenter = host.presenterFor(roleChoice.getValue());
        currentPresenter = presenter;
        setBusy(true);

        Task<AskPresenter.AskViewModel> task = new Task<>() {
            @Override
            protected AskPresenter.AskViewModel call() {
                return presenter.ask(question);
            }
        };
        task.setOnSucceeded(e -> {
            setBusy(false);
            if (myGeneration != generation.get()) {
                host.showStatus(new UserMessages.UserMessage(UserMessages.Level.INFO, "Answer discarded",
                        "Answer discarded — a different log was loaded.", "", ""));
                return;
            }
            render(task.getValue());
        });
        task.setOnFailed(e -> {
            setBusy(false);
            if (myGeneration == generation.get()) {
                host.showStatus(UserMessages.fromException(UserMessages.Operation.ASK, task.getException()));
            }
        });
        Thread thread = new Thread(task, "ask-thread");
        thread.setDaemon(true);
        thread.start();
    }

    private boolean confirmPrivacyIfNeeded() {
        if (privacyConfirmedThisSession) {
            return true;
        }
        javafx.scene.control.Alert confirm = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.CONFIRMATION);
        confirm.setTitle("Send to " + host.llmHost() + "?");
        confirm.setHeaderText(null);
        confirm.setContentText("Your question and up to 50 evidence rows will be sent to " + host.llmHost() + ". "
                + "Rows can include packet payload such as HTTP paths, DNS names and TLS server names. Continue?");
        javafx.scene.control.ButtonType send = new javafx.scene.control.ButtonType("Send", javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        confirm.getButtonTypes().setAll(send, javafx.scene.control.ButtonType.CANCEL);
        CheckBox dontAskAgain = new CheckBox("Don't ask again this session");
        dontAskAgain.setSelected(true);
        confirm.getDialogPane().setExpandableContent(dontAskAgain);
        confirm.getDialogPane().setExpanded(true);

        var result = confirm.showAndWait();
        if (result.isEmpty() || result.get() != send) {
            return false;
        }
        privacyConfirmedThisSession = dontAskAgain.isSelected();
        return true;
    }

    private void setBusy(boolean busy) {
        askButton.setDisable(busy || !host.hasLogLoaded() || host.llmConfigError() != null);
        if (busy) {
            askButton.setTooltip(new Tooltip("Waiting for the model to answer…"));
        } else {
            refreshDisabledState();
        }
        questionField.setDisable(busy);
        busyIndicator.setVisible(busy);
        if (busy) {
            elapsedSeconds = 0;
            busyLabel.setText("Asking the model… 0 s");
            elapsedTicker = new Timeline(new KeyFrame(javafx.util.Duration.seconds(1), e -> {
                elapsedSeconds++;
                String suffix = elapsedSeconds > 20 ? " (Free models can take up to a minute)" : "";
                busyLabel.setText("Asking the model… " + elapsedSeconds + " s" + suffix);
            }));
            elapsedTicker.setCycleCount(Timeline.INDEFINITE);
            elapsedTicker.play();
        } else if (elapsedTicker != null) {
            elapsedTicker.stop();
            busyLabel.setText("");
        }
    }

    private void render(AskPresenter.AskViewModel vm) {
        resultCard.setVisible(true);
        fadeIn(resultCard);

        switch (vm.status()) {
            case "OK" -> {
                badgeLabel.setText("Answered");
                badgeLabel.getStyleClass().setAll("badge", "badge-ok");
                rejectionLabel.setVisible(false);
            }
            case "REJECTED" -> {
                badgeLabel.setText("Couldn't answer");
                badgeLabel.getStyleClass().setAll("badge", "badge-warn");
                rejectionLabel.setText(vm.rejectionText());
                rejectionLabel.setVisible(true);
            }
            default -> {
                badgeLabel.setText("Error");
                badgeLabel.getStyleClass().setAll("badge", "badge-error");
                rejectionLabel.setText(vm.rejectionText());
                rejectionLabel.setVisible(true);
            }
        }

        revisionLabel.setText(vm.revisionNote());
        revisionLabel.setVisible(!vm.revisionNote().isEmpty());

        factsHeader.setText("Facts (" + vm.facts().size() + ")");
        renderClaims(factsBox, vm.facts(), vm.facts().isEmpty() ? "No factual claims" : null);
        boolean hasInterpretations = !vm.interpretations().isEmpty();
        interpretationsHeader.setVisible(hasInterpretations);
        interpretationsHeader.managedProperty().bind(interpretationsHeader.visibleProperty());
        interpretationsBox.setVisible(hasInterpretations);
        interpretationsBox.managedProperty().bind(interpretationsBox.visibleProperty());
        interpretationsHeader.setText("Interpretations (" + vm.interpretations().size() + ")");
        renderClaims(interpretationsBox, vm.interpretations(), null);

        boolean hasInsufficient = !vm.insufficient().isEmpty();
        insufficientHeader.setVisible(hasInsufficient);
        insufficientHeader.managedProperty().bind(insufficientHeader.visibleProperty());
        insufficientBox.setVisible(hasInsufficient);
        insufficientBox.managedProperty().bind(insufficientBox.visibleProperty());
        insufficientHeader.setText("Insufficient evidence (" + vm.insufficient().size() + ")");
        insufficientBox.getChildren().clear();
        for (String s : vm.insufficient()) {
            insufficientBox.getChildren().add(new Label("• " + s));
        }

        timingLabel.setText(vm.timingText());
        tokensLabel.setText(vm.tokensText());
        queryJsonArea.setText(vm.queryJson());
        llmRequestsArea.setText(vm.llmRequestsText());
        validationIssuesBox.getChildren().clear();
        for (String issue : vm.validationIssues()) {
            validationIssuesBox.getChildren().add(new Label("• " + issue));
        }
        truncatedNote.setText(vm.evidenceTruncated() ? "Only the first rows were given to the model." : "");
        buildResultTable(vm.resultColumns(), vm.resultRows());

        transparencyPane.setExpanded("REJECTED".equals(vm.status()));
        pipelineStrip.show(vm);
    }

    private void renderClaims(VBox box, List<AskPresenter.ClaimLine> claims, String emptyText) {
        box.getChildren().clear();
        if (claims.isEmpty() && emptyText != null) {
            box.getChildren().add(new Label(emptyText));
            return;
        }
        for (AskPresenter.ClaimLine claim : claims) {
            HBox row = new HBox(8);
            row.setAlignment(Pos.CENTER_LEFT);
            TextField text = new TextField(claim.text());
            text.setEditable(false);
            text.setStyle("-fx-background-color: transparent; -fx-border-color: transparent;");
            HBox.setHgrow(text, Priority.ALWAYS);
            Label badge = new Label(claim.label());
            badge.getStyleClass().setAll("badge", badgeClass(claim.label()));
            row.getChildren().addAll(text, badge);
            for (String id : claim.evidenceIds()) {
                Hyperlink link = new Hyperlink("[" + id + "]");
                link.setOnAction(e -> onCitationClick(id));
                row.getChildren().add(link);
            }
            if ("CONTRADICTED".equals(claim.label())) {
                row.getStyleClass().add("claim-contradicted");
            } else if ("UNSUPPORTED".equals(claim.label())) {
                row.getStyleClass().add("claim-unsupported");
            }
            box.getChildren().add(row);
        }
    }

    /** Mirrors AskPresenter.badgeClass (package-private there, tested in presenter) since this view lives in another package. */
    private static String badgeClass(String label) {
        return switch (label == null ? "" : label) {
            case "SUPPORTED" -> "badge-ok";
            case "UNSUPPORTED" -> "badge-warn";
            case "CONTRADICTED" -> "badge-error";
            default -> "badge-muted";
        };
    }

    private void onCitationClick(String id) {
        if (currentPresenter == null) {
            return;
        }
        currentPresenter.frameForCitation(id).ifPresentOrElse(
                host::selectFrame,
                () -> host.showStatus(currentPresenter.isKnownCitation(id)
                        ? new UserMessages.UserMessage(UserMessages.Level.INFO, "Not a single packet",
                                "Evidence " + id + " summarizes several packets and isn't tied to one row.", "", "")
                        : new UserMessages.UserMessage(UserMessages.Level.WARNING, "Unknown evidence",
                                "Evidence " + id + " is not in this log.", "", "")));
    }

    private void buildResultTable(List<String> columns, List<List<String>> rows) {
        resultTable.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            final int col = i;
            TableColumn<List<String>, String> column = new TableColumn<>(columns.get(i));
            column.setCellValueFactory(data -> new javafx.beans.property.SimpleStringProperty(
                    col < data.getValue().size() ? data.getValue().get(col) : ""));
            resultTable.getColumns().add(column);
        }
        resultTable.setItems(FXCollections.observableArrayList(rows));
    }

    /** T13f: a click on the Query, Validated or Rows chip opens "How this answer was produced" at that part. */
    private void revealTransparencyPart(String step) {
        javafx.scene.Node target = switch (step) {
            case "Query" -> queryJsonArea;
            case "Validated" -> validationIssuesBox;
            default -> resultTable;
        };
        // Expand without the slide so the scroll target is already at its final position.
        boolean wasAnimated = transparencyPane.isAnimated();
        transparencyPane.setAnimated(false);
        transparencyPane.setExpanded(true);
        transparencyPane.setAnimated(wasAnimated);
        // Wait one layout pass so the expanded pane has its real size before scrolling to it.
        javafx.application.Platform.runLater(() -> {
            resultCard.applyCss();
            resultCard.layout();
            double contentHeight = resultCard.getBoundsInLocal().getHeight();
            double viewport = resultScroll.getViewportBounds().getHeight();
            if (contentHeight <= viewport) {
                return;
            }
            double y = resultCard.sceneToLocal(target.localToScene(0, 0)).getY();
            resultScroll.setVvalue(Math.max(0, Math.min(1, y / (contentHeight - viewport))));
            target.requestFocus();
        });
    }

    private void fadeIn(javafx.scene.Node node) {
        long ms = host.animationsOn() ? 200 : 0;
        node.setOpacity(ms == 0 ? 1 : 0);
        if (ms == 0) {
            return;
        }
        FadeTransition ft = new FadeTransition(javafx.util.Duration.millis(ms), node);
        ft.setFromValue(0);
        ft.setToValue(1);
        ft.play();
    }

    /** What AskPane needs from the surrounding viewer; implemented by PacketLogViewer. */
    public interface Host {
        boolean hasLogLoaded();

        /** Why {@link #hasLogLoaded()} is false: "Load a log first" with none loaded, or why the loaded one's
         * evidence session failed to open (e.g. duplicate frame numbers). */
        String noLogReason();

        /** Null when the LLM is ready to call. */
        String llmConfigError();

        String llmHost();

        AskPresenter presenterFor(Role role);

        void selectFrame(long frameNo);

        void showStatus(UserMessages.UserMessage msg);

        boolean animationsOn();
    }
}
