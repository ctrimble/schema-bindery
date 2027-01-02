package com.xiantrimble.schemason.runtime;

import com.xiantrimble.schemason.annotation.Draft;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A set of schema documents that can refer to each other.
 *
 * <p>Each resource, meaning a document or a part of one with an address of its own, keeps its own
 * version of JSON Schema. A reference that leads into another resource leads into its rules too.
 *
 * <p>A store can use others. What its own documents don't have is looked up there, so an address
 * means what it means to the store that the reference is in.
 */
public final class SchemaStore {
  /** Documents given by a relative path get an address under this one. */
  static final String LOCAL = "schemas:///";

  private final Map<String, Document> documents = new LinkedHashMap<>();
  private final Map<String, Resource> resources = new HashMap<>();
  private final IdentityHashMap<Object, Location> locations = new IdentityHashMap<>();
  private final Draft defaultDraft;
  private final Map<String, SchemaStore> uses;
  private final Map<String, Document> unindexed = new LinkedHashMap<>();
  private boolean unevaluated;
  private volatile boolean dynamic;

  /** Whether everything that was added is indexed. */
  private volatile boolean indexed;

  private boolean draft4;

  /**
   * Creates an empty store.
   *
   * @param defaultDraft the version of documents that don't name one with {@code $schema}
   */
  public SchemaStore(Draft defaultDraft) {
    this(defaultDraft, Map.of());
  }

  /**
   * Creates an empty store that uses others.
   *
   * @param defaultDraft the version of documents that don't name one with {@code $schema}
   * @param uses the other stores, by a name for messages. Nothing may be added to them later.
   */
  public SchemaStore(Draft defaultDraft, Map<String, SchemaStore> uses) {
    this.defaultDraft = defaultDraft;
    this.uses = new LinkedHashMap<>(uses);
  }

  /** One document of the store. */
  public static final class Document {
    private final String uri;
    private final Object root;
    private final boolean assumed;
    private final boolean metaschema;
    private final Dialect assumedDialect;
    private final SchemaStore store;
    private Location location;

    Document(
        SchemaStore store,
        String uri,
        Object root,
        Draft assumedDraft,
        boolean assumed,
        boolean metaschema) {
      this.store = store;
      this.assumedDialect = Dialect.of(assumedDraft);
      this.uri = uri;
      this.root = root;
      this.assumed = assumed;
      this.metaschema = metaschema;
    }

    /** The address the document was added under. */
    public String uri() {
      return uri;
    }

    /** The document as JSON. */
    public Object root() {
      return root;
    }

    /** Where the document starts. */
    public Location location() {
      store.prepare();
      return location;
    }

    /** True when the document doesn't name its version. */
    public boolean assumed() {
      return assumed;
    }

    /** True for the meta-schemas that come with this library. */
    public boolean metaschema() {
      return metaschema;
    }
  }

  /** A document, or a part of one with an address of its own. */
  static final class Resource {
    final String uri;
    final Location root;
    final Dialect dialect;
    final Map<String, Location> anchors = new HashMap<>();
    final Map<String, Location> dynamicAnchors = new HashMap<>();
    final boolean recursiveAnchor;

    Resource(String uri, Document document, String pointer, Object schema, Dialect dialect) {
      this.uri = uri;
      this.dialect = dialect;
      this.root = new Location(this, document, pointer, schema);
      this.recursiveAnchor =
          schema instanceof Map<?, ?> map
              && dialect.draft() == Draft.DRAFT_2019_09
              && Boolean.TRUE.equals(map.get("$recursiveAnchor"));
    }
  }

  /** A schema in its place. */
  public static final class Location {
    final Resource resource;
    private final Document document;
    private final String pointer;
    private final Object schema;

    Location(Resource resource, Document document, String pointer, Object schema) {
      this.resource = resource;
      this.document = document;
      this.pointer = pointer;
      this.schema = schema;
    }

    /** The document the schema is in. */
    public Document document() {
      return document;
    }

