package com.xiantrimble.jsonschema.runtime;

import com.xiantrimble.jsonschema.annotation.EnumValue;
import com.xiantrimble.jsonschema.annotation.JsonSchema;
import com.xiantrimble.jsonschema.annotation.Union;
import com.xiantrimble.jsonschema.runtime.ClassShape.Member;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Moves between JSON, held in plain Java values, and objects of generated classes.
 *
 * <p>The modules for Jackson and other frameworks are thin layers over this class. It checks the
 * rules of the schemas on the way in and on the way out, unless told not to.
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

  /** A binder that checks everything. */
  public static Binder create() {
    return new Binder(true, true, Converter.NONE);
  }

  /** The same binder, with the check on reading turned on or off. */
  public Binder checkOnRead(boolean check) {
    return new Binder(check, checkOnWrite, converter);
  }

  /** The same binder, with the check on writing turned on or off. */
  public Binder checkOnWrite(boolean check) {
    return new Binder(checkOnRead, check, converter);
  }

  /** The same binder, with help for types it doesn't know. */
  public Binder converter(Converter converter) {
    return new Binder(checkOnRead, checkOnWrite, converter);
  }

  /** Says whether a class was generated from a schema. */
  public static boolean isGenerated(Class<?> type) {
    return type.isAnnotationPresent(JsonSchema.class);
  }

  /**
   * Turns JSON into an object of a generated class.
   *
   * @throws SchemaViolationException if the JSON breaks the class's schema
   */
  public <T> T read(Object json, Class<T> type) {
    if (checkOnRead) {
      check(json, type);
    }
    return type.cast(bind(json, type, new Spot("", List.of())));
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
        check(json, type);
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

  /** Where in the value the work is, and the schemas of the generated classes around it. */
  private record Spot(String at, List<SchemaStore.Location> around) {
    Spot step(String name) {
      return new Spot(at + "/" + Dialect.escape(name), around);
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
      return new Spot(at, longer);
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
        return ENUMS.get(raw).read(json, at);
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
        out.add(bind(list.get(i), arguments[0], at.step(Integer.toString(i))));
      }
      return out;
    }
    if (type.getRawType() == Map.class) {
      if (!(json instanceof Map<?, ?> map)) {
        throw mismatch(json, Map.class, at);
      }
      Map<Object, Object> out = new LinkedHashMap<>();
      map.forEach((name, value) -> out.put(name, bind(value, arguments[1], at.step((String) name))));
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
    throw new MisfitException(at.place() + " fits none of the types of " + type.getName());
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
    Spot at = outer.into(type);
    ClassShape shape = SHAPES.get(type);
    Object[] values = shape.values();
    if (shape.whole != null) {
      values[shape.whole.index()] = bind(json, shape.whole.type(), at);
      return shape.create(values);
    }
    if (json == null) {
      return null;
    }
    if (!shape.positions.isEmpty() || shape.remaining != null) {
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
          if (member != null) {
            values[member.index()] = bind(value, member.type(), at.step((String) name));
            Member present = shape.presence.get(name);
            if (present != null) {
              values[present.index()] = Boolean.TRUE;
            }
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
            throw new MisfitException(
                type.getName() + " has no place for " + at.step(name).place());
          }
          Type valueType = ((ParameterizedType) target.type()).getActualTypeArguments()[1];
          @SuppressWarnings("unchecked")
          Map<String, Object> others = (Map<String, Object>) values[target.index()];
          others.put(name, bind(value, valueType, at.step((String) name)));
        });
    return shape.create(values);
  }

  private void bindTuple(Object json, ClassShape shape, Object[] values, Spot at) {
    if (!(json instanceof List<?> list)) {
      throw mismatch(json, shape.type, at);
    }
    int count = shape.positions.size();
    for (int i = 0; i < Math.min(count, list.size()); i++) {
      Member member = shape.positions.get(i);
      values[member.index()] = bind(list.get(i), member.type(), at.step(Integer.toString(i)));
      Member present = shape.presence.get(Integer.toString(i));
      if (present != null) {
        values[present.index()] = Boolean.TRUE;
      }
    }
    if (shape.remaining != null) {
      List<Object> rest = list.size() > count ? new ArrayList<>(list.subList(count, list.size())) : new ArrayList<>();
      values[shape.remaining.index()] = bind(rest, shape.remaining.type(), at);
    } else if (list.size() > count) {
      throw new MisfitException(at.place() + " has more items than " + shape.type.getName());
    }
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
    if (shape.whole != null) {
      return unbind(shape.whole.get(value));
    }
    if (!shape.positions.isEmpty() || shape.remaining != null) {
      return unbindTuple(value, shape);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    shape.properties.forEach(
        (name, member) -> {
          Object item = member.get(value);
          if (item != null || isExplicitNull(value, shape, name, member)) {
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

  /** A null is written if the schema allows null and the property isn't marked as absent. */
  private static boolean isExplicitNull(Object bean, ClassShape shape, String name, Member member) {
    if (!member.nullable()) {
      return false;
    }
    Member present = shape.presence.get(name);
    return present == null || Boolean.TRUE.equals(present.get(bean));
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
      if (item != null || isExplicitNull(value, shape, Integer.toString(i), member)) {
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
        at.place() + " is " + Json.typeName(json) + ", which doesn't fit " + type.getSimpleName());
  }
}
