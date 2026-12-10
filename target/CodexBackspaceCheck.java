import javafx.application.*;
import javafx.stage.Stage;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.animation.*;
import javafx.util.Duration;
import org.example.terminal.*;
import java.lang.reflect.Field;
import java.net.*;
import java.io.*;
import java.util.concurrent.atomic.AtomicReference;
public class CodexBackspaceCheck extends Application {
 private TerminalApp app; private ServerSocket server; private Timeline timer;
 private int phase,ticks; private final AtomicReference<Throwable> failure=new AtomicReference<>();
 private final AtomicReference<String> remoteLine=new AtomicReference<>("");
 private Object field(Object obj,String name)throws Exception {Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(obj);}
 private void type(TerminalView view,String text){for(char c:text.toCharArray())view.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,String.valueOf(c),"",KeyCode.UNDEFINED,false,false,false,false));}
 private void backspace(TerminalView view){view.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",KeyCode.BACK_SPACE,false,false,false,false));view.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,"\b","",KeyCode.UNDEFINED,false,false,false,false));}
 public void start(Stage stage)throws Exception {
  server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
  Thread peer=new Thread(()->{try(Socket s=server.accept()){
   s.setSoTimeout(10000);InputStream in=s.getInputStream();OutputStream out=s.getOutputStream();StringBuilder line=new StringBuilder();out.write(new byte[]{'>',' '});out.flush();
   for(;;){int b=in.read();if(b<0)return;if(b==255){int c=in.read();if(c>=251&&c<=254)in.read();else if(c==250){int prev=0,n;while((n=in.read())>=0){if(prev==255&&n==240)break;prev=n;}}continue;}
    if(b==8||b==127){if(line.length()>0){line.deleteCharAt(line.length()-1);out.write(new byte[]{8,32,8});}}
    else if(b>=32){line.append((char)b);out.write(b);}remoteLine.set(line.toString());out.flush();
   }
  }catch(Throwable t){failure.set(t);}});peer.setDaemon(true);peer.start();
  app=new TerminalApp();stage.setOpacity(0);app.start(stage);
  ((ComboBox<String>)field(app,"protocol")).setValue("Telnet");((TextField)field(app,"host")).setText("127.0.0.1");((TextField)field(app,"port")).setText(String.valueOf(server.getLocalPort()));((Button)field(app,"connect")).fire();
  TerminalView view=(TerminalView)field(app,"terminal");TerminalBuffer screen=(TerminalBuffer)field(view,"screen");
  timer=new Timeline(new KeyFrame(Duration.millis(100),e->{try{
   if(failure.get()!=null)throw new AssertionError(failure.get());if(++ticks>80)throw new AssertionError("Timeout phase "+phase+": "+screen.screenText());
   String text=screen.screenText();
   if(phase==0&&text.startsWith(">\n")){type(view,"codexx");phase=1;}
   else if(phase==1&&text.startsWith("> codexx\n")){backspace(view);phase=2;}
   else if(phase==2&&text.startsWith("> codex\n")){
    if(!remoteLine.get().equals("codex"))throw new AssertionError("Remote input was not edited");
    System.out.println("PASS Ctrl+H: typed codexx, pressed Backspace once, terminal displays codex and device input is codex");
    ((ComboBox<String>)field(app,"backspace")).setValue("DEL (0x7F)");type(view,"x");phase=3;
   }
   else if(phase==3&&text.startsWith("> codexx\n")){backspace(view);phase=4;}
   else if(phase==4&&text.startsWith("> codex\n")){
    if(!remoteLine.get().equals("codex"))throw new AssertionError("Remote input was not edited");
    System.out.println("PASS DEL: typed codexx, pressed Backspace once, terminal displays codex and device input is codex");
    timer.stop();app.stop();stage.hide();server.close();Platform.exit();
   }
  }catch(Throwable t){t.printStackTrace();System.exit(1);}}));timer.setCycleCount(Timeline.INDEFINITE);timer.play();
 }
 public static void main(String[] args){launch(args);}
}

