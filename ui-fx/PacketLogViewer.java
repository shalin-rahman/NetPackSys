import core.Config;
import core.PacketAnalyzerApp;
import core.capture.AdapterRanking;
import core.capture.AdapterRanking.AdapterInfo;
import core.capture.GeneratorOptions;
import core.capture.GeneratorReport;
import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmClientFactory;
import core.llm.LlmConfig;
import core.llm.grounding.ClaimVerifier;
import core.llm.grounding.GroundedAnswerService;
import core.llm.grounding.PromptBuilder;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryIntent;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;
import core.security.SecurityAlert;
import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.PauseTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import model.PacketRecord;
import org.pcap4j.core.PcapNativeException;
import org.pcap4j.core.PcapNetworkInterface;
import org.pcap4j.core.Pcaps;
import presenter.AskPresenter;
import presenter.CaptureOptionsPresenter;
import presenter.EvidenceSession;
import presenter.LlmSettingsPresenter;
import presenter.LogPresenter;
import presenter.PacketDetailPresenter;
import presenter.RecordingLlmClient;
import presenter.SecurityScanPresenter;
import presenter.ScenarioAdapter;
import presenter.StatsPresenter;
import presenter.UserMessages;
import presenter.ViewFormat;
import processor.DelayLogProcessor;
import processor.DetailLogProcessor;
import processor.SummaryLogProcessor;
import service.FileLogFileService;
import view.AskPane;
import view.PacketVisuals;
import view.ReplayPane;
import presenter.ReplayModel;
import view.SplashScreen;
import view.StatsPane;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.prefs.Preferences;
import java.util.stream.Collectors;

public class PacketLogViewer extends Application {

    private static final Logger LOGGER = Logger.getLogger("netpacksys.ui");
    private static final int RECENT_FILES_LIMIT = 5;
    private static PacketLogViewer instance;

    static {
        try {
            Path logDir = Path.of(System.getProperty("user.home", "."), ".netpacksys");
            Files.createDirectories(logDir);
            FileHandler handler = new FileHandler(logDir.resolve("ui.log").toString(), 1_000_000, 3, true);
            handler.setFormatter(new SimpleFormatter());
            LOGGER.addHandler(handler);
            LOGGER.setUseParentHandlers(false);
            LOGGER.setLevel(Level.ALL);
        } catch (IOException e) {
            System.err.println("Could not set up the UI log file: " + e.getMessage());
        }
    }

    private final Preferences prefs = Preferences.userNodeForPackage(PacketLogViewer.class);
    private final LogPresenter logPresenter = new LogPresenter(
            new FileLogFileService(), new SummaryLogProcessor(), new DetailLogProcessor(), new DelayLogProcessor());
    private final SecurityScanPresenter securityScanPresenter = new SecurityScanPresenter();

    private final ObservableList<PacketRecord> masterRecords = FXCollections.observableArrayList();
    private FilteredList<PacketRecord> filteredRecords;
    private SortedList<PacketRecord> sortedRecords;

    private TableView<PacketRecord> packetRecordTableView;
    private TextArea packetDetailsTextArea;
    private TreeView<String> packetDetailsTree;
    private PacketVisuals packetVisuals;
    private Button replayAlertButton;
    private MenuItem replayDemoMenuItem;
    private Stage replayStage;
    private TextArea delaySummaryTextArea;
    private TextArea delayDetailTextArea;
    private TextField minDistinctPortsField;
    private TextField minDistinctHostsField;
    private TextField windowMinutesField;
    private TextField watchlistPortsField;
    private Label securityErrorLabel;
    private TableView<SecurityAlert> securityAlertTableView;
    private Label securityCountLabel;
    private List<PacketEvidence> currentEvidenceRows = List.of();
    private boolean hasScanned = false;

    private TextField filterField;
    private Label fileStatusLabel;
    private Label messageLabel;
    private ProgressIndicator busyIndicator;
    private Label busyLabel;
    private Timeline autoClearTimeline;
    private String pendingHint = "";

    private Button newCaptureButton;
    private Button openLogButton;
    private Button reloadButton;
    private MenuItem newCaptureMenuItem;
    private MenuItem openLogMenuItem;
    private MenuItem reloadMenuItem;
    private Menu recentMenu;
    private Menu demoMenu;
    private Button viewLogButton;
    private MenuItem viewLogMenuItem;
    private Label syntheticBadge;
    /** Name of the loaded demo scenario (T13d), or null when a real log is loaded. */
    private String demoScenario;

    private Tab packetsTab;
    private TabPane mainTabPane;
    private Stage primaryStage;
    private UserManualWindow userManualWindow;
    /** T26: created on first use of Tools → Network Monitor; closed in {@link #stop()}. */
    private core.monitor.NetworkMonitor networkMonitor;
    private NetworkMonitorWindow networkMonitorWindow;

    private AskPane askPane;
    private StatsPane statsPane;
    private EvidenceSession evidenceSession;
    private StatsPresenter statsPresenter;
    private RecordingLlmClient askLlm;
    private GroundedAnswerService askService;
    private String askLlmConfigError;
    private String evidenceSessionError;
    /** See {@link #setBusy}: jobs still running, and the reason shown (the first job's). FX thread only. */
    private int busyJobs;
    /** Bumped by every log or demo load; a load whose number is stale when it finishes is dropped. FX thread only. */
    private long loadGeneration;
    private String busyReason;

    private String currentLogPath;
    private String currentFileName;
    private String firstTimestamp;
    private boolean useAbsoluteTime = true;
    private PacketRecord flashedRecord;

    private volatile boolean captureInProgress = false;
    private volatile int remainingCaptureSeconds = 0;

    /** T21: remembered for the session; the probe never is. */
    private boolean generateTrafficChoice = false;

    private record CaptureRequest(Config config, PcapNetworkInterface nif, GeneratorOptions generator, String probeHost) {
    }

    @Override
    public void start(Stage primaryStage) {
        instance = this;
        this.primaryStage = primaryStage;

        // Multiple sizes (T13h) so Windows picks a crisp one for the title bar vs. the taskbar/Alt-Tab,
        // instead of blurrily scaling a single bitmap.
        for (String iconResource : new String[] {"/nps_icon_16.png", "/nps_icon_32.png", "/nps_icon_48.png", "/nps_icon.png"}) {
            try (InputStream iconStream = PacketLogViewer.class.getResourceAsStream(iconResource)) {
                if (iconStream != null) {
                    primaryStage.getIcons().add(new Image(iconStream));
                }
            } catch (Exception e) {
                LOGGER.log(Level.WARNING, "Could not load the application icon: " + iconResource, e);
            }
        }

        filteredRecords = new FilteredList<>(masterRecords, r -> true);

        packetRecordTableView = createPacketTableView();
        sortedRecords = new SortedList<>(filteredRecords);
        sortedRecords.comparatorProperty().bind(packetRecordTableView.comparatorProperty());
        packetRecordTableView.setItems(sortedRecords);
        packetRecordTableView.setPlaceholder(new Label("No packets loaded — use New Capture (Ctrl+N) or Open Log (Ctrl+O)"));

        packetDetailsTextArea = new TextArea();
        packetDetailsTextArea.setEditable(false);
        packetDetailsTextArea.setWrapText(true);
        packetDetailsTextArea.setPrefRowCount(15);
        packetDetailsTextArea.getStyleClass().add("mono");

        userManualWindow = new UserManualWindow();

        MenuBar menuBar = buildMenuBar();
        ToolBar toolBar = buildToolBar();

        SplitPane mainSplitPane = new SplitPane();
        mainSplitPane.setOrientation(Orientation.VERTICAL);
        VBox packetListSection = new VBox(5, new Label("Packet List (Select to view details):"), packetRecordTableView);
        packetListSection.setPadding(new Insets(10));
        VBox packetDetailsSection = buildPacketDetailsSection();
        mainSplitPane.getItems().addAll(packetListSection, packetDetailsSection);
        mainSplitPane.setDividerPositions(0.6);

        mainTabPane = new TabPane();
        mainTabPane.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        packetsTab = new Tab("Packets", mainSplitPane);
        statsPane = new StatsPane(new StatsHost());
        Tab statisticsTab = new Tab("Statistics", statsPane);
        Tab delayAnalysisTab = new Tab("Delay Analysis", createDelayAnalysisView());
        Tab securityTab = new Tab("Security", createSecurityView());
        askPane = new AskPane(new AskHost());
        Tab askTab = new Tab("Ask", askPane);
        mainTabPane.getTabs().addAll(packetsTab, statisticsTab, delayAnalysisTab, securityTab, askTab);

        HBox statusBar = buildStatusBar();

        VBox top = new VBox(menuBar, toolBar);
        BorderPane mainLayout = new BorderPane();
        mainLayout.setTop(top);
        mainLayout.setCenter(mainTabPane);
        mainLayout.setBottom(statusBar);

        Scene mainScene = new Scene(mainLayout, 1000, 800);
        mainScene.getStylesheets().add(getClass().getResource("/app.css").toExternalForm());
        mainScene.getAccelerators().put(new KeyCodeCombination(KeyCode.F, KeyCombination.CONTROL_DOWN),
                () -> filterField.requestFocus());

        primaryStage.setTitle("NetPackSys");
        primaryStage.setScene(mainScene);
        primaryStage.setOnCloseRequest(this::onCloseRequest);

        SplashScreen.show(animationsOn(), () -> {
            primaryStage.show();
            loadLogFileAsync("packet_analysis_log.txt", true);
        });
    }

    // ---------------------------------------------------------------- menu / toolbar