    /** Where in the document, as a JSON Pointer. */
    public String pointer() {
      return pointer;
    }

    /** The schema: a map, or a boolean. */
    public Object schema() {
      return schema;
    }

    /** The schema as a map, or {@code null} if it is a boolean. */
    public Map<String, Object> map() {
      return Json.object(schema);
    }

    /** The rules that apply here. */
    public Dialect dialect() {
      return resource.dialect;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Location that
          && document == that.document
          && pointer.equals(that.pointer);
    }

    @Override
    public int hashCode() {
      return System.identityHashCode(document) * 31 + pointer.hashCode();
    }

    @Override
    public String toString() {
      return document.uri + "#" + pointer;
    }
  }

  /**
   * Adds a document.
   *
   * @param uri its address: absolute, or a path relative to the other documents
   * @param root the document
   */
  public Document add(String uri, Object root) {
    return add(uri, root, defaultDraft);
  }

  /** Adds a document, giving the version to assume if it doesn't name one. */
  public synchronized Document add(String uri, Object root, Draft assumedDraft) {
    if (!Dialect.isSchema(root)) {
      throw new JsonException(uri + " isn't a schema: a schema is an object, true or false");
    }
    if (documents.containsKey(uri)) {
      throw new JsonException("Two documents have the address " + uri);
    }
    Map<String, Object> map = Json.object(root);
    boolean named = map != null && map.get("$schema") instanceof String;
    Document document = new Document(this, uri, root, assumedDraft, !named, false);
    documents.put(uri, document);
    unindexed.put(address(document), document);
    indexed = false;
    return document;
  }

  /** Indexes what was added. A document's own meta-schema goes first, as it may set the rules. */
  synchronized void prepare() {
    while (!unindexed.isEmpty()) {
      prepare(unindexed.keySet().iterator().next());
    }
    indexed = true;
  }

  private void prepare(String address) {
    Document document = unindexed.remove(address);
    if (document == null) {
      return;
    }
    if (document.root instanceof Map<?, ?> map && map.get("$schema") instanceof String name) {
      String meta = Uris.withoutFragment(name);
      for (Map.Entry<String, Document> other : List.copyOf(unindexed.entrySet())) {
        String id = null;
        if (other.getValue().root instanceof Map<?, ?> root) {
          id = root.get("$id") instanceof String i ? i : root.get("id") instanceof String i ? i : null;
        }
        if (meta.equals(other.getKey()) || id != null && meta.equals(Uris.withoutFragment(id))) {
          prepare(other.getKey());
        }
      }
    }
    index(document);
  }

  private static String address(Document document) {
    return Uris.withoutFragment(Uris.resolve(LOCAL, document.uri));
  }

  /** The documents that were added, in the order they were. Those of other stores aren't here. */
  public Collection<Document> documents() {
    return List.copyOf(documents.values());
  }

  /** The document with an address, or {@code null}. */
  public Document document(String uri) {
    return documents.get(uri);
  }

  /** Follows every reference in the documents and lists those that lead nowhere. */
  public synchronized List<String> brokenReferences() {
    prepare();
    List<String> out = new ArrayList<>();
    for (Location at : List.copyOf(locations.values())) {
      if (at.document.metaschema) {
        continue;
      }
      Draft draft = at.dialect().draft();
      List<String> keywords =
          draft == Draft.DRAFT_2020_12
              ? List.of("$ref", "$dynamicRef")
              : draft == Draft.DRAFT_2019_09 ? List.of("$ref", "$recursiveRef") : List.of("$ref");
      for (String keyword : keywords) {
        if (at.map().get(keyword) instanceof String reference) {
          try {
            resolve(at, reference);
          } catch (JsonException e) {
            out.add(e.getMessage());
          }
        }
      }
    }
    out.sort(null);
    return out;
  }

  /** Finds the schema at a pointer into a document. */
  public synchronized Location at(String documentUri, String pointer) {
    prepare();
    Document document = documents.get(documentUri);
    if (document == null) {
      throw new JsonException("There is no document " + documentUri);
    }
    return walk(document.location, pointer);
  }

