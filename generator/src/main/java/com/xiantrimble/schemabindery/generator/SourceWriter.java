package com.xiantrimble.schemabindery.generator;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.annotation.EnumValue;
import com.xiantrimble.schemabindery.annotation.ExplicitNulls;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.MatchingProperties;
import com.xiantrimble.schemabindery.annotation.OtherProperties;
import com.xiantrimble.schemabindery.annotation.Position;
import com.xiantrimble.schemabindery.annotation.Presence;
import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.annotation.RemainingItems;
import com.xiantrimble.schemabindery.annotation.SchemaDocument;
import com.xiantrimble.schemabindery.annotation.UnfitValues;
import com.xiantrimble.schemabindery.annotation.Union;
import com.xiantrimble.schemabindery.annotation.Value;
import com.xiantrimble.schemabindery.generator.JavaType.Form;
import com.xiantrimble.schemabindery.generator.JavaType.Generated;
import com.xiantrimble.schemabindery.generator.JavaType.Key;
import com.xiantrimble.schemabindery.generator.JavaType.ListOf;
import com.xiantrimble.schemabindery.generator.JavaType.MapOf;
import com.xiantrimble.schemabindery.generator.JavaType.Scalar;
import com.xiantrimble.schemabindery.runtime.Immutable;
import com.xiantrimble.schemabindery.runtime.Mutable;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import com.xiantrimble.schemabindery.runtime.SchemaValue;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.lang.model.element.Modifier;

/** Writes the planned types as Java source. */
final class SourceWriter {
  private static final String JACKSON = "com.fasterxml.jackson.annotation";

  private final Options options;
  private final SchemaStore store;
  private final Shapes shapes;
  private final Map<Key, Object> plans;
  private final Names names;
  private final Metadata metadata;
  private final Linked linked;
  private final ClassName catalog;
  private final boolean records;

  /** The unions that a type implements. */
  private final Map<Key, Set<Key>> interfaces = new HashMap<>();

  /** The classes whose interfaces a class shares. */
  private final Map<Key, List<Key>> bases = new HashMap<>();

  /** The interfaces that some other class shares. */
  private final Set<Key> sharing = new HashSet<>();

  /** Whether what builds on a class from elsewhere can share the interface it has there. */
  private final Map<Key, Boolean> sharedElsewhere = new HashMap<>();

  private final Map<Key, List<Key>> nested = new HashMap<>();

  /** The type that carries the keywords of a schema. */
  private final Map<Location, Key> whole = new HashMap<>();

  SourceWriter(
      Options options,
      SchemaStore store,
      Shapes shapes,
      Map<Key, Object> plans,
      Names names,
      Metadata metadata,
      Linked linked) {
    this.options = options;
    this.store = store;
    this.shapes = shapes;
    this.plans = plans;
    this.names = names;
    this.metadata = metadata;
    this.linked = linked;
    this.catalog = names.catalog();
    this.records = options.style() == Style.RECORDS;
    plans.keySet().stream()
        .filter(key -> !key.part() && !linked.has(key.schema()))
        .forEach(key -> whole.put(key.schema(), key));
  }

  List<GeneratedFile> write() {
    for (Key key : plans.keySet()) {
      if (linked.has(key.schema())) {
        sharedElsewhere.put(key, fits(key));
      }
    }
    List<Key> keys = new ArrayList<>(plans.keySet());
    keys.removeIf(key -> linked.has(key.schema()));
    checkNamesAreFree();
    keys.sort(Comparator.comparing(key -> names.of(key).toString()));
    for (Key key : keys) {
      for (Key base : bases(key)) {
        // A class that is too large for a record has other getters, and so has what builds on it.
        if (!linked.has(base.schema()) && isRecord(base) == records) {
          sharing.add(sharedKey(base));
        }
      }
      if (options.sharedInterfaces()
          && key.form() == Form.SHARED
          && names.containerOf(key) == null
          && isRecord(new Key(key.schema(), Form.OBJECT, false)) == records) {
        sharing.add(key);
      }
    }
    keys.removeIf(key -> key.form() == Form.SHARED && !sharing.contains(key));
    for (Key key : keys) {
      Key container = names.containerOf(key);
      if (container != null) {
        nested.computeIfAbsent(container, k -> new ArrayList<>()).add(key);
      }
    }
    linkUnions(keys);
    Map<String, List<Key>> members = new HashMap<>();
    for (Key key : keys) {
      if (names.containerOf(key) == null) {
        members
            .computeIfAbsent(key.schema().document().uri(), k -> new ArrayList<>())
            .add(key);
      }
    }
    // The root first.
    members
        .values()
        .forEach(
            all -> all.sort(Comparator.comparing(key -> !key.schema().pointer().isEmpty() || key.part())));
    List<GeneratedFile> files = new ArrayList<>();
    for (SchemaStore.Document document : store.documents()) {
      files.add(
          file(names.of(document).packageName(), document(document, members.get(document.uri()))));
    }
    files.add(file(catalog.packageName(), catalogType()));
    files.sort(Comparator.comparing(GeneratedFile::path));
    return files;
  }

  /** Java takes only one of two classes with the same name, so no other set may have these. */
  private void checkNamesAreFree() {
    Set<String> theirs = new HashSet<>();
    linked.documents().forEach(type -> theirs.add(type.getName()));
    for (SchemaStore.Document document : store.documents()) {
      ClassName name = names.of(document);
      if (theirs.contains(name.canonicalName())) {
        throw new JsonException(
            document.uri() + " gives a class " + name.canonicalName()
                + ", and the classes to use have one of the same name");
      }
    }
  }

  /** The class around all the types of a document. */
  private TypeSpec document(SchemaStore.Document document, List<Key> members) {
    AnnotationSpec.Builder annotation =
        AnnotationSpec.builder(SchemaDocument.class)
            .addMember("uri", "$L", Metadata.literal(document.uri()))
            .addMember("draft", "$T.$L", Draft.class, document.location().dialect().draft());
    if (document.assumed()) {
      annotation.addMember("assumed", "true");
    }
    annotation
        .addMember("root", "$T.class", names.of(shapes.rootClass(document.location()).key()))
        .addMember("catalog", "$T.class", catalog);
    TypeSpec.Builder out =
        TypeSpec.classBuilder(names.of(document))
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addJavadoc("The types made from one schema document.\n")
            .addAnnotation(annotation.build())
            .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
    // Inside the file these names mean the nested types, so nothing else may go by them.
    Set<String> visible = new java.util.TreeSet<>();
    Set<Key> seen = new HashSet<>();
    for (Key key : members) {
      visible.add(names.of(key).simpleName());
      visibleNames(key, visible, seen);
      out.addType(type(key, Set.of()));
    }
    return out.alwaysQualify(visible.toArray(String[]::new)).build();
  }

  /** The types inside the unions that a type implements. */
  private void inheritedTypes(Key key, Set<ClassName> out, Set<Key> seen) {
    for (Key union : interfaces.getOrDefault(key, Set.of())) {
      if (seen.add(union)) {
        nested.getOrDefault(union, List.of()).forEach(k -> out.add(names.of(k)));
        inheritedTypes(union, out, seen);
      }
    }
  }

  /** The records around values inside the unions that a type implements. */
  private void inheritedWrappers(Key key, Set<ClassName> out, Set<Key> seen) {
    for (Key union : interfaces.getOrDefault(key, Set.of())) {
      if (seen.add(union)) {
        Set<String> taken = namesIn(union);
        branches(union).stream()
            .filter(branch -> !isDirect(union, branch.type()))
            .map(branch -> "Of" + describe(branch.type()))
            .filter(name -> !taken.contains(name.toLowerCase(Locale.ROOT)))
            .forEach(name -> out.add(names.of(union).nestedClass(name)));
        inheritedWrappers(union, out, seen);
      }
    }
  }

  /** The names of the types nested in a type, or inherited by it or by one of those. */
  private void visibleNames(Key key, Set<String> out, Set<Key> seen) {
    if (!seen.add(key)) {
      return;
    }
    for (Key inner : nested.getOrDefault(key, List.of())) {
      out.add(names.of(inner).simpleName());
      visibleNames(inner, out, seen);
    }
    interfaces.getOrDefault(key, Set.of()).forEach(union -> visibleNames(union, out, seen));
  }

  private static GeneratedFile file(String packageName, TypeSpec type) {
    String folder = packageName.isEmpty() ? "" : packageName.replace('.', '/') + "/";
    String content =
        JavaFile.builder(packageName, type)
            .indent("  ")
            .skipJavaLangImports(true)
            .addFileComment(SchemaFolder.HEADER)
            .build()
            .toString();
    return new GeneratedFile(folder + type.name() + ".java", content);
  }

