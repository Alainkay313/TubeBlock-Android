-keepattributes *Annotation*
# NewPipeExtractor uses Rhino reflectively when reading player JavaScript.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
# NewPipe explicitly uses Rhino interpreted mode; its JVM-only optimizer is unused.
-dontwarn jdk.dynalink.**
# Rhino also offers an optional JavaBeans-to-JSON converter. Android has no
# JavaBeans introspector and the app uses the interpreter only.
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor
