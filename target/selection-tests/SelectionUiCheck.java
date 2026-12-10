import javafx.application.*;
import javafx.animation.*;
import javafx.util.Duration;
import javafx.stage.Stage;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.control.*;
import javafx.scene.input.*;
import javafx.geometry.Point2D;
import org.example.terminal.*;
import java.lang.reflect.Field;
import java.util.*;
public class SelectionUiCheck extends Application {
 private TerminalView view;private Canvas canvas;private TerminalBuffer screen;private Stage stage;
 private final Map<DataFormat,Object> clipboardBackup=new HashMap<>();
 private void check(boolean value,String message){if(!value)throw new AssertionError(message);}
 private Object field(Object obj,String name)throws Exception{Field f=obj.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(obj);}
 private void mouse(javafx.event.EventType<MouseEvent> type,double col,double row,int count,boolean alt,boolean down){
  double x=10+col*9.7,y=10+row*20;
  canvas.fireEvent(new MouseEvent(type,x,y,x,y,MouseButton.PRIMARY,count,false,false,alt,false,down,false,false,false,false,false,new PickResult(canvas,x,y)));
 }
 private void select(double c1,double r1,double c2,double r2,boolean rect){mouse(MouseEvent.MOUSE_PRESSED,c1,r1,1,rect,true);mouse(MouseEvent.MOUSE_DRAGGED,c2,r2,1,rect,true);mouse(MouseEvent.MOUSE_RELEASED,c2,r2,1,rect,false);}
 private void click(double col,double row,int count){mouse(MouseEvent.MOUSE_PRESSED,col,row,count,false,true);mouse(MouseEvent.MOUSE_RELEASED,col,row,count,false,false);}
 private void shortcut(KeyCode key){view.fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED,"","",key,true,true,false,false));}
 private void restore(){Clipboard.getSystemClipboard().setContent(clipboardBackup);view.clearSelection();stage.hide();Platform.exit();}
 public void start(Stage stage)throws Exception{
  this.stage=stage;
  try{
   Clipboard clipboard=Clipboard.getSystemClipboard();for(DataFormat format:clipboard.getContentTypes())clipboardBackup.put(format,clipboard.getContent(format));
   view=new TerminalView();StringBuilder outgoing=new StringBuilder();view.onInput(outgoing::append);
   stage.setOpacity(0);stage.setScene(new Scene(view,500,240));stage.show();view.applyCss();view.layout();
   canvas=(Canvas)view.lookup("#terminalCanvas");screen=(TerminalBuffer)field(view,"screen");
   view.append("hello world\r\n12345 67890");
   select(1,0.5,5,0.5,false);check(view.getSelectedText().equals("ello"),"Character drag");
   int pixel=canvas.snapshot(null,null).getPixelReader().getArgb(21,11);check(pixel==0xff365c80,"Selection must be drawn on canvas");
   shortcut(KeyCode.C);check(clipboard.getString().equals("ello"),"Copy shortcut selected text");
   click(8.1,0.5,2);check(view.getSelectedText().equals("world"),"Double click word");
   click(2,1.5,3);check(view.getSelectedText().equals("12345 67890\n"),"Triple click line");
   select(1,0.5,4,1.5,true);check(view.getSelectedText().equals("ell\n234"),"Alt drag rectangle");
   select(10,0.5,6,0.5,false);check(view.getSelectedText().equals("worl"),"Reverse drag");
   click(0,0.5,1);check(!view.hasSelection(),"Single click clears selection");
   view.copy();check(clipboard.getString().equals(screen.viewportText()),"Copy without selection falls back to visible page");
   view.clear();StringBuilder lines=new StringBuilder();for(int n=0;n<80;n++){if(n>0)lines.append("\r\n");lines.append(String.format("L%03d",n));}view.append(lines.toString());
   Point2D location=canvas.localToScreen(10,10);canvas.fireEvent(new ContextMenuEvent(ContextMenuEvent.CONTEXT_MENU_REQUESTED,10,10,location.getX(),location.getY(),false,new PickResult(canvas,10,10)));
   ContextMenu menu=(ContextMenu)field(view,"selectionMenu");check(menu.isShowing(),"Right click context menu");
   check(menu.getItems().get(0).getText().equals("Copy")&&menu.getItems().get(1).getText().equals("Select All"),"Context menu actions");
   menu.getItems().get(1).fire();check(view.getSelectedText().startsWith("L000\n")&&view.getSelectedText().contains("L079\n"),"Select All includes scrollback");
   menu.getItems().get(0).fire();check(clipboard.getString().equals(view.getSelectedText()),"Context Copy");menu.hide();
   String selected=view.getSelectedText();view.append("\r\nL080");check(view.getSelectedText().equals(selected),"New output preserves selection");
   view.clearSelection();shortcut(KeyCode.A);check(view.getSelectedText().contains("L080\n"),"Select All shortcut");view.clearSelection();
   mouse(MouseEvent.MOUSE_PRESSED,0,1.5,1,false,true);mouse(MouseEvent.MOUSE_DRAGGED,3,-2,1,false,true);
   PauseTransition wait=new PauseTransition(Duration.millis(350));wait.setOnFinished(e->{try{
    check(screen.scrollOffset()>0,"Drag above viewport must auto scroll");
    mouse(MouseEvent.MOUSE_RELEASED,3,-2,1,false,false);check(view.hasSelection()&&view.getSelectedText().contains("\n"),"Auto scroll extends selection through history");
    check(outgoing.length()==0,"Selection actions must not reach device");
    int previousOffset=screen.scrollOffset();
    mouse(MouseEvent.MOUSE_PRESSED,0,1.5,1,false,true);
    double below=(canvas.getHeight()+40-10)/20;
    mouse(MouseEvent.MOUSE_DRAGGED,3,below,1,false,true);
    PauseTransition downWait=new PauseTransition(Duration.millis(350));
    downWait.setOnFinished(downEvent->{try{
     check(screen.scrollOffset()<previousOffset,"Drag below viewport must scroll toward live output");
     mouse(MouseEvent.MOUSE_RELEASED,3,below,1,false,false);check(view.hasSelection(),"Downward auto scroll extends selection");
     view.clear();check(!view.hasSelection(),"Clear resets selection");
     System.out.println("PASS JavaFX selection, clipboard, context menu, Select All, persistence, and auto scroll in both directions");restore();
    }catch(Throwable downFailure){downFailure.printStackTrace();restore();System.exit(1);}});downWait.play();
   }catch(Throwable t){t.printStackTrace();restore();System.exit(1);}});wait.play();
  }catch(Throwable t){t.printStackTrace();if(view!=null)restore();System.exit(1);}
 }
 public static void main(String[] args){launch(args);}
}