  private TypeSpec catalogType() {
    List<CodeBlock> documents = new ArrayList<>();
    for (SchemaStore.Document document : store.documents()) {
      documents.add(CodeBlock.of("$T.class", names.of(document)));
    }
    AnnotationSpec.Builder annotation =
        AnnotationSpec.builder(Catalog.class)
            .addMember("value", "{\n$L\n}", CodeBlock.join(documents, ",\n"));
    for (Class<?> other : linked.catalogs()) {
      annotation.addMember("uses", "$T.class", other);
    }
    if (options.strictTypes()) {
      annotation.addMember("strictTypes", "true");
    }
    return TypeSpec.classBuilder(catalog)
        .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
        .addJavadoc("Lists the schema documents that the classes of this set were made from.\n")
        .addAnnotation(annotation.build())
        .addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build())
        .build();
  }

  // Unions

  /** A type can be in a union directly if it is ours, in the same package, and Java allows it. */
  private void linkUnions(List<Key> keys) {
    for (Key key : keys) {
      if (key.form() != Form.UNION) {
        continue;
      }
      for (Shapes.Branch branch : branches(key)) {
        if (branch.type() instanceof Generated generated
            && generated.form() != Form.UNION
            && !linked.has(generated.key().schema())
            && names.of(generated.key()).packageName().equals(names.of(key).packageName())
            && !dependsOn(key, generated.key(), new HashSet<>())) {
          interfaces.computeIfAbsent(generated.key(), k -> new LinkedHashSet<>()).add(key);
        }
      }
    }
  }

  /**
   * The type of the items if a union is one value or a list of such values, or else {@code null}.
   */
  private JavaType item(Key union) {
    Set<JavaType> types = new LinkedHashSet<>();
    branches(union).forEach(branch -> types.add(branch.type()));
    for (JavaType type : types) {
      if (types.size() == 2 && type instanceof ListOf list && types.contains(list.item())) {
        return list.item();
      }
    }
    return null;
  }

  private static MethodSpec asList(TypeName item, CodeBlock list) {
    MethodSpec.Builder out =
        MethodSpec.methodBuilder("asList")
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(ClassName.get(List.class), item));
    return list == null
        ? out.addModifiers(Modifier.ABSTRACT)
            .addJavadoc("The list, or a list of the one value.\n")
            .build()
        : out.addAnnotation(Override.class).addStatement("return $L", list).build();
  }

  /** Whether the header of a type leads back to another one, by supertypes or enclosing types. */
  private boolean dependsOn(Key type, Key on, Set<Key> seen) {
    if (type.equals(on)) {
      return true;
    }
    if (!seen.add(type)) {
      return false;
    }
    Key container = names.containerOf(type);
    if (container != null && dependsOn(container, on, seen)) {
      return true;
    }
    Key own = sharedKey(type);
    if (!type.equals(own) && plans.containsKey(own) && dependsOn(own, on, seen)) {
      return true;
    }
    if (bases(type).stream().anyMatch(base -> dependsOn(sharedKey(base), on, seen))) {
      return true;
    }
    return interfaces.getOrDefault(type, Set.of()).stream()
        .anyMatch(union -> dependsOn(union, on, seen));
  }

  /**
   * The classes that a class or its interface builds on in Java: those whose members have the same
   * names here, unless Java would see a circle in it.
   */
  private List<Key> bases(Key key) {
    if (key.form() == Form.SHARED) {
      return bases(new Key(key.schema(), Form.OBJECT, false));
    }
    List<Key> found = bases.get(key);
    if (found != null) {
      return found;
    }
    if (key.form() != Form.OBJECT || key.part()) {
      return List.of();
    }
    List<Key> out = new ArrayList<>();
    bases.put(key, out);
    Map<String, String> byProperty = new HashMap<>();
    Map<String, String> byName = new HashMap<>();
    for (Generated base : ((Shapes.ObjectPlan) plans.get(key)).bases()) {
      bases(base.key());
      Key shared = sharedKey(base.key());
      if (dependsOn(shared, key, new HashSet<>())
          || dependsOn(shared, sharedKey(key), new HashSet<>())) {
        continue;
      }
      List<Named> theirs = named(base.key());
      if (theirs.stream()
          .allMatch(
              n ->
                  n.name().equals(byProperty.getOrDefault(n.member().name(), n.name()))
                      && n.member().name()
                          .equals(
                              byName.getOrDefault(
                                  n.name().toLowerCase(Locale.ROOT), n.member().name())))) {
        for (Named n : theirs) {
          byProperty.put(n.member().name(), n.name());
          byName.put(n.name().toLowerCase(Locale.ROOT), n.member().name());
        }
        out.add(base.key());
      }
    }
    return out;
  }

  /**
   * The interfaces that a class shares with one it builds on. If that is from elsewhere and has none
   * that fits, they are those of the classes that it builds on itself.
   */
  private List<Key> sharedWith(Key base) {
    if (sharedElsewhere.getOrDefault(base, true)) {
      return List.of(sharedKey(base));
    }
    return bases(base).stream().flatMap(other -> sharedWith(other).stream()).distinct().toList();
  }

  /**
   * Whether the interface of a class from elsewhere asks for the getters that a class here has. It
   * doesn't if only one of them is a record, or if that class was made by another version.
   */
  private boolean fits(Key base) {
    Map<String, TypeName> theirs = linked.sharedMethods(base.schema());
    if (theirs == null) {
      return false;
    }
    Map<String, TypeName> ours = new HashMap<>();
    for (Named named : named(base)) {
      ours.put(getter(named), typeName(named.member().type()));
    }
    return ours.equals(theirs);
  }

  private String getter(Named named) {
    return records ? named.name() : "get" + Names.capital(named.name());
  }

  /** Adds the interfaces that a class shares with the ones it builds on, and they with it. */
  private void share(Key key, TypeSpec.Builder out) {
    if (isRecord(key) != records) {
      return;
    }
    if (sharing.contains(sharedKey(key))) {
      out.addSuperinterface(names.of(sharedKey(key)));
    } else {
      shared(bases(key)).forEach(base -> out.addSuperinterface(names.of(base)));
    }
  }

  private Set<Key> shared(List<Key> bases) {
    Set<Key> out = new LinkedHashSet<>();
    bases.forEach(base -> out.addAll(sharedWith(base)));
    return out;
  }

  @SuppressWarnings("unchecked")
  private List<Shapes.Branch> branches(Key union) {
    return (List<Shapes.Branch>) plans.get(union);
  }

  private boolean isDirect(Key union, JavaType type) {
    return type instanceof Generated generated
        && interfaces.getOrDefault(generated.key(), Set.of()).contains(union);
  }

  private TypeSpec.Builder union(Key key) {
    ClassName self = names.self(key);
    TypeSpec.Builder out =
        start(key, TypeSpec.interfaceBuilder(self).addModifiers(Modifier.SEALED));
    Map<JavaType, ClassName> types = new LinkedHashMap<>();
    List<JavaType> wrapped = new ArrayList<>();
    for (Shapes.Branch branch : branches(key)) {
      if (types.containsKey(branch.type())) {
        continue;
      }
      if (isDirect(key, branch.type())) {
        types.put(branch.type(), names.of(((Generated) branch.type()).key()));
      } else {
        types.put(branch.type(), null);
        wrapped.add(branch.type());
      }
    }
    Set<String> taken = namesIn(key);
    JavaType item = item(key);
    if (item != null) {
      out.addMethod(asList(typeName(item), null));
    }
    Set<TypeName> factories = new HashSet<>();
    for (JavaType type : wrapped) {
      String name = "Of" + describe(type);
      if (!taken.add(name.toLowerCase(Locale.ROOT))) {
        name += "_" + Names.hash(typeName(type).toString());
        taken.add(name.toLowerCase(Locale.ROOT));
      }
      types.put(type, self.nestedClass(name));
      ParameterSpec.Builder component =
          ParameterSpec.builder(typeName(type), "value").addAnnotation(Value.class);
      if (options.jackson()) {
        component.addAnnotation(ClassName.get(JACKSON, "JsonValue"));
      }
      TypeSpec.Builder wrapper =
          TypeSpec.recordBuilder(name)
              .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
              .addJavadoc("A value that is $L.\n", article(type))
              .addAnnotation(origin(key, type))
              .addSuperinterface(self);
      MethodSpec.Builder header = MethodSpec.constructorBuilder().addParameter(component.build());
      if (holdsOthers(type)) {
        Component unfit = unfitComponent("unfitValues");
        header.addParameter(
            ParameterSpec.builder(unfit.type(), unfit.name())
                .addAnnotations(unfit.annotations())
                .build());
        wrapper.addMethod(
            MethodSpec.constructorBuilder()
                .addModifiers(Modifier.PUBLIC)
                .addParameter(typeName(type), "value")
                .addStatement("this(value, $T.of())", Map.class)
                .build());
      }
      wrapper.recordConstructor(header.build());
      mark(wrapper);
      constraint(wrapper);
      if (item != null) {
        wrapper.addMethod(
            asList(
                typeName(item),
                type.equals(item)
                    ? CodeBlock.of("$T.singletonList(value)", Collections.class)
                    : CodeBlock.of("value")));
      }
      out.addType(wrapper.build());
      TypeName raw =
          typeName(type) instanceof ParameterizedTypeName p ? p.rawType() : typeName(type);
      if (factories.add(raw)) {
        out.addMethod(
            MethodSpec.methodBuilder("of")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .returns(self)
                .addParameter(typeName(type), "value")
                .addStatement("return new $T(value)", self.nestedClass(name))
                .build());
      }
    }
    List<CodeBlock> branches = new ArrayList<>();
    for (Shapes.Branch branch : branches(key)) {
      AnnotationSpec.Builder entry =
          AnnotationSpec.builder(Union.Branch.class)
              .addMember("type", "$T.class", types.get(branch.type()));
      if (!branch.when().isEmpty()) {
        entry.addMember("when", "$S", branch.when().get(0));
      }
      if (!branch.at().isEmpty()) {
        entry.addMember("at", "$L", Metadata.literal(branch.at()));
      }
      branches.add(CodeBlock.of("$L", entry.build()));
    }
    out.addAnnotation(
        AnnotationSpec.builder(Union.class)
            .addMember("value", "{\n$L\n}", CodeBlock.join(branches, ",\n"))
            .build());
    types.values().forEach(out::addPermittedSubclass);
    return out;
  }

  /** A word for a type, used in the names of the records around it. */
  private String describe(JavaType type) {
    if (type instanceof Scalar scalar) {
      return switch (scalar) {
        case STRING -> "String";
        case BOOLEAN -> "Boolean";
        case INTEGER, LONG, BIG_INTEGER -> "Integer";
        case DECIMAL -> "Number";
      };
    }
    if (type instanceof ListOf list) {
      return list.item() instanceof JavaType.Any ? "List" : describe(list.item()) + "List";
    }
    if (type instanceof MapOf map) {
      return map.value() instanceof JavaType.Any ? "Map" : describe(map.value()) + "Map";
    }
    if (type instanceof Generated generated) {
      return names.of(generated.key()).simpleName();
    }
    return "Any";
  }

  private static String article(JavaType type) {
    if (type instanceof Scalar scalar) {
      return switch (scalar) {
        case STRING -> "a string";
        case BOOLEAN -> "true or false";
        case INTEGER, LONG, BIG_INTEGER -> "an integer";
        case DECIMAL -> "a number";
      };
    }
    return type instanceof ListOf ? "a list" : type instanceof MapOf ? "a map" : "another type";
  }

  // Types

  /**
   * Writes a type.
   *
   * @param around the names that the types around it inherit
   */
  private TypeSpec type(Key key, Set<String> around) {
    Set<ClassName> types = new HashSet<>();
    inheritedTypes(key, types, new HashSet<>());
    Set<String> inherited = new HashSet<>(around);
    types.forEach(type -> inherited.add(type.simpleName()));
    inheritedWrappers(key, types, new HashSet<>());
    Set<ClassName> inside = new HashSet<>();
    nested.getOrDefault(key, List.of()).forEach(inner -> inside.add(names.of(inner)));
    Set<String> hidden = new HashSet<>(inherited);
    inside.forEach(type -> hidden.add(type.simpleName()));
    if (hasBuilder(key)) {
      hidden.add("Builder");
      inside.add(names.of(key).nestedClass(ownName(key, "Builder")));
      if (options.builders() == Builders.STAGED) {
        hidden.add("Stages");
        inside.add(names.of(key).nestedClass(ownName(key, "Stages")));
      }
    }
    // JavaPoet writes the header of a record before it looks at the types inside.
    names.enter(key, hidden, types, isRecord(key) ? inside : Set.of());
    TypeSpec.Builder out =
        switch (key.form()) {
          case OBJECT -> isRecord(key) ? recordObject(key) : object(key);
          case TUPLE -> isRecord(key) ? recordTuple(key) : tuple(key);
          case ENUM -> enumeration(key);
          case TEXT -> text(key);
          case UNION -> union(key);
          case WRAPPER -> isRecord(key) ? recordWrapper(key) : wrapper(key);
          case SHARED -> shared(key);
        };
    out.addModifiers(Modifier.PUBLIC, Modifier.STATIC);
    Set<Key> unions = interfaces.getOrDefault(key, Set.of());
    unions.stream()
        .map(names::of)
        .sorted(Comparator.comparing(ClassName::toString))
        .forEach(out::addSuperinterface);
    if (key.form() != Form.SHARED) {
      mark(out);
    }
    if (unions.stream().anyMatch(union -> item(union) != null)) {
      // It can only be the item. The list has a record around it.
      out.addMethod(asList(names.self(key), CodeBlock.of("$T.of(this)", List.class)));
    }
    if (!unions.isEmpty()
        && key.form() != Form.ENUM
        && key.form() != Form.TEXT
        && !isRecord(key)) {
      out.addModifiers(Modifier.NON_SEALED);
    }
    names.leave();
    nested.getOrDefault(key, List.of()).forEach(inner -> out.addType(type(inner, inherited)));
    return out.build();
  }

  /**
   * Lets Jakarta Validation check a class. Interfaces go without: a class would be checked once more
   * for each of them.
   */
  private void constraint(TypeSpec.Builder out) {
    if (options.validation()) {
      out.addAnnotation(ClassName.get("com.xiantrimble.schemabindery.validation", "MatchesSchema"));
    }
  }

  /**
   * Marks a type, so that JSON-B finds the adapter for it. JSON-B only knows adapters for a type, and
   * looks at the interfaces that a class itself names, not at those above them.
   */
  private void mark(TypeSpec.Builder out) {
    if (options.jsonb()) {
      out.addSuperinterface(SchemaValue.class);
    }
  }

  /** Says which schema a type comes from. Every type but the builders has this. */
  private static AnnotationSpec.Builder origin(Location from) {
    AnnotationSpec.Builder schema = AnnotationSpec.builder(JsonSchema.class);
    if (!from.pointer().isEmpty()) {
      schema.addMember("at", "$L", Metadata.literal(from.pointer()));
    }
    Draft draft = from.dialect().draft();
    if (draft != from.document().location().dialect().draft()) {
      schema.addMember("draft", "$T.$L", Draft.class, draft);
    }
    return schema;
  }

  /**
   * Where the record around a union's option comes from: the option, or the whole union's schema if
   * no option stands for this type alone. Either way the union has the keywords.
   */
  private AnnotationSpec origin(Key union, JavaType type) {
    List<Shapes.Branch> own = branches(union).stream().filter(b -> b.type().equals(type)).toList();
    String at = own.get(0).at();
    if (own.size() > 1
        || at.isEmpty()
        || branches(union).stream().filter(b -> b.at().equals(at)).count() > 1) {
      return origin(union.schema()).addMember("part", "true").build();
    }
    return origin(store.child(union.schema(), at)).addMember("part", "true").build();
  }

  /** Starts a type with its documentation and the annotations that hold its schema. */
  private TypeSpec.Builder start(Key key, TypeSpec.Builder out) {
    AnnotationSpec.Builder schema = origin(key.schema());
    if (key.part()) {
      schema.addMember("part", "true");
    }
    out.addAnnotation(schema.build());
    if (key.form() != Form.UNION) {
      constraint(out);
    }
    if (!key.part()) {
      out.addAnnotations(
          metadata.of(key.schema(), membersHoldProperties(key) ? Set.of("properties") : Set.of()));
      documentation(key.schema()).ifPresent(out::addJavadoc);
    }
    return out;
  }

  /** True when the class's own members carry everything under {@code properties}. */
  private static boolean membersHoldProperties(Key key) {
    if (key.form() != Form.OBJECT || key.part()) {
      return false;
    }
    return key.schema().map().get("properties") instanceof Map<?, ?> properties
        && !properties.isEmpty()
        && !Facts.referenceStandsAlone(key.schema())
        && properties.values().stream().allMatch(v -> v instanceof Map || v instanceof Boolean);
  }

  private static java.util.Optional<CodeBlock> documentation(Location schema) {
    if (schema == null || schema.map() == null) {
      return java.util.Optional.empty();
    }
    StringBuilder out = new StringBuilder();
    for (String keyword : List.of("title", "description")) {
      if (schema.map().get(keyword) instanceof String text && !text.isBlank()) {
        out.append(out.isEmpty() ? "" : "\n\n<p>").append(text.strip());
      }
    }
    if (out.isEmpty()) {
      return java.util.Optional.empty();
    }
    String safe =
        out.toString()
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace("\n\n&lt;p>", "\n\n<p>")
            .replace("@", "&#64;")
            .replace("*/", "*&#47;")
            .replace("\\", "&#92;")
            .replaceAll("[\\p{Cntrl}&&[^\\n]]|\\p{Cs}", " ");
    return java.util.Optional.of(CodeBlock.of("$L\n", safe));
  }

  // Classes with members

  /** A member with its Java name. */
  private record Named(String name, Shapes.Member member) {}

  private List<Named> named(List<Shapes.Member> members, Set<String> reserved, boolean tuple) {
    Map<Shapes.Member, String> plain = new HashMap<>();
    for (Shapes.Member member : members) {
      String name;
      if (tuple) {
        Object title =
            member.schema() == null || member.schema().map() == null
                ? null
                : member.schema().map().get("title");
        name =
            title instanceof String text
                ? Names.memberName(text)
                : "item" + (Integer.parseInt(member.name()) + 1);
      } else {
        name = Names.memberName(member.name());
      }
      plain.put(member, name);
    }
    Map<Shapes.Member, String> settled =
        Names.settle(
            members,
            member -> member,
            plain::get,
            member -> member.name().equals(plain.get(member)) ? 0 : 1,
            Shapes.Member::name);
    List<Named> out = new ArrayList<>();
    for (Shapes.Member member : members) {
      String name = records ? Names.componentName(settled.get(member)) : settled.get(member);
      if (reserved.contains(name.toLowerCase(Locale.ROOT))) {
        name += "_" + Names.hash(member.name());
      }
      out.add(new Named(name, member));
    }
    return out;
  }

  /** The members of a class with their names. What it shares with a base has the same name in both. */
  private List<Named> named(Key key) {
    List<Shapes.Member> members = ((Shapes.ObjectPlan) plans.get(key)).members();
    Map<String, String> settled = new HashMap<>();
    Set<String> reserved = new HashSet<>();
    for (Key base : bases(key)) {
      for (Named theirs : named(base)) {
        settled.put(theirs.member().name(), theirs.name());
        reserved.add(theirs.name().toLowerCase(Locale.ROOT));
      }
    }
    List<Shapes.Member> own =
        members.stream().filter(member -> !settled.containsKey(member.name())).toList();
    named(own, reserved, false).forEach(n -> settled.put(n.member().name(), n.name()));
    return members.stream().map(member -> new Named(settled.get(member.name()), member)).toList();
  }

  /** Names for the maps, chosen after the properties have theirs. The last map has no pattern. */
  private Map<String, String> mapNames(Key key) {
    Shapes.ObjectPlan plan = (Shapes.ObjectPlan) plans.get(key);
    Set<String> taken = new HashSet<>();
    named(key).forEach(member -> taken.add(member.name().toLowerCase(Locale.ROOT)));
    Map<String, String> out = new LinkedHashMap<>();
    for (Shapes.Matching matching : plan.matching()) {
      String word = matching.pattern().replaceAll("\\\\.|\\[[^]]*]|\\([^)]*\\)", " ");
      String name = word.replaceAll("[^A-Za-z0-9]", "").isEmpty()
          ? "matchingProperties"
          : Names.memberName(word) + "Properties";
      if (!taken.add(name.toLowerCase(Locale.ROOT))) {
        name += "_" + Names.hash(matching.pattern());
      }
      out.put(matching.pattern(), name);
    }
    if (!(plan.others() instanceof JavaType.Never)) {
      String name = "otherProperties";
      if (!taken.add(name.toLowerCase(Locale.ROOT))) {
        name += "_" + Names.hash(name);
      }
      out.put(null, name);
    }
    return out;
  }

  private TypeSpec.Builder object(Key key) {
    Shapes.ObjectPlan plan = (Shapes.ObjectPlan) plans.get(key);
    ClassName self = names.self(key);
    TypeSpec.Builder out = start(key, TypeSpec.classBuilder(self));
    jacksonClass(out);
    share(key, out);
    List<Named> members = named(key);
    List<String> fields = new ArrayList<>();
    List<MethodSpec> methods = new ArrayList<>();
    for (Named named : members) {
      Shapes.Member member = named.member();
      FieldSpec.Builder field =
          FieldSpec.builder(typeName(member.type()), named.name(), Modifier.PRIVATE);
      propertyAnnotations(member).forEach(field::addAnnotation);
      CodeBlock preset = member.required() ? preset(member) : null;
      if (preset != null) {
        field.initializer(preset);
      }
      out.addField(field.build());
      fields.add(named.name());
      addPresence(out, named, member.name(), member.nullable() && !member.required(), fields);
      accessors(named, member.nullable() && !member.required(), methods);
    }
    Map<String, String> maps = mapNames(key);
    for (Shapes.Matching matching : plan.matching()) {
      addMap(
          out,
          methods,
          fields,
          maps.get(matching.pattern()),
          matching.value(),
          AnnotationSpec.builder(MatchingProperties.class)
              .addMember("value", "$L", Metadata.literal(matching.pattern()))
              .build(),
          CodeBlock.of(
              "The properties whose names match <code>$L</code>.\n", html(matching.pattern())),
          false);
    }
    if (maps.containsKey(null)) {
      addMap(
          out,
          methods,
          fields,
          maps.get(null),
          plan.others(),
          AnnotationSpec.builder(OtherProperties.class).build(),
          CodeBlock.of("The properties that have no member of their own.\n"),
          options.jackson() && plan.matching().isEmpty());
    }
    methods.forEach(out::addMethod);
    Set<String> taken = new HashSet<>();
    members.forEach(member -> taken.add(member.name().toLowerCase(Locale.ROOT)));
    maps.values().forEach(name -> taken.add(name.toLowerCase(Locale.ROOT)));
    addUnfit(out, fields, unfitName(taken));
    if (!plan.matching().isEmpty()) {
      emptyConstructor(out);
      needsModule(out, self);
    }
    if (hasBuilder(key)) {
      builder(out, key, objectComponents(key), null);
    }
    common(out, self, fields);
    return out;
  }

  private List<AnnotationSpec> propertyAnnotations(Shapes.Member member) {
    List<AnnotationSpec> out = new ArrayList<>();
    AnnotationSpec.Builder property =
        AnnotationSpec.builder(Property.class)
            .addMember("value", "$L", Metadata.literal(member.name()));
    if (!member.from().isEmpty()) {
      property.addMember("from", "$L", Metadata.literal(member.from()));
    }
    if (!member.also().isEmpty()) {
      property.addMember("also", Metadata.strings(member.also()));
    }
    if (member.nullable()) {
      property.addMember("nullable", "true");
    }
    out.add(property.build());
    if (options.jackson()) {
      out.add(
          AnnotationSpec.builder(ClassName.get(JACKSON, "JsonProperty"))
              .addMember("value", "$L", Metadata.literal(member.name()))
              .build());
    }
    out.addAll(keywords(member));
    return out;
  }

  private List<AnnotationSpec> positionAnnotations(Shapes.Member member) {
    List<AnnotationSpec> out = new ArrayList<>();
    AnnotationSpec.Builder position =
        AnnotationSpec.builder(Position.class).addMember("value", "$L", member.name());
    if (member.nullable()) {
      position.addMember("nullable", "true");
    }
    out.add(position.build());
    out.addAll(keywords(member));
    return out;
  }

  private static String html(String text) {
    return text.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace("@", "&#64;")
        .replace("*/", "*&#47;")
        .replace("\\", "&#92;")
        .replaceAll("[\\p{Cntrl}\\p{Cs}]", " ");
  }

  private void addMap(
      TypeSpec.Builder out,
      List<MethodSpec> methods,
      List<String> fields,
      String name,
      JavaType value,
      AnnotationSpec annotation,
      CodeBlock documentation,
      boolean jacksonAny) {
    TypeName type = typeName(new MapOf(value instanceof JavaType.Never ? JavaType.ANY : value));
    FieldSpec.Builder field =
        FieldSpec.builder(type, name, Modifier.PRIVATE)
            .addAnnotation(annotation)
            .initializer("new $T<>()", LinkedHashMap.class);
    MethodSpec.Builder getter =
        MethodSpec.methodBuilder("get" + Names.capital(name))
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc(documentation)
            .returns(type)
            .addStatement("return $N", name);
    if (jacksonAny) {
      field.addAnnotation(ClassName.get(JACKSON, "JsonAnySetter"));
      getter.addAnnotation(ClassName.get(JACKSON, "JsonAnyGetter"));
    }
    out.addField(field.build());
    fields.add(name);
    methods.add(getter.build());
    methods.add(setter(name, type, false));
  }

  private static final CodeBlock UNFIT_NOTE =
      CodeBlock.of(
          "What the JSON has that fits no other member, by its JSON Pointer from here. It is written"
              + " back,\nunless there is something else in its place by then.\n");

  private static String unfitName(Set<String> taken) {
    return taken.contains("unfitvalues") ? "unfitValues_" + Names.hash("") : "unfitValues";
  }

  /** Adds the map for what doesn't fit. It counts when objects are compared. */
  private void addUnfit(TypeSpec.Builder out, List<String> fields, String name) {
    TypeName type = typeName(new MapOf(JavaType.ANY));
    FieldSpec.Builder field =
        FieldSpec.builder(type, name, Modifier.PRIVATE)
            .addAnnotation(UnfitValues.class)
            .initializer("$T.of()", Map.class);
    out.addField(field.build());
    fields.add(name);
    out.addMethod(
        MethodSpec.methodBuilder("get" + Names.capital(name))
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc(UNFIT_NOTE)
            .returns(type)
            .addStatement("return $N", name)
            .build());
    out.addMethod(setter(name, type, false));
  }

  private Component unfitComponent(String name) {
    List<AnnotationSpec> annotations = new ArrayList<>();
    annotations.add(AnnotationSpec.builder(UnfitValues.class).build());
    if (options.jackson()) {
      annotations.add(AnnotationSpec.builder(ClassName.get(JACKSON, "JsonIgnore")).build());
    }
    return new Component(
        name, typeName(new MapOf(JavaType.ANY)), annotations, "mapOrEmpty", null, null, null, false);
  }

  private List<AnnotationSpec> keywords(Shapes.Member member) {
    if (member.schema() == null) {
      return List.of();
    }
    Key own = whole.get(member.schema());
    if (own != null) {
      return List.of(Metadata.reference(names.reference(own)));
    }
    return metadata.of(member.schema(), Set.of());
  }

  /** The value of a required property that allows only one. */
  private CodeBlock preset(Shapes.Member member) {
    Object value =
        member.schema() == null || !(member.type() instanceof Scalar)
            ? null
            : shapes.constant(member.schema());
    if (value instanceof String text) {
      return CodeBlock.of("$L", Metadata.literal(text));
    }
    if (value instanceof Boolean) {
      return CodeBlock.of("$L", value);
    }
    if (value instanceof BigDecimal number && member.type() == Scalar.LONG) {
      return CodeBlock.of("$LL", number.longValueExact());
    }
    return null;
  }

  private static void addPresence(
      TypeSpec.Builder out, Named named, String jsonName, boolean needed, List<String> fields) {
    if (needed) {
      out.addField(
          FieldSpec.builder(boolean.class, named.name() + "Present", Modifier.PRIVATE)
              .addAnnotation(
                  AnnotationSpec.builder(Presence.class)
                      .addMember("value", "$L", Metadata.literal(jsonName))
                      .build())
              .build());
      fields.add(named.name() + "Present");
    }
  }

  private void accessors(Named named, boolean presence, List<MethodSpec> methods) {
    String name = named.name();
    String capital = Names.capital(name);
    TypeName type = typeName(named.member().type());
    boolean deprecated =
        named.member().schema() != null
            && named.member().schema().map() != null
            && Boolean.TRUE.equals(named.member().schema().map().get("deprecated"));
    MethodSpec.Builder getter =
        MethodSpec.methodBuilder("get" + capital)
            .addModifiers(Modifier.PUBLIC)
            .returns(type)
            .addStatement("return $N", name);
    documentation(named.member().schema()).ifPresent(getter::addJavadoc);
    MethodSpec setter = setter(name, type, presence);
    if (deprecated) {
      getter.addAnnotation(Deprecated.class);
      setter = setter.toBuilder().addAnnotation(Deprecated.class).build();
    }
    methods.add(getter.build());
    methods.add(setter);
    if (presence) {
      methods.add(
          MethodSpec.methodBuilder("has" + capital)
              .addModifiers(Modifier.PUBLIC)
              .addJavadoc("True when the JSON has this property, even if it is {@code null}.\n")
              .returns(boolean.class)
              .addStatement("return $NPresent", name)
              .build());
      methods.add(
          MethodSpec.methodBuilder("unset" + capital)
              .addModifiers(Modifier.PUBLIC)
              .addJavadoc("Leaves this property out of the JSON.\n")
              .addStatement("this.$N = null", name)
              .addStatement("this.$NPresent = false", name)
              .build());
    }
  }

  private static MethodSpec setter(String name, TypeName type, boolean presence) {
    MethodSpec.Builder out =
        MethodSpec.methodBuilder("set" + Names.capital(name))
            .addModifiers(Modifier.PUBLIC)
            .addParameter(type, name)
            .addStatement("this.$N = $N", name, name);
    if (presence) {
      out.addStatement("this.$NPresent = true", name);
    }
    return out.build();
  }

  /** What a tuple's members can't be called. */
  private static final Set<String> TUPLE_NAMES = Set.of("remainingitems", "unfitvalues");

  private TypeSpec.Builder tuple(Key key) {
    Shapes.TuplePlan plan = (Shapes.TuplePlan) plans.get(key);
    ClassName self = names.self(key);
    TypeSpec.Builder out = start(key, TypeSpec.classBuilder(self));
    jacksonClass(out);
    List<String> fields = new ArrayList<>();
    List<MethodSpec> methods = new ArrayList<>();
    List<Named> members = named(plan.positions(), TUPLE_NAMES, true);
    for (Named named : members) {
      Shapes.Member member = named.member();
      FieldSpec.Builder field =
          FieldSpec.builder(typeName(member.type()), named.name(), Modifier.PRIVATE);
      positionAnnotations(member).forEach(field::addAnnotation);
      out.addField(field.build());
      fields.add(named.name());
      addPresence(out, named, member.name(), member.nullable(), fields);
      accessors(named, member.nullable(), methods);
    }
    if (!(plan.rest() instanceof JavaType.Never)) {
      TypeName type = typeName(new ListOf(plan.rest()));
      out.addField(
          FieldSpec.builder(type, "remainingItems", Modifier.PRIVATE)
              .addAnnotation(RemainingItems.class)
              .initializer("new $T<>()", ArrayList.class)
              .build());
      fields.add("remainingItems");
      methods.add(
          MethodSpec.methodBuilder("getRemainingItems")
              .addModifiers(Modifier.PUBLIC)
              .addJavadoc("The items after the ones that have members of their own.\n")
              .returns(type)
              .addStatement("return remainingItems")
              .build());
      methods.add(setter("remainingItems", type, false));
    }
    addUnfit(out, fields, "unfitValues");
    methods.forEach(out::addMethod);
    emptyConstructor(out);
    needsModule(out, self);
    if (hasBuilder(key)) {
      builder(out, key, tupleComponents(key), null);
    }
    common(out, self, fields);
    return out;
  }

  private TypeSpec.Builder wrapper(Key key) {
    JavaType content = (JavaType) plans.get(key);
    TypeName type =
        typeName(content instanceof JavaType.Never ? JavaType.ANY : content);
    ClassName self = names.self(key);
    TypeSpec.Builder out = start(key, TypeSpec.classBuilder(self));
    out.addField(
        FieldSpec.builder(type, "value", Modifier.PRIVATE).addAnnotation(Value.class).build());
    out.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC).build());
    MethodSpec.Builder constructor =
        MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(type, "value")
            .addStatement("this.value = value");
    MethodSpec.Builder getter =
        MethodSpec.methodBuilder("getValue")
            .addModifiers(Modifier.PUBLIC)
            .returns(type)
            .addStatement("return value");
    if (options.jackson()) {
      constructor.addAnnotation(delegating());
      getter.addAnnotation(ClassName.get(JACKSON, "JsonValue"));
    }
    out.addMethod(constructor.build());
    out.addMethod(getter.build());
    out.addMethod(setter("value", type, false));
    List<String> fields = new ArrayList<>(List.of("value"));
    if (holdsOthers(content)) {
      addUnfit(out, fields, "unfitValues");
    }
    common(out, self, fields);
    return out;
  }

  // Records

  /** The most components a record can have, with some room for the ones added here. */
  private static final int MAX_COMPONENTS = 240;

  /**
   * One component of a record.
   *
   * @param needed whether a staged builder asks for it
   */
  private record Component(
      String name,
      TypeName type,
      List<AnnotationSpec> annotations,
      String copy,
      CodeBlock start,
      String trackedAs,
      Location schema,
      boolean needed) {}

  private boolean isRecord(Key key) {
    if (!records) {
      return false;
    }
    return switch (key.form()) {
      case OBJECT -> ((Shapes.ObjectPlan) plans.get(key)).members().size() <= MAX_COMPONENTS;
      case TUPLE -> ((Shapes.TuplePlan) plans.get(key)).positions().size() <= MAX_COMPONENTS;
      case WRAPPER -> true;
      default -> false;
    };
  }

  private static Key sharedKey(Key base) {
    return new Key(base.schema(), Form.SHARED, true);
  }

  /** How a component's value is copied, so that nobody can change it from outside. */
  private static String copy(JavaType type) {
    return type instanceof ListOf ? "list" : type instanceof MapOf ? "map" : null;
  }

  private TypeSpec.Builder recordObject(Key key) {
    Shapes.ObjectPlan plan = (Shapes.ObjectPlan) plans.get(key);
    TypeSpec.Builder out = start(key, TypeSpec.recordBuilder(names.of(key)));
    if (options.jackson()) {
      out.addAnnotation(nonNull());
    }
    share(key, out);
    recordBody(out, key, objectComponents(key), !plan.matching().isEmpty());
    return out;
  }

  /** What a record has as components, and a class as fields. */
  private List<Component> objectComponents(Key key) {
    Shapes.ObjectPlan plan = (Shapes.ObjectPlan) plans.get(key);
    List<Component> components = new ArrayList<>();
    for (Named named : named(key)) {
      Shapes.Member member = named.member();
      CodeBlock preset = member.required() ? preset(member) : null;
      components.add(
          new Component(
              named.name(),
              typeName(member.type()),
              propertyAnnotations(member),
              copy(member.type()),
              preset,
              member.nullable() && !member.required() ? member.name() : null,
              member.schema(),
              member.required() && preset == null));
    }
    Map<String, String> maps = mapNames(key);
    for (Shapes.Matching matching : plan.matching()) {
      components.add(
          mapComponent(
              maps.get(matching.pattern()),
              matching.value(),
              AnnotationSpec.builder(MatchingProperties.class)
                  .addMember("value", "$L", Metadata.literal(matching.pattern()))
                  .build(),
              false));
    }
    if (maps.containsKey(null)) {
      components.add(
          mapComponent(
              maps.get(null),
              plan.others(),
              AnnotationSpec.builder(OtherProperties.class).build(),
              options.jackson() && plan.matching().isEmpty()));
    }
    Set<String> taken = new HashSet<>();
    components.forEach(c -> taken.add(c.name().toLowerCase(Locale.ROOT)));
    components.add(unfitComponent(unfitName(taken)));
    return components;
  }

  private Component mapComponent(
      String name, JavaType value, AnnotationSpec annotation, boolean jacksonAny) {
    List<AnnotationSpec> annotations = new ArrayList<>();
    annotations.add(annotation);
    if (jacksonAny) {
      annotations.add(AnnotationSpec.builder(ClassName.get(JACKSON, "JsonAnySetter")).build());
      annotations.add(AnnotationSpec.builder(ClassName.get(JACKSON, "JsonAnyGetter")).build());
    }
    return new Component(
        name,
        typeName(new MapOf(value instanceof JavaType.Never ? JavaType.ANY : value)),
        annotations,
        "mapOrEmpty",
        null,
        null,
        null,
        false);
  }

  private TypeSpec.Builder recordTuple(Key key) {
    TypeSpec.Builder out = start(key, TypeSpec.recordBuilder(names.of(key)));
    recordBody(out, key, tupleComponents(key), true);
    return out;
  }

  /** What a record has as components, and a class as fields. */
  private List<Component> tupleComponents(Key key) {
    Shapes.TuplePlan plan = (Shapes.TuplePlan) plans.get(key);
    List<Component> components = new ArrayList<>();
    for (Named named : named(plan.positions(), TUPLE_NAMES, true)) {
      Shapes.Member member = named.member();
      components.add(
          new Component(
              named.name(),
              typeName(member.type()),
              positionAnnotations(member),
              copy(member.type()),
              null,
              member.nullable() ? member.name() : null,
              member.schema(),
              member.required()));
    }
    if (!(plan.rest() instanceof JavaType.Never)) {
      components.add(
          new Component(
              "remainingItems",
              typeName(new ListOf(plan.rest())),
              List.of(AnnotationSpec.builder(RemainingItems.class).build()),
              "listOrEmpty",
              null,
              null,
              null,
              false));
    }
    components.add(unfitComponent("unfitValues"));
    return components;
  }

  private TypeSpec.Builder recordWrapper(Key key) {
    JavaType content = (JavaType) plans.get(key);
    TypeSpec.Builder out = start(key, TypeSpec.recordBuilder(names.of(key)));
    ParameterSpec.Builder value =
        ParameterSpec.builder(
                typeName(content instanceof JavaType.Never ? JavaType.ANY : content), "value")
            .addAnnotation(Value.class);
    if (options.jackson()) {
      value.addAnnotation(ClassName.get(JACKSON, "JsonValue"));
    }
    MethodSpec.Builder header = MethodSpec.constructorBuilder().addParameter(value.build());
    MethodSpec.Builder compact = MethodSpec.compactConstructorBuilder().addModifiers(Modifier.PUBLIC);
    if (copy(content) != null) {
      compact.addStatement("value = $T.$L(value)", Immutable.class, copy(content));
    }
    // What makes one from its value alone.
    MethodSpec.Builder creator = compact;
    if (holdsOthers(content)) {
      Component unfit = unfitComponent("unfitValues");
      header.addParameter(
          ParameterSpec.builder(unfit.type(), unfit.name())
              .addAnnotations(unfit.annotations())
              .build());
      compact.addStatement("unfitValues = $T.$L(unfitValues)", Immutable.class, unfit.copy());
      creator =
          MethodSpec.constructorBuilder()
              .addModifiers(Modifier.PUBLIC)
              .addParameter(typeName(content), "value")
              .addStatement("this(value, $T.of())", Map.class);
    }
    if (options.jackson()) {
      creator.addAnnotation(delegating());
    }
    out.recordConstructor(header.build());
    out.addMethod(compact.build());
    if (creator != compact) {
      out.addMethod(creator.build());
    }
    return out;
  }

  /** Whether some of the values in a list or a map could turn out not to fit. */
  private static boolean holdsOthers(JavaType content) {
    return content instanceof ListOf || content instanceof MapOf;
  }

  private static AnnotationSpec delegating() {
    return AnnotationSpec.builder(ClassName.get(JACKSON, "JsonCreator"))
        .addMember("mode", "$T.DELEGATING", ClassName.get(JACKSON, "JsonCreator", "Mode"))
        .build();
  }

  private static AnnotationSpec nonNull() {
    return AnnotationSpec.builder(ClassName.get(JACKSON, "JsonInclude"))
        .addMember("value", "$T.NON_NULL", ClassName.get(JACKSON, "JsonInclude", "Include"))
        .build();
  }

  /** The components, the constructor that copies, and the builder if there is one. */
  private void recordBody(
      TypeSpec.Builder out, Key key, List<Component> members, boolean needsModule) {
    ClassName self = names.self(key);
    List<Component> components = new ArrayList<>(members);
    List<Component> tracked = members.stream().filter(c -> c.trackedAs() != null).toList();
    Set<String> taken = new HashSet<>();
    members.forEach(c -> taken.add(c.name().toLowerCase(Locale.ROOT)));
    String nulls =
        taken.contains("explicitnulls") ? "explicitNulls_" + Names.hash("") : "explicitNulls";
    if (!tracked.isEmpty()) {
      List<AnnotationSpec> annotations = new ArrayList<>();
      annotations.add(
          AnnotationSpec.builder(ExplicitNulls.class)
              .addMember(
                  "value",
                  Metadata.strings(tracked.stream().map(Component::trackedAs).sorted().toList()))
              .build());
      if (options.jackson()) {
        annotations.add(AnnotationSpec.builder(ClassName.get(JACKSON, "JsonIgnore")).build());
      }
      components.add(
          new Component(
              nulls,
              ParameterizedTypeName.get(Set.class, String.class),
              annotations,
              "names",
              null,
              null,
              null,
              false));
    }
    MethodSpec.Builder header = MethodSpec.constructorBuilder();
    MethodSpec.Builder compact = MethodSpec.compactConstructorBuilder().addModifiers(Modifier.PUBLIC);
    boolean copies = false;
    for (Component component : components) {
      header.addParameter(
          ParameterSpec.builder(component.type(), component.name())
              .addAnnotations(component.annotations())
              .build());
      if (component.copy() != null) {
        copies = true;
        compact.addStatement(
            "$N = $T.$L($N)", component.name(), Immutable.class, component.copy(), component.name());
      }
    }
    out.recordConstructor(header.build());
    if (copies) {
      out.addMethod(compact.build());
    }
    if (needsModule) {
      needsModule(out, self);
    }

    if (hasBuilder(key)) {
      builder(out, key, components, tracked.isEmpty() ? null : nulls);
    }
    CodeBlock.Builder notes = CodeBlock.builder();
    for (Component component : components) {
      documentation(component.schema())
          .ifPresent(text -> notes.add("@param $L $L", component.name(), text));
    }
    if (!notes.isEmpty()) {
      out.addJavadoc("\n").addJavadoc(notes.build());
    }
  }

  private boolean hasBuilder(Key key) {
    if (key.form() != Form.OBJECT && key.form() != Form.TUPLE) {
      return false;
    }
    return options.builders() == null ? isRecord(key) : options.builders() != Builders.NONE;
  }

  /**
   * Adds the builder of a record or a class.
   *
   * @param components what the builder sets
   * @param nulls the component of a record that names the explicit nulls, or {@code null} if it has
   *     none
   */
  private void builder(
      TypeSpec.Builder out, Key key, List<Component> components, String nulls) {
    ClassName self = names.self(key);
    boolean record = isRecord(key);
    ClassName builder = names.of(key).nestedClass(ownName(key, "Builder"));
    Map<String, ClassName> stages =
        options.builders() == Builders.STAGED ? stages(key, components) : Map.of();
    MethodSpec.Builder start =
        MethodSpec.methodBuilder("builder")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .returns(stages.values().stream().findFirst().orElse(builder))
            .addStatement("return new $T()", builder);
    if (options.builders() == Builders.STAGED) {
      stagedNote(key, components).ifPresent(start::addJavadoc);
    }
    out.addMethod(start.build());
    MethodSpec.Builder toBuilder =
        MethodSpec.methodBuilder("toBuilder")
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("A builder that starts with these values.\n")
            .returns(builder)
            .addStatement("$T out = new $T()", builder, builder);
    TypeSpec.Builder type =
        TypeSpec.classBuilder(builder).addModifiers(Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL);
    if (!stages.isEmpty()) {
      out.addType(stagesType(key, components, stages, builder));
      type.addSuperinterfaces(stages.values());
      type.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PRIVATE).build());
    }
    MethodSpec.Builder build =
        MethodSpec.methodBuilder("build").addModifiers(Modifier.PUBLIC).returns(self);
    if (!record) {
      build.addStatement("$T out = new $T()", self, self);
    }
    List<MethodSpec> methods = new ArrayList<>();
    for (Component component : components) {
      String name = component.name();
      FieldSpec.Builder field = FieldSpec.builder(component.type(), name, Modifier.PRIVATE);
      if (component.start() != null) {
        field.initializer(component.start());
      }
      if (name.equals(nulls)) {
        type.addField(field.initializer("new $T<>()", java.util.TreeSet.class).build());
        toBuilder.addStatement("out.$N.addAll(this.$N)", name, name);
        continue;
      }
      type.addField(field.build());
      toBuilder.addStatement("out.$N = this.$N", name, name);
      MethodSpec.Builder with =
          MethodSpec.methodBuilder(builderMethod(component))
              .addModifiers(Modifier.PUBLIC)
              .returns(builder)
              .addParameter(component.type(), name)
              .addStatement("this.$N = $N", name, name);
      if (stages.containsKey(name)) {
        with.addAnnotation(Override.class);
      }
      if (component.trackedAs() != null) {
        with.addJavadoc("Passing {@code null} writes a {@code null}. Leave out the call to have none.\n");
      }
      if (component.trackedAs() != null && record) {
        with.beginControlFlow("if ($N == null)", name)
            .addStatement("this.$N.add($L)", nulls, Metadata.literal(component.trackedAs()))
            .nextControlFlow("else")
            .addStatement("this.$N.remove($L)", nulls, Metadata.literal(component.trackedAs()))
            .endControlFlow();
      }
      if (!record) {
        if (component.copy() == null) {
          build.addStatement("out.$N = this.$N", name, name);
        } else {
          build.addStatement(
              "out.$N = $T.$L(this.$N)", name, Mutable.class, component.copy(), name);
        }
        if (component.trackedAs() != null) {
          type.addField(boolean.class, name + "Present", Modifier.PRIVATE);
          toBuilder.addStatement("out.$NPresent = this.$NPresent", name, name);
          with.addStatement("this.$NPresent = true", name);
          build.addStatement("out.$NPresent = this.$NPresent", name, name);
        }
      }
      methods.add(with.addStatement("return this").build());
    }
    methods.forEach(type::addMethod);
    if (record) {
      build.addStatement(
          "return new $T($L)",
          self,
          components.stream()
              .map(c -> CodeBlock.of("$N", c.name()))
              .collect(CodeBlock.joining(", ")));
    } else {
      build.addStatement("return out");
    }
    type.addMethod(build.build());
    out.addMethod(toBuilder.addStatement("return out").build());
    out.addType(type.build());
  }

  /** A name for a type that is added to a class, not one that a type around or inside it has. */
  private String ownName(Key key, String name) {
    Set<String> types = namesIn(key);
    String free = name;
    for (String more = "_"; types.contains(free.toLowerCase(Locale.ROOT)); more += "_") {
      free = names.of(key).simpleName() + name + more;
    }
    return free;
  }

  /** The names that the types around and right inside a type have, and its own, in lower case. */
  private Set<String> namesIn(Key key) {
    Set<String> out = new HashSet<>();
    names.of(key).simpleNames().forEach(name -> out.add(name.toLowerCase(Locale.ROOT)));
    nested.getOrDefault(key, List.of())
        .forEach(k -> out.add(names.of(k).simpleName().toLowerCase(Locale.ROOT)));
    return out;
  }

  /** The builder's method for a component. Java has an equals(Object) of its own. */
  private static String builderMethod(Component component) {
    boolean taken =
        component.name().equals("equals") && component.type().equals(ClassName.OBJECT);
    return taken ? component.name() + "_" : component.name();
  }

  /** The interfaces of a staged builder by the component that each asks for, in order. */
  private Map<String, ClassName> stages(Key key, List<Component> components) {
    ClassName around = names.of(key).nestedClass(ownName(key, "Stages"));
    Map<String, ClassName> out = new LinkedHashMap<>();
    for (Component component : components) {
      if (component.needed()) {
        String name = "Needs" + Names.capital(component.name());
        boolean taken = around.simpleNames().stream().anyMatch(name::equalsIgnoreCase);
        out.put(component.name(), around.nestedClass(taken ? name + "_" : name));
      }
    }
    return out;
  }

  /** What a staged builder can't ask for. */
  private Optional<CodeBlock> stagedNote(Key key, List<Component> components) {
    List<String> missing =
        key.form() == Form.OBJECT ? shapes.requiredElsewhere(key) : List.of();
    if (missing.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        CodeBlock.of(
            "The builder doesn't ask for everything: the schema requires <code>$L</code> and says"
                + " nothing else\nabout it. It goes into one of the maps.\n",
            html(String.join(", ", missing))));
  }

  /**
   * The interfaces of a staged builder. The builder itself is the last stage. It has the methods of
   * all the others too, for {@code toBuilder()}.
   */
  private TypeSpec stagesType(
      Key key, List<Component> components, Map<String, ClassName> stages, ClassName builder) {
    ClassName around = stages.values().iterator().next().enclosingClassName();
    TypeSpec.Builder out =
        TypeSpec.interfaceBuilder(around)
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("What the builder asks for, one after the other.\n");
    List<ClassName> order = new ArrayList<>(stages.values());
    for (Component component : components) {
      ClassName stage = stages.get(component.name());
      if (stage == null) {
        continue;
      }
      int next = order.indexOf(stage) + 1;
      MethodSpec.Builder method =
          MethodSpec.methodBuilder(builderMethod(component))
              .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
              .addParameter(component.type(), component.name())
              .returns(next < order.size() ? order.get(next) : builder);
      documentation(component.schema()).ifPresent(method::addJavadoc);
      out.addType(
          TypeSpec.interfaceBuilder(stage)
              .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
              .addMethod(method.build())
              .build());
    }
    return out.build();
  }

  /** The properties of one type that others build on with {@code allOf}. */
  private TypeSpec.Builder shared(Key key) {
    Shapes.ObjectPlan plan = (Shapes.ObjectPlan) plans.get(key);
    ClassName self = names.of(new Key(key.schema(), Form.OBJECT, false));
    TypeSpec.Builder out =
        TypeSpec.interfaceBuilder(names.of(key))
            .addJavadoc("What {@link $T} shares with the types that build on it.\n", self)
            .addAnnotation(origin(key.schema()).addMember("shared", "true").build());
    Map<String, Set<JavaType>> above = new HashMap<>();
    for (Key base : shared(bases(key))) {
      out.addSuperinterface(names.of(base));
      Key type = new Key(base.schema(), Form.OBJECT, false);
      for (Shapes.Member member : ((Shapes.ObjectPlan) plans.get(type)).members()) {
        above.computeIfAbsent(member.name(), name -> new HashSet<>()).add(member.type());
      }
    }
    for (Named named : named(key)) {
      if (!Set.of(named.member().type()).equals(above.get(named.member().name()))) {
        MethodSpec.Builder accessor =
            MethodSpec.methodBuilder(getter(named))
                .addModifiers(Modifier.PUBLIC, Modifier.ABSTRACT)
                .returns(typeName(named.member().type()));
        documentation(named.member().schema()).ifPresent(accessor::addJavadoc);
        out.addMethod(accessor.build());
      }
    }
    return out;
  }

  private void jacksonClass(TypeSpec.Builder out) {
    if (!options.jackson()) {
      return;
    }
    ClassName visibility = ClassName.get(JACKSON, "JsonAutoDetect", "Visibility");
    out.addAnnotation(
        AnnotationSpec.builder(ClassName.get(JACKSON, "JsonAutoDetect"))
            .addMember("fieldVisibility", "$T.NONE", visibility)
            .addMember("getterVisibility", "$T.NONE", visibility)
            .addMember("isGetterVisibility", "$T.NONE", visibility)
            .addMember("setterVisibility", "$T.NONE", visibility)
            .build());
    out.addAnnotation(nonNull());
  }

  private static void emptyConstructor(TypeSpec.Builder out) {
    out.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC).build());
  }

  /** Makes plain Jackson fail on a class it would get wrong. */
  private void needsModule(TypeSpec.Builder out, ClassName self) {
    if (!options.jackson()) {
      return;
    }
    String message = self.simpleName() + " needs the SchemaModule registered with Jackson";
    out.addMethod(
        MethodSpec.methodBuilder("jacksonNeedsSchemaModule")
            .addModifiers(Modifier.PRIVATE)
            .addAnnotation(ClassName.get(JACKSON, "JsonValue"))
            .returns(Object.class)
            .addStatement("throw new $T($S)", IllegalStateException.class, message)
            .build());
    out.addMethod(
        MethodSpec.methodBuilder("jacksonNeedsSchemaModule")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addAnnotation(delegating())
            .addParameter(Object.class, "json")
            .returns(self)
            .addStatement("throw new $T($S)", IllegalStateException.class, message)
            .build());
  }

  private static void common(TypeSpec.Builder out, ClassName self, List<String> fields) {
    CodeBlock same =
        fields.isEmpty()
            ? CodeBlock.of("true")
            : fields.stream()
                .map(field -> CodeBlock.of("$T.equals(this.$N, that.$N)", Objects.class, field, field))
                .collect(CodeBlock.joining("\n&& "));
    MethodSpec.Builder equals =
        MethodSpec.methodBuilder("equals")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(Override.class)
            .returns(boolean.class)
            .addParameter(Object.class, "other")
            .beginControlFlow("if (this == other)")
            .addStatement("return true")
            .endControlFlow()
            .beginControlFlow("if (other == null || getClass() != other.getClass())")
            .addStatement("return false")
            .endControlFlow();
    if (fields.isEmpty()) {
      equals.addStatement("return true");
    } else {
      equals.addStatement("$T that = ($T) other", self, self);
      equals.addStatement("return $L", same);
    }
    out.addMethod(equals.build());
    CodeBlock values =
        fields.stream().map(field -> CodeBlock.of("$N", field)).collect(CodeBlock.joining(", "));
    out.addMethod(
        MethodSpec.methodBuilder("hashCode")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(Override.class)
            .returns(int.class)
            .addStatement("return $T.hash($L)", Objects.class, values)
            .build());
    CodeBlock.Builder text = CodeBlock.builder().add("return $S", self.simpleName() + "{");
    boolean first = true;
    for (String field : fields) {
      text.add("\n+ $S + $N", (first ? "" : ", ") + field + "=", field);
      first = false;
    }
    out.addMethod(
        MethodSpec.methodBuilder("toString")
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(Override.class)
            .returns(String.class)
            .addStatement("$L\n+ $S", text.build(), "}")
            .build());
  }

  private TypeSpec.Builder enumeration(Key key) {
    ClassName self = names.self(key);
    TypeSpec.Builder out = start(key, TypeSpec.enumBuilder(self));
    List<Object> values = new ArrayList<>((List<?>) plans.get(key));
    values.removeIf(value -> value == null);
    boolean strings = values.stream().allMatch(String.class::isInstance);
    TypeName type = TypeName.get(strings ? String.class : Object.class);
    Map<Object, Location> branches = new HashMap<>();
    values.forEach(value -> branches.put(value, shapes.constantBranch(key.schema(), value)));
    Map<Object, String> constants =
        Names.settle(
            values,
            value -> value,
            value -> constantName(value, branches.get(value)),
            value -> value instanceof String text && text.equals(constantName(text)) ? 0 : 1,
            Metadata::json);
    for (Object value : values) {
      TypeSpec.Builder constant =
          TypeSpec.anonymousClassBuilder("$L", javaValue(value))
              .addAnnotation(
                  AnnotationSpec.builder(EnumValue.class)
                      .addMember("value", Metadata.texts(Metadata.json(value)))
                      .build());
      documentation(branches.get(value)).ifPresent(constant::addJavadoc);
      out.addEnumConstant(constants.get(value), constant.build());
    }
    out.addField(type, "json", Modifier.PRIVATE, Modifier.FINAL);
    out.addMethod(
        MethodSpec.constructorBuilder()
            .addParameter(type, "json")
            .addStatement("this.json = json")
            .build());
    MethodSpec.Builder getter =
        MethodSpec.methodBuilder("json")
            .addModifiers(Modifier.PUBLIC)
            .addJavadoc("The value in JSON.\n")
            .returns(type)
            .addStatement("return json");
    MethodSpec.Builder finder =
        MethodSpec.methodBuilder("of")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addJavadoc("Finds the constant for a value in JSON.\n")
            .addParameter(type, "json")
            .returns(self)
            .beginControlFlow("for ($T constant : values())", self)
            .beginControlFlow(
                strings ? "if (constant.json.equals(json))" : "if ($T.equal(constant.json, json))",
                strings ? new Object[0] : new Object[] {Json.class})
            .addStatement("return constant")
            .endControlFlow()
            .endControlFlow()
            .addStatement(
                "throw new $T($S + json)",
                IllegalArgumentException.class,
                "Not a value of " + self.simpleName() + ": ");
    if (options.jackson()) {
      getter.addAnnotation(ClassName.get(JACKSON, "JsonValue"));
      finder.addAnnotation(ClassName.get(JACKSON, "JsonCreator"));
    }
    out.addMethod(getter.build());
    out.addMethod(finder.build());
    return out;
  }

  /** A string with constants for some of its values. It is a record in both styles. */
  private TypeSpec.Builder text(Key key) {
    ClassName self = names.self(key);
    @SuppressWarnings("unchecked")
    Map<String, Location> known = (Map<String, Location>) plans.get(key);
    TypeSpec.Builder out = start(key, TypeSpec.recordBuilder(self));
    Map<String, String> constants =
        Names.settle(
            List.copyOf(known.keySet()),
            value -> value,
            Names::constantName,
            value -> value.equals(Names.constantName(value)) ? 0 : 1,
            Metadata::json);
    known.forEach(
        (value, branch) -> {
          FieldSpec.Builder constant =
              FieldSpec.builder(
                      self,
                      constants.get(value),
                      Modifier.PUBLIC,
                      Modifier.STATIC,
                      Modifier.FINAL)
                  .initializer("new $T($L)", self, Metadata.literal(value));
          documentation(branch).ifPresent(constant::addJavadoc);
          out.addField(constant.build());
        });
    ParameterSpec.Builder value =
        ParameterSpec.builder(String.class, "value")
            .addAnnotation(AnnotationSpec.builder(Value.class).addMember("nullable", "false").build());
    MethodSpec.Builder compact = MethodSpec.compactConstructorBuilder().addModifiers(Modifier.PUBLIC);
    if (options.jackson()) {
      value.addAnnotation(ClassName.get(JACKSON, "JsonValue"));
      compact.addAnnotation(delegating());
    }
    compact.addStatement("$T.requireNonNull(value, $S)", Objects.class, "value");
    return out.recordConstructor(
            MethodSpec.constructorBuilder().addParameter(value.build()).build())
        .addMethod(compact.build())
        .addMethod(
            MethodSpec.methodBuilder("of")
                .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                .addJavadoc("Any value, known or not. Two with the same text are equal.\n")
                .returns(self)
                .addParameter(String.class, "value")
                .addStatement("return new $T(value)", self)
                .build())
        .addMethod(
            MethodSpec.methodBuilder("toString")
                .addModifiers(Modifier.PUBLIC)
                .addAnnotation(Override.class)
                .returns(String.class)
                .addStatement("return value")
                .build());
  }

  /** A title names what isn't a text, as in {@code {"const": 1, "title": "Low"}}. */
  private static String constantName(Object value, Location branch) {
    if (!(value instanceof String)
        && branch != null
        && branch.map().get("title") instanceof String title
        && title.codePoints().anyMatch(Character::isLetter)) {
      return Names.constantName(title);
    }
    return constantName(value);
  }

  private static String constantName(Object value) {
    if (value instanceof String text) {
      return Names.constantName(text);
    }
    if (value instanceof Boolean) {
      return value.toString().toUpperCase(Locale.ROOT);
    }
    if (value instanceof BigDecimal number) {
      return "VALUE_"
          + number.toPlainString().replace("-", "MINUS_").replace('.', '_');
    }
    return "VALUE_" + Names.hash(Metadata.json(value));
  }

  private static CodeBlock javaValue(Object value) {
    if (value instanceof String text) {
      return CodeBlock.of("$L", Metadata.literal(text));
    }
    if (value instanceof Boolean) {
      return CodeBlock.of("$L", value);
    }
    if (value instanceof BigDecimal number) {
      return CodeBlock.of("new $T($S)", BigDecimal.class, number.toString());
    }
    return CodeBlock.of(
        "$T.parse($L)", Json.class, Metadata.literal(Metadata.json(value)));
  }

  private TypeName typeName(JavaType type) {
    if (type instanceof Scalar scalar) {
      return TypeName.get(
          switch (scalar) {
            case STRING -> String.class;
            case BOOLEAN -> Boolean.class;
            case INTEGER -> Integer.class;
            case LONG -> Long.class;
            case BIG_INTEGER -> BigInteger.class;
            case DECIMAL -> BigDecimal.class;
          });
    }
    if (type instanceof ListOf list) {
      return ParameterizedTypeName.get(ClassName.get(List.class), typeName(list.item()));
    }
    if (type instanceof MapOf map) {
      return ParameterizedTypeName.get(
          ClassName.get(Map.class), ClassName.get(String.class), typeName(map.value()));
    }
    if (type instanceof Generated generated) {
      return names.reference(generated.key());
    }
    return ClassName.get(Object.class);
  }
}
