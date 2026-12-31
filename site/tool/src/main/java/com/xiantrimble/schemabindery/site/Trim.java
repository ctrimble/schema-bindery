package com.xiantrimble.schemabindery.site;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.DocTrees;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.lang.model.element.Modifier;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

/**
 * Shortens a generated class for reading: its types, members and schema annotations, in the words of
 * the source. Imports, Jackson's annotations and method bodies are left out, and a comment stands in
 * for the methods that every class has.
 */
final class Trim {
  private static final int WIDTH = 76;

  /** Annotations that say how the class is bound, not what the schema says. */
  private static final Set<String> BINDING =
      Set.of("SchemaDocument", "JsonSchema", "Dialect", "MatchesSchema");

  /** Members that keep something about the JSON that the schema says nothing of. */
  private static final Set<String> BOOKKEEPING =
      Set.of("Presence", "ExplicitNulls", "UnfitValues");

  private final String source;
  private final Set<String> hidden;
  private final Set<String> kept;
  private final DocTrees trees;
  private final CompilationUnitTree unit;
  private final SourcePositions positions;
  private final List<String> out = new ArrayList<>();

  private Trim(String source, Set<String> hidden, Set<String> kept) throws IOException {
    this.source = source;
    this.hidden = hidden;
    this.kept = kept;
    JavaFileObject file =
        new SimpleJavaFileObject(URI.create("string:///A.java"), JavaFileObject.Kind.SOURCE) {
          @Override
          public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
          }
        };
    JavacTask task =
        (JavacTask)
            ToolProvider.getSystemJavaCompiler()
                .getTask(null, null, d -> {}, List.of("-proc:none"), null, List.of(file));
    this.unit = task.parse().iterator().next();
    this.trees = DocTrees.instance(task);
    this.positions = trees.getSourcePositions();
  }

  /**
   * Shortens a file.
   *
   * @param hidden names of nested types to leave out
   * @param kept names of annotations to keep that are usually left out
   */
  static String trim(String source, Set<String> hidden, Set<String> kept) throws IOException {
    Trim trim = new Trim(source, hidden, kept);
    TreePath root = new TreePath(trim.unit);
    for (Tree type : trim.unit.getTypeDecls()) {
      if (type instanceof ClassTree declared) {
        trim.type(new TreePath(root, declared), declared, 0);
      }
    }
    return String.join("\n", trim.out);
  }

  private void type(TreePath path, ClassTree type, int depth) {
    head(path, type.getModifiers(), depth);
    boolean record = type.getKind() == Tree.Kind.RECORD;
    boolean isEnum = type.getKind() == Tree.Kind.ENUM;
    List<VariableTree> fields = new ArrayList<>();
    List<VariableTree> components = new ArrayList<>();
    List<VariableTree> constants = new ArrayList<>();
    List<MethodTree> methods = new ArrayList<>();
    List<ClassTree> nested = new ArrayList<>();
    for (Tree member : type.getMembers()) {
      if (member instanceof VariableTree field) {
        Set<Modifier> flags = field.getModifiers().getFlags();
        if (isEnum && !flags.contains(Modifier.PRIVATE)) {
          constants.add(field);
        } else if (record && !flags.contains(Modifier.STATIC)) {
          if (shown(field)) {
            components.add(field);
          }
        } else if (!isEnum && shown(field)) {
          fields.add(field);
        }
      } else if (member instanceof MethodTree method) {
        methods.add(method);
      } else if (member instanceof ClassTree inner
          && !inner.getSimpleName().contentEquals("Builder")
          && !hidden.contains(inner.getSimpleName().toString())) {
        nested.add(inner);
      }
    }
    boolean builder = methods.stream().anyMatch(m -> m.getName().contentEquals("toBuilder"));

    String keyword =
        switch (type.getKind()) {
          case RECORD -> "record ";
          case ENUM -> "enum ";
          case INTERFACE -> "interface ";
          default -> "class ";
        };
    StringBuilder start =
        new StringBuilder(flags(type.getModifiers())).append(keyword).append(type.getSimpleName());
    String tail =
        list(type.getKind() == Tree.Kind.INTERFACE ? " extends " : " implements ", type.getImplementsClause())
            + list(" permits ", type.getPermitsClause());
    if (record) {
      components(path, start.append("("), components, depth);
      append(")" + tail + " {");
    } else {
      line(depth, start + tail + " {");
    }

    int body = out.size();
    for (int i = 0; i < constants.size(); i++) {
      VariableTree constant = constants.get(i);
      gap(body);
      head(new TreePath(path, constant), constant.getModifiers(), depth + 1);
      line(depth + 1, constant(constant) + (i + 1 < constants.size() ? "," : ";"));
    }
    for (VariableTree field : fields) {
      gap(body);
      head(new TreePath(path, field), field.getModifiers(), depth + 1);
      String text = text(field);
      line(depth + 1, squeeze(text.substring(afterAnnotations(field.getModifiers(), field))));
    }
    boolean isInterface = type.getKind() == Tree.Kind.INTERFACE;
    boolean text = record && !builder && !fields.isEmpty();
    for (MethodTree method : methods) {
      boolean factory = method.getName().contentEquals("of") && !isEnum;
      if (isInterface || (text && factory)) {
        gap(body);
        String whole = text(method);
        String signature =
            method.getBody() == null
                ? whole
                : whole.substring(0, whole.indexOf('{')).strip() + " { ... }";
        head(new TreePath(path, method), method.getModifiers(), depth + 1);
        line(
            depth + 1,
            squeeze(signature.substring(afterAnnotations(method.getModifiers(), method))));
      }
    }
    String note = note(isEnum, builder, methods);
    if (note != null) {
      gap(body);
      line(depth + 1, "// " + note);
    }
    for (ClassTree inner : nested) {
      gap(body);
      type(new TreePath(path, inner), inner, depth + 1);
    }
    if (out.size() == body) {
      append("}");
    } else {
      line(depth, "}");
    }
  }

  /** Says which methods were left out. */
  private static String note(boolean isEnum, boolean builder, List<MethodTree> methods) {
    List<String> names =
        methods.stream().map(m -> m.getName().toString()).distinct().collect(Collectors.toList());
    if (isEnum) {
      return "json() gives the JSON value, of(...) finds the constant";
    }
    boolean setters = names.stream().anyMatch(n -> n.matches("set[A-Z].*"));
    if (builder && !setters) {
      return "builder() and toBuilder()";
    }
    List<String> extra =
        names.stream().filter(n -> n.matches("(unset|has|as)[A-Z].*") && !n.equals("hashCode")).toList();
    if (setters) {
      return "getters and setters"
          + (extra.isEmpty()
              ? ""
              : ", " + extra.stream().map(n -> n + "()").collect(Collectors.joining(", ")))
          + (builder ? ", builder() and toBuilder()" : "");
    }
    return null;
  }

  private void components(
      TreePath path, StringBuilder start, List<VariableTree> components, int depth) {
    if (components.isEmpty()) {
      line(depth, start.toString());
      return;
    }
    if (components.size() == 1) {
      VariableTree only = components.get(0);
      String one = start + component(only, " ");
      if (depth * 2 + one.length() < WIDTH) {
        line(depth, one);
        return;
      }
    }
    line(depth, start.toString());
    for (int i = 0; i < components.size(); i++) {
      VariableTree component = components.get(i);
      List<String> notes = annotations(component.getModifiers(), depth + 2);
      String joined = String.join(" ", notes);
      if (i > 0 && !notes.isEmpty()) {
        out.add("");
      }
      if (depth * 2 + 4 + joined.length() <= WIDTH && !joined.contains("\n")) {
        if (!joined.isEmpty()) {
          line(depth + 2, joined);
        }
      } else {
        notes.forEach(note -> line(depth + 2, note));
      }
      line(depth + 2, declaration(component) + (i + 1 < components.size() ? "," : ""));
    }
  }

  private String component(VariableTree component, String between) {
    List<String> parts = new ArrayList<>(annotations(component.getModifiers(), 0));
    parts.add(declaration(component));
    return String.join(between, parts);
  }

  private String declaration(VariableTree component) {
    return squeeze(text(component.getType())) + " " + component.getName();
  }

  /** An enum constant without its annotations, such as {@code NEW("new")}. */
  private String constant(VariableTree constant) {
    int from = (int) positions.getStartPosition(unit, constant);
    int at = source.indexOf(constant.getName().toString(), endOfAnnotations(constant.getModifiers(), from));
    int depth = 0;
    boolean quoted = false;
    int i = at;
    for (; i < source.length(); i++) {
      char c = source.charAt(i);
      if (quoted) {
        if (c == '\\') {
          i++;
        } else if (c == '"') {
          quoted = false;
        }
      } else if (c == '"') {
        quoted = true;
      } else if (c == '(') {
        depth++;
      } else if (c == ')') {
        depth--;
      } else if (depth == 0 && (c == ',' || c == ';' || c == '}')) {
        break;
      }
    }
    return squeeze(source.substring(at, i));
  }

  /** The Javadoc and the annotations before a declaration. */
  private void head(TreePath path, ModifiersTree modifiers, int depth) {
    boolean document =
        modifiers.getAnnotations().stream().anyMatch(a -> name(a).equals("SchemaDocument"));
    // The class around a document always has the same comment.
    String doc = document ? null : trees.getDocComment(path);
    if (doc != null) {
      List<String> lines = doc.strip().lines().map(String::strip).toList();
      if (lines.size() == 1) {
        line(depth, "/** " + lines.get(0) + " */");
      } else {
        line(depth, "/**");
        lines.forEach(l -> line(depth, l.isEmpty() ? " *" : " * " + l));
        line(depth, " */");
      }
    }
    annotations(modifiers, depth).forEach(a -> line(depth, a));
  }

  private List<String> annotations(ModifiersTree modifiers, int depth) {
    List<String> found = new ArrayList<>();
    for (AnnotationTree annotation : modifiers.getAnnotations()) {
      String name = name(annotation);
      boolean jackson = name.startsWith("Json") && !name.equals("JsonSchema");
      if (kept.contains(name) || (!jackson && !BINDING.contains(name))) {
        found.add(fold(squeeze(text(annotation)), depth));
      }
    }
    return found;
  }

  /** Breaks a long annotation that holds a list, one entry to a line. */
  private static String fold(String text, int depth) {
    int open = text.indexOf("({");
    if (depth * 2 + text.length() <= WIDTH || open < 0 || !text.endsWith("})")) {
      return text;
    }
    String pad = "  ".repeat(depth);
    StringBuilder folded = new StringBuilder(text.substring(0, open + 2));
    String inside = text.substring(open + 2, text.length() - 2);
    int level = 0;
    boolean quoted = false;
    int from = 0;
    for (int i = 0; i <= inside.length(); i++) {
      char c = i == inside.length() ? ',' : inside.charAt(i);
      if (quoted) {
        if (c == '\\') {
          i++;
        } else if (c == '"') {
          quoted = false;
        }
      } else if (c == '"') {
        quoted = true;
      } else if (c == '(' || c == '{') {
        level++;
      } else if (c == ')' || c == '}') {
        level--;
      } else if (c == ',' && level == 0) {
        folded.append(from == 0 ? "\n" : ",\n").append(pad).append("  ");
        folded.append(inside.substring(from, i).strip());
        from = i + 1;
      }
    }
    return folded.append("\n").append(pad).append("})").toString();
  }

  private boolean shown(VariableTree field) {
    return field.getModifiers().getAnnotations().stream()
        .map(Trim::name)
        .allMatch(name -> kept.contains(name) || !BOOKKEEPING.contains(name));
  }

  private static String name(AnnotationTree annotation) {
    String name = annotation.getAnnotationType().toString();
    return name.substring(name.lastIndexOf('.') + 1);
  }

  private String flags(ModifiersTree modifiers) {
    int start = (int) positions.getStartPosition(unit, modifiers);
    if (start < 0) {
      return "";
    }
    int from = endOfAnnotations(modifiers, start);
    int to = (int) positions.getEndPosition(unit, modifiers);
    String flags = from >= to ? "" : squeeze(source.substring(from, to));
    return flags.isEmpty() ? "" : flags + " ";
  }

  private int endOfAnnotations(ModifiersTree modifiers, int otherwise) {
    int end = otherwise;
    for (AnnotationTree annotation : modifiers.getAnnotations()) {
      end = Math.max(end, (int) positions.getEndPosition(unit, annotation));
    }
    return end;
  }

  private int afterAnnotations(ModifiersTree modifiers, Tree owner) {
    int start = (int) positions.getStartPosition(unit, owner);
    return endOfAnnotations(modifiers, start) - start;
  }

  private String list(String before, List<? extends Tree> types) {
    return types.isEmpty()
        ? ""
        : before + types.stream().map(this::text).collect(Collectors.joining(", "));
  }

  private String text(Tree tree) {
    return source.substring(
        (int) positions.getStartPosition(unit, tree), (int) positions.getEndPosition(unit, tree));
  }

  /** Puts a declaration that the source spreads over lines on one line. */
  private static String squeeze(String text) {
    return text.strip()
        .replaceAll("(?<=[({])\\n\\s*|\\n\\s*(?=[)}])", "")
        .replaceAll("\\n\\s*", " ");
  }

  private void gap(int body) {
    if (out.size() > body) {
      out.add("");
    }
  }

  private void line(int depth, String text) {
    out.add("  ".repeat(depth) + text);
  }

  private void append(String text) {
    out.set(out.size() - 1, out.get(out.size() - 1) + text);
  }
}
