import javax.tools.*;
import java.nio.file.*;
import java.util.*;
public class CompileCheck {
 public static void main(String[] args) throws Exception {
  JavaCompiler c = ToolProvider.getSystemJavaCompiler();
  StandardJavaFileManager f = c.getStandardFileManager(null,null,null);
  List<java.io.File> files = new ArrayList<>();
  try (java.util.stream.Stream<Path> s=Files.walk(Path.of(args[0]))) { s.filter(p->p.toString().endsWith(".java")).forEach(p->files.add(p.toFile())); }
  boolean ok = c.getTask(null,f,null,List.of("-source","11","-target","11","-cp",args[1],"-d",args[2]),null,f.getJavaFileObjectsFromFiles(files)).call();
  System.out.println("Compilation successful: " + ok);
  if (!ok) System.exit(1);
 }
}

