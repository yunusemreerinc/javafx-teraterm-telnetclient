import javafx.application.*;
import javafx.stage.Stage;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.animation.Timeline;
import javafx.animation.KeyFrame;
import javafx.util.Duration;
import org.example.terminal.*;
import java.lang.reflect.Field;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
public class ReceivedOutputCheck extends Application {
 private TerminalApp app;
 private ServerSocket server;
 private Timeline poll;
 private int ticks;
 private boolean sent;
 private final AtomicReference<Throwable> failure = new AtomicReference<>();
 private Object field(String name) throws Exception { Field f=TerminalApp.class.getDeclaredField(name);f.setAccessible(true);return f.get(app); }
 public void start(Stage stage) throws Exception {
  server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
  Thread peer=new Thread(()->{try(Socket socket=server.accept()) {
   socket.setSoTimeout(7000);
   OutputStream out=socket.getOutputStream(); InputStream in=socket.getInputStream();
   out.write("Device ready\n".getBytes(StandardCharsets.UTF_8));out.flush();
   StringBuilder command=new StringBuilder();
   for(;;) {int b=in.read();if(b<0)throw new EOFException();
    if(b==255) {int c=in.read();if(c>=251&&c<=254)in.read();else if(c==250){int previous=0,n;while((n=in.read())!=-1){if(previous==255&&n==240)break;previous=n;}}continue;}
    if(b==13)break; if(b!=0)command.append((char)b);
   }
   if(!command.toString().equals("ab\b\177c"))throw new AssertionError("Unexpected input: "+command);
   out.write("Reply from device\n".getBytes(StandardCharsets.UTF_8));out.flush();
  }catch(Throwable t){failure.set(t);}});
  peer.setDaemon(true);peer.start();
  app=new TerminalApp();stage.setOpacity(0);app.start(stage);
  ((ComboBox<String>)field("protocol")).setValue("Telnet");
  ((TextField)field("host")).setText("127.0.0.1");
  ((TextField)field("port")).setText(String.valueOf(server.getLocalPort()));
  ((Button)field("connect")).fire();
  TextArea received=(TextArea)stage.getScene().lookup("#receivedOutput");
  if(received==null||received.isEditable())throw new AssertionError("Received area must be read-only");
  poll=new Timeline(new KeyFrame(Duration.millis(100),e->{try {
   if(failure.get()!=null)throw new AssertionError(failure.get());
   if(++ticks>70)throw new AssertionError("Timed out: "+plain(received));
   if(!sent&&plain(received).equals("Device ready\n")) {
    sent=true;
    TerminalView terminal=(TerminalView)field("terminal");
        ComboBox<String> mode = (ComboBox<String>)stage.getScene().lookup("#backspaceMode");
    if (!"Ctrl+H (0x08)".equals(mode.getValue())) throw new AssertionError("Wrong Telnet default");
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,"ab","",KeyCode.UNDEFINED,false,false,false,false));
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.BACK_SPACE,false,false,false,false));
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,"\b","",KeyCode.UNDEFINED,false,false,false,false));
    mode.setValue("DEL (0x7F)");
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.BACK_SPACE,false,false,false,false));
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,"\177","",KeyCode.UNDEFINED,false,false,false,false));
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,"c","",KeyCode.UNDEFINED,false,false,false,false));
    terminal.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.ENTER,false,false,false,false));
    if(!plain(received).equals("Device ready\n"))throw new AssertionError("Outgoing text leaked");
   }
   if(plain(received).contains("Reply from device")) {
    if(!plain(received).equals("Device ready\nReply from device\n"))throw new AssertionError("Unexpected transcript: "+plain(received));
    System.out.println("PASS JavaFX Backspace sends BS and DEL exactly once through Telnet; incoming transcript remains separate");
    poll.stop();app.stop();stage.hide();server.close();Platform.exit();
   }
  }catch(Throwable t){t.printStackTrace();System.exit(1);}}));
  poll.setCycleCount(Timeline.INDEFINITE);poll.play();
 }
  private String plain(TextArea area) {
  String text=area.getText();
  if(!text.isEmpty()) java.time.LocalDateTime.parse(text.substring(1,20),java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
  return text.replaceAll("(?m)^[^]]*] ", "");
 }
 public static void main(String[] args){launch(args);}
}