  /** Finds a schema inside another one, by a pointer that starts at the outer one. */
  public Location child(Location from, String pointer) {
    SchemaStore store = from.document.store;
    synchronized (store) {
      return store.walk(from, pointer);
    }
  }

  /**
   * Follows a reference.
   *
   * @throws JsonException if it leads nowhere
   */
  public Location resolve(Location from, String reference) {
    // No lock is held while another store is asked, except for one that this store uses.
    SchemaStore store = from.document.store;
    synchronized (store) {
      return store.follow(from, reference);
    }
  }

  private Location follow(Location from, String reference) {
    prepare();
    String target = Uris.resolve(from.resource.uri, reference);
    Resource resource = resource(Uris.withoutFragment(target), from, reference);
    if (resource == null) {
      throw new JsonException(
          "The reference " + reference + " at " + from + " leads to "
              + Uris.withoutFragment(target).replaceFirst("^" + LOCAL, "")
              + ", which isn't one of the documents");
    }
    String fragment = Uris.fragment(target);
    if (fragment.isEmpty()) {
      return resource.root;
    }
    if (fragment.startsWith("/")) {
      return child(resource.root, fragment);
    }
    Location location = resource.anchors.get(fragment);
    if (location == null) {
      throw new JsonException(
          "The reference " + reference + " at " + from + " leads to a name that doesn't exist");
    }
    return location;
  }

  /** All places that a dynamic reference could lead to, its starting target first. */
  public synchronized List<Location> dynamicTargets(Location from, String reference) {
    Location start = resolve(from, reference);
    List<Location> out = new ArrayList<>();
    out.add(start);
    boolean recursive = from.dialect().draft() == Draft.DRAFT_2019_09;
    String name = Uris.fragment(reference);
    boolean dynamic =
        recursive ? start.resource.recursiveAnchor : isDynamicTarget(start, name);
    if (dynamic) {
      List<Resource> all = new ArrayList<>();
      collect(all, Collections.newSetFromMap(new IdentityHashMap<>()));
      all.stream()
          .map(r -> recursive ? (r.recursiveAnchor ? r.root : null) : r.dynamicAnchors.get(name))
          .filter(l -> l != null && !out.contains(l))
          .distinct()
          .sorted((a, b) -> a.toString().compareTo(b.toString()))
          .forEach(out::add);
    }
    return out;
  }

  /** Adds the resources of this store and of those it uses. */
  private synchronized void collect(List<Resource> out, Set<SchemaStore> seen) {
    if (seen.add(this)) {
      prepare();
      out.addAll(resources.values());
      uses.values().forEach(store -> store.collect(out, seen));
    }
  }

  static boolean isDynamicTarget(Location start, String name) {
    return start.equals(start.resource.dynamicAnchors.get(name));
  }

  synchronized boolean usesUnevaluated() {
    prepare();
    return unevaluated || uses.values().stream().anyMatch(SchemaStore::usesUnevaluated);
  }

  /** Whether a reference in the documents depends on the schemas that led to it. */
  public boolean usesDynamicReferences() {
    // Asked for every object that is read, so without a lock.
    if (!indexed) {
      prepare();
    }
    if (dynamic) {
      return true;
    }
    for (SchemaStore other : uses.values()) {
      if (other.usesDynamicReferences()) {
        return true;
      }
    }
    return false;
  }

  /** Whether any of the schemas is in draft 4, where 1.0 isn't an integer. */
  synchronized boolean usesDraft4() {
    prepare();
    return draft4 || uses.values().stream().anyMatch(SchemaStore::usesDraft4);
  }

  private Resource resource(String uri, Location from, String reference) {
    Resource found = resources.get(uri);
    if (found != null) {
      return found;
    }
    found = elsewhere(uri, from, reference);
    return found != null ? found : loadMetaschema(uri);
  }

