import java.io.File;
import javax.imageio.ImageIO;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.stage.Stage;
import javafx.util.Duration;
import org.example.terminal.TerminalApp;

public class HintPreview extends Application {
    public void start(Stage stage) throws Exception {
        stage.setOpacity(0);
        TerminalApp app = new TerminalApp();
        app.start(stage);
        PauseTransition delay = new PauseTransition(Duration.millis(500));
        delay.setOnFinished(event -> {
            try {
                ImageIO.write(SwingFXUtils.fromFXImage(stage.getScene().snapshot(null), null),
                        "png", new File("target/hint-contrast-ui.png"));
                app.stop();
                stage.hide();
                System.out.println("PASS JavaFX 8 startup, hint preview capture, and shutdown");
                Platform.exit();
            } catch (Exception error) {
                error.printStackTrace();
                System.exit(1);
            }
        });
        delay.play();
    }
    public static void main(String[] args) { launch(args); }
}