    private MenuBar buildMenuBar() {
        openLogMenuItem = new MenuItem("Open Log…");
        openLogMenuItem.setAccelerator(new KeyCodeCombination(KeyCode.O, KeyCombination.CONTROL_DOWN));
        openLogMenuItem.setOnAction(e -> openLogChooser());

        reloadMenuItem = new MenuItem("Reload");
        reloadMenuItem.setAccelerator(new KeyCodeCombination(KeyCode.F5));
        reloadMenuItem.setOnAction(e -> reload());

        recentMenu = new Menu("Recent");
        rebuildRecentMenu();

        MenuItem exportPacketsItem = new MenuItem("Export packets (CSV)…");
        exportPacketsItem.setOnAction(e -> exportPacketsCsv());

        MenuItem viewLogItem = new MenuItem("View Log File");
        viewLogMenuItem = viewLogItem;
        viewLogItem.setOnAction(e -> {
            if (currentLogPath != null) {
                openLogFileInEditor(currentLogPath);
            }
        });

        MenuItem exitItem = new MenuItem("Exit");
        exitItem.setOnAction(e -> primaryStage.close());

        demoMenu = new Menu("Load demo scenario");
        for (String name : ScenarioAdapter.names()) {
            MenuItem item = new MenuItem(name);
            item.setOnAction(e -> loadDemoScenarioAsync(name));
            demoMenu.getItems().add(item);
        }

        Menu fileMenu = new Menu("File", null, openLogMenuItem, reloadMenuItem, recentMenu, demoMenu,
                exportPacketsItem, viewLogItem, new SeparatorMenuItem(), exitItem);

        newCaptureMenuItem = new MenuItem("New Capture…");
        newCaptureMenuItem.setAccelerator(new KeyCodeCombination(KeyCode.N, KeyCombination.CONTROL_DOWN));
        newCaptureMenuItem.setOnAction(e -> displayCaptureConfigurationDialog());
        Menu captureMenu = new Menu("Capture", null, newCaptureMenuItem);

        ToggleGroup timeGroup = new ToggleGroup();
        RadioMenuItem absoluteTimeItem = new RadioMenuItem("Absolute time");
        RadioMenuItem relativeTimeItem = new RadioMenuItem("Relative time");
        absoluteTimeItem.setToggleGroup(timeGroup);
        relativeTimeItem.setToggleGroup(timeGroup);
        absoluteTimeItem.setSelected(true);
        absoluteTimeItem.setOnAction(e -> {
            useAbsoluteTime = true;
            packetRecordTableView.refresh();
            updateFileStatus();
        });
        relativeTimeItem.setOnAction(e -> {
            useAbsoluteTime = false;
            packetRecordTableView.refresh();
            updateFileStatus();
        });

        CheckMenuItem animationsItem = new CheckMenuItem("Animations");
        animationsItem.setSelected(prefs.getBoolean("animationsOn", true));
        animationsItem.selectedProperty().addListener((obs, was, isNow) -> prefs.putBoolean("animationsOn", isNow));

        replayDemoMenuItem = new MenuItem("Replay demo scenario");
        replayDemoMenuItem.setDisable(true);
        replayDemoMenuItem.setOnAction(e -> replayDemoScenario());

        Menu viewMenu = new Menu("View", null, absoluteTimeItem, relativeTimeItem,
                new SeparatorMenuItem(), animationsItem, new SeparatorMenuItem(), replayDemoMenuItem);

        MenuItem llmSettingsItem = new MenuItem("LLM Settings…");
        llmSettingsItem.setOnAction(e -> {
            boolean saved = new LlmSettingsDialog(new LlmSettingsPresenter(),
                    LlmSettingsPresenter.locateConfigFile(System.getenv(), Path.of("").toAbsolutePath()))
                    .show(primaryStage);
            if (saved) {
                onLlmSettingsSaved();
            }
        });
        MenuItem networkMonitorItem = new MenuItem("Network Monitor…");
        networkMonitorItem.setOnAction(e -> showNetworkMonitor());
        Menu toolsMenu = new Menu("Tools", null, llmSettingsItem, networkMonitorItem);

        MenuItem aboutItem = new MenuItem("About");
        aboutItem.setOnAction(e -> showAboutDialog());
        MenuItem userManualItem = new MenuItem("User Manual");
        userManualItem.setAccelerator(new KeyCodeCombination(KeyCode.F1));
        userManualItem.setOnAction(e -> userManualWindow.show(primaryStage));
        Menu helpMenu = new Menu("Help", null, aboutItem, userManualItem);

        return new MenuBar(fileMenu, captureMenu, viewMenu, toolsMenu, helpMenu);
    }

    private ToolBar buildToolBar() {
        newCaptureButton = new Button("New Capture");
        newCaptureButton.getStyleClass().add("button-primary");
        newCaptureButton.setTooltip(new Tooltip("Start a new capture (Ctrl+N)"));
        newCaptureButton.setOnAction(e -> displayCaptureConfigurationDialog());

        openLogButton = new Button("Open Log…");
        openLogButton.setTooltip(new Tooltip("Open a saved log file (Ctrl+O)"));
        openLogButton.setOnAction(e -> openLogChooser());

        reloadButton = new Button("Reload");
        reloadButton.setTooltip(new Tooltip("Reload the current log file (F5)"));
        reloadButton.setOnAction(e -> reload());

        viewLogButton = new Button("View Log File");
        viewLogButton.setTooltip(new Tooltip("Open the raw log file in your system editor"));
        viewLogButton.setOnAction(e -> {
            if (currentLogPath != null) {
                openLogFileInEditor(currentLogPath);
            }
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        filterField = new TextField();
        filterField.setPromptText("Filter: IP, protocol, text…");
        filterField.setTooltip(new Tooltip("Filter the packet list (Ctrl+F)"));
        filterField.setPrefWidth(260);
        filterField.textProperty().addListener((obs, old, text) -> applyFilter(text));
        filterField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ESCAPE) {
                filterField.clear();
            }
        });

        Button clearFilterButton = new Button("✕");
        clearFilterButton.setTooltip(new Tooltip("Clear the filter"));
        clearFilterButton.setOnAction(e -> filterField.clear());

