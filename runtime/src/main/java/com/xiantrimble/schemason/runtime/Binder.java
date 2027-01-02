package com.xiantrimble.schemason.runtime;

import com.xiantrimble.schemason.annotation.EnumValue;
import com.xiantrimble.schemason.annotation.JsonSchema;
import com.xiantrimble.schemason.annotation.Union;
import com.xiantrimble.schemason.runtime.ClassShape.Member;
import com.xiantrimble.schemason.runtime.TokenReader.Token;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Moves between JSON, held in plain Java values, and objects of generated classes.
 *
 * <p>The modules for Jackson and other frameworks are thin layers over this class.
 *
 * <p>It reads whatever it can. A value that breaks a rule still becomes an object, and {@link
 * #validate} lists what is wrong with it. What a member can't hold, such as a text where a number
 * belongs, leaves the member empty. The object keeps it apart, under its place in the JSON, and
 * writes it back unless something else is there by then. Only a value that is of the wrong kind as a
 * whole, such as a list for a class with properties, stops the reading.
 *
 * <p>On the way out it checks the rules, unless told not to.
 */
public final class Binder {
  private static final ClassValue<ClassShape> SHAPES =
      new ClassValue<>() {
        @Override
        protected ClassShape computeValue(Class<?> type) {
          return new ClassShape(type);
        }
      };

  private static final ClassValue<EnumValues> ENUMS =
      new ClassValue<>() {
        @Override
        protected EnumValues computeValue(Class<?> type) {
          return new EnumValues(type);
        }
      };

  private static final ClassValue<Origin> ORIGINS =
      new ClassValue<>() {
        @Override
        protected Origin computeValue(Class<?> type) {
          if (!isGenerated(type)) {
            return new Origin(null, null);
          }
          SchemaCatalog catalog = SchemaCatalog.containing(type);
          return new Origin(catalog.store(), catalog.location(type));
        }
      };

  /** Where a class of ours comes from. Both are null if it has no schema of its own. */
  private record Origin(SchemaStore store, SchemaStore.Location location) {}

  private final boolean checkOnRead;
  private final boolean checkOnWrite;
  private final Converter converter;

  private Binder(boolean checkOnRead, boolean checkOnWrite, Converter converter) {
    this.checkOnRead = checkOnRead;
    this.checkOnWrite = checkOnWrite;
    this.converter = converter;
  }

  /** A binder that reads what it can, and refuses to write what breaks a rule. */
  public static Binder create() {
    return new Binder(false, true, Converter.NONE);
  }

  /** The same binder, but it refuses to read what breaks a rule, or not. */
  public Binder checkOnRead(boolean check) {
    return new Binder(check, checkOnWrite, converter);
  }

  /** The same binder, but it refuses to write what breaks a rule, or not. */
  public Binder checkOnWrite(boolean check) {
    return new Binder(checkOnRead, check, converter);
  }

  /** The same binder, with help for types it doesn't know. */
  public Binder converter(Converter converter) {
    return new Binder(checkOnRead, checkOnWrite, converter);
  }

  /** Says whether a class was generated from a schema. */
  public static boolean isGenerated(Class<?> type) {
    JsonSchema schema = type.getAnnotation(JsonSchema.class);
    return schema != null && !schema.shared();
  }

  /**
   * Says whether a class is one to read and write with a binder. That is every generated class that
   * holds a value, and the records inside a union, which have no schema of their own.
   */
  public static boolean isBound(Class<?> type) {
    if (isGenerated(type)) {
      return true;
    }
    for (Class<?> parent : type.getInterfaces()) {
      if (type.isRecord() && isGenerated(parent)) {
        return true;
      }
    }
    return type.isAnonymousClass()
        && type.getSuperclass().isEnum()
        && isBound(type.getSuperclass());
  }

  /**
   * Turns JSON into an object of a generated class.
   *
   * @throws MisfitException if the JSON as a whole is of a kind that the class can't hold
   * @throws SchemaViolationException if it breaks the class's schema, and this binder checks that on
   *     reading
   */
  public <T> T read(Object json, Class<T> type) {
    if (checkOnRead) {
      check(json, type);
    }
    return bind(new Source(new TreeReader(json)), type);
  }

  /**
   * Turns the value that a parser is at into an object of a generated class, without putting all of
   * its JSON in memory first. Only what has to be seen whole is: a value with a {@code oneOf} or
   * {@code anyOf} to pick an option of, and what has no type of its own in Java or doesn't fit it.
   *
   * <p>The object is the same as {@link #read(Object, Class)} makes. Afterwards the parser is at
   * the value's last token, also if the value doesn't fit. Only if the parser fails it stays where
   * that was.
   *
   * @throws MisfitException if the JSON as a whole is of a kind that the class can't hold
   * @throws SchemaViolationException if it breaks the class's schema, and this binder checks that on
   *     reading. That takes the whole value.
   *     {@link Validator#tokens(SchemaStore.Location, OnViolation)} checks without it.
   */
  public <T> T readTokens(TokenReader tokens, Class<T> type) {
    return checkOnRead ? read(tokens.value(), type) : bind(new Source(tokens), type);
  }

  /**
   * As {@link #readTokens(TokenReader, Class)}, and checks each token by the class's schema before it
   * is used. What fails is the {@link TokenReader}, with the error that it makes of the {@link
   * SchemaViolationException}. That comes before any other reason to refuse the value.
   *
   * @param onViolation with {@link OnViolation#REPORT} nothing is checked here, as
   *     {@link #validate(Object)} lists what is wrong with the object
   */
  public <T> T readTokens(TokenReader tokens, Class<T> type, OnViolation onViolation) {
    if (onViolation == OnViolation.REPORT) {
      return readTokens(tokens, type);
    }
    SchemaCatalog catalog = SchemaCatalog.containing(type);
    TokenValidator check = catalog.validator().tokens(catalog.location(type), onViolation);
    return readTokens(new CheckedTokens(tokens, check), type);
  }

  private <T> T bind(Source from, Class<T> type) {
    try {
      Object value = bind(from, type, new Spot(type));
      if (value instanceof Misfit misfit) {
        throw misfit.exception();
      }
      return type.cast(value);
    } catch (Refusal e) {
      from.tokens.skipRest();
      throw e.reason;
    } catch (JsonException e) {
      // What is wrong with the rest counts too, above all for who checks it.
      from.tokens.skipRest();
      throw e;
    }
  }

  /** A converter failed. This tells it from a parser that did. */
  private static final class Refusal extends RuntimeException {
    private static final long serialVersionUID = 1L;
    final RuntimeException reason;

    Refusal(RuntimeException reason) {
      super(null, reason, false, false);
      this.reason = reason;
    }
  }

  /**
   * Lists the rules that an object of a generated class breaks, whether it was read or made in Java.
   * What didn't fit when it was read counts as it was in the JSON. An option written inside a union
   * is checked as that union.
   */
  public List<Violation> validate(Object value) {
    Class<?> type = value == null ? null : generatedType(value.getClass());
    if (type == null) {
      throw new JsonException("Only objects of generated classes have a schema to check");
    }
    return validate(value, outermost(type));
  }

  /**
   * Lists the rules that an object breaks as a value of a given generated class. That matters where
   * a union refers to a class that is used on its own too.
   */
  public List<Violation> validate(Object value, Class<?> type) {
    SchemaCatalog catalog = SchemaCatalog.containing(type);
    return catalog.validator().validate(catalog.location(type), unbind(value));
  }

  /** The way through an object of a generated class to what a violation is about. */
  public static List<Step> path(Object value, Violation violation) {
    List<Step> steps = new ArrayList<>();
    Object now = value;
    Object index = null;
    String rest = violation.at();
    while (!rest.isEmpty() && now != null) {
      int end = rest.indexOf('/', 1);
      String token = Dialect.unescape(end < 0 ? rest.substring(1) : rest.substring(1, end));
      if (now instanceof List<?> || now instanceof Map<?, ?>) {
        if (index != null) {
          steps.add(new Step(Step.Kind.ELEMENT, null, index));
        }
        if (now instanceof List<?> list) {
          index = position(token);
          now = position(token) < list.size() ? list.get(position(token)) : null;
        } else {
          index = token;
          now = ((Map<?, ?>) now).get(token);
        }
        rest = end < 0 ? "" : rest.substring(end);
        continue;
      }
      if (!hasMembers(now)) {
        break;
      }
      ClassShape shape = SHAPES.get(now.getClass());
      Member member = shape.whole;
      if (member == null) {
        member = shape.isTuple() ? shape.position(position(token)) : shape.properties.get(token);
        if (member != null) {
          rest = end < 0 ? "" : rest.substring(end);
        } else if (shape.isTuple() && shape.remaining != null) {
          member = shape.remaining;
          rest = "/" + (position(token) - shape.positions.size()) + (end < 0 ? "" : rest.substring(end));
        } else {
          member = shape.mapWith(token, now);
        }
      }
      if (member == null) {
        // It is among what didn't fit, by its place from here.
        if (shape.unfit != null) {
          steps.add(new Step(Step.Kind.MEMBER, shape.unfit.name(), index));
          index = end < 0 ? rest : rest.substring(0, end);
        }
        now = null;
        break;
      }
      steps.add(new Step(Step.Kind.MEMBER, member.name(), index));
      index = null;
      now = member.get(now);
    }
    if (rest.isEmpty() && violation.missing() != null && now != null && hasMembers(now)) {
      Member member = SHAPES.get(now.getClass()).properties.get(violation.missing());
      if (member != null) {
        steps.add(new Step(Step.Kind.MEMBER, member.name(), index));
        return steps;
      }
    }
    if (index != null) {
      boolean object = now != null && hasMembers(now);
      steps.add(new Step(object ? Step.Kind.OBJECT : Step.Kind.ELEMENT, null, index));
    }
    return steps;
  }

  private static boolean hasMembers(Object value) {
    return !(value instanceof Enum) && generatedType(value.getClass()) != null;
  }

  /** The union that an option's schema is written in, or else the class itself. */
  private static Class<?> outermost(Class<?> type) {
    JsonSchema schema = SchemaCatalog.schemaOf(type);
    Class<?> document = SchemaCatalog.documentClassOf(type);
    for (Class<?> parent : type.getInterfaces()) {
      Union union = parent.getAnnotation(Union.class);
      JsonSchema outer = parent.getAnnotation(JsonSchema.class);
      if (union == null || outer == null || SchemaCatalog.documentClassOf(parent) != document) {
        continue;
      }
      for (Union.Branch branch : union.value()) {
        if (branch.type() == type && schema.at().equals(outer.at() + branch.at())) {
          return outermost(parent);
        }
      }
    }
    return type;
  }

  /**
   * Turns an object of a generated class into JSON.
   *
   * @throws SchemaViolationException if the JSON would break the class's schema
   */
  public Object write(Object value) {
    Object json = unbind(value);
    if (checkOnWrite && value != null) {
      Class<?> type = generatedType(value.getClass());
      if (type != null) {
        check(json, outermost(type));
      }
    }
    return json;
  }

  private static void check(Object json, Class<?> type) {
    SchemaCatalog catalog = SchemaCatalog.containing(type);
    List<Violation> violations = catalog.validator().validate(catalog.location(type), json);
    if (!violations.isEmpty()) {
      throw new SchemaViolationException(violations);
    }
  }

  /** The class that holds the schema. For a union's own wrapper, that is the union. */
  private static Class<?> generatedType(Class<?> type) {
    if (isGenerated(type)) {
      return type;
    }
    for (Class<?> parent : type.getInterfaces()) {
      if (isGenerated(parent)) {
        return parent;
      }
    }
    return null;
  }

  // Reading

  /**
   * A value to bind, token by token. Binding either uses it up to its last token, or gives a {@link
   * Misfit} and leaves it, so that it can be kept as JSON.
   */
  private static final class Source {
    private final TokenReader tokens;
    private boolean isHeld;
    private Object held;

    Source(TokenReader tokens) {
      this.tokens = tokens;
    }

    Token token() {
      return tokens.token();
    }

    Token next() {
      isHeld = false;
      held = null;
      return tokens.next();
    }

    /** The whole value as JSON. */
    Object hold() {
      if (!isHeld) {
        held = tokens.value();
        isHeld = true;
      }
      return held;
    }

    /** The same value from its start. */
    Source again() {
      return isHeld ? new Source(new TreeReader(held)) : this;
    }
  }

  /** Comes in place of an object for a value that the Java type can't hold, and says why. */
  private record Misfit(Supplier<MisfitException> why) {
    static Misfit of(Supplier<String> message) {
      return new Misfit(() -> new MisfitException(message.get()));
    }

    MisfitException exception() {
      return why.get();
    }
  }

  /** Collects what doesn't fit into one object, by the way from there. */
  private record Unfit(Object[] values, int index, int depth) {
    @SuppressWarnings("unchecked")
    void add(Spot at, Object json) {
      Map<String, Object> all = (Map<String, Object>) values[index];
      if (all.isEmpty()) {
        all = new LinkedHashMap<>();
        values[index] = all;
      }
      all.put(at.path(depth), json);
    }
  }

  /**
   * Where in the value the work is, the schemas of the generated classes around it, the nearest
   * object that keeps what doesn't fit, and the class of the whole value.
   */
  private static final class Spot {
    private final Spot outer;
    private final int depth;

    /** The name of the property, or null for an item. */
    private final String name;

    private final int index;
    private final List<SchemaStore.Location> around;
    private final Unfit unfit;
    private final Class<?> root;

    Spot(Class<?> root) {
      this(null, 0, null, 0, List.of(), null, root);
    }

    private Spot(
        Spot outer,
        int depth,
        String name,
        int index,
        List<SchemaStore.Location> around,
        Unfit unfit,
        Class<?> root) {
      this.outer = outer;
      this.depth = depth;
      this.name = name;
      this.index = index;
      this.around = around;
      this.unfit = unfit;
      this.root = root;
    }

    Spot step(String name) {
      return new Spot(this, depth + 1, name, 0, around, unfit, root);
    }

    Spot step(int index) {
      return new Spot(this, depth + 1, null, index, around, unfit, root);
    }

    List<SchemaStore.Location> around() {
      return around;
    }

    /** The way here from a place around it, as a JSON Pointer. Most places never need it. */
    String path(int from) {
      StringBuilder out = new StringBuilder();
      write(out, from);
      return out.toString();
    }

    private void write(StringBuilder out, int from) {
      if (depth > from) {
        outer.write(out, from);
        out.append('/');
        if (name == null) {
          out.append(index);
        } else {
          out.append(Dialect.escape(name));
        }
      }
    }

    /** Has an object keep what doesn't fit into it, if it can. */
    Spot keeping(ClassShape shape, Object[] values) {
      return shape.unfit == null
          ? this
          : new Spot(
              outer,
              depth,
              name,
              index,
              around,
              new Unfit(values, shape.unfit.index(), depth),
              root);
    }

    /** Adds something to what doesn't fit, if an object keeps that. */
    void note(Object value) {
      if (unfit != null) {
        unfit.add(this, value);
      }
    }

    /**
     * Draft 4 says that 1.0 isn't an integer. It is still read as a 1, but the object remembers how
     * it was written.
     */
    void checkFraction(Object json) {
      if (!(json instanceof BigDecimal number) || number.scale() <= 0 || !isGenerated(root)) {
        return;
      }
      SchemaCatalog catalog = SchemaCatalog.containing(root);
      if (!catalog.store().usesDraft4()) {
        return;
      }
      if (unfit != null) {
        unfit.add(this, json);
      } else if (!catalog.validator().isValid(catalog.location(root), json)) {
        throw new MisfitException(place() + " isn't an integer in draft 4");
      }
    }

    /** Keeps the value here as JSON since it doesn't fit, or lets it stop the reading. */
    void keep(Source from, Misfit misfit) {
      if (unfit == null) {
        throw misfit.exception();
      }
      unfit.add(this, from.hold());
    }

    /** Goes into a generated class. Only dynamic references care which ones came before. */
    Spot into(Class<?> type) {
      Origin origin = ORIGINS.get(type);
      if (origin.location == null || !origin.store.usesDynamicReferences()) {
        return this;
      }
      List<SchemaStore.Location> longer = new ArrayList<>(around);
      longer.add(origin.location);
      return new Spot(outer, depth, name, index, longer, unfit, root);
    }

    String place() {
      return depth == 0 ? "The value" : path(0);
    }
  }

  /** Gives an object of a type, or a {@link Misfit}. */
  private Object bind(Source from, Type type, Spot at) {
    if (type == Object.class) {
      return from.hold();
    }
    if (type instanceof ParameterizedType generic) {
      return bindGeneric(from, generic, at);
    }
    Class<?> raw = (Class<?>) type;
    Token token = from.token();
    if (raw == String.class) {
      return token == Token.NULL || token == Token.STRING ? from.hold() : misfit(from, raw, at);
    }
    if (raw == Boolean.class) {
      return token == Token.NULL || token == Token.TRUE || token == Token.FALSE
          ? from.hold()
          : misfit(from, raw, at);
    }
    if (Number.class.isAssignableFrom(raw)) {
      return bindNumber(from, raw, at);
    }
    if (isGenerated(raw) || raw.isRecord() && generatedType(raw) != null) {
      if (raw.isEnum()) {
        return bindEnum(from, raw, at);
      }
      return raw.isInterface() ? bindUnion(from, raw, at) : bindObject(from, raw, at);
    }
    return token == Token.NULL ? null : convert(from, type);
  }

  private Object convert(Source from, Type type) {
    Object json = from.hold();
    try {
      return converter.read(json, type);
    } catch (MisfitException e) {
      return new Misfit(() -> e);
    } catch (RuntimeException e) {
      throw new Refusal(e);
    }
  }

  private Object bindGeneric(Source from, ParameterizedType type, Spot at) {
    if (from.token() == Token.NULL) {
      return null;
    }
    Type[] arguments = type.getActualTypeArguments();
    if (type.getRawType() == List.class) {
      if (from.token() != Token.START_ARRAY) {
        return misfit(from, List.class, at);
      }
      List<Object> out = new ArrayList<>();
      while (from.next() != Token.END_ARRAY) {
        out.add(bindItem(from, arguments[0], at.step(out.size())));
      }
      return out;
    }
    if (type.getRawType() == Map.class) {
      if (from.token() != Token.START_OBJECT) {
        return misfit(from, Map.class, at);
      }
      Map<String, Object> out = new LinkedHashMap<>();
      Strays strays = new Strays();
      while (from.next() != Token.END_OBJECT) {
        bindEntry(from, arguments[1], out, strays, at);
      }
      return out;
    }
    return convert(from, type);
  }

  /** An item of a list. One that doesn't fit leaves a null, so that the others keep their places. */
  private Object bindItem(Source from, Type type, Spot at) {
    Object value = bind(from, type, at);
    if (value instanceof Misfit misfit) {
      at.keep(from, misfit);
      return null;
    }
    return value;
  }

  /** The names in an object that have no place in it, or whose values didn't fit. */
  private static final class Strays {
    private Set<String> names;

    boolean add(String name) {
      if (names == null) {
        names = new HashSet<>();
      }
      return names.add(name);
    }

    boolean contains(String name) {
      return names != null && names.contains(name);
    }
  }

  /** Puts a property into a map. The source is at its name. */
  private void bindEntry(
      Source from, Type type, Map<String, Object> out, Strays strays, Spot around) {
    String name = from.tokens.name();
    if (out.containsKey(name) || strays.contains(name)) {
      throw from.tokens.twice(name);
    }
    from.next();
    Spot at = around.step(name);
    Object value = bind(from, type, at);
    if (value instanceof Misfit misfit) {
      at.keep(from, misfit);
      strays.add(name);
    } else {
      out.put(name, value);
    }
  }

  private static Object bindNumber(Source from, Class<?> type, Spot at) {
    if (from.token() == Token.NULL) {
      return null;
    }
    if (from.token() != Token.NUMBER) {
      return misfit(from, type, at);
    }
    Object json = from.hold();
    BigDecimal decimal = Json.decimal((Number) json);
    if (type == BigDecimal.class) {
      return decimal;
    }
    at.checkFraction(json);
    try {
      if (type == Long.class) {
        return exact(decimal);
      }
      if (type == Integer.class) {
        return Math.toIntExact(exact(decimal));
      }
      if (type == BigInteger.class) {
        return decimal.toBigIntegerExact();
      }
    } catch (ArithmeticException e) {
      return Misfit.of(() -> at.place() + " doesn't fit a Java " + type.getSimpleName());
    }
    return misfit(from, type, at);
  }

  /** As {@link BigDecimal#longValueExact}, which takes its time for numbers that plainly fit. */
  private static long exact(BigDecimal number) {
    return number.scale() == 0 && number.precision() < 19
        ? number.longValue()
        : number.longValueExact();
  }

  private static Object bindEnum(Source from, Class<?> type, Spot at) {
    Object json = from.hold();
    Object constant = ENUMS.get(type).read(json);
    if (constant == null && json != null) {
      return Misfit.of(() -> at.place() + " isn't one of the values of " + type.getName());
    }
    at.checkFraction(json);
    return constant;
  }

  private Object bindUnion(Source from, Class<?> type, Spot at) {
    Union union = type.getAnnotation(Union.class);
    SchemaCatalog catalog = null;
    Token token = from.token();
    for (Union.Branch branch : union.value()) {
      if (branch.when().length > 0 && !isOneOf(from, token, branch.when())) {
        continue;
      }
      if (!branch.at().isEmpty()) {
        if (catalog == null) {
          catalog = SchemaCatalog.containing(type);
        }
        SchemaStore.Location schema =
            catalog.store().child(catalog.location(type), branch.at());
        if (!catalog.validator().isValid(schema, from.hold(), at.around())) {
          continue;
        }
      }
      return bind(from.again(), branch.type(), at.into(type));
    }
    if (token == Token.NULL) {
      return null;
    }
    for (Union.Branch branch : closest(from.hold(), type, at)) {
      try {
        Object value = bind(from.again(), branch.type(), at.into(type));
        if (!(value instanceof Misfit)) {
          return value;
        }
      } catch (MisfitException e) {
        // The next one may be of the right kind.
      }
    }
    return Misfit.of(() -> at.place() + " fits none of the types of " + type.getName());
  }

  /**
   * The branches of a union in the order to try them for a value that none accepts. A branch comes
   * first if the value has its tag, or no property at all that must have another value. Then fewer
   * broken rules count, and then the order in the schema.
   */
  private static List<Union.Branch> closest(Object json, Class<?> type, Spot at) {
    SchemaCatalog catalog = SchemaCatalog.containing(type);
    Map<Union.Branch, int[]> distances = new LinkedHashMap<>();
    for (Union.Branch branch : type.getAnnotation(Union.class).value()) {
      if (branch.at().isEmpty()) {
        continue;
      }
      List<Violation> violations =
          catalog
              .validator()
              .validate(
                  catalog.store().child(catalog.location(type), branch.at()), json, at.around());
      int tags = 0;
      for (Violation violation : violations) {
        boolean listed = violation.rule().endsWith("/const") || violation.rule().endsWith("/enum");
        if (listed && violation.at().lastIndexOf('/') == 0) {
          tags++;
        }
      }
      distances.put(branch, new int[] {tags, violations.size()});
    }
    List<Union.Branch> out = new ArrayList<>(distances.keySet());
    out.sort(
        Comparator.<Union.Branch>comparingInt(branch -> distances.get(branch)[0])
            .thenComparingInt(branch -> distances.get(branch)[1]));
    return out;
  }

  private static boolean isOneOf(Source from, Token token, String[] types) {
    String actual = kind(token);
    for (String type : types) {
      if (type.equals(actual)
          || type.equals("integer")
              && token == Token.NUMBER
              && Validator.isInteger(from.hold(), true)) {
        return true;
      }
    }
    return false;
  }

  /** The JSON type of the value that starts with a token. */
  private static String kind(Token token) {
    return switch (token) {
      case START_OBJECT -> "object";
      case START_ARRAY -> "array";
      case STRING -> "string";
      case NUMBER -> "number";
      case TRUE, FALSE -> "boolean";
      case NULL -> "null";
      case OTHER -> throw new JsonException("That isn't a JSON value");
      default -> throw new JsonException("No value starts with " + token);
    };
  }

  private Object bindObject(Source from, Class<?> type, Spot outer) {
    ClassShape shape = SHAPES.get(type);
    Object[] values = shape.values();
    Spot at = outer.into(type).keeping(shape, values);
    Token token = from.token();
    if (shape.whole != null && (token != Token.NULL || shape.wholeNullable)) {
      Object value = bind(from, shape.whole.type(), at);
      if (value instanceof Misfit) {
        return value;
      }
      values[shape.whole.index()] = value;
      return shape.create(values);
    }
    if (token == Token.NULL) {
      return null;
    }
    if (token != (shape.isTuple() ? Token.START_ARRAY : Token.START_OBJECT)) {
      return misfit(from, type, at);
    }
    if (shape.isTuple()) {
      bindTuple(from, shape, values, at);
    } else {
      bindProperties(from, shape, values, at);
    }
    return shape.create(values);
  }

  private void bindProperties(Source from, ClassShape shape, Object[] values, Spot at) {
    for (Member maps : shape.matching.values()) {
      values[maps.index()] = new LinkedHashMap<String, Object>();
    }
    if (shape.others != null) {
      values[shape.others.index()] = new LinkedHashMap<String, Object>();
    }
    boolean[] seen = new boolean[values.length];
    Strays strays = new Strays();
    while (from.next() != Token.END_OBJECT) {
      String name = from.tokens.name();
      Member member = shape.properties.get(name);
      if (member != null) {
        if (seen[member.index()]) {
          throw from.tokens.twice(name);
        }
        seen[member.index()] = true;
        from.next();
        bindMember(from, shape, member, name, values, at.step(name));
        continue;
      }
      Member target = shape.mapFor(name);
      if (target != null) {
        @SuppressWarnings("unchecked")
        Map<String, Object> others = (Map<String, Object>) values[target.index()];
        Type valueType = ((ParameterizedType) target.type()).getActualTypeArguments()[1];
        bindEntry(from, valueType, others, strays, at);
        continue;
      }
      if (!strays.add(name)) {
        throw from.tokens.twice(name);
      }
      from.next();
      Spot inner = at.step(name);
      inner.keep(
          from, Misfit.of(() -> shape.type.getName() + " has no place for " + inner.place()));
    }
    shape.assumed.forEach(
        (name, member) -> {
          if (!seen[member.index()]) {
            at.step(name).note(Missing.MISSING);
          }
        });
  }

  private void bindMember(
      Source from, ClassShape shape, Member member, String name, Object[] values, Spot at) {
    boolean isNull = from.token() == Token.NULL;
    Object value = bind(from, member.type(), at);
    if (value instanceof Misfit misfit) {
      at.keep(from, misfit);
      return;
    }
    values[member.index()] = value;
    if (isNull && value == null && !member.nullable()) {
      at.keep(
          from, Misfit.of(() -> at.place() + " can't be null in " + shape.type.getName()));
      return;
    }
    shape.markPresent(values, name, isNull);
  }

  private void bindTuple(Source from, ClassShape shape, Object[] values, Spot at) {
    int count = shape.positions.size();
    Type restType = null;
    List<Object> rest = null;
    if (shape.remaining != null) {
      restType = ((ParameterizedType) shape.remaining.type()).getActualTypeArguments()[0];
      rest = new ArrayList<>();
      values[shape.remaining.index()] = rest;
    }
    int size = 0;
    for (; from.next() != Token.END_ARRAY; size++) {
      Spot item = at.step(size);
      if (size < count) {
        Member member = shape.positions.get(size);
        bindMember(from, shape, member, Integer.toString(size), values, item);
      } else if (rest != null) {
        rest.add(bindItem(from, restType, item));
      } else {
        item.keep(
            from,
            Misfit.of(() -> at.place() + " has more items than " + shape.type.getName()));
      }
    }
    for (int i = count - 1; i >= size; i--) {
      if (shape.assumesNull(Integer.toString(i), shape.positions.get(i))) {
        at.step(i).note(Missing.MISSING);
      }
    }
  }

  private static Misfit misfit(Source from, Class<?> type, Spot at) {
    String kind = kind(from.token());
    return Misfit.of(
        () ->
            at.place() + " is " + Validator.word(kind) + ", which doesn't fit "
                + type.getSimpleName());
  }

  // Writing

  private Object unbind(Object value) {
    if (value == null || value instanceof String || value instanceof Boolean) {
      return value;
    }
    if (value instanceof Number number) {
      return Json.decimal(number);
    }
    if (value instanceof Map<?, ?> map) {
      Map<String, Object> out = new LinkedHashMap<>();
      map.forEach((name, item) -> out.put((String) name, unbind(item)));
      return out;
    }
    if (value instanceof Collection<?> list) {
      List<Object> out = new ArrayList<>(list.size());
      list.forEach(item -> out.add(unbind(item)));
      return out;
    }
    Class<?> type = value.getClass();
    if (value instanceof Enum<?> constant && isGenerated(constant.getDeclaringClass())) {
      return ENUMS.get(constant.getDeclaringClass()).write(constant);
    }
    if (generatedType(type) == null) {
      return converter.write(value);
    }
    ClassShape shape = SHAPES.get(type);
    Object json = unbind(value, shape);
    return shape.unfit != null && shape.unfit.get(value) instanceof Map<?, ?> unfit
        ? restored(json, unfit)
        : json;
  }

  /** Puts back what didn't fit, wherever nothing took its place. */
  @SuppressWarnings("unchecked")
  private static Object restored(Object json, Map<?, ?> unfit) {
    for (Map.Entry<?, ?> entry : unfit.entrySet()) {
      String pointer = (String) entry.getKey();
      Object container = json;
      int start = 1;
      for (int end; container != null && (end = pointer.indexOf('/', start)) >= 0; start = end + 1) {
        String token = Dialect.unescape(pointer.substring(start, end));
        container =
            container instanceof Map<?, ?> map
                ? map.get(token)
                : container instanceof List<?> list && position(token) < list.size()
                    ? list.get(position(token))
                    : null;
      }
      String last = Dialect.unescape(pointer.substring(start));
      if (entry.getValue() == Missing.MISSING) {
        if (container instanceof Map<?, ?> map) {
          map.remove(last, null);
        } else if (container instanceof List<?> list
            && position(last) == list.size() - 1
            && list.get(position(last)) == null) {
          list.remove(position(last));
        }
      } else if (container instanceof Map<?, ?> map) {
        if (!map.containsKey(last) || isSameNumber(map.get(last), entry.getValue())) {
          ((Map<String, Object>) map).put(last, entry.getValue());
        }
      } else if (container instanceof List<?> list) {
        int position = position(last);
        if (position == list.size()) {
          ((List<Object>) list).add(entry.getValue());
        } else if (position < list.size()
            && (list.get(position) == null
                || isSameNumber(list.get(position), entry.getValue()))) {
          ((List<Object>) list).set(position, entry.getValue());
        }
      }
    }
    return json;
  }

  private static boolean isSameNumber(Object now, Object before) {
    return now instanceof Number a
        && before instanceof Number b
        && Json.decimal(a).compareTo(Json.decimal(b)) == 0;
  }

  private static int position(String token) {
    try {
      return Integer.parseInt(token);
    } catch (NumberFormatException e) {
      return Integer.MAX_VALUE;
    }
  }

  private Object unbind(Object value, ClassShape shape) {
    if (shape.whole != null) {
      return unbind(shape.whole.get(value));
    }
    if (shape.isTuple()) {
      return unbindTuple(value, shape);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    shape.properties.forEach(
        (name, member) -> {
          Object item = member.get(value);
          if (item != null || shape.isExplicitNull(value, name, member)) {
            out.put(name, unbind(item));
          }
        });
    for (Member member : shape.matching.values()) {
      putAll(out, member.get(value));
    }
    if (shape.others != null) {
      putAll(out, shape.others.get(value));
    }
    return out;
  }

  private void putAll(Map<String, Object> out, Object others) {
    if (others instanceof Map<?, ?> map) {
      map.forEach((name, item) -> out.putIfAbsent((String) name, unbind(item)));
    }
  }

  private List<Object> unbindTuple(Object value, ClassShape shape) {
    List<Object> out = new ArrayList<>();
    List<?> rest = shape.remaining == null ? null : (List<?>) shape.remaining.get(value);
    int count = shape.positions.size();
    int used = 0;
    for (int i = 0; i < count; i++) {
      Member member = shape.positions.get(i);
      Object item = member.get(value);
      out.add(unbind(item));
      if (item != null || shape.isExplicitNull(value, Integer.toString(i), member)) {
        used = i + 1;
      }
    }
    if (rest != null && !rest.isEmpty()) {
      rest.forEach(item -> out.add(unbind(item)));
      return out;
    }
    return new ArrayList<>(out.subList(0, used));
  }

  private static final class EnumValues {
    private final Map<Object, Object> constants = new HashMap<>();
    private final Map<Object, Object> json = new HashMap<>();

    EnumValues(Class<?> type) {
      for (Object constant : type.getEnumConstants()) {
        try {
          EnumValue value =
              type.getField(((Enum<?>) constant).name()).getAnnotation(EnumValue.class);
          Object parsed = Json.parse(String.join("", value.value()));
          constants.put(parsed instanceof String ? parsed : normal(parsed), constant);
          json.put(constant, parsed);
        } catch (NoSuchFieldException e) {
          throw new JsonException("Can't read the constants of " + type.getName(), e);
        }
      }
    }

    /** The constant for a value, or null. */
    Object read(Object value) {
      return constants.get(value instanceof String ? value : normal(value));
    }

    /** A text stands for itself, and anything else for its normal form, which no text equals. */
    private static Object normal(Object value) {
      return List.of(Json.normalize(value));
    }

    Object write(Object constant) {
      return json.get(constant);
    }
  }
}
