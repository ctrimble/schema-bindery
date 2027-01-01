package com.xiantrimble.schemabindery.tests;

import com.xiantrimble.schemabindery.generator.GeneratedFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;

/** Compiles generated files in memory and loads the classes. */
final class Compiled extends ClassLoader {
  private final Map<String, ByteArrayOutputStream> classes = new HashMap<>();

  private Compiled(ClassLoader parent) {
    super(parent);
  }

  static Compiled compile(Collection<GeneratedFile> files) {
    return compile(files, null);
  }

  /** Compiles files that use classes which were compiled before, as in another module. */
  static Compiled compile(Collection<GeneratedFile> files, Compiled before) {
    Compiled out = new Compiled(before == null ? Compiled.class.getClassLoader() : before);
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> problems = new DiagnosticCollector<>();
    List<JavaFileObject> sources = new ArrayList<>();
    for (GeneratedFile file : files) {
      sources.add(
          new SimpleJavaFileObject(
              URI.create("string:///" + file.path()), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
              return file.content();
            }
          });
    }
    JavaFileManager manager =
        new ForwardingJavaFileManager<>(compiler.getStandardFileManager(problems, Locale.ROOT, null)) {
          @Override
          public Iterable<JavaFileObject> list(
              Location location, String packageName, Set<JavaFileObject.Kind> kinds, boolean deep)
              throws IOException {
            List<JavaFileObject> all = new ArrayList<>();
            super.list(location, packageName, kinds, deep).forEach(all::add);
            if (location == StandardLocation.CLASS_PATH) {
              for (ClassLoader at = before; at instanceof Compiled used; at = at.getParent()) {
                used.classes.forEach(
                    (name, bytes) -> {
                      if (name.substring(0, name.lastIndexOf('.')).equals(packageName)) {
                        all.add(new InMemory(name, bytes.toByteArray()));
                      }
                    });
              }
            }
            return all;
          }

          @Override
          public String inferBinaryName(Location location, JavaFileObject file) {
            return file instanceof InMemory inMemory
                ? inMemory.className
                : super.inferBinaryName(location, file);
          }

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
        };
    boolean ok =
        compiler
            .getTask(
                null,
                manager,
                problems,
                List.of("--release", "17", "-proc:none", "-Xmaxerrs", "1000", "-Xlint:-options"),
                null,
                sources)
            .call();
    try {
      manager.close();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    if (!ok) {
      StringBuilder text = new StringBuilder("The generated code doesn't compile:\n");
      problems.getDiagnostics().stream()
          .filter(d -> d.getKind() == javax.tools.Diagnostic.Kind.ERROR)
          .limit(40)
          .forEach(d -> text.append(d).append('\n'));
      throw new AssertionError(text.toString());
    }
    return out;
  }

  /** A class for the compiler to read. */
  private static final class InMemory extends SimpleJavaFileObject {
    private final String className;
    private final byte[] bytes;

    InMemory(String className, byte[] bytes) {
      super(URI.create("bytes:///" + className.replace('.', '/') + ".class"), Kind.CLASS);
      this.className = className;
      this.bytes = bytes;
    }

    @Override
    public InputStream openInputStream() {
      return new ByteArrayInputStream(bytes);
    }
  }

  @Override
  protected Class<?> findClass(String name) throws ClassNotFoundException {
    ByteArrayOutputStream bytes = classes.get(name);
    if (bytes == null) {
      throw new ClassNotFoundException(name);
    }
    return defineClass(name, bytes.toByteArray(), 0, bytes.size());
  }

  /** All classes whose names start with this. */
  List<Class<?>> all(String prefix) {
    return classes.keySet().stream()
        .filter(name -> name.startsWith(prefix))
        .sorted()
        .<Class<?>>map(this::type)
        .toList();
  }

  Class<?> type(String name) {
    try {
      return Class.forName(name, true, this);
    } catch (ClassNotFoundException e) {
      throw new AssertionError(e);
    }
  }
}