        return new ToolBar(newCaptureButton, openLogButton, reloadButton, viewLogButton, spacer,
                filterField, clearFilterButton);
    }

    private void applyFilter(String text) {
        filteredRecords.setPredicate(r -> ViewFormat.matches(r, text));
        packetRecordTableView.setPlaceholder(new Label(masterRecords.isEmpty()
                ? "No packets loaded — use New Capture (Ctrl+N) or Open Log (Ctrl+O)"
                : "No packets match the filter"));
        updateFileStatus();
    }

    private HBox buildStatusBar() {
        fileStatusLabel = new Label(ViewFormat.statusLine("(no file)", 0, 0, null, null));
        messageLabel = new Label();
        messageLabel.setOnMouseClicked(e -> {
            if (!pendingHint.isEmpty()) {
                Alert hint = new Alert(Alert.AlertType.INFORMATION);
                hint.initOwner(primaryStage);
                hint.setTitle("Hint");
                hint.setHeaderText(null);
                hint.setContentText(pendingHint);
                hint.showAndWait();
            }
        });
        busyIndicator = new ProgressIndicator();
        busyIndicator.setMaxSize(16, 16);
        busyIndicator.setVisible(false);
        busyLabel = new Label();

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        syntheticBadge = new Label("SYNTHETIC");
        syntheticBadge.getStyleClass().addAll("badge", "badge-warn");
        syntheticBadge.setTooltip(new Tooltip("A generated demo scenario is loaded, not a real capture"));
        syntheticBadge.setVisible(false);
        syntheticBadge.setManaged(false);

        HBox bar = new HBox(10, syntheticBadge, fileStatusLabel, messageLabel, spacer, busyIndicator, busyLabel);
        bar.getStyleClass().add("status-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        return bar;
    }

    // ---------------------------------------------------------------- packets table

    private TableView<PacketRecord> createPacketTableView() {
        TableView<PacketRecord> table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        TableColumn<PacketRecord, String> frameNumberColumn = new TableColumn<>("No.");
        frameNumberColumn.setCellValueFactory(data -> new SimpleStringProperty(String.valueOf(data.getValue().frameNo())));
        frameNumberColumn.setComparator(ViewFormat.numericComparator());
        rightAlign(frameNumberColumn);
        frameNumberColumn.setPrefWidth(50);

        TableColumn<PacketRecord, String> timestampColumn = new TableColumn<>("Time");
        timestampColumn.setCellValueFactory(data -> new SimpleStringProperty(currentTimeDisplay(data.getValue())));
        timestampColumn.setPrefWidth(200);

        TableColumn<PacketRecord, String> sourceIpColumn = new TableColumn<>("Source");
        sourceIpColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().srcIp()));
        sourceIpColumn.setPrefWidth(120);

        TableColumn<PacketRecord, String> destinationIpColumn = new TableColumn<>("Destination");
        destinationIpColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().dstIp()));
        destinationIpColumn.setPrefWidth(120);

        TableColumn<PacketRecord, String> srcPortColumn = new TableColumn<>("Src Port");
        srcPortColumn.setCellValueFactory(data -> new SimpleStringProperty(portText(data.getValue().srcPort())));
        srcPortColumn.setComparator(ViewFormat.numericComparator());
        rightAlign(srcPortColumn);
        srcPortColumn.setPrefWidth(70);

        TableColumn<PacketRecord, String> dstPortColumn = new TableColumn<>("Dst Port");
        dstPortColumn.setCellValueFactory(data -> new SimpleStringProperty(portText(data.getValue().dstPort())));
        dstPortColumn.setComparator(ViewFormat.numericComparator());
        rightAlign(dstPortColumn);
        dstPortColumn.setPrefWidth(70);

        TableColumn<PacketRecord, String> protocolColumn = new TableColumn<>("Protocol");
        protocolColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().protocol()));
        protocolColumn.setPrefWidth(80);

        TableColumn<PacketRecord, String> lengthColumn = new TableColumn<>("Length");
        lengthColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().length()));
        lengthColumn.setComparator(ViewFormat.numericComparator());
        rightAlign(lengthColumn);
        lengthColumn.setPrefWidth(60);

        TableColumn<PacketRecord, String> informationColumn = new TableColumn<>("Info");
        informationColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().info()));
        informationColumn.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                setTooltip(empty || item == null || item.isEmpty() ? null : new Tooltip(item));
            }
        });
        informationColumn.setPrefWidth(250);

        TableColumn<PacketRecord, String> nodalDelayColumn = new TableColumn<>("Nodal Delay");
        nodalDelayColumn.setCellValueFactory(data -> new SimpleStringProperty(data.getValue().totalDelay()));
        nodalDelayColumn.setComparator(ViewFormat.numericComparator());
        rightAlign(nodalDelayColumn);
        nodalDelayColumn.setPrefWidth(100);

        table.getColumns().addAll(List.of(frameNumberColumn, timestampColumn, sourceIpColumn, destinationIpColumn,
                srcPortColumn, dstPortColumn, protocolColumn, lengthColumn, informationColumn, nodalDelayColumn));

        table.setRowFactory(tv -> new TableRow<>() {
            @Override
            protected void updateItem(PacketRecord item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().removeIf(c -> c.startsWith("proto-") || c.equals("row-flash"));
                if (!empty && item != null) {
                    getStyleClass().add(ViewFormat.protocolStyleClass(item.protocol()));
                    if (item == flashedRecord) {
                        getStyleClass().add("row-flash");
                    }
                }
            }
        });

        table.getSelectionModel().selectedItemProperty().addListener((obs, oldValue, newValue) -> {
            packetDetailsTextArea.setText(newValue == null ? "" : newValue.rawContent());
            updateStructuredDetails(newValue);
        });

        return table;
    }

    private static String portText(Integer port) {
        return port == null ? "" : String.valueOf(port);
    }

    // ---------------------------------------------------------------- packet details (tree + delay strip)

    private VBox buildPacketDetailsSection() {
        packetDetailsTree = new TreeView<>();
        packetDetailsTree.setShowRoot(false);
        VBox.setVgrow(packetDetailsTree, Priority.ALWAYS);

        packetVisuals = new PacketVisuals(this::animationsOn, this::revealLayerInTree);

        VBox structuredDetailsBox = new VBox(5, packetVisuals.encapsulationNode(), packetDetailsTree,
                packetVisuals.journeyNode());
        VBox.setVgrow(packetDetailsTree, Priority.ALWAYS);

        CheckBox rawToggleCheckBox = new CheckBox("Raw");
        structuredDetailsBox.visibleProperty().bind(rawToggleCheckBox.selectedProperty().not());
        structuredDetailsBox.managedProperty().bind(structuredDetailsBox.visibleProperty());
        packetDetailsTextArea.visibleProperty().bind(rawToggleCheckBox.selectedProperty());
        packetDetailsTextArea.managedProperty().bind(packetDetailsTextArea.visibleProperty());

        StackPane detailsStack = new StackPane(structuredDetailsBox, packetDetailsTextArea);
        VBox.setVgrow(detailsStack, Priority.ALWAYS);

        HBox detailsHeader = new HBox(10, new Label("Packet Details:"), rawToggleCheckBox);
        detailsHeader.setAlignment(Pos.CENTER_LEFT);

        VBox section = new VBox(5, detailsHeader, detailsStack);
        section.setPadding(new Insets(10));
        return section;
    }

    private void updateStructuredDetails(PacketRecord record) {
        TreeItem<String> root = new TreeItem<>("");
        if (record != null) {
            for (PacketDetailPresenter.Layer layer : PacketDetailPresenter.layers(record.rawContent())) {
                TreeItem<String> layerItem = new TreeItem<>(layer.name());
                for (Map.Entry<String, String> field : layer.fields()) {
                    layerItem.getChildren().add(new TreeItem<>(field.getKey() + ": " + field.getValue()));
                }
                layerItem.setExpanded("FRAME".equals(layer.name()) || "APP".equals(layer.name()));
                root.getChildren().add(layerItem);
            }
        }
        packetDetailsTree.setRoot(root);
        packetVisuals.show(record);
    }

    /** T13f: a click on an encapsulation box selects and expands that layer in the tree. */
    private void revealLayerInTree(String layerName) {
        TreeItem<String> root = packetDetailsTree.getRoot();
        if (root == null) {
            return;
        }
        for (TreeItem<String> item : root.getChildren()) {
            if (layerName.equals(item.getValue())) {
                item.setExpanded(true);
                packetDetailsTree.getSelectionModel().select(item);
                int row = packetDetailsTree.getRow(item);
                if (row >= 0) {
                    packetDetailsTree.scrollTo(row);
                }
                packetDetailsTree.requestFocus();
                return;
            }
        }
    }

    private static <S> void rightAlign(TableColumn<S, String> col) {
        col.setCellFactory(c -> new TableCell<>() {
            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item);
                setAlignment(Pos.CENTER_RIGHT);
            }
        });
    }

    private String currentTimeDisplay(PacketRecord r) {
        return useAbsoluteTime ? r.timestamp() : ViewFormat.relativeTime(r.timestamp(), firstTimestamp);
    }

    // ---------------------------------------------------------------- delay / security tabs

    private javafx.scene.Node createDelayAnalysisView() {
        delaySummaryTextArea = new TextArea();
        delaySummaryTextArea.setEditable(false);
        delaySummaryTextArea.setWrapText(false);
        delaySummaryTextArea.getStyleClass().add("mono");

        delayDetailTextArea = new TextArea();
        delayDetailTextArea.setEditable(false);
        delayDetailTextArea.setWrapText(false);
        delayDetailTextArea.getStyleClass().add("mono");

        SplitPane split = new SplitPane();
        split.setOrientation(Orientation.VERTICAL);
        Label summaryTitle = new Label("Per-Frame Delay Summary (bottleneck breakdown):");
        summaryTitle.getStyleClass().add("section-title");
        Label detailTitle = new Label("All Delay Fields (every layer):");
        detailTitle.getStyleClass().add("section-title");
        split.getItems().addAll(new VBox(5, summaryTitle, delaySummaryTextArea), new VBox(5, detailTitle, delayDetailTextArea));
        split.setDividerPositions(0.5);

        VBox container = new VBox(5, split);
        container.setPadding(new Insets(10));
        VBox.setVgrow(split, Priority.ALWAYS);
        return container;
    }

    private javafx.scene.Node createSecurityView() {
        minDistinctPortsField = new TextField("50");
        minDistinctHostsField = new TextField("20");
        windowMinutesField = new TextField("10");
        watchlistPortsField = new TextField("23,445,3389,4444,6667");

        GridPane configGrid = new GridPane();
        configGrid.setHgap(10);
        configGrid.setVgap(8);
        configGrid.setPadding(new Insets(10));
        configGrid.addRow(0, new Label("Min distinct ports (vertical scan):"), minDistinctPortsField);
        configGrid.addRow(1, new Label("Min distinct hosts (horizontal scan):"), minDistinctHostsField);
        configGrid.addRow(2, new Label("Window (minutes):"), windowMinutesField);
        configGrid.addRow(3, new Label("Suspicious-port watchlist (comma-separated):"), watchlistPortsField);

        securityErrorLabel = new Label();
        securityErrorLabel.getStyleClass().add("inline-error");
        securityErrorLabel.setVisible(false);

        Button scanButton = new Button("Run Security Scan");
        scanButton.setOnAction(e -> runSecurityScan());

        securityAlertTableView = new TableView<>();
        securityAlertTableView.setPlaceholder(new Label("No alerts yet — run a scan"));

        TableColumn<SecurityAlert, String> idCol = new TableColumn<>("Alert ID");
        idCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().alertId()));
        idCol.setPrefWidth(70);

        TableColumn<SecurityAlert, String> typeCol = new TableColumn<>("Type");
        typeCol.setCellValueFactory(d -> new SimpleStringProperty(ViewFormat.humanize(d.getValue().type())));
        typeCol.setPrefWidth(130);

        TableColumn<SecurityAlert, String> srcCol = new TableColumn<>("Source IP");
        srcCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().sourceIp()));
        srcCol.setPrefWidth(120);

        TableColumn<SecurityAlert, String> targetCol = new TableColumn<>("Target IP");
        targetCol.setCellValueFactory(d -> new SimpleStringProperty(
                d.getValue().targetIp() == null ? "(many)" : d.getValue().targetIp()));
        targetCol.setPrefWidth(120);

        TableColumn<SecurityAlert, String> factCol = new TableColumn<>("Observed Fact");
        factCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().observedFact()));
        factCol.setPrefWidth(280);

        TableColumn<SecurityAlert, String> explanationCol = new TableColumn<>("Explanation");
        explanationCol.setCellValueFactory(d -> new SimpleStringProperty(d.getValue().explanation()));
        explanationCol.setPrefWidth(220);

        TableColumn<SecurityAlert, String> confidenceCol = new TableColumn<>("Confidence");
        confidenceCol.setCellValueFactory(d -> new SimpleStringProperty(ViewFormat.percent(d.getValue().confidence())));
        confidenceCol.setComparator(ViewFormat.numericComparator());
        rightAlign(confidenceCol);
        confidenceCol.setPrefWidth(80);

        securityAlertTableView.getColumns().addAll(List.of(
                idCol, typeCol, srcCol, targetCol, factCol, explanationCol, confidenceCol));
        securityAlertTableView.setRowFactory(tv -> {
            TableRow<SecurityAlert> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    SecurityAlert alert = row.getItem();
                    if (!alert.evidenceFrameNos().isEmpty()) {
                        selectFrame(alert.evidenceFrameNos().get(0));
                    }
                }
            });
            return row;
        });

        securityCountLabel = new Label("0 alerts");

        Button exportAlertsButton = new Button("Export alerts (CSV)…");
        exportAlertsButton.setOnAction(e -> exportAlertsCsv());

        replayAlertButton = new Button("Replay ▶");
        replayAlertButton.setTooltip(new Tooltip("Replay the selected alert's packets as an animation"));
        replayAlertButton.setDisable(true);
        replayAlertButton.setOnAction(e -> replaySelectedAlert());
        securityAlertTableView.getSelectionModel().selectedItemProperty().addListener(
                (obs, old, alert) -> replayAlertButton.setDisable(alert == null));

        HBox resultHeader = new HBox(10, securityCountLabel, exportAlertsButton, replayAlertButton);
        resultHeader.setAlignment(Pos.CENTER_LEFT);

        VBox container = new VBox(10, configGrid, securityErrorLabel, scanButton,
                new Label("Alerts (from the currently loaded log):"), resultHeader, securityAlertTableView);
        container.setPadding(new Insets(10));
        VBox.setVgrow(securityAlertTableView, Priority.ALWAYS);
        return container;
    }

    private void runSecurityScan() {
        SecurityScanPresenter.ScanResult result = securityScanPresenter.scan(
                minDistinctPortsField.getText(), minDistinctHostsField.getText(),
                windowMinutesField.getText(), watchlistPortsField.getText(), currentEvidenceRows);

        hasScanned = true;
        if (result.error() != null) {
            securityErrorLabel.setText(result.error());
            securityErrorLabel.setVisible(true);
            securityAlertTableView.getItems().clear();
            securityCountLabel.setText("0 alerts");
            return;
        }
        securityErrorLabel.setVisible(false);
        securityAlertTableView.setPlaceholder(new Label("No alerts for these thresholds"));
        securityAlertTableView.setItems(FXCollections.observableArrayList(result.alerts()));
        securityCountLabel.setText(result.alerts().size() + " alerts");
    }

    private void exportAlertsCsv() {
        List<String> header = List.of("Alert ID", "Type", "Source IP", "Target IP", "Observed Fact", "Explanation", "Confidence");
        List<List<String>> rows = new ArrayList<>();
        for (SecurityAlert a : securityAlertTableView.getItems()) {
            rows.add(List.of(a.alertId(), ViewFormat.humanize(a.type()), a.sourceIp(),
                    a.targetIp() == null ? "(many)" : a.targetIp(), a.observedFact(), a.explanation(),
                    ViewFormat.percent(a.confidence())));
        }
        saveCsv("alerts.csv", ViewFormat.toCsv(header, rows), rows.size());
    }

    private void exportPacketsCsv() {
        List<String> header = List.of("No.", "Time", "Source", "Destination", "Src Port", "Dst Port",
                "Protocol", "Length", "Info", "Nodal Delay");
        List<List<String>> rows = new ArrayList<>();
        for (PacketRecord r : sortedRecords) {
            rows.add(List.of(String.valueOf(r.frameNo()), currentTimeDisplay(r), r.srcIp(), r.dstIp(),
                    portText(r.srcPort()), portText(r.dstPort()), r.protocol(), r.length(), r.info(), r.totalDelay()));
        }
        saveCsv("packets.csv", ViewFormat.toCsv(header, rows), rows.size());
    }

    private void saveCsv(String initialName, String csv, int rowCount) {
        FileChooser fc = new FileChooser();
        fc.setTitle("Export CSV");
        fc.setInitialFileName(initialName);
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
        File file = fc.showSaveDialog(primaryStage);
        if (file == null) {
            return;
        }
        try {
            Files.writeString(file.toPath(), csv);
            showStatus(new UserMessages.UserMessage(UserMessages.Level.SUCCESS, "Export complete",
                    "Exported " + rowCount + " rows to " + file.getName() + ".", "", ""));
        } catch (IOException e) {
            showErrorDialog(UserMessages.fromException(UserMessages.Operation.EXPORT, e));
        }
    }

    // ---------------------------------------------------------------- load / reload / recent

    private void openLogChooser() {
        FileChooser fc = new FileChooser();
        fc.setTitle("Open Log");
        fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Text log", "*.txt"));
        File file = fc.showOpenDialog(primaryStage);
        if (file != null) {
            loadLogFileAsync(file.getAbsolutePath(), false);
        }
    }

    private void reload() {
        if (currentLogPath != null) {
            loadLogFileAsync(currentLogPath, false);
        }
    }

    private void loadLogFileAsync(String path, boolean isStartup) {
        if (isStartup && !Files.exists(Path.of(path))) {
            showStatus(new UserMessages.UserMessage(UserMessages.Level.INFO, "No log loaded yet",
                    "Start a capture or open a log file to begin.", "", ""));
            return;
        }

        setBusy(true, "Loading " + new File(path).getName());
        packetRecordTableView.setPlaceholder(new ProgressIndicator());
        long myGeneration = ++loadGeneration;

        Task<LoadedLog> task = new Task<>() {
            @Override
            protected LoadedLog call() {
                LogPresenter.LogData data = logPresenter.loadLog(path);
                EvidenceSession.Opened opened = data.hasError() ? null
                        : EvidenceSession.tryOpen(new File(path).getName(), data.evidenceRows);
                return new LoadedLog(data, opened);
            }
        };
        task.setOnSucceeded(e -> {
            setBusy(false, null);
            if (myGeneration != loadGeneration) {
                closeStale(task.getValue().opened());
                return;
            }
            applyLogData(task.getValue().data(), task.getValue().opened(), path);
        });
        task.setOnFailed(e -> {
            setBusy(false, null);
            if (myGeneration != loadGeneration) {
                return;   // a newer load owns the tabs
            }
            clearAllTabs();
            showErrorDialog(UserMessages.fromException(UserMessages.Operation.LOAD_LOG, task.getException()));
        });

        Thread loadThread = new Thread(task, "log-load-thread");
        loadThread.setDaemon(true);
        loadThread.start();
    }

    /** Closes the evidence store of a load that finished after a newer one started; it is never installed. */
    private static void closeStale(EvidenceSession.Opened opened) {
        if (opened != null && opened.session() != null) {
            opened.session().close();
        }
    }

    /** A parsed log plus its evidence session, both built off the FX thread; {@code opened} is null on a load error. */
    private record LoadedLog(LogPresenter.LogData data, EvidenceSession.Opened opened) {
    }

    private void applyLogData(LogPresenter.LogData data, EvidenceSession.Opened opened, String path) {
        String fileName = new File(path).getName();
        if (data.hasError()) {
            clearAllTabs();
            UserMessages.UserMessage msg = UserMessages.fromException(UserMessages.Operation.LOAD_LOG, data.error);
            showStatus(msg);
            showErrorDialog(msg);
            return;
        }

        setDemoScenario(null);
        currentLogPath = path;
        currentFileName = fileName;
        masterRecords.setAll(data.records);
        firstTimestamp = masterRecords.isEmpty() ? null : masterRecords.get(0).timestamp();
        if (!masterRecords.isEmpty()) {
            packetRecordTableView.getSelectionModel().selectFirst();
        }
        delaySummaryTextArea.setText(String.join("\n", data.summaryLines));
        delayDetailTextArea.setText(String.join("\n", data.delayLines));
        currentEvidenceRows = data.evidenceRows;
        securityAlertTableView.getItems().clear();
        hasScanned = false;
        securityErrorLabel.setVisible(false);
        securityCountLabel.setText("0 alerts");
        securityAlertTableView.setPlaceholder(new Label("No alerts yet — run a scan"));
        installEvidenceSession(opened);

        primaryStage.setTitle("NetPackSys — " + fileName);
        addRecentFile(path);
        applyFilter(filterField.getText());
        updateFileStatus();
        showStatus(UserMessages.loadResult(fileName, data.records.size(), data.skippedBlocks, data.loadMillis));
    }

    private void clearAllTabs() {
        masterRecords.clear();
        packetDetailsTextArea.clear();
        updateStructuredDetails(null);
        delaySummaryTextArea.clear();
        delayDetailTextArea.clear();
        securityAlertTableView.getItems().clear();
        securityErrorLabel.setVisible(false);
        hasScanned = false;
        currentEvidenceRows = List.of();
        setDemoScenario(null);
        updateFileStatus();
        closeEvidenceSession();
    }

    // ---------------------------------------------------------------- demo scenarios (T13d)

    private record DemoData(List<PacketEvidence> rows, List<PacketRecord> records, EvidenceSession.Opened opened) {
    }

    private void loadDemoScenarioAsync(String name) {
        setBusy(true, "Loading demo " + name);
        packetRecordTableView.setPlaceholder(new ProgressIndicator());
        long myGeneration = ++loadGeneration;

        Task<DemoData> task = new Task<>() {
            @Override
            protected DemoData call() {
                List<PacketEvidence> rows = ScenarioAdapter.rows(name, ScenarioAdapter.SEED);
                List<PacketRecord> records = rows.stream()
                        .sorted(java.util.Comparator.comparing(PacketEvidence::ts)
                                .thenComparingLong(PacketEvidence::frameNo))
                        .map(ScenarioAdapter::toRecord)
                        .toList();
                return new DemoData(rows, records, EvidenceSession.tryOpen(ScenarioAdapter.captureId(name), rows));
            }
        };
        task.setOnSucceeded(e -> {
            setBusy(false, null);
            if (myGeneration != loadGeneration) {
                closeStale(task.getValue().opened());
                return;
            }
            applyDemoData(name, task.getValue());
        });
        task.setOnFailed(e -> {
            setBusy(false, null);
            if (myGeneration != loadGeneration) {
                return;   // a newer load owns the tabs
            }
            clearAllTabs();
            showErrorDialog(UserMessages.fromException(UserMessages.Operation.LOAD_LOG, task.getException()));
        });

        Thread loadThread = new Thread(task, "demo-load-thread");
        loadThread.setDaemon(true);
        loadThread.start();
    }

    private void applyDemoData(String name, DemoData data) {
        setDemoScenario(name);
        currentLogPath = null;
        currentFileName = "Demo: " + name;
        masterRecords.setAll(data.records());
        firstTimestamp = masterRecords.isEmpty() ? null : masterRecords.get(0).timestamp();
        if (!masterRecords.isEmpty()) {
            packetRecordTableView.getSelectionModel().selectFirst();
        }
        delaySummaryTextArea.setText("Demo scenario " + name + " (synthetic data): per-packet totals only, "
                + "no per-layer delay breakdown.");
        delayDetailTextArea.clear();
        currentEvidenceRows = data.rows();
        securityAlertTableView.getItems().clear();
        hasScanned = false;
        securityErrorLabel.setVisible(false);
        securityCountLabel.setText("0 alerts");
        securityAlertTableView.setPlaceholder(new Label("No alerts yet — run a scan"));
        installEvidenceSession(data.opened());

        primaryStage.setTitle("NetPackSys — Demo: " + name + " (synthetic data)");
        applyFilter(filterField.getText());
        updateFileStatus();
        showStatus(UserMessages.demoLoaded(name, data.records().size()));
    }

    /** Marks a demo scenario as loaded (or, with null, a real log) and updates the badge and log-file controls. */
    private void setDemoScenario(String name) {
        demoScenario = name;
        boolean demo = name != null;
        if (syntheticBadge != null) {
            syntheticBadge.setVisible(demo);
            syntheticBadge.setManaged(demo);
        }
        String why = demo ? "Not available for a demo scenario" : null;
        reloadButton.setDisable(demo || busyJobs > 0);
        reloadMenuItem.setDisable(demo || busyJobs > 0);
        viewLogButton.setDisable(demo);
        viewLogMenuItem.setDisable(demo);
        reloadButton.setTooltip(new Tooltip(why != null ? why : "Reload the current log file (F5)"));
        viewLogButton.setTooltip(new Tooltip(why != null ? why : "Open the raw log file in your system editor"));
        if (replayDemoMenuItem != null) {
            replayDemoMenuItem.setDisable(!demo);
        }
        // Any change of data (a new log, a demo, or a failed load) closes a replay of the old data.
        closeReplay();
    }

    // ---------------------------------------------------------------- evidence replay (T13g)

    private void replaySelectedAlert() {
        SecurityAlert alert = securityAlertTableView.getSelectionModel().getSelectedItem();
        if (alert == null) {
            return;
        }
        String title = ViewFormat.humanize(alert.type()) + " from " + alert.sourceIp();
        // An alert with no evidence frames would replay every row (null/empty = all), so guard against it.
        if (alert.evidenceFrameNos() == null || alert.evidenceFrameNos().isEmpty()) {
            showStatus(new UserMessages.UserMessage(UserMessages.Level.INFO, "Nothing to replay",
                    "This alert lists no packets to replay.", "", ""));
            return;
        }
        openReplay(title, ReplayModel.build(alert.evidenceFrameNos(), currentEvidenceRows, ReplayPane.MAX_EVENTS));
    }

    private void replayDemoScenario() {
        if (demoScenario == null) {
            return;
        }
        openReplay("Demo: " + demoScenario + " (synthetic data)",
                ReplayModel.build(null, currentEvidenceRows, ReplayPane.MAX_EVENTS));
    }

    private void openReplay(String title, ReplayModel.Replay replay) {
        closeReplay();
        Map<Long, String> protocolByFrame = new java.util.HashMap<>();
        for (PacketRecord r : masterRecords) {
            protocolByFrame.put(r.frameNo(), r.protocol());
        }
        replayStage = ReplayPane.open(primaryStage, title, replay, protocolByFrame::get, this::animationsOn,
                this::selectFrame);
    }

    private void closeReplay() {
        if (replayStage != null) {
            replayStage.close();
            replayStage = null;
        }
    }

    // ---------------------------------------------------------------- Ask (T13) / Statistics (T13c)

    /**
     * Swaps in a session opened by a background load. The old one is closed here, but a running Ask or Statistics
     * query keeps it alive (see {@link EvidenceSession#acquire()}) until that query ends.
     */
    private void installEvidenceSession(EvidenceSession.Opened opened) {
        closeEvidenceSession();
        if (opened.session() != null) {
            evidenceSession = opened.session();
            statsPresenter = new StatsPresenter(evidenceSession);
            rebuildAskService();
        } else {
            SQLException e = opened.error();
            LOGGER.log(Level.WARNING, "Could not open the evidence session for Ask", e);
            evidenceSession = null;
            statsPresenter = null;
            askService = null;
            UserMessages.UserMessage msg = UserMessages.fromException(UserMessages.Operation.STATS, e);
            evidenceSessionError = msg.what() + " " + msg.hint();
            showStatus(msg);
        }
        if (askPane != null) {
            askPane.onLogChanged();
        }
        if (statsPane != null) {
            statsPane.onLogChanged();
        }
    }

    private void closeEvidenceSession() {
        if (evidenceSession != null) {
            evidenceSession.close();
            evidenceSession = null;
        }
        statsPresenter = null;
        askService = null;
        evidenceSessionError = null;
        if (askPane != null) {
            askPane.onLogChanged();
        }
        if (statsPane != null) {
            statsPane.onLogChanged();
        }
    }

    /** T13i: saved LLM settings take effect on the next Ask; one already running keeps the client it started with. */
    private void onLlmSettingsSaved() {
        askLlm = null;
        askLlmConfigError = null;
        if (evidenceSession != null) {
            rebuildAskService();
        }
        if (askPane != null) {
            askPane.onLlmSettingsChanged();
        }
    }

    private void rebuildAskService() {
        if (askLlm == null) {
            try {
                LlmClient real = LlmClientFactory.fromEnvironment();
                askLlm = new RecordingLlmClient(real);
                askLlmConfigError = null;
            } catch (RuntimeException e) {
                askLlmConfigError = UserMessages.askConfigError(e);
                askService = null;   // never keep a service built on the previous client
                return;
            }
        }
        SqliteEvidenceStore store = evidenceSession.store();
        NlQueryService nlQueryService = new NlQueryService(askLlm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store);
        askService = new GroundedAnswerService(nlQueryService, new PromptBuilder(), new ClaimVerifier(), askLlm);
    }

    /** What the Ask tab needs from the viewer; kept here so AskPane stays free of JavaFX-unrelated wiring. */
    private final class AskHost implements AskPane.Host {
        @Override
        public boolean hasLogLoaded() {
            return evidenceSession != null;
        }

        @Override
        public String noLogReason() {
            return evidenceSessionError != null ? evidenceSessionError : "Load a log first";
        }

        @Override
        public String llmConfigError() {
            return askService == null ? (askLlmConfigError != null ? askLlmConfigError
                    : "LLM not configured — check Tools → LLM Settings") : null;
        }

        @Override
        public String llmHost() {
            try {
                URI uri = URI.create(LlmConfig.load().url());
                return uri.getHost() != null ? uri.getHost() : uri.toString();
            } catch (RuntimeException e) {
                return "the configured LLM provider";
            }
        }

        @Override
        public AskPresenter presenterFor(Role role) {
            return new AskPresenter(askService, askLlm, role, evidenceSession.captureId(), evidenceSession);
        }

        @Override
        public void selectFrame(long frameNo) {
            PacketLogViewer.this.selectFrame(frameNo);
        }

        @Override
        public void showStatus(UserMessages.UserMessage msg) {
            PacketLogViewer.this.showStatus(msg);
        }

        @Override
        public boolean animationsOn() {
            return PacketLogViewer.this.animationsOn();
        }
    }

    /** What the Statistics tab needs from the viewer; kept here so StatsPane stays free of JavaFX-unrelated wiring. */
    private final class StatsHost implements StatsPane.Host {
        @Override
        public boolean hasLogLoaded() {
            return evidenceSession != null && statsPresenter != null;
        }

        @Override
        public String noLogReason() {
            return evidenceSessionError != null ? evidenceSessionError : "Load a log first.";
        }

        @Override
        public StatsPresenter.StatsTable loadStats(QueryIntent intent) {
            if (statsPresenter == null) {
                return new StatsPresenter.StatsTable("", List.of(), List.of(), List.of(), noLogReason());
            }
            return statsPresenter.run(intent);
        }

        @Override
        public void filterPackets(String key) {
            mainTabPane.getSelectionModel().select(packetsTab);
            filterField.setText(key);
            if (filteredRecords.isEmpty()) {
                PacketLogViewer.this.showStatus(new UserMessages.UserMessage(UserMessages.Level.INFO,
                        "No matches", "No packets match " + key + ".", "", ""));
            }
        }

        @Override
        public void selectFrame(long frameNo) {
            PacketLogViewer.this.selectFrame(frameNo);
        }

        @Override
        public void setBusy(boolean busy) {
            PacketLogViewer.this.setBusy(busy, busy ? "Loading statistics" : null);
        }

        @Override
        public boolean animationsOn() {
            return PacketLogViewer.this.animationsOn();
        }
    }

    private void updateFileStatus() {
        String firstTs = masterRecords.isEmpty() ? null : currentTimeDisplay(masterRecords.get(0));
        String lastTs = masterRecords.isEmpty() ? null : currentTimeDisplay(masterRecords.get(masterRecords.size() - 1));
        fileStatusLabel.setText(ViewFormat.statusLine(currentFileName == null ? "(no file)" : currentFileName,
                filteredRecords.size(), masterRecords.size(), firstTs, lastTs));
    }

    private List<String> loadRecentFiles() {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < RECENT_FILES_LIMIT; i++) {
            String v = prefs.get("recent" + i, null);
            if (v != null) {
                list.add(v);
            }
        }
        return list;
    }

    private void saveRecentFiles(List<String> list) {
        for (int i = 0; i < RECENT_FILES_LIMIT; i++) {
            if (i < list.size()) {
                prefs.put("recent" + i, list.get(i));
            } else {
                prefs.remove("recent" + i);
            }
        }
    }

    private void addRecentFile(String path) {
        List<String> list = new ArrayList<>(loadRecentFiles());
        list.remove(path);
        list.add(0, path);
        while (list.size() > RECENT_FILES_LIMIT) {
            list.remove(list.size() - 1);
        }
        saveRecentFiles(list);
        rebuildRecentMenu();
    }

    private void rebuildRecentMenu() {
        recentMenu.getItems().clear();
        List<String> files = loadRecentFiles();
        if (files.isEmpty()) {
            MenuItem none = new MenuItem("(none)");
            none.setDisable(true);
            recentMenu.getItems().add(none);
            return;
        }
        for (String path : files) {
            MenuItem item = new MenuItem(path);
            item.setOnAction(e -> openRecent(path));
            recentMenu.getItems().add(item);
        }
    }

    private void openRecent(String path) {
        if (!Files.exists(Path.of(path))) {
            List<String> files = new ArrayList<>(loadRecentFiles());
            files.remove(path);
            saveRecentFiles(files);
            rebuildRecentMenu();
            showStatus(UserMessages.fromException(UserMessages.Operation.LOAD_LOG,
                    new java.nio.file.NoSuchFileException(path)));
            return;
        }
        loadLogFileAsync(path, false);
    }

    // ---------------------------------------------------------------- capture

    private void displayCaptureConfigurationDialog() {
        List<PcapNetworkInterface> availableDevices;
        boolean npcapUnavailable;
        try {
            availableDevices = Pcaps.findAllDevs();
            npcapUnavailable = availableDevices == null || availableDevices.isEmpty();
        } catch (PcapNativeException e) {
            availableDevices = List.of();
            npcapUnavailable = true;
        } catch (Throwable t) {
            // Without Npcap installed, pcap4j/JNA can fail to load the native library itself
            // (UnsatisfiedLinkError/NoClassDefFoundError), not the PcapNativeException it normally
            // throws for a libpcap-level error. Either way the dialog must still open with only
            // Simulation Mode (F8), so this intentionally catches Throwable rather than letting it
            // reach the global handler and pre-empt the dialog.
            LOGGER.log(Level.WARNING, "Could not list capture interfaces", t);
            availableDevices = List.of();
            npcapUnavailable = true;
        }

        Dialog<CaptureRequest> captureDialog = new Dialog<>();
        captureDialog.setTitle("New Packet Capture");
        captureDialog.setHeaderText("Packet Capture Configuration");
        // A Dialog has its own scene: without this the connected adapter's green (.iface-connected) never applies.
        captureDialog.getDialogPane().getStylesheets().add(getClass().getResource("/app.css").toExternalForm());

        ButtonType startButtonType = new ButtonType("Start", ButtonBar.ButtonData.OK_DONE);
        captureDialog.getDialogPane().getButtonTypes().addAll(startButtonType, ButtonType.CANCEL);

        GridPane dialogGridPane = new GridPane();
        dialogGridPane.setHgap(10);
        dialogGridPane.setVgap(10);
        dialogGridPane.setPadding(new Insets(20, 150, 10, 10));

        ComboBox<Object> networkInterfaceComboBox = new ComboBox<>();
        networkInterfaceComboBox.getItems().add("Simulation Mode");
        networkInterfaceComboBox.getItems().addAll(availableDevices);
        OptionalInt suggestedDevice = AdapterRanking.suggested(availableDevices.stream().map(AdapterInfo::of).toList());
        // Item 0 is "Simulation Mode", so device i sits at i + 1.
        networkInterfaceComboBox.getSelectionModel().select(suggestedDevice.orElse(-1) + 1);
        networkInterfaceComboBox.setCellFactory(param -> new ListCell<>() {
            @Override
            protected void updateItem(Object item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("iface-connected");
                if (empty || item == null) {
                    setText(null);
                } else if (item instanceof PcapNetworkInterface networkInterface) {
                    String description = networkInterface.getDescription() != null
                            ? networkInterface.getDescription() : networkInterface.getName();
                    String text = description + " [" + networkInterface.getName() + "]";
                    if (AdapterRanking.isConnected(AdapterInfo.of(networkInterface))) {
                        getStyleClass().add("iface-connected");
                        text += " — connected";
                    }
                    setText(text);
                } else {
                    setText(item.toString());
                }
            }
        });
        networkInterfaceComboBox.setButtonCell(networkInterfaceComboBox.getCellFactory().call(null));
        networkInterfaceComboBox.setPrefWidth(400);

        TextField durationTextField = new TextField("10");
        Label durationErrorLabel = new Label();
        durationErrorLabel.getStyleClass().add("inline-error");
        durationErrorLabel.setVisible(false);

        Map<String, CheckBox> protocolBoxes = new LinkedHashMap<>();
        for (String name : List.of("ALL", "TCP", "UDP", "HTTP", "DNS", "TLS")) {
            protocolBoxes.put(name, new CheckBox(name));
        }
        protocolBoxes.get("ALL").setSelected(true);
        boolean[] updatingBoxes = {false};
        protocolBoxes.get("ALL").selectedProperty().addListener((obs, was, isNow) -> {
            if (updatingBoxes[0] || !isNow) {
                return;
            }
            updatingBoxes[0] = true;
            protocolBoxes.forEach((name, box) -> {
                if (!name.equals("ALL")) {
                    box.setSelected(false);
                }
            });
            updatingBoxes[0] = false;
        });
        for (String name : List.of("TCP", "UDP", "HTTP", "DNS", "TLS")) {
            protocolBoxes.get(name).selectedProperty().addListener((obs, was, isNow) -> {
                if (updatingBoxes[0] || !isNow) {
                    return;
                }
                updatingBoxes[0] = true;
                protocolBoxes.get("ALL").setSelected(false);
                updatingBoxes[0] = false;
            });
        }
        HBox protocolBox = new HBox(10);
        protocolBox.getChildren().addAll(protocolBoxes.values());

        TextField outputFileTextField = new TextField("packet_analysis_log.txt");

        dialogGridPane.add(new Label("Interface:"), 0, 0);
        dialogGridPane.add(networkInterfaceComboBox, 1, 0);
        dialogGridPane.add(new Label("Duration (sec):"), 0, 1);
        dialogGridPane.add(durationTextField, 1, 1);
        dialogGridPane.add(durationErrorLabel, 1, 2);
        dialogGridPane.add(new Label("Protocols:"), 0, 3);
        dialogGridPane.add(protocolBox, 1, 3);
        dialogGridPane.add(new Label("Output File:"), 0, 4);
        dialogGridPane.add(outputFileTextField, 1, 4);

        // T21: test traffic and the opt-in port probe; the rules live in CaptureOptionsPresenter.
        CheckBox trafficCheckBox = new CheckBox(CaptureOptionsPresenter.TRAFFIC_LABEL);
        trafficCheckBox.setSelected(generateTrafficChoice);
        CheckBox probeCheckBox = new CheckBox(CaptureOptionsPresenter.PROBE_LABEL);
        TextField probeHostField = new TextField();
        probeHostField.setPromptText(CaptureOptionsPresenter.HOST_PROMPT);
        probeHostField.setPrefColumnCount(14);
        Label probeErrorLabel = new Label();
        probeErrorLabel.getStyleClass().add("inline-error");
        probeErrorLabel.setVisible(false);
        dialogGridPane.add(new Label("Test traffic:"), 0, 5);
        dialogGridPane.add(trafficCheckBox, 1, 5);
        dialogGridPane.add(new HBox(10, probeCheckBox, probeHostField), 1, 6);
        dialogGridPane.add(probeErrorLabel, 1, 7);

        if (npcapUnavailable) {
            Label hint = new Label("Live interfaces unavailable (Npcap missing or not Administrator).");
            hint.getStyleClass().add("hint-label");
            dialogGridPane.add(hint, 1, 8);
        } else {
            Label adminHint = new Label("Administrator privileges are required for live capture.");
            adminHint.getStyleClass().add("hint-label");
            dialogGridPane.add(adminHint, 1, 8);
        }

        captureDialog.getDialogPane().setContent(dialogGridPane);

        java.util.function.Supplier<CaptureOptionsPresenter> captureOptions = () -> {
            Object selected = networkInterfaceComboBox.getValue();
            boolean simulation = !(selected instanceof PcapNetworkInterface);
            return new CaptureOptionsPresenter(simulation, trafficCheckBox.isSelected(), probeCheckBox.isSelected(),
                    probeHostField.getText(), simulation ? null : adapterIpv4((PcapNetworkInterface) selected));
        };

        Button startButton = (Button) captureDialog.getDialogPane().lookupButton(startButtonType);
        Tooltip simulationTooltip = new Tooltip(CaptureOptionsPresenter.SIMULATION_TOOLTIP);
        Runnable validate = () -> {
            CaptureOptionsPresenter options = captureOptions.get();
            trafficCheckBox.setDisable(!options.trafficControlEnabled());
            trafficCheckBox.setTooltip(options.trafficControlEnabled() ? null : simulationTooltip);
            probeCheckBox.setDisable(!options.probeControlsEnabled());
            probeHostField.setDisable(!options.probeControlsEnabled());
            String hostError = options.hostError();
            probeErrorLabel.setText(hostError);
            probeErrorLabel.setVisible(!hostError.isEmpty());
            startButton.setDisable(!options.startEnabled(isValidDuration(durationTextField.getText())));
        };
        durationTextField.textProperty().addListener((obs, old, text) -> {
            boolean valid = isValidDuration(text);
            durationErrorLabel.setVisible(!valid);
            durationErrorLabel.setText(valid ? "" : "Duration must be a whole number ≥ 1 second.");
            validate.run();
        });
        networkInterfaceComboBox.valueProperty().addListener((obs, old, value) -> validate.run());
        trafficCheckBox.selectedProperty().addListener((obs, old, value) -> validate.run());
        probeCheckBox.selectedProperty().addListener((obs, old, value) -> validate.run());
        probeHostField.textProperty().addListener((obs, old, value) -> validate.run());
        validate.run();

        // Every probe is confirmed on Start; Cancel keeps the dialog open.
        startButton.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            CaptureOptionsPresenter options = captureOptions.get();
            if (!options.needsConfirmation()) {
                return;
            }
            ButtonType probeButtonType = new ButtonType("Probe", ButtonBar.ButtonData.OK_DONE);
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION, options.confirmationText(),
                    probeButtonType, ButtonType.CANCEL);
            confirm.initOwner(captureDialog.getDialogPane().getScene().getWindow());
            confirm.setTitle("Probe ports?");
            confirm.setHeaderText("Probe ports on " + options.probeHost() + "?");
            if (confirm.showAndWait().filter(probeButtonType::equals).isEmpty()) {
                event.consume();
            }
        });

        captureDialog.setResultConverter(dialogButton -> {
            if (dialogButton != startButtonType) {
                return null;
            }
            Object selectedItem = networkInterfaceComboBox.getValue();
            String interfaceName;
            String networkDescription;
            PcapNetworkInterface nif = null;
            if (selectedItem instanceof PcapNetworkInterface networkInterface) {
                nif = networkInterface;
                interfaceName = networkInterface.getName();
                networkDescription = networkInterface.getDescription() != null
                        ? networkInterface.getDescription() : networkInterface.getName();
            } else {
                interfaceName = "sim";
                networkDescription = "SIMULATED";
            }

            int captureDurationSeconds = Integer.parseInt(durationTextField.getText().trim());
            Set<String> checked = protocolBoxes.entrySet().stream()
                    .filter(entry -> entry.getValue().isSelected())
                    .map(Map.Entry::getKey)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Set<String> protocolSet = Config.parseProtocols(ViewFormat.protocolsCsv(checked));

            String outputFileText = outputFileTextField.getText().trim();
            if (outputFileText.isEmpty()) {
                outputFileText = "packet_analysis_log.txt";
            }

            CaptureOptionsPresenter options = captureOptions.get();
            if (options.trafficControlEnabled()) {
                generateTrafficChoice = trafficCheckBox.isSelected();
            }
            return new CaptureRequest(
                    new Config(interfaceName, networkDescription, captureDurationSeconds, protocolSet, outputFileText),
                    nif, options.options(protocolSet), options.probeHost());
        });

        captureDialog.showAndWait().ifPresent(this::handleCaptureRequest);
    }

    private static boolean isValidDuration(String text) {
        try {
            return Integer.parseInt(text.trim()) >= 1;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private void handleCaptureRequest(CaptureRequest request) {
        File outFile = new File(request.config().outFile());
        if (outFile.exists()) {
            ButtonType replace = new ButtonType("Replace", ButtonBar.ButtonData.OK_DONE);
            ButtonType chooseAnother = new ButtonType("Choose another name…", ButtonBar.ButtonData.OTHER);
            Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
            confirm.initOwner(primaryStage);
            confirm.setTitle("Replace log file?");
            confirm.setHeaderText("Replace " + outFile.getName() + "?");
            confirm.setContentText(outFile.getName() + " is " + UserMessages.fileSize(outFile.length())
                    + ", last modified " + lastModifiedText(outFile) + ". The current log will be overwritten.");
            confirm.getButtonTypes().setAll(replace, chooseAnother, ButtonType.CANCEL);

            var result = confirm.showAndWait();
            if (result.isEmpty() || result.get() == ButtonType.CANCEL) {
                return;
            }
            if (result.get() == chooseAnother) {
                FileChooser fc = new FileChooser();
                fc.setTitle("Choose output file");
                fc.getExtensionFilters().add(new FileChooser.ExtensionFilter("Text log", "*.txt"));
                File chosen = fc.showSaveDialog(primaryStage);
                if (chosen == null) {
                    return;
                }
                Config c = request.config();
                request = new CaptureRequest(
                        new Config(c.iface(), c.usedNetwork(), c.durationSec(), c.protocols(), chosen.getAbsolutePath()),
                        request.nif(), request.generator(), request.probeHost());
            }
        }
        executePacketCapture(request.config(), request.nif(), request.generator(), request.probeHost());
    }

    /** T21: the adapter's first IPv4 address, so generated traffic leaves through it; null when it has none. */
    private static java.net.InetAddress adapterIpv4(PcapNetworkInterface nif) {
        return GeneratorOptions.firstIpv4(nif.getAddresses().stream()
                .map(org.pcap4j.core.PcapAddress::getAddress).toList());
    }

    private static String lastModifiedText(File file) {
        return DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ENGLISH)
                .withZone(ZoneId.systemDefault())
                .format(Instant.ofEpochMilli(file.lastModified()));
    }

    private void executePacketCapture(Config configuration, PcapNetworkInterface nif, GeneratorOptions generator,
                                      String probeHost) {
        if (nif != null) {
            try {
                preflightCheck(nif);
            } catch (Exception e) {
                showErrorDialog(UserMessages.fromException(UserMessages.Operation.CAPTURE, e));
                return;
            }
        }

        captureInProgress = true;
        remainingCaptureSeconds = configuration.durationSec();
        setBusy(true, "Capturing on " + configuration.iface());

        Stage progressStage = new Stage();
        progressStage.initOwner(primaryStage);
        // Not modal: the main window must stay closable (and its onCloseRequest must still fire) so the
        // C2 "quit while capturing?" confirmation can be reached. setBusy(true) already disables the
        // actions that would conflict with a running capture.
        progressStage.setTitle("Capturing…");
        progressStage.setOnCloseRequest(javafx.event.Event::consume);

        int totalSeconds = Math.max(configuration.durationSec(), 1);
        ProgressBar progressBar = new ProgressBar(0);
        progressBar.setPrefWidth(320);
        Label progressLabel = new Label("Capturing on " + configuration.iface() + " — 0 of " + totalSeconds + " s");
        Label cantCancelLabel = new Label("A running capture can't be cancelled.");
        cantCancelLabel.getStyleClass().add("hint-label");
        VBox box = new VBox(10, progressLabel, progressBar, cantCancelLabel);
        box.setPadding(new Insets(20));
        progressStage.setScene(new Scene(box));
        progressStage.show();

        int[] elapsed = {0};
        Timeline ticker = new Timeline();
        ticker.getKeyFrames().add(new KeyFrame(javafx.util.Duration.seconds(1), e -> {
            elapsed[0]++;
            remainingCaptureSeconds = Math.max(totalSeconds - elapsed[0], 0);
            if (elapsed[0] >= totalSeconds) {
                progressBar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
                progressLabel.setText("Finishing — writing the log file…");
                ticker.stop();
            } else {
                progressBar.setProgress((double) elapsed[0] / totalSeconds);
                progressLabel.setText("Capturing on " + configuration.iface() + " — " + elapsed[0] + " of " + totalSeconds + " s");
            }
        }));
        ticker.setCycleCount(totalSeconds);
        ticker.play();

        GeneratorReport[] generatorReport = {GeneratorReport.NONE};
        Task<Long> captureTask = new Task<>() {
            @Override
            protected Long call() throws Exception {
                PacketAnalyzerApp app = new PacketAnalyzerApp(configuration, generator);
                try {
                    return app.run();
                } finally {
                    generatorReport[0] = app.lastGeneratorReport();
                }
            }
        };

        captureTask.setOnSucceeded(e -> {
            ticker.stop();
            progressStage.close();
            captureInProgress = false;
            setBusy(false, null);

            long capturedPacketCount = captureTask.getValue();
            loadLogFileAsync(configuration.outFile(), false);

            UserMessages.UserMessage msg = UserMessages.captureResult(capturedPacketCount, configuration.durationSec(),
                    ViewFormat.protocolsCsv(configuration.protocols()), configuration.outFile(), generatorReport[0], probeHost);
            showStatus(msg);
            if (msg.level() == UserMessages.Level.SUCCESS) {
                Alert completeAlert = new Alert(Alert.AlertType.INFORMATION);
                completeAlert.initOwner(primaryStage);
                completeAlert.setTitle(msg.title());
                completeAlert.setHeaderText(msg.title());
                completeAlert.setContentText(msg.hint().isEmpty() ? msg.what() : msg.what() + "\n\n" + msg.hint());
                ButtonType viewLogButtonType = new ButtonType("View Log File", ButtonBar.ButtonData.OTHER);
                completeAlert.getButtonTypes().add(viewLogButtonType);
                completeAlert.showAndWait().ifPresent(buttonType -> {
                    if (buttonType == viewLogButtonType) {
                        openLogFileInEditor(configuration.outFile());
                    }
                });
            } else {
                showWarningDialog(msg);
            }
        });

        captureTask.setOnFailed(e -> {
            ticker.stop();
            progressStage.close();
            captureInProgress = false;
            setBusy(false, null);
            Throwable failure = captureTask.getException();
            UserMessages.UserMessage msg = UserMessages.withGeneratorSummary(
                    UserMessages.fromException(UserMessages.Operation.CAPTURE, failure), generatorReport[0], probeHost);
            if (UserMessages.captureWasRunning(failure)) {
                // T16: whatever was written before the failure is real and already flushed; load it and warn.
                loadLogFileAsync(configuration.outFile(), false);
                showWarningDialog(msg);
            } else {
                showErrorDialog(msg);
            }
        });

        Thread captureThread = new Thread(captureTask, "capture-thread");
        captureThread.setDaemon(true);
        captureThread.start();
    }

    private static void preflightCheck(PcapNetworkInterface nif) throws Exception {
        var handle = nif.openLive(65536, PcapNetworkInterface.PromiscuousMode.PROMISCUOUS, 10);
        handle.close();
    }

    private void onCloseRequest(javafx.stage.WindowEvent event) {
        if (!captureInProgress) {
            return;
        }
        event.consume();
        ButtonType keepRunning = new ButtonType("Keep running", ButtonBar.ButtonData.CANCEL_CLOSE);
        ButtonType quit = new ButtonType("Quit", ButtonBar.ButtonData.OK_DONE);
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.initOwner(primaryStage);
        confirm.setTitle("Quit while capturing?");
        confirm.setHeaderText("A capture is still running (" + remainingCaptureSeconds + " s left). Quit now?");
        confirm.setContentText("The log file may be incomplete.");
        confirm.getButtonTypes().setAll(keepRunning, quit);
        ((Button) confirm.getDialogPane().lookupButton(keepRunning)).setDefaultButton(true);
        ((Button) confirm.getDialogPane().lookupButton(quit)).setDefaultButton(false);

        confirm.showAndWait().ifPresent(choice -> {
            if (choice == quit) {
                Platform.exit();
            }
        });
    }

    private void openLogFileInEditor(String filePath) {
        try {
            File logFile = new File(filePath);
            if (!logFile.exists()) {
                showErrorDialog(UserMessages.fromException(UserMessages.Operation.OPEN_EXTERNAL,
                        new java.nio.file.NoSuchFileException(filePath)));
                return;
            }
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(logFile);
            } else {
                new ProcessBuilder("notepad.exe", filePath).start();
            }
        } catch (Exception e) {
            showErrorDialog(UserMessages.fromException(UserMessages.Operation.OPEN_EXTERNAL, e));
        }
    }

    // ---------------------------------------------------------------- feedback / motion

    /**
     * Counts overlapping jobs (a capture, a log load, a statistics load); each setBusy(true) is paired with one
     * setBusy(false). The capture buttons come back only when the last job ends, so a statistics load finishing
     * during a capture can't re-enable New Capture.
     */
    private void setBusy(boolean busy, String reason) {
        if (busy) {
            busyJobs++;
            if (busyJobs == 1 || busyReason == null) {
                busyReason = reason;
            }
        } else {
            busyJobs = Math.max(busyJobs - 1, 0);
            if (busyJobs == 0) {
                busyReason = null;
            }
        }
        busy = busyJobs > 0;
        reason = busyReason;
        newCaptureButton.setDisable(busy);
        openLogButton.setDisable(busy);
        reloadButton.setDisable(busy || demoScenario != null);
        newCaptureMenuItem.setDisable(busy);
        openLogMenuItem.setDisable(busy);
        reloadMenuItem.setDisable(busy || demoScenario != null);
        recentMenu.setDisable(busy);
        demoMenu.setDisable(busy);
        String tip = busy ? "Disabled while " + reason + " runs" : null;
        newCaptureButton.setTooltip(new Tooltip(tip != null ? tip : "Start a new capture (Ctrl+N)"));
        openLogButton.setTooltip(new Tooltip(tip != null ? tip : "Open a saved log file (Ctrl+O)"));
        reloadButton.setTooltip(new Tooltip(tip != null ? tip
                : demoScenario != null ? "Not available for a demo scenario" : "Reload the current log file (F5)"));
        busyIndicator.setVisible(busy);
        busyLabel.setText(busy && reason != null ? reason + "…" : "");
    }

    private boolean animationsOn() {
        return prefs.getBoolean("animationsOn", true);
    }

    void selectFrame(long frameNo) {
        mainTabPane.getSelectionModel().select(packetsTab);
        PacketRecord match = masterRecords.stream().filter(r -> r.frameNo() == frameNo).findFirst().orElse(null);
        if (match == null) {
            return;
        }
        if (!filteredRecords.contains(match)) {
            filterField.clear();
        }
        packetRecordTableView.getSelectionModel().select(match);
        int idx = sortedRecords.indexOf(match);
        if (idx >= 0) {
            packetRecordTableView.scrollTo(idx);
        }
        flashRow(match);
    }

    private void flashRow(PacketRecord record) {
        flashedRecord = record;
        packetRecordTableView.refresh();
        long ms = ViewFormat.motionMillis(600, animationsOn());
        if (ms <= 0) {
            flashedRecord = null;
            packetRecordTableView.refresh();
            return;
        }
        PauseTransition pt = new PauseTransition(javafx.util.Duration.millis(ms));
        pt.setOnFinished(e -> {
            flashedRecord = null;
            packetRecordTableView.refresh();
        });
        pt.play();
    }

    private void showStatus(UserMessages.UserMessage msg) {
        String icon = switch (msg.level()) {
            case SUCCESS -> "✓ ";
            case INFO -> "ℹ ";
            case WARNING -> "⚠ ";
            case ERROR -> "✖ ";
        };
        String styleClass = switch (msg.level()) {
            case SUCCESS -> "status-success";
            case INFO -> "status-info";
            case WARNING -> "status-warning";
            case ERROR -> "status-error";
        };
        messageLabel.getStyleClass().removeAll("status-info", "status-success", "status-warning", "status-error");
        messageLabel.getStyleClass().add(styleClass);
        messageLabel.setText(icon + (msg.what().isEmpty() ? msg.title() : msg.what()));
        pendingHint = msg.hint();

        if (autoClearTimeline != null) {
            autoClearTimeline.stop();
        }
        fadeInMessage();
        if (msg.level() == UserMessages.Level.INFO || msg.level() == UserMessages.Level.SUCCESS) {
            autoClearTimeline = new Timeline(new KeyFrame(javafx.util.Duration.seconds(8), e -> fadeOutMessage()));
            autoClearTimeline.play();
        }
    }

    private void fadeInMessage() {
        double fromOpacity = animationsOn() ? 0 : 1;
        messageLabel.setOpacity(fromOpacity);
        FadeTransition ft = new FadeTransition(
                javafx.util.Duration.millis(Math.max(ViewFormat.motionMillis(150, animationsOn()), 1)), messageLabel);
        ft.setFromValue(fromOpacity);
        ft.setToValue(1);
        ft.play();
    }

    private void fadeOutMessage() {
        FadeTransition ft = new FadeTransition(
                javafx.util.Duration.millis(Math.max(ViewFormat.motionMillis(300, animationsOn()), 1)), messageLabel);
        ft.setFromValue(1);
        ft.setToValue(0);
        ft.setOnFinished(e -> {
            messageLabel.setText("");
            messageLabel.setOpacity(1);
            pendingHint = "";
        });
        ft.play();
    }

    private void showErrorDialog(UserMessages.UserMessage msg) {
        LOGGER.log(Level.SEVERE, msg.title() + ": " + msg.details());
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.initOwner(primaryStage);
        alert.setTitle(msg.title());
        alert.setHeaderText(msg.title());
        alert.setContentText(msg.what() + (msg.hint().isEmpty() ? "" : "\n\n" + msg.hint()));

        TextArea detailsArea = new TextArea(msg.details());
        detailsArea.setEditable(false);
        detailsArea.setWrapText(true);
        detailsArea.setPrefRowCount(3);
        Button copyButton = new Button("Copy");
        copyButton.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(msg.details());
            Clipboard.getSystemClipboard().setContent(content);
        });
        alert.getDialogPane().setExpandableContent(new VBox(5, detailsArea, copyButton));
        alert.showAndWait();
    }

    private void showWarningDialog(UserMessages.UserMessage msg) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.initOwner(primaryStage);
        alert.setTitle(msg.title());
        alert.setHeaderText(msg.title());
        alert.setContentText(msg.what() + (msg.hint().isEmpty() ? "" : "\n\n" + msg.hint()));
        alert.showAndWait();
    }

    private void showAboutDialog() {
        Alert about = new Alert(Alert.AlertType.INFORMATION);
        about.initOwner(primaryStage);
        about.setTitle("About NetPackSys");
        about.setHeaderText("NetPackSys");
        about.setContentText("Viewer version: 1.0\nCore artifact version: 1.0-SNAPSHOT");
        about.showAndWait();
    }

    /** T26: Tools → Network Monitor. The monitor lives as long as the viewer, not the window. */
    private void showNetworkMonitor() {
        if (networkMonitorWindow == null) {
            networkMonitor = core.monitor.NetworkMonitor.create();
            networkMonitorWindow = new NetworkMonitorWindow(
                    new presenter.NetworkMonitorPresenter(networkMonitor, java.time.Clock.systemDefaultZone()));
        }
        networkMonitorWindow.show(primaryStage);
    }

    @Override
    public void stop() {
        if (evidenceSession != null) {
            evidenceSession.close();
        }
        if (networkMonitor != null) {
            networkMonitor.close();
        }
    }

    public static void main(String[] args) {
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            LOGGER.log(Level.SEVERE, "Uncaught exception on " + thread.getName(), ex);
            if (instance != null && instance.primaryStage != null) {
                Platform.runLater(() -> instance.showErrorDialog(
                        UserMessages.fromException(UserMessages.Operation.STARTUP, ex)));
            }
        });
        launch(args);
    }
}