  /**
   * Looks in the stores that this one uses.
   *
   * @throws JsonException if several have something else at the address
   */
  private Resource elsewhere(String uri, Location from, String reference) {
    Resource found = null;
    String name = null;
    for (Map.Entry<String, SchemaStore> other : uses.entrySet()) {
      Resource here = other.getValue().find(uri, from, reference);
      if (here != null && found != null && here != found) {
        throw new JsonException(
            "The reference " + reference + " at " + from + " leads to "
                + uri.replaceFirst("^" + LOCAL, "") + ", and both " + name + " and "
                + other.getKey() + " have that");
      }
      if (here != null && found == null) {
        found = here;
        name = other.getKey();
      }
    }
    return found;
  }

  private synchronized Resource find(String uri, Location from, String reference) {
    prepare();
    Resource found = resources.get(uri);
    // Every store has its own copies of the meta-schemas.
    return found != null && !found.root.document.metaschema
        ? found
        : elsewhere(uri, from, reference);
  }

  private Resource loadMetaschema(String uri) {
    Resource found = resources.get(uri);
    if (found != null) {
      return found;
    }
    String path = uri.replaceFirst("^https?://json-schema\\.org/", "");
    String file = null;
    if (path.matches("draft-0[467]/schema")) {
      file = path.substring(0, 8) + ".json";
    } else if (path.matches("draft/20(19-09|20-12)/(schema|meta/[a-z-]+)")) {
      file = path.substring(6) + ".json";
    }
    if (file == null || path.equals(uri)) {
      return null;
    }
    try (InputStream in = SchemaStore.class.getResourceAsStream("metaschemas/" + file)) {
      if (in == null) {
        return null;
      }
      Object root = Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
      Document document = new Document(this, uri, root, Draft.DRAFT_2020_12, false, true);
      index(document);
      return resources.get(uri);
    } catch (IOException e) {
      throw new JsonException("Could not read the meta-schema " + uri, e);
    }
  }

  private void index(Document document) {
    String address = address(document);
    Dialect dialect = named(document.root, document.assumedDialect);
    String uri = address;
    String id = id(document.root, dialect);
    if (id != null) {
      uri = Uris.withoutFragment(Uris.resolve(address, id));
    }
    Resource resource = new Resource(uri, document, "", document.root, dialect);
    draft4 |= !document.metaschema && dialect.draft() == Draft.DRAFT_4;
    document.location = resource.root;
    register(uri, resource);
    resources.putIfAbsent(address, resource);
    walkSchema(resource.root);
  }

  private void register(String uri, Resource resource) {
    Resource before = resources.putIfAbsent(uri, resource);
    if (before != null && before != resource) {
      throw new JsonException(
          "Two schemas have the address " + uri + ": " + before.root + " and " + resource.root);
    }
  }

  /** The dialect a schema names with {@code $schema}, or the one that applies around it. */
  private Dialect named(Object schema, Dialect around) {
    Map<String, Object> map = Json.object(schema);
    if (map == null || !(map.get("$schema") instanceof String name)) {
      return around;
    }
    Draft draft = Draft.of(name);
    if (draft != null) {
      return Dialect.of(draft);
    }
    // A custom meta-schema: its own version applies, less the vocabularies it doesn't list.
    Resource custom = metaschema(Uris.withoutFragment(name));
    if (custom == null || !(custom.root.schema instanceof Map<?, ?> meta)) {
      return around;
    }
    Dialect base = custom.dialect;
    if (!(meta.get("$vocabulary") instanceof Map<?, ?> vocabulary)
        || !base.from(Draft.DRAFT_2019_09)) {
      return Dialect.of(base.draft());
    }
    String prefix = base.draft().uri().replace("/schema", "/vocab/");
    boolean applicators = vocabulary.containsKey(prefix + "applicator");
    return new Dialect(
        base.draft(),
        applicators,
        vocabulary.containsKey(prefix + "validation"),
        base.draft() == Draft.DRAFT_2019_09
            ? applicators
            : vocabulary.containsKey(prefix + "unevaluated"));
  }

