package view;

import core.llm.query.QueryIntent;
import javafx.animation.FadeTransition;
import javafx.collections.FXCollections;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import presenter.StatsPresenter;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Thin view for the Statistics tab: all decisions live in {@link StatsPresenter}; this only renders its view model. */
public final class StatsPane extends BorderPane {

    private static final List<QueryIntent> VIEWS = List.of(QueryIntent.PROTOCOL_BREAKDOWN, QueryIntent.TOP_TALKERS,
            QueryIntent.PORT_ACTIVITY, QueryIntent.LIST_HOSTS, QueryIntent.DELAY_STATS);

    private final Host host;
    private final ListView<QueryIntent> viewList = new ListView<>(FXCollections.observableArrayList(VIEWS));
    private final StackPane chartArea = new StackPane();
    private final TableView<List<String>> table = new TableView<>();
    private final Label errorLabel = new Label();
    private final Hyperlink retryLink = new Hyperlink("Retry");
    private final ProgressIndicator progress = new ProgressIndicator();
    private final VBox resultBox = new VBox(8);

    private StatsPresenter.StatsTable current;
    /** Bumped on every load and log change; a stats task whose generation is stale on completion is dropped. */
    private final AtomicLong generation = new AtomicLong();

    public StatsPane(Host host) {
        this.host = host;

        viewList.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(QueryIntent item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : displayName(item));
            }
        });
        viewList.getSelectionModel().selectedItemProperty().addListener((obs, old, val) -> {
            if (val != null) {
                load(val);
            }
        });
        viewList.setPrefWidth(160);

        table.setPlaceholder(new Label("No data for this view in the loaded log"));
        table.setRowFactory(tv -> {
            TableRow<List<String>> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    onDrillDown(row.getIndex());
                }
            });
            return row;
        });

        errorLabel.getStyleClass().add("inline-error");
        errorLabel.setWrapText(true);
        errorLabel.setVisible(false);
        errorLabel.managedProperty().bind(errorLabel.visibleProperty());
        retryLink.setOnAction(e -> {
            QueryIntent sel = viewList.getSelectionModel().getSelectedItem();
            if (sel != null) {
                load(sel);
            }
        });
        HBox errorRow = new HBox(8, errorLabel, retryLink);
        errorRow.setAlignment(Pos.CENTER_LEFT);
        errorRow.visibleProperty().bind(errorLabel.visibleProperty());
        errorRow.managedProperty().bind(errorLabel.visibleProperty());

        progress.setMaxSize(40, 40);
        chartArea.getChildren().add(progress);
        progress.setVisible(false);
        VBox.setVgrow(chartArea, Priority.NEVER);
        VBox.setVgrow(table, Priority.ALWAYS);

        resultBox.getChildren().addAll(errorRow, chartArea, table);
        resultBox.setPadding(new Insets(10));

        SplitPane split = new SplitPane(viewList, resultBox);
        split.setDividerPositions(0.18);
        setCenter(split);

        viewList.getSelectionModel().selectFirst();
    }

    private static String displayName(QueryIntent intent) {
        return switch (intent) {
            case PROTOCOL_BREAKDOWN -> "Protocol breakdown";
            case TOP_TALKERS -> "Top talkers";
            case PORT_ACTIVITY -> "Port activity";
            case LIST_HOSTS -> "Hosts";
            case DELAY_STATS -> "Delay statistics";
            default -> intent.name();
        };
    }

    /** Call when a new log (or none) is loaded, or when switching back to this tab after a load. */
    public void onLogChanged() {
        generation.incrementAndGet();
        if (!host.hasLogLoaded()) {
            current = null;
            table.getColumns().clear();
            table.getItems().clear();
            chartArea.getChildren().setAll(progress);
            progress.setVisible(false);
            String reason = host.noLogReason();
            if (reason != null && !reason.startsWith("Load a log first")) {
                showError(reason);
            } else {
                errorLabel.setVisible(false);
            }
            return;
        }
        QueryIntent selected = viewList.getSelectionModel().getSelectedItem();
        if (selected != null) {
            load(selected);
        } else {
            viewList.getSelectionModel().selectFirst();
        }
    }

    private void load(QueryIntent intent) {
        if (!host.hasLogLoaded()) {
            return;
        }
        errorLabel.setVisible(false);
        progress.setVisible(true);
        host.setBusy(true);
        long myGeneration = generation.incrementAndGet();

        Task<StatsPresenter.StatsTable> task = new Task<>() {
            @Override
            protected StatsPresenter.StatsTable call() {
                return host.loadStats(intent);
            }
        };
        task.setOnSucceeded(e -> {
            host.setBusy(false);
            if (myGeneration != generation.get()) {
                return;   // a newer load or log owns the pane now
            }
            progress.setVisible(false);
            render(intent, task.getValue());
        });
        task.setOnFailed(e -> {
            host.setBusy(false);
            if (myGeneration != generation.get()) {
                return;
            }
            progress.setVisible(false);
            showError("Could not load this view.");
        });
        Thread thread = new Thread(task, "stats-load-thread");
        thread.setDaemon(true);
        thread.start();
    }

    private void render(QueryIntent intent, StatsPresenter.StatsTable result) {
        current = result;
        if (result.error() != null) {
            showError(result.error());
            buildTable(List.of(), List.of());
            chartArea.getChildren().setAll(progress);
            progress.setVisible(false);
            return;
        }
        errorLabel.setVisible(false);
        buildTable(result.columns(), result.rows());
        buildChart(intent, result);
        fadeIn(resultBox);
    }

    private void showError(String message) {
        errorLabel.setText(message);
        errorLabel.setVisible(true);
    }

    private void buildTable(List<String> columns, List<List<String>> rows) {
        table.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            final int col = i;
            TableColumn<List<String>, String> column = new TableColumn<>(columns.get(i));
            column.setCellValueFactory(data -> new javafx.beans.property.SimpleStringProperty(
                    col < data.getValue().size() ? data.getValue().get(col) : ""));
            table.getColumns().add(column);
        }
        table.setItems(FXCollections.observableArrayList(rows));
    }

    private void buildChart(QueryIntent intent, StatsPresenter.StatsTable result) {
        switch (intent) {
            case PROTOCOL_BREAKDOWN -> chartArea.getChildren().setAll(buildPieChart(result));
            case TOP_TALKERS, PORT_ACTIVITY -> chartArea.getChildren().setAll(buildBarChart(result));
            default -> chartArea.getChildren().clear();
        }
    }

    private PieChart buildPieChart(StatsPresenter.StatsTable result) {
        PieChart chart = new PieChart();
        chart.setAnimated(host.animationsOn());
        for (List<String> row : result.rows()) {
            if (row.size() >= 2) {
                chart.getData().add(new PieChart.Data(row.get(0), parseDoubleOrZero(row.get(1))));
            }
        }
        chart.setPrefHeight(220);
        return chart;
    }

    private BarChart<Number, String> buildBarChart(StatsPresenter.StatsTable result) {
        CategoryAxis yAxis = new CategoryAxis();
        NumberAxis xAxis = new NumberAxis();
        BarChart<Number, String> chart = new BarChart<>(xAxis, yAxis);
        chart.setAnimated(host.animationsOn());
        chart.setLegendVisible(false);
        // The default gaps leave a hairline bar when ten categories share this height.
        chart.setCategoryGap(4);
        chart.setBarGap(0);
        XYChart.Series<Number, String> series = new XYChart.Series<>();
        int limit = Math.min(10, result.rows().size());
        for (int i = 0; i < limit; i++) {
            List<String> row = result.rows().get(i);
            if (row.size() >= 2) {
                series.getData().add(new XYChart.Data<>(parseDoubleOrZero(row.get(1)), row.get(0)));
            }
        }
        chart.getData().add(series);
        chart.setMinHeight(260);
        chart.setPrefHeight(260);
        return chart;
    }

    private static double parseDoubleOrZero(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void onDrillDown(int rowIndex) {
        if (current == null || current.error() != null || rowIndex >= current.rows().size()) {
            return;
        }
        List<String> row = current.rows().get(rowIndex);
        if (row.isEmpty()) {
            return;
        }
        Long frameNo = rowIndex < current.frameNos().size() ? current.frameNos().get(rowIndex) : null;
        if (frameNo != null) {
            host.selectFrame(frameNo);
        } else {
            host.filterPackets(row.get(0));
        }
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

    /** What StatsPane needs from the surrounding viewer; implemented by PacketLogViewer. */
    public interface Host {
        boolean hasLogLoaded();

        /** Why {@link #hasLogLoaded()} is false: "Load a log first" with none loaded, or why the loaded one's
         * evidence session failed to open (e.g. duplicate frame numbers). */
        String noLogReason();

        StatsPresenter.StatsTable loadStats(QueryIntent intent);

        void filterPackets(String key);

        void selectFrame(long frameNo);

        void setBusy(boolean busy);

        boolean animationsOn();
    }
}
