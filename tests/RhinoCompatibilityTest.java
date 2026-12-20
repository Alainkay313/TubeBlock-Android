import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;

/** Checks NewPipe's interpreter path without JVM-only optimizer/JSR-223 classes. */
public final class RhinoCompatibilityTest {
    public static void main(String[] args) throws Exception {
        URL[] jars = new URL[args.length];
        for (int i = 0; i < args.length; i++) jars[i] = Path.of(args[i]).toUri().toURL();
        try (URLClassLoader loader = new URLClassLoader(jars, ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("java.beans.") || name.startsWith("jdk.dynalink.") || name.startsWith("javax.script.")
                        || name.startsWith("org.mozilla.javascript.optimizer.")) throw new ClassNotFoundException(name);
                return super.loadClass(name, resolve);
            }
        }) {
            Class<?> js = loader.loadClass("org.schabi.newpipe.extractor.utils.JavaScript");
            Object result = js.getMethod("run", String.class, String.class, String[].class)
                    .invoke(null, "function reverseText(a){return a.split('').reverse().join('');}",
                            "reverseText", new String[]{"TubeBlock"});
            if (!"kcolBebuT".equals(result)) throw new AssertionError("Rhino interpreter failed");
            System.out.println("PASS: Rhino interpreter with JVM-only optimizer, JavaBeans and JSR-223 unavailable (host simulation).");
        }
    }
}
