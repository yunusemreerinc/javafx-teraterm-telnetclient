import javafx.application.*;
import javafx.stage.Stage;
import javafx.scene.Scene;
import javafx.scene.control.ScrollBar;
import javafx.scene.input.*;
import org.example.terminal.*;
import java.lang.reflect.Field;
public class ScrollbackUiCheck extends Application {
 private void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
 private void key(TerminalView view,KeyCode code,boolean shift,boolean ctrl){view.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",code,shift,ctrl,false,false));}
 public void start(Stage stage)throws Exception {
  try {
   TerminalView view=new TerminalView();StringBuilder sent=new StringBuilder();view.onInput(sent::append);
   stage.setOpacity(0);stage.setScene(new Scene(view,450,240));stage.show();view.applyCss();view.layout();
   Field f=TerminalView.class.getDeclaredField("screen");f.setAccessible(true);TerminalBuffer screen=(TerminalBuffer)f.get(view);
   ScrollBar bar=(ScrollBar)view.lookup("#terminalScrollBar");check(bar!=null&&bar.isDisabled(),"Empty history scrollbar");
   StringBuilder output=new StringBuilder();for(int n=0;n<60;n++){if(n>0)output.append("\r\n");output.append(n==0?"\033[31mL000\033[0m":String.format("L%03d",n));}view.append(output.toString());
   check(screen.scrollbackSize()>0&&!bar.isDisabled(),"Scrollbar should enable after overflow");
   check(screen.scrollOffset()==0&&bar.getValue()==bar.getMax(),"Initial follow mode");
   view.fireEvent(new ScrollEvent(ScrollEvent.SCROLL,10,10,10,10,false,false,false,false,false,false,0,40,0,40,ScrollEvent.HorizontalTextScrollUnits.NONE,0,ScrollEvent.VerticalTextScrollUnits.LINES,3,0,null));
   check(screen.scrollOffset()==3,"Wheel should scroll three lines");String pinned=screen.viewportText();view.append("\r\nL060");check(pinned.equals(screen.viewportText()),"Incoming output should preserve browsing position");
   bar.setValue(0);check(screen.scrollOffset()==screen.scrollbackSize(),"Scrollbar oldest position");check(screen.viewportText().startsWith("L000\n"),"Oldest retained content");check(screen.viewportCell(0,0).foreground==1,"History color");
   bar.setValue(bar.getMax());check(screen.scrollOffset()==0,"Scrollbar live position");
   key(view,KeyCode.PAGE_UP,true,false);check(screen.scrollOffset()>0,"Shift PageUp");key(view,KeyCode.PAGE_DOWN,true,false);check(screen.scrollOffset()==0,"Shift PageDown");
   key(view,KeyCode.HOME,false,true);check(screen.scrollOffset()==screen.scrollbackSize(),"Ctrl Home");key(view,KeyCode.END,false,true);check(screen.scrollOffset()==0,"Ctrl End");check(sent.length()==0,"History navigation must not reach device");
   key(view,KeyCode.HOME,false,true);view.fireEvent(new KeyEvent(KeyEvent.KEY_TYPED,"x","",KeyCode.UNDEFINED,false,false,false,false));check(screen.scrollOffset()==0&&sent.toString().equals("x"),"Typing returns live and transmits once");
   key(view,KeyCode.PAGE_UP,false,false);check(sent.toString().equals("x\033[5~"),"Ordinary PageUp still reaches device");
   view.clear();check(screen.scrollbackSize()==0&&screen.scrollOffset()==0&&bar.isDisabled(),"Clear history and scrollbar");
   System.out.println("PASS JavaFX scrollback: wheel, scrollbar, pinned output, colors, keyboard shortcuts, live return, remote PageUp, and clear");
   stage.hide();Platform.exit();
  }catch(Throwable t){t.printStackTrace();System.exit(1);}
 }
 public static void main(String[] args){launch(args);}
}
