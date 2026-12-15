package view;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.control.Label;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.util.Duration;
import presenter.AskPresenter;
import presenter.ViewFormat;
import presenter.VisualModels;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * T13f: the answer pipeline as six chips (Question → … → Claims checked), lit left to right 120 ms apart.
 * Built from the finished {@link AskPresenter.AskViewModel}; core gives no live step events.
 */
public final class PipelineStrip extends HBox {

    private static final long STEP_DELAY_MS = 120;
    private static final long STEP_FADE_MS = 120;
    private static final Set<String> CLICKABLE = Set.of("Query", "Validated", "Rows");

    private final BooleanSupplier animationsOn;
    private final Consumer<String> onStepClicked;
    private ParallelTransition running;

    public PipelineStrip(BooleanSupplier animationsOn, Consumer<String> onStepClicked) {
        super(4);
        this.animationsOn = animationsOn;
        this.onStepClicked = onStepClicked;
        setAlignment(Pos.CENTER_LEFT);
        getStyleClass().add("pipeline-strip");
    }

    public void show(AskPresenter.AskViewModel vm) {
        if (running != null) {
            running.stop();
            running = null;
        }
        getChildren().clear();
        List<VisualModels.Step> steps = VisualModels.pipeline(vm);
        boolean animate = ViewFormat.motionMillis(STEP_FADE_MS, animationsOn.getAsBoolean()) > 0;
        ParallelTransition reveal = new ParallelTransition();

        for (int i = 0; i < steps.size(); i++) {
            VisualModels.Step step = steps.get(i);
            if (i > 0) {
                Label arrow = new Label("›");
                arrow.getStyleClass().add("hint-label");
                getChildren().add(arrow);
            }
            Label chip = new Label(step.name());
            chip.getStyleClass().addAll("badge", switch (step.state()) {
                case DONE -> "badge-ok";
                case FAILED -> "badge-error";
                case SKIPPED -> "badge-muted";
            });
            String state = switch (step.state()) {
                case DONE -> "Done";
                case FAILED -> "Stopped here";
                case SKIPPED -> "Not reached";
            };
            chip.setTooltip(new Tooltip(step.detail().isEmpty() ? state : state + ": " + step.detail()));
            if (CLICKABLE.contains(step.name())) {
                chip.setCursor(Cursor.HAND);
                chip.setOnMouseClicked(e -> onStepClicked.accept(step.name()));
            }
            getChildren().add(chip);

            if (animate) {
                chip.setOpacity(0);
                FadeTransition fade = new FadeTransition(Duration.millis(STEP_FADE_MS), chip);
                fade.setFromValue(0);
                fade.setToValue(1);
                fade.setDelay(Duration.millis(i * STEP_DELAY_MS));
                reveal.getChildren().add(fade);
            }
        }
        if (animate) {
            running = reveal;
            reveal.setOnFinished(e -> running = null);
            reveal.play();
        }
    }

    public void clear() {
        if (running != null) {
            running.stop();
            running = null;
        }
        getChildren().clear();
    }
}
