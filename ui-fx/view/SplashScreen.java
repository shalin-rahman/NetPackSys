package view;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.SequentialTransition;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

import java.io.InputStream;

/**
 * Brief branded splash shown before the main window (T13h). Purely decorative — skipped
 * entirely when animations are off, since no information lives only inside it (see "Motion",
 * specs/T13b-ui-polish.md).
 */
public final class SplashScreen {

    private SplashScreen() {
    }

    public static void show(boolean animationsOn, Runnable onFinished) {
        if (!animationsOn) {
            onFinished.run();
            return;
        }

        ImageView logoView = new ImageView();
        try (InputStream logoStream = SplashScreen.class.getResourceAsStream("/netpacksys_logo.png")) {
            if (logoStream != null) {
                logoView.setImage(new Image(logoStream));
            }
        } catch (Exception ignored) {
            // Decorative only: a missing/unreadable logo just leaves the splash blank.
        }
        logoView.setPreserveRatio(true);
        logoView.setFitWidth(420);

        Label tagline = new Label("Packet analysis, made readable");
        tagline.getStyleClass().add("splash-tagline");

        VBox content = new VBox(16, logoView, tagline);
        content.setAlignment(Pos.CENTER);

        StackPane root = new StackPane(content);
        root.getStyleClass().add("splash-root");
        root.setPrefSize(560, 340);
        root.setOpacity(0);

        Scene scene = new Scene(root, 560, 340);
        scene.setFill(null);
        scene.getStylesheets().add(SplashScreen.class.getResource("/app.css").toExternalForm());

        Stage splashStage = new Stage(StageStyle.TRANSPARENT);
        splashStage.setAlwaysOnTop(true);
        splashStage.setScene(scene);
        splashStage.centerOnScreen();
        splashStage.show();

        FadeTransition fadeIn = new FadeTransition(Duration.millis(250), root);
        fadeIn.setFromValue(0);
        fadeIn.setToValue(1);

        PauseTransition hold = new PauseTransition(Duration.millis(650));

        FadeTransition fadeOut = new FadeTransition(Duration.millis(250), root);
        fadeOut.setFromValue(1);
        fadeOut.setToValue(0);

        SequentialTransition sequence = new SequentialTransition(fadeIn, hold, fadeOut);
        sequence.setOnFinished(e -> {
            splashStage.close();
            onFinished.run();
        });
        sequence.play();
    }
}
