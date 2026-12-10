import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;
import javafx.animation.PauseTransition;
import javafx.util.Duration;
import org.example.terminal.TerminalApp;
public class PackageSmokeCheck extends Application {
 public void start(Stage stage) throws Exception {
  stage.setOpacity(0);
  TerminalApp app = new TerminalApp();
  app.start(stage);
  if(stage.getScene() == null || stage.getScene().getStylesheets().isEmpty()) throw new AssertionError("Missing UI or stylesheet");
  PauseTransition delay = new PauseTransition(Duration.millis(500));
  delay.setOnFinished(event -> { app.stop(); stage.hide(); System.out.println("PASS packaged JavaFX UI startup and shutdown"); Platform.exit(); });
  delay.play();
 }
 public static void main(String[] args) { launch(args); }
}
