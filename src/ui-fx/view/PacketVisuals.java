package view;

import javafx.animation.FadeTransition;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ParallelTransition;
import javafx.animation.Timeline;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.OverrunStyle;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.util.Duration;
import model.PacketRecord;
import presenter.PacketDetailPresenter;
import presenter.ViewFormat;
import presenter.VisualModels;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * T13f: the packet-details visuals. {@link #encapsulationNode()} shows nested layer boxes (FRAME outermost) and
 * {@link #journeyNode()} the delay lane with a travelling dot. Both follow the selected packet; the data comes
 * from {@link VisualModels}, and with Animations off both appear in their final state at once.
 */
public final class PacketVisuals {

    private static final double LANE_WIDTH = 300;
    private static final long JOURNEY_MS = 1500;
    private static final long BOX_STEP_MS = 60;
    private static final long PULSE_MS = 300;

    private final BooleanSupplier animationsOn;
    private final Consumer<String> onLayerClicked;

    private final VBox encapsulationBox = new VBox();
    private final VBox journeyBox = new VBox(4);

    private ParallelTransition boxesReveal;
    private Timeline journeyTimeline;


    public PacketVisuals(BooleanSupplier animationsOn, Consumer<String> onLayerClicked) {
        this.animationsOn = animationsOn;
        this.onLayerClicked = onLayerClicked;
        encapsulationBox.getStyleClass().add("encap-area");
        journeyBox.getStyleClass().add("journey-area");
        journeyBox.setPadding(new Insets(6, 0, 0, 0));
    }

    public VBox encapsulationNode() {
        return encapsulationBox;
    }

    public VBox journeyNode() {
        return journeyBox;
    }

    /** Shows {@code record}'s visuals (null clears them); any running animation stops first, nothing queues. */
    public void show(PacketRecord record) {
        stop();

        encapsulationBox.getChildren().clear();
        journeyBox.getChildren().clear();
        if (record == null) {
            return;
        }
        showEncapsulation(PacketDetailPresenter.layers(record.rawContent()));
        showJourney(record);
    }

    private void stop() {
        if (boxesReveal != null) {
            boxesReveal.stop();
            boxesReveal = null;
        }
        if (journeyTimeline != null) {
            journeyTimeline.stop();
            journeyTimeline = null;
        }
    }

    // ---------------------------------------------------------------- encapsulation

    private void showEncapsulation(List<PacketDetailPresenter.Layer> layers) {
        List<VisualModels.Box> boxes = VisualModels.encapsulation(layers);
        if (boxes.isEmpty()) {
            return;
        }
        boolean animate = ViewFormat.motionMillis(BOX_STEP_MS, animationsOn.getAsBoolean()) > 0;
        List<VBox> nodes = new ArrayList<>();
        for (VisualModels.Box box : boxes) {
            Label title = new Label(box.layer() + (box.summary().isEmpty() ? "" : "  " + box.summary()));
            title.getStyleClass().add("encap-title");
            title.setTextOverrun(OverrunStyle.ELLIPSIS);
            title.setTooltip(new Tooltip(box.layer() + (box.summary().isEmpty() ? "" : ": " + box.summary())
                    + "\nClick to show this layer's fields"));
            VBox node = new VBox(2, title);
            node.getStyleClass().addAll("encap-box", "encap-depth-" + Math.min(box.depth(), 5));
            node.setCursor(Cursor.HAND);
            node.setOnMouseClicked(e -> {
                onLayerClicked.accept(box.layer());
                e.consume();
            });
            nodes.add(node);
        }
        for (int i = 0; i < nodes.size() - 1; i++) {
            nodes.get(i).getChildren().add(nodes.get(i + 1));
        }
        encapsulationBox.getChildren().add(nodes.get(0));

        if (animate) {
            ParallelTransition reveal = new ParallelTransition();
            for (int i = 0; i < nodes.size(); i++) {
                VBox node = nodes.get(i);
                node.setOpacity(0);
                FadeTransition fade = new FadeTransition(Duration.millis(BOX_STEP_MS), node);
                fade.setFromValue(0);
                fade.setToValue(1);
                fade.setDelay(Duration.millis(i * BOX_STEP_MS));
                reveal.getChildren().add(fade);
            }
            // Stopping early (a new selection) must never leave a half-visible box behind.
            reveal.setOnFinished(e -> nodes.forEach(n -> n.setOpacity(1)));
            boxesReveal = reveal;
            reveal.play();
        }
    }

    // ---------------------------------------------------------------- journey

    private void showJourney(PacketRecord record) {
        PacketDetailPresenter.DelayBreakdown d = PacketDetailPresenter.delays(record.rawContent());
        List<VisualModels.Segment> segments = VisualModels.journey(d, JOURNEY_MS);

        Label total = new Label(String.format(Locale.ROOT, "Total %.3f ms · bottleneck: %s", d.totalMs(), d.bottleneck()));
        total.getStyleClass().add("hint-label");

        if (segments.isEmpty()) {
            Label none = new Label("No delay data for this packet");
            none.getStyleClass().add("hint-label");
            journeyBox.getChildren().add(none);
            if (d.totalMs() > 0) {
                journeyBox.getChildren().add(total);
            }
            return;
        }

        HBox bar = new HBox();
        HBox labels = new HBox();
        List<Region> segmentNodes = new ArrayList<>();
        for (VisualModels.Segment s : segments) {
            double w = s.widthFraction() * LANE_WIDTH;
            Region seg = new Region();
            seg.getStyleClass().addAll("journey-seg", "journey-seg-" + s.name().toLowerCase(Locale.ROOT));
            if (s.bottleneck()) {
                seg.getStyleClass().add("journey-bottleneck");
            }
            fixWidth(seg, w);
            seg.setPrefHeight(14);
            Tooltip.install(seg, new Tooltip(String.format(Locale.ROOT, "%s: %.3f ms%s", s.name(), s.ms(),
                    s.bottleneck() ? " (bottleneck)" : "")));
            bar.getChildren().add(seg);
            segmentNodes.add(seg);

            Label ms = new Label(s.widthFraction() > 0 ? String.format(Locale.ROOT, "%.3f", s.ms()) : "");
            ms.getStyleClass().add("journey-ms");
            ms.setTextOverrun(OverrunStyle.CLIP);
            fixWidth(ms, w);
            labels.getChildren().add(ms);
        }

        Circle dot = new Circle(5);
        dot.getStyleClass().add("journey-dot");
        dot.setCenterY(7);
        dot.setManaged(false);
        Pane track = new Pane(bar, dot);
        track.setPrefSize(LANE_WIDTH, 14);
        track.setMinSize(LANE_WIDTH, 14);
        track.setMaxSize(LANE_WIDTH, 14);

        Label src = new Label(record.srcIp() == null || record.srcIp().isBlank() ? "src" : record.srcIp());
        Label dst = new Label(record.dstIp() == null || record.dstIp().isBlank() ? "dst" : record.dstIp());
        src.getStyleClass().add("journey-node");
        dst.getStyleClass().add("journey-node");

        Button replay = new Button("↻");
        replay.getStyleClass().add("journey-replay");
        replay.setTooltip(new Tooltip("Replay the packet journey"));
        replay.setOnAction(e -> playJourney(segments, segmentNodes, dot));

        HBox lane = new HBox(6, src, track, dst, replay);
        lane.setAlignment(Pos.CENTER_LEFT);

        HBox labelRow = new HBox(labels);
        labelRow.setPadding(new Insets(0, 0, 0, 0));
        // Line the ms labels up under the track: shift them by the src label's width plus the lane gap.
        labelRow.paddingProperty().bind(javafx.beans.binding.Bindings.createObjectBinding(
                () -> new Insets(0, 0, 0, src.getWidth() + 6), src.widthProperty()));

        Label caption = new Label("Widths are to scale; the motion is not real time");
        caption.getStyleClass().add("hint-label");

        journeyBox.getChildren().addAll(lane, labelRow, total, caption);
        playJourney(segments, segmentNodes, dot);
    }

    private void playJourney(List<VisualModels.Segment> segments, List<Region> segmentNodes, Circle dot) {
        if (journeyTimeline != null) {
            journeyTimeline.stop();
            journeyTimeline = null;
        }
        segmentNodes.forEach(n -> n.getStyleClass().remove("journey-pulse"));
        boolean animate = ViewFormat.motionMillis(JOURNEY_MS, animationsOn.getAsBoolean()) > 0;
        if (!animate) {
            dot.setCenterX(LANE_WIDTH);
            return;
        }

        Timeline t = new Timeline();
        double x = 0;
        long at = 0;
        t.getKeyFrames().add(new KeyFrame(Duration.ZERO, new KeyValue(dot.centerXProperty(), 0)));
        for (int i = 0; i < segments.size(); i++) {
            VisualModels.Segment s = segments.get(i);
            if (s.durationMs() == 0) {
                continue;
            }
            Region node = segmentNodes.get(i);
            if (s.bottleneck()) {
                long start = at;
                t.getKeyFrames().add(new KeyFrame(Duration.millis(start), e -> node.getStyleClass().add("journey-pulse")));
                t.getKeyFrames().add(new KeyFrame(Duration.millis(start + PULSE_MS),
                        e -> node.getStyleClass().remove("journey-pulse")));
            }
            x += s.widthFraction() * LANE_WIDTH;
            at += s.durationMs();
            t.getKeyFrames().add(new KeyFrame(Duration.millis(at), new KeyValue(dot.centerXProperty(), x)));
        }
        t.setOnFinished(e -> {
            segmentNodes.forEach(n -> n.getStyleClass().remove("journey-pulse"));
            journeyTimeline = null;
        });
        journeyTimeline = t;
        t.play();
    }

    private static void fixWidth(Region r, double w) {
        r.setPrefWidth(w);
        r.setMinWidth(w);
        r.setMaxWidth(w);
    }

}
