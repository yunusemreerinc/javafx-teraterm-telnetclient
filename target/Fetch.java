import java.net.*;
import java.nio.file.*;
public class Fetch { public static void main(String[] a) throws Exception {try(java.io.InputStream in = new URL(a[0]).openStream()){Files.copy(in, Path.of(a[1]), StandardCopyOption.REPLACE_EXISTING);}} }
