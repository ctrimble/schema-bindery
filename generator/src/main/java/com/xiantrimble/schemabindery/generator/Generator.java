package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.annotation.Draft;
import com.xiantrimble.schemabindery.generator.JavaType.Form;
import com.xiantrimble.schemabindery.generator.JavaType.Generated;
import com.xiantrimble.schemabindery.generator.JavaType.Key;
import com.xiantrimble.schemabindery.generator.JavaType.ListOf;
import com.xiantrimble.schemabindery.generator.JavaType.MapOf;
import com.xiantrimble.schemabindery.runtime.Json;
import com.xiantrimble.schemabindery.runtime.JsonException;
import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Generates Java classes from a set of schema documents.
 *
 * <p>The same documents give the same files, byte for byte. The order the documents are added in,
 * whitespace and the order of keys make no difference, except that members follow the order of
 * {@code properties}.
 */
public final class Generator {
  private final Options options;
  private final Map<String, Object> documents = new TreeMap<>();

  /** Creates a generator. */
  public Generator(Options options) {
    this.options = options;
  }

  /**
   * Adds a document.
   *
   * @param uri its address: absolute, or a path relative to the other documents, with forward
   *     slashes
   * @param json its text
   */
  public Generator add(String uri, String json) {
    return add(uri, Json.parse(json));
  }

  /** Adds a document that is already parsed. See {@link Json} for how it is held. */
  public Generator add(String uri, Object document) {
    if (documents.putIfAbsent(uri, document) != null) {
      throw new IllegalArgumentException("Two documents have the address " + uri);
    }
    return this;
  }

  /**
   * Finds rules that can't all hold: schemas that nothing can match, and properties that can never
   * be there. The files are the same whether there are any or not.
   *
   * <p>Only what is certain is here. The order depends on nothing but the documents.
   */
  public List<Conflict> conflicts() {
    return new Conflicts(store()).find();
  }

  private SchemaStore store() {
    SchemaStore store = new SchemaStore(options.defaultDraft());
    documents.forEach(store::add);
    List<String> broken = store.brokenReferences();
    if (!broken.isEmpty()) {
      throw new JsonException(
          String.join("\n", broken.subList(0, Math.min(10, broken.size())))
              + (broken.size() > 10 ? "\nand " + (broken.size() - 10) + " more" : ""));
    }
    return store;
  }

  /** Generates the files, sorted by path. */
  public List<GeneratedFile> generate() {
    SchemaStore store = store();
    Shapes shapes = new Shapes(store, options);
    Map<Key, Object> plans = plan(store, shapes);
    Names names =
        new Names(
            options.basePackage(),
            store.documents(),
            plans.keySet(),
            (at, pointer) -> option(store, shapes, at, pointer));
    Map<Location, Key> whole = new LinkedHashMap<>();
    plans.keySet().stream().filter(key -> !key.part()).forEach(key -> whole.put(key.schema(), key));
    Map<String, Key> byPlace = new LinkedHashMap<>();
    whole.forEach((location, key) -> byPlace.put(location.toString(), key));
    Metadata metadata =
        new Metadata(
            (at, pointer) -> {
              Key key = byPlace.get(at.document().uri() + "#" + pointer);
              return key == null ? null : names.reference(key);
            });
    return new SourceWriter(options, store, shapes, plans, names, metadata).write();
  }

  /** A word for the alternative at a pointer into the document around a schema. */
  private static String option(SchemaStore store, Shapes shapes, Location at, String pointer) {
    int step = pointer.lastIndexOf('/');
    int keyword = pointer.lastIndexOf('/', step - 1);
    Location owner = store.child(at.document().location(), pointer.substring(0, keyword));
    return shapes.optionName(
        Facts.list(store, owner, pointer.substring(keyword + 1, step)),
        Integer.parseInt(pointer.substring(step + 1)));
  }

  /** The version each document is read as. */
  public Map<String, Draft> drafts() {
    SchemaStore store = new SchemaStore(options.defaultDraft());
    documents.forEach(store::add);
    Map<String, Draft> out = new TreeMap<>();
    store.documents().forEach(d -> out.put(d.uri(), d.location().dialect().draft()));
    return out;
  }

  /** Finds every type that needs a class, starting from the documents and their definitions. */
  private static Map<Key, Object> plan(SchemaStore store, Shapes shapes) {
    Map<Key, Object> plans = new LinkedHashMap<>();
    Deque<Key> todo = new ArrayDeque<>();
    for (SchemaStore.Document document : store.documents()) {
      todo.add(shapes.rootClass(document.location()).key());
      definitions(store, shapes, document.location(), todo);
    }
    while (!todo.isEmpty()) {
      Key key = todo.remove();
      if (plans.containsKey(key)) {
        continue;
      }
      switch (key.form()) {
        case OBJECT -> {
          Shapes.ObjectPlan plan = shapes.objectPlan(key);
          plans.put(key, plan);
          for (Generated base : plan.bases()) {
            todo.add(base.key());
            todo.add(new Key(base.key().schema(), Form.SHARED, true));
          }
          plan.members().forEach(member -> need(member.type(), todo));
          plan.matching().forEach(matching -> need(matching.value(), todo));
          need(plan.others(), todo);
        }
        case TUPLE -> {
          Shapes.TuplePlan plan = shapes.tuplePlan(key);
          plans.put(key, plan);
          plan.positions().forEach(member -> need(member.type(), todo));
          need(plan.rest(), todo);
        }
        case UNION -> {
          List<Shapes.Branch> plan = shapes.branches(key.schema());
          plans.put(key, plan);
          plan.forEach(branch -> need(branch.type(), todo));
        }
        case SHARED -> {
          Shapes.ObjectPlan plan =
              shapes.objectPlan(new Key(key.schema(), Form.OBJECT, false));
          plans.put(key, plan);
          plan.bases()
              .forEach(base -> todo.add(new Key(base.key().schema(), Form.SHARED, true)));
        }
        case TEXT -> plans.put(key, shapes.knownTexts(key.schema()));
        case ENUM -> plans.put(key, shapes.enumValues(key.schema()));
        case WRAPPER -> {
          JavaType type = shapes.content(key.schema());
          plans.put(key, type);
          need(type, todo);
        }
      }
    }
    return plans;
  }

  /** Definitions get their types even when nothing in the documents refers to them. */
  private static void definitions(
      SchemaStore store, Shapes shapes, Location at, Deque<Key> todo) {
    if (at.map() == null) {
      return;
    }
    for (String keyword : List.of("$defs", "definitions")) {
      for (Location definition : Facts.named(store, at, keyword).values()) {
        need(shapes.typeOf(definition), todo);
        definitions(store, shapes, definition, todo);
      }
    }
  }

  private static void need(JavaType type, Deque<Key> todo) {
    if (type instanceof Generated generated) {
      todo.add(generated.key());
    } else if (type instanceof ListOf list) {
      need(list.item(), todo);
    } else if (type instanceof MapOf map) {
      need(map.value(), todo);
    }
  }
}
