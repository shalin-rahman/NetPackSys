import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;
import javafx.stage.Window;
import presenter.UserManual;

/** "User Manual" window: thin view over {@link UserManual}. A contents list on the left, the chosen section on the right. */
final class UserManualWindow {

    private Stage stage;

    /** Opens the window, or brings it to the front if it is already open. */
    void show(Window owner) {
        if (stage != null && stage.isShowing()) {
            stage.toFront();
            return;
        }

        ListView<UserManual.Section> contents = new ListView<>();
        contents.getItems().setAll(UserManual.load());
        contents.setMinWidth(220);
        contents.setPrefWidth(260);

        TextArea text = new TextArea();
        text.setEditable(false);
        text.setWrapText(true);
        text.setStyle("-fx-font-size: 13px;");
        text.setPadding(new Insets(4));

        contents.getSelectionModel().selectedItemProperty().addListener((obs, old, section) -> {
            text.setText(section == null ? "" : section.title() + "\n\n" + section.body());
            text.positionCaret(0);
            text.setScrollTop(0);
        });
        contents.getSelectionModel().selectFirst();

        SplitPane split = new SplitPane(contents, text);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.27);

        stage = new Stage();
        stage.initOwner(owner);
        stage.setTitle("NetPackSys - User Manual");
        stage.setScene(new Scene(split, 900, 650));
        stage.show();
    }
}
