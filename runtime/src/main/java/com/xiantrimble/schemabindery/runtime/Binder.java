package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.EnumValue;
import com.xiantrimble.schemabindery.annotation.JsonSchema;
import com.xiantrimble.schemabindery.annotation.Union;
import com.xiantrimble.schemabindery.runtime.ClassShape.Member;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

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
    return type.cast(bind(json, type, new Spot("", List.of(), null, type)));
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

  /** Collects what doesn't fit into one object. */
  private static final class Unfit {
    private final Object[] values;
    private final int index;
    private final String base;

    Unfit(Object[] values, int index, String base) {
      this.values = values;
      this.index = index;
      this.base = base;
    }

    @SuppressWarnings("unchecked")
    void add(String at, Object json) {
      Map<String, Object> all = (Map<String, Object>) values[index];
      if (all.isEmpty()) {
        all = new LinkedHashMap<>();
        values[index] = all;
      }
      all.put(at.substring(base.length()), json);
    }
  }

  /**
   * Where in the value the work is, the schemas of the generated classes around it, the nearest
   * object that keeps what doesn't fit, and the class of the whole value.
   */
  private record Spot(
      String at, List<SchemaStore.Location> around, Unfit unfit, Class<?> root) {
    Spot step(String name) {
      return new Spot(at + "/" + Dialect.escape(name), around, unfit, root);
    }

    /** Has an object keep what doesn't fit into it, if it can. */
    Spot keeping(ClassShape shape, Object[] values) {
      return shape.unfit == null
          ? this
          : new Spot(at, around, new Unfit(values, shape.unfit.index(), at), root);
    }

    /** Adds something to what doesn't fit, if an object keeps that. */
    void note(Object value) {
      if (unfit != null) {
        unfit.add(at, value);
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
        unfit.add(at, json);
      } else if (!catalog.validator().isValid(catalog.location(root), json)) {
        throw new MisfitException(place() + " isn't an integer in draft 4");
      }
    }

    /** Keeps a value that doesn't fit, or lets it stop the reading. */
    void keep(Object json, MisfitException misfit) {
      if (unfit == null) {
        throw misfit;
      }
      unfit.add(at, json);
    }

    /** Goes into a generated class. Only dynamic references care which ones came before. */
    Spot into(Class<?> type) {
      if (!isGenerated(type)) {
        return this;
      }
      SchemaCatalog catalog = SchemaCatalog.containing(type);
      if (!catalog.store().usesDynamicReferences()) {
        return this;
      }
      List<SchemaStore.Location> longer = new ArrayList<>(around);
      longer.add(catalog.location(type));
      return new Spot(at, longer, unfit, root);
    }

    String place() {
      return at.isEmpty() ? "The value" : at;
    }
  }

  private Object bind(Object json, Type type, Spot at) {
    if (type == Object.class) {
      return json;
    }
    if (type instanceof ParameterizedType generic) {
      return bindGeneric(json, generic, at);
    }
    Class<?> raw = (Class<?>) type;
    if (isGenerated(raw) || raw.isRecord() && generatedType(raw) != null) {
      if (raw.isEnum()) {
        Object constant = ENUMS.get(raw).read(json, at);
        at.checkFraction(json);
        return constant;
      }
      if (raw.isInterface()) {
        return bindUnion(json, raw, at);
      }
      return bindObject(json, raw, at);
    }
    if (json == null) {
      return null;
    }
    if (raw == String.class || raw == Boolean.class) {
      if (!raw.isInstance(json)) {
        throw mismatch(json, raw, at);
      }
      return json;
    }
    if (Number.class.isAssignableFrom(raw)) {
      return bindNumber(json, raw, at);
    }
    return converter.read(json, type);
  }

  private Object bindGeneric(Object json, ParameterizedType type, Spot at) {
    if (json == null) {
      return null;
    }
    Type[] arguments = type.getActualTypeArguments();
    if (type.getRawType() == List.class) {
      if (!(json instanceof List<?> list)) {
        throw mismatch(json, List.class, at);
      }
      List<Object> out = new ArrayList<>(list.size());
      for (int i = 0; i < list.size(); i++) {
        Spot item = at.step(Integer.toString(i));
        try {
          out.add(bind(list.get(i), arguments[0], item));
        } catch (MisfitException e) {
          item.keep(list.get(i), e);
          out.add(null);
        }
      }
      return out;
    }
    if (type.getRawType() == Map.class) {
      if (!(json instanceof Map<?, ?> map)) {
        throw mismatch(json, Map.class, at);
      }
      Map<Object, Object> out = new LinkedHashMap<>();
      map.forEach(
          (name, value) -> {
            Spot item = at.step((String) name);
            try {
              out.put(name, bind(value, arguments[1], item));
            } catch (MisfitException e) {
              item.keep(value, e);
            }
          });
      return out;
    }
    return converter.read(json, type);
  }

  private static Object bindNumber(Object json, Class<?> type, Spot at) {
    if (!(json instanceof Number number)) {
      throw mismatch(json, type, at);
    }
    BigDecimal decimal = Json.decimal(number);
    if (type == BigDecimal.class) {
      return decimal;
    }
    at.checkFraction(json);
    try {
      if (type == Long.class) {
        return decimal.longValueExact();
      }
      if (type == Integer.class) {
        return decimal.intValueExact();
      }
      if (type == BigInteger.class) {
        return decimal.toBigIntegerExact();
      }
    } catch (ArithmeticException e) {
      throw new MisfitException(at.place() + " doesn't fit a Java " + type.getSimpleName());
    }
    throw mismatch(json, type, at);
  }

  private Object bindUnion(Object json, Class<?> type, Spot at) {
    Union union = type.getAnnotation(Union.class);
    SchemaCatalog catalog = null;
    for (Union.Branch branch : union.value()) {
      if (branch.when().length > 0 && !isOneOf(json, branch.when())) {
        continue;
      }
      if (!branch.at().isEmpty()) {
        if (catalog == null) {
          catalog = SchemaCatalog.containing(type);
        }
        SchemaStore.Location schema =
            catalog.store().child(catalog.location(type), branch.at());
        if (!catalog.validator().isValid(schema, json, at.around())) {
          continue;
        }
      }
      return bind(json, branch.type(), at.into(type));
    }
    if (json == null) {
      return null;
    }
    for (Union.Branch branch : closest(json, type, at)) {
      try {
        return bind(json, branch.type(), at.into(type));
      } catch (MisfitException e) {
        // The next one may be of the right kind.
      }
    }
    throw new MisfitException(at.place() + " fits none of the types of " + type.getName());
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

  private static boolean isOneOf(Object json, String[] types) {
    String actual = Json.typeName(json);
    for (String type : types) {
      if (type.equals(actual) || type.equals("integer") && Validator.isInteger(json, true)) {
        return true;
      }
    }
    return false;
  }

  private Object bindObject(Object json, Class<?> type, Spot outer) {
    ClassShape shape = SHAPES.get(type);
    Object[] values = shape.values();
    Spot at = outer.into(type).keeping(shape, values);
    if (shape.whole != null && (json != null || shape.wholeNullable)) {
      values[shape.whole.index()] = bind(json, shape.whole.type(), at);
      return shape.create(values);
    }
    if (json == null) {
      return null;
    }
    if (shape.isTuple()) {
      bindTuple(json, shape, values, at);
      return shape.create(values);
    }
    if (!(json instanceof Map<?, ?> map)) {
      throw mismatch(json, type, at);
    }
    for (Member maps : shape.matching.values()) {
      values[maps.index()] = new LinkedHashMap<String, Object>();
    }
    if (shape.others != null) {
      values[shape.others.index()] = new LinkedHashMap<String, Object>();
    }
    map.forEach(
        (key, value) -> {
          String name = (String) key;
          Member member = shape.properties.get(name);
          Spot inner = at.step(name);
          if (member != null) {
            bindMember(value, shape, member, name, values, inner);
            return;
          }
          Member target = shape.others;
          for (Map.Entry<Pattern, Member> matching : shape.matching.entrySet()) {
            if (matching.getKey().matcher(name).find()) {
              target = matching.getValue();
              break;
            }
          }
          if (target == null) {
            inner.keep(
                value, new MisfitException(type.getName() + " has no place for " + inner.place()));
            return;
          }
          Type valueType = ((ParameterizedType) target.type()).getActualTypeArguments()[1];
          @SuppressWarnings("unchecked")
          Map<String, Object> others = (Map<String, Object>) values[target.index()];
          try {
            others.put(name, bind(value, valueType, inner));
          } catch (MisfitException e) {
            inner.keep(value, e);
          }
        });
    shape.properties.forEach(
        (name, member) -> {
          if (!map.containsKey(name) && shape.assumesNull(name, member)) {
            at.step(name).note(Missing.MISSING);
          }
        });
    return shape.create(values);
  }

  private void bindMember(
      Object json, ClassShape shape, Member member, String name, Object[] values, Spot at) {
    try {
      Object value = bind(json, member.type(), at);
      values[member.index()] = value;
      if (json == null && value == null && !member.nullable()) {
        at.keep(null, new MisfitException(at.place() + " can't be null in " + shape.type.getName()));
        return;
      }
    } catch (MisfitException e) {
      at.keep(json, e);
      return;
    }
    shape.markPresent(values, name, json);
  }

  private void bindTuple(Object json, ClassShape shape, Object[] values, Spot at) {
    if (!(json instanceof List<?> list)) {
      throw mismatch(json, shape.type, at);
    }
    int count = shape.positions.size();
    for (int i = 0; i < Math.min(count, list.size()); i++) {
      Member member = shape.positions.get(i);
      String position = Integer.toString(i);
      bindMember(list.get(i), shape, member, position, values, at.step(position));
    }
    for (int i = count - 1; i >= list.size(); i--) {
      String position = Integer.toString(i);
      if (shape.assumesNull(position, shape.positions.get(i))) {
        at.step(position).note(Missing.MISSING);
      }
    }
    if (shape.remaining != null) {
      List<?> rest = list.subList(Math.min(count, list.size()), list.size());
      values[shape.remaining.index()] = bindRest(rest, shape.remaining.type(), count, at);
    } else {
      for (int i = count; i < list.size(); i++) {
        at.step(Integer.toString(i))
            .keep(
                list.get(i),
                new MisfitException(at.place() + " has more items than " + shape.type.getName()));
      }
    }
  }

  /** The items after those with members. They are counted from the start of the list. */
  private List<Object> bindRest(List<?> rest, Type type, int first, Spot at) {
    Type itemType = ((ParameterizedType) type).getActualTypeArguments()[0];
    List<Object> out = new ArrayList<>(rest.size());
    for (int i = 0; i < rest.size(); i++) {
      Spot item = at.step(Integer.toString(first + i));
      try {
        out.add(bind(rest.get(i), itemType, item));
      } catch (MisfitException e) {
        item.keep(rest.get(i), e);
        out.add(null);
      }
    }
    return out;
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
    private final Class<?> type;
    private final Map<String, Object> constants = new HashMap<>();
    private final Map<Object, Object> json = new HashMap<>();

    EnumValues(Class<?> type) {
      this.type = type;
      for (Object constant : type.getEnumConstants()) {
        try {
          EnumValue value =
              type.getField(((Enum<?>) constant).name()).getAnnotation(EnumValue.class);
          Object parsed = Json.parse(String.join("", value.value()));
          constants.put(Json.normalize(parsed), constant);
          json.put(constant, parsed);
        } catch (NoSuchFieldException e) {
          throw new JsonException("Can't read the constants of " + type.getName(), e);
        }
      }
    }

    Object read(Object value, Spot at) {
      Object constant = constants.get(Json.normalize(value));
      if (constant == null && value != null) {
        throw new MisfitException(at.place() + " isn't one of the values of " + type.getName());
      }
      return constant;
    }

    Object write(Object constant) {
      return json.get(constant);
    }
  }

  private static JsonException mismatch(Object json, Class<?> type, Spot at) {
    return new MisfitException(
        at.place() + " is " + Validator.word(Json.typeName(json)) + ", which doesn't fit " + type.getSimpleName());
  }
}
