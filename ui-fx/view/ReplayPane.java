package view;

import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ChoiceBox;
import javafx.scene.control.Label;
import javafx.scene.control.Slider;
import javafx.scene.control.Tooltip;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;
import presenter.ReplayModel;
import presenter.ViewFormat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongConsumer;

/**
 * T13g: replays an alert's (or a demo scenario's) packets as a hub-and-spoke animation in a non-modal window.
 * The timeline comes from {@link ReplayModel}; this class only draws it.
 */
public final class ReplayPane extends BorderPane {

    public static final int MAX_EVENTS = 500;
    private static final int MAX_NODES = 16;   // more and neighbouring labels overlap at the top and bottom
    private static final double WIDTH = 760;   // room for a label on each side of the ring
    private static final double HEIGHT = 560;
    private static final double RADIUS = 220;
    private static final long FLASH_MS = 250;
    private static final List<Double> SPEEDS = List.of(0.5, 1.0, 2.0, 4.0);

    private final ReplayModel.Replay replay;
    private final ReplayModel.Grouping grouping;
    private final Function<Long, String> protocolOf;
    private final BooleanSupplier animationsOn;
    private final LongConsumer selectFrame;

    private final List<Line> lines = new ArrayList<>();
    private final List<Label> counters = new ArrayList<>();
    private final int[] hits;
    private final long[] firstFrame;
    private final double[][] nodeXY;

    /** Capture-time position of the replay, in ms from the first packet. */
    private final DoubleProperty captureMs = new SimpleDoubleProperty(0);
    private int shown = 0;
    private Timeline player;
    private boolean scrubbing;

    private final Button playButton = new Button("▶ Play");
    private final ChoiceBox<Double> speedChoice = new ChoiceBox<>();
    private final Slider scrubber = new Slider();
    private final Label progressLabel = new Label();