  /** The meta-schema with an address, from here or from the first store in use that has it. */
  private Resource metaschema(String uri) {
    Resource found = resources.get(uri);
    for (SchemaStore other : uses.values()) {
      if (found == null) {
        synchronized (other) {
          other.prepare();
          found = other.metaschema(uri);
        }
      }
    }
    return found;
  }

  /** The address a schema gives itself, or {@code null}. */
  private static String id(Object schema, Dialect dialect) {
    Map<String, Object> map = Json.object(schema);
    if (map == null
        || !(map.get(dialect.idKeyword()) instanceof String id)
        || dialect.refStandsAlone() && map.get("$ref") instanceof String
        || id.isEmpty()
        || id.startsWith("#")) {
      return null;
    }
    return id;
  }

  private void walkSchema(Location at) {
    Map<String, Object> map = at.map();
    if (map == null) {
      return;
    }
    locations.put(map, at);
    Dialect dialect = at.dialect();
    unevaluated |= map.containsKey("unevaluatedProperties") || map.containsKey("unevaluatedItems");
    dynamic |= map.containsKey("$dynamicRef") || map.containsKey("$recursiveRef");
    boolean alone = dialect.refStandsAlone() && map.get("$ref") instanceof String;
    if (!alone) {
      if (dialect.from(Draft.DRAFT_2019_09)) {
        if (map.get("$anchor") instanceof String anchor) {
          at.resource.anchors.putIfAbsent(anchor, at);
        }
        if (dialect.from(Draft.DRAFT_2020_12) && map.get("$dynamicAnchor") instanceof String name) {
          at.resource.anchors.putIfAbsent(name, at);
          at.resource.dynamicAnchors.putIfAbsent(name, at);
        }
      } else if (map.get(dialect.idKeyword()) instanceof String id && id.indexOf('#') >= 0) {
        String anchor = Uris.fragment(id);
        if (!anchor.isEmpty()) {
          at.resource.anchors.putIfAbsent(anchor, at);
        }
      }
    }
    for (Dialect.Child child : dialect.children(map)) {
      enter(at, at.pointer + child.pointer(), child.schema());
    }
  }

  private void enter(Location parent, String pointer, Object schema) {
    // An embedded resource may switch to another version. Without a $schema it keeps the one
    // around it.
    Dialect dialect = named(schema, parent.dialect());
    String id = id(schema, dialect);
    if (id == null) {
      walkSchema(new Location(parent.resource, parent.document, pointer, schema));
      return;
    }
    String uri = Uris.withoutFragment(Uris.resolve(parent.resource.uri, id));
    Resource resource = new Resource(uri, parent.document, pointer, schema, dialect);
    draft4 |= !parent.document.metaschema && dialect.draft() == Draft.DRAFT_4;
    register(uri, resource);
    walkSchema(resource.root);
  }

  private Location walk(Location from, String pointer) {
    if (pointer.isEmpty()) {
      return from;
    }
    Location nearest = from;
    Object value = from.schema;
    for (String token : pointer.substring(1).split("/", -1)) {
      Object next = null;
      Map<String, Object> map = Json.object(value);
      List<Object> list = Json.array(value);
      if (map != null) {
        next = map.get(Dialect.unescape(token));
      } else if (list != null && token.matches("0|[1-9][0-9]{0,8}")) {
        int i = Integer.parseInt(token);
        next = i < list.size() ? list.get(i) : null;
      }
      if (next == null) {
        throw new JsonException("There is nothing at " + pointer + " in " + from);
      }
      value = next;
      Location known = locations.get(value);
      if (known != null) {
        nearest = known;
      }
    }
    if (locations.get(value) != null) {
      return nearest;
    }
    if (!Dialect.isSchema(value)) {
      throw new JsonException("There is no schema at " + pointer + " in " + from);
    }
    Location found =
        new Location(nearest.resource, from.document, from.pointer + pointer, value);
    if (value instanceof Map) {
      // A reference into an unknown keyword makes the value a schema after all.
      enter(nearest, found.pointer, value);
      return locations.get(value);
    }
    return found;
  }
}
