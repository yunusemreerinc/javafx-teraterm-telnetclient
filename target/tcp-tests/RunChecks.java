package org.example.terminal;
public class RunChecks {
 public static void main(String[] args) throws Exception {
  int passed=0;
  for(Class<?> c: new Class<?>[]{TerminalBufferTest.class,TelnetConnectionTest.class,TelnetHeartbeatTest.class,TcpKeepAliveTest.class,SshConnectionTest.class,ReceivedTextFormatterTest.class,TerminalScrollbackTest.class,TerminalSelectionTest.class}) {
   Object instance=c.getDeclaredConstructor().newInstance();
   for(java.lang.reflect.Method m:c.getDeclaredMethods()) if(m.isAnnotationPresent(org.junit.jupiter.api.Test.class)) {
    try {m.invoke(instance);System.out.println("PASS " + m.getName());passed++;}
    catch(java.lang.reflect.InvocationTargetException e){throw new AssertionError(m.getName(),e.getCause());}
   }
  }
  System.out.println(passed + " tests passed");
 }
}