    /** Opens the replay in its own window; the caller closes it when another log is loaded. */
    public static Stage open(Window owner, String title, ReplayModel.Replay replay, Function<Long, String> protocolOf,
                             BooleanSupplier animationsOn, LongConsumer selectFrame) {
        ReplayPane pane = new ReplayPane(replay, protocolOf, animationsOn, selectFrame);
        Stage stage = new Stage();
        stage.initOwner(owner);
        stage.setTitle(title);
        Scene scene = new Scene(pane);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        scene.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.SPACE) {
                pane.togglePlay();
                e.consume();
            }
        });
        stage.setScene(scene);
        stage.setOnHidden(e -> pane.pause());
        stage.show();
        return stage;
    }

    private ReplayPane(ReplayModel.Replay replay, Function<Long, String> protocolOf, BooleanSupplier animationsOn,
                       LongConsumer selectFrame) {
        this.replay = replay;
        this.grouping = ReplayModel.group(replay, MAX_NODES);
        this.protocolOf = protocolOf;
        this.animationsOn = animationsOn;
        this.selectFrame = selectFrame;
        int n = grouping.labels().size();
        this.hits = new int[n];
        this.firstFrame = new long[n];
        this.nodeXY = new double[n][2];
        java.util.Arrays.fill(firstFrame, -1);
        for (ReplayModel.Event e : replay.events()) {
            int node = grouping.nodeOfTarget().get(e.targetIndex());
            if (firstFrame[node] < 0) {
                firstFrame[node] = e.frameNo();
            }
        }

        getStyleClass().add("replay-pane");
        setCenter(buildGraph());
        setBottom(buildControls());
        captureMs.addListener((obs, old, now) -> advanceTo(now.doubleValue(), !scrubbing));
        renderAt(-1);
    }

    // ---------------------------------------------------------------- drawing

    private Pane buildGraph() {
        Pane graph = new Pane();
        graph.setPrefSize(WIDTH, HEIGHT);
        graph.setMinSize(WIDTH, HEIGHT);
        double cx = WIDTH / 2;
        double cy = HEIGHT / 2;
        int n = grouping.labels().size();

        for (int i = 0; i < n; i++) {
            double angle = -Math.PI / 2 + 2 * Math.PI * i / Math.max(n, 1);   // clockwise from 12 o'clock
            nodeXY[i][0] = cx + RADIUS * Math.cos(angle);
            nodeXY[i][1] = cy + RADIUS * Math.sin(angle);
            Line line = new Line(cx, cy, nodeXY[i][0], nodeXY[i][1]);
            line.getStyleClass().add("replay-line");
            line.setVisible(false);
            int node = i;
            line.setOnMouseClicked(e -> selectNode(node));
            line.setCursor(Cursor.HAND);
            lines.add(line);
            graph.getChildren().add(line);
        }

        Circle hub = new Circle(cx, cy, 14);
        hub.getStyleClass().add("replay-hub");
        Label hubLabel = new Label(replay.hub().isEmpty() ? "(no packets)" : replay.hub());
        hubLabel.getStyleClass().add("replay-hub-label");
        hubLabel.setLayoutX(cx - 50);
        hubLabel.setLayoutY(cy + 16);
        hubLabel.setPrefWidth(100);
        hubLabel.setAlignment(Pos.CENTER);
        graph.getChildren().addAll(hub, hubLabel);

        for (int i = 0; i < n; i++) {
            int node = i;
            Circle dot = new Circle(nodeXY[i][0], nodeXY[i][1], 7);
            dot.getStyleClass().add("replay-target");
            dot.setCursor(Cursor.HAND);
            dot.setOnMouseClicked(e -> selectNode(node));
            Tooltip.install(dot, new Tooltip(grouping.labels().get(i) + "\nClick to show its first packet"));

            Label label = new Label(grouping.labels().get(i));
            label.getStyleClass().add("replay-target-label");
            Label counter = new Label("0");
            counter.getStyleClass().add("replay-counter");
            boolean right = nodeXY[i][0] >= cx;
            HBox tag = new HBox(4, label, counter);
            tag.setLayoutX(right ? nodeXY[i][0] + 10 : nodeXY[i][0] - 150);
            tag.setLayoutY(nodeXY[i][1] - 9);
            tag.setPrefWidth(140);
            tag.setAlignment(right ? Pos.CENTER_LEFT : Pos.CENTER_RIGHT);
            tag.setOnMouseClicked(e -> selectNode(node));
            counters.add(counter);
            graph.getChildren().addAll(dot, tag);
        }
        return graph;
    }

    private void selectNode(int node) {
        if (firstFrame[node] >= 0) {
            selectFrame.accept(firstFrame[node]);
        }
    }

    // ---------------------------------------------------------------- controls

    private HBox buildControls() {
        playButton.setOnAction(e -> togglePlay());
        playButton.setTooltip(new Tooltip("Play or pause (Space)"));
        playButton.setDisable(replay.events().isEmpty());

        speedChoice.getItems().addAll(SPEEDS);
        speedChoice.setValue(1.0);
        speedChoice.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(Double v) {
                return v == null ? "" : (v == 0.5 ? "0.5" : String.valueOf(v.intValue())) + "×";
            }

            @Override
            public Double fromString(String s) {
                return Double.valueOf(s.replace("×", ""));
            }
        });
        speedChoice.setTooltip(new Tooltip("Replay speed"));
        speedChoice.valueProperty().addListener((obs, old, now) -> {
            if (player != null) {
                pause();
                play();
            }
        });

        scrubber.setMin(0);
        scrubber.setMax(Math.max(replay.spanMs(), 1));
        scrubber.setTooltip(new Tooltip("Drag to see the state at any moment"));
        HBox.setHgrow(scrubber, Priority.ALWAYS);
        // Dragging by hand isn't an animation: it redraws the state at that time, even with Animations off.
        scrubber.valueProperty().addListener((obs, old, now) -> {
            if (scrubber.isValueChanging() || scrubber.isPressed()) {
                pause();
                scrubbing = true;
                captureMs.set(now.doubleValue());
                scrubbing = false;
            }
        });

        progressLabel.getStyleClass().add("hint-label");
        progressLabel.setMinWidth(260);

        HBox controls = new HBox(8, playButton, speedChoice, scrubber, progressLabel);
        controls.setAlignment(Pos.CENTER_LEFT);
        controls.setPadding(new Insets(8));
        return controls;
    }

    private void togglePlay() {
        if (player != null) {
            pause();
        } else {
            play();
        }
    }

    private void play() {
        if (replay.events().isEmpty()) {
            return;
        }
        if (captureMs.get() >= replay.spanMs()) {
            renderAt(-1);
            setCapture(0);
        }
        if (ViewFormat.motionMillis(1000, animationsOn.getAsBoolean()) == 0) {
            setCapture(replay.spanMs());   // Animations off: Play jumps to the final state
            return;
        }
        double speed = speedChoice.getValue();
        double scale = Math.min(1.0, 20_000.0 / Math.max(replay.spanMs(), 1));
        double wallMs = (replay.spanMs() - captureMs.get()) * scale / speed;
        Timeline t = new Timeline(new KeyFrame(Duration.millis(Math.max(wallMs, 1)),
                new KeyValue(captureMs, replay.spanMs())));
        t.setOnFinished(e -> {
            player = null;
            playButton.setText("▶ Play");
        });
        player = t;
        playButton.setText("⏸ Pause");
        t.play();
    }

    private void pause() {
        if (player != null) {
            player.stop();
            player = null;
        }
        playButton.setText("▶ Play");
    }

    private void setCapture(double ms) {
        captureMs.set(ms);
    }

    // ---------------------------------------------------------------- state

    /** Moves to capture time {@code ms}; while playing, newly reached packets flash their line. */
    private void advanceTo(double ms, boolean flash) {
        int target = countAt(ms);
        if (target < shown || !flash) {
            renderAt(ms);
        } else {
            for (int i = shown; i < target; i++) {
                hit(replay.events().get(i), true);
            }
            shown = target;
        }
        if (!scrubber.isValueChanging() && !scrubber.isPressed()) {
            scrubber.setValue(ms);
        }
        progressLabel.setText(ReplayModel.progressText(shown, replay, Math.max(0, Math.round(ms))));
    }

    /** Redraws the state at capture time {@code ms} without flashes (-1 = before the first packet). */
    private void renderAt(double ms) {
        java.util.Arrays.fill(hits, 0);
        lines.forEach(l -> {
            l.setVisible(false);
            l.getStyleClass().setAll("replay-line");
        });
        counters.forEach(c -> c.setText("0"));
        shown = countAt(ms);
        for (int i = 0; i < shown; i++) {
            hit(replay.events().get(i), false);
        }
        progressLabel.setText(ReplayModel.progressText(shown, replay, Math.max(0, Math.round(ms))));
    }

    private int countAt(double ms) {
        if (ms < 0) {
            return 0;
        }
        int count = 0;
        for (ReplayModel.Event e : replay.events()) {
            if (e.offsetMs() <= ms) {
                count++;
            } else {
                break;
            }
        }
        return count;
    }

    private void hit(ReplayModel.Event e, boolean flash) {
        int node = grouping.nodeOfTarget().get(e.targetIndex());
        hits[node]++;
        counters.get(node).setText(String.valueOf(hits[node]));
        Line line = lines.get(node);
        line.setVisible(true);
        if (flash && animationsOn.getAsBoolean()) {
            String proto = ViewFormat.protocolStyleClass(protocolOf.apply(e.frameNo()));
            line.getStyleClass().setAll("replay-line", "replay-flash", proto);
            Timeline settle = new Timeline(new KeyFrame(Duration.millis(FLASH_MS),
                    ev -> line.getStyleClass().setAll("replay-line")));
            settle.play();
        }
    }
}
