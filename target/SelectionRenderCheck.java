import java.io.File;
import java.util.TreeMap;
import javax.imageio.ImageIO;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.WritableImage;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.stage.Stage;
import org.example.terminal.TerminalView;

public class SelectionRenderCheck extends Application {
    private void mouse(Canvas canvas, javafx.event.EventType<MouseEvent> type,
                       double column, double row, boolean down) {
        double x = 10 + column * 9.7, y = 10 + row * 20;
        canvas.fireEvent(new MouseEvent(type, x, y, x, y, MouseButton.PRIMARY,
                1, false, false, true, false, down, false, false,
                false, false, false, new PickResult(canvas, x, y)));
    }
    public void start(Stage stage) throws Exception {
        try {
            TerminalView view = new TerminalView();
            stage.setOpacity(0);
            stage.setScene(new Scene(view, 800, 240));
            stage.show(); view.applyCss(); view.layout();
            view.append("Drag selection rendering check\r\n\r\n\r\n\r\n");
            Canvas canvas = (Canvas) view.lookup("#terminalCanvas");
            mouse(canvas, MouseEvent.MOUSE_PRESSED, 2, 1.5, true);
            mouse(canvas, MouseEvent.MOUSE_DRAGGED, 65, 7.5, true);
            mouse(canvas, MouseEvent.MOUSE_RELEASED, 65, 7.5, false);
            WritableImage image = canvas.snapshot(null, null);
            String name = getParameters().getRaw().get(0);
            ImageIO.write(SwingFXUtils.fromFXImage(image, null), "png",
                    new File("target/selection-" + name + ".png"));
            TreeMap<String,Integer> colors = new TreeMap<>();
            int seams = 0;
            for (int y = 32; y < 168; y++) for (int x = 31; x < 639; x++) {
                int argb = image.getPixelReader().getArgb(x, y);
                String color = String.format("%08x", argb);
                colors.put(color, colors.getOrDefault(color, 0) + 1);
                if (argb != 0xff365c80) seams++;
            }
            System.out.println("Interior highlight colors: " + colors);
            System.out.println("Interior pixels differing from selection color: " + seams);
            if (name.equals("after") && seams != 0)
                throw new AssertionError("Selection contains background seams");
            stage.hide(); Platform.exit();
        } catch (Throwable failure) {
            failure.printStackTrace(); System.exit(1);
        }
    }
    public static void main(String[] args) { launch(args); }
}
