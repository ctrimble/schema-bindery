package com.xiantrimble.schemabindery.site;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

/** Compiles source files in memory and loads the classes. */
final class Compiled extends ClassLoader {
  private final Map<String, ByteArrayOutputStream> classes = new HashMap<>();

  /** Says that the compiler refused the files. */
  static final class Refused extends IllegalStateException {
    /** What the compiler said first. */
    final String first;

    private Refused(List<Diagnostic<? extends JavaFileObject>> errors) {
      super(
          "Doesn't compile:\n"
              + errors.stream().map(Object::toString).collect(Collectors.joining("\n")));
      this.first = errors.get(0).getMessage(Locale.ROOT);
    }
  }

  private Compiled() {
    super(Compiled.class.getClassLoader());
  }

  /** Compiles files, given as text by path. */
  static Compiled compile(Map<String, String> files, String classPath) throws IOException {
    Compiled out = new Compiled();
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> problems = new DiagnosticCollector<>();
    List<JavaFileObject> sources =
        files.entrySet().stream().map(e -> source(e.getKey(), e.getValue())).toList();
    boolean ok;
    try (JavaFileManager manager =
        new ForwardingJavaFileManager<JavaFileManager>(
            compiler.getStandardFileManager(problems, Locale.ROOT, null)) {
          @Override
          public JavaFileObject getJavaFileForOutput(
              Location location, String name, JavaFileObject.Kind kind, FileObject sibling) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            out.classes.put(name, bytes);
            return new SimpleJavaFileObject(URI.create("bytes:///" + name.replace('.', '/')), kind) {
              @Override
              public OutputStream openOutputStream() {
                return bytes;
              }
            };
          }
        }) {
      ok =
          compiler
              .getTask(
                  null,
                  manager,
                  problems,
                  List.of("--release", "17", "-proc:none", "-Xlint:-options", "-cp", classPath),
                  null,
                  sources)
              .call();
    }
    if (!ok) {
      throw new Refused(
          problems.getDiagnostics().stream()
              .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
              .toList());
    }
    return out;
  }

  private static JavaFileObject source(String path, String text) {
    return new SimpleJavaFileObject(
        URI.create("string:///" + path), JavaFileObject.Kind.SOURCE) {
      @Override
      public CharSequence getCharContent(boolean ignoreEncodingErrors) {
        return text;
      }
    };
  }

  @Override
  protected Class<?> findClass(String name) throws ClassNotFoundException {
    ByteArrayOutputStream bytes = classes.get(name);
    if (bytes == null) {
      throw new ClassNotFoundException(name);
    }
    return defineClass(name, bytes.toByteArray(), 0, bytes.size());
  }
}
