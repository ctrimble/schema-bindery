package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.ExplicitNulls;
import com.xiantrimble.schemabindery.annotation.MatchingProperties;
import com.xiantrimble.schemabindery.annotation.OtherProperties;
import com.xiantrimble.schemabindery.annotation.Position;
import com.xiantrimble.schemabindery.annotation.Presence;
import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.annotation.RemainingItems;
import com.xiantrimble.schemabindery.annotation.UnfitValues;
import com.xiantrimble.schemabindery.annotation.Value;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * How the members of one generated class line up with JSON, and how to make and read its objects.
 *
 * <p>This is the only place that knows whether a class is a mutable one or a record.
 */
final class ClassShape {
  /** A field, or a record's component. */
  record Member(Field field, Type type, int index, boolean nullable) {
    String name() {
      return field.getName();
    }

    Object get(Object bean) {
      try {
        return field.get(bean);
      } catch (IllegalAccessException e) {
        throw new JsonException("Can't read " + field, e);
      }
    }
  }

  final Class<?> type;
  final Map<String, Member> properties = new LinkedHashMap<>();

  /** The properties for which {@link #assumesNull} is true. */
  final Map<String, Member> assumed = new LinkedHashMap<>();

  final Map<String, Member> presence = new HashMap<>();
  final Map<Pattern, Member> matching = new LinkedHashMap<>();
  final List<Member> positions;
  Member others;
  Member remaining;

  /** Holds what the others can't. */
  Member unfit;

  Member whole;

  /** Whether {@link #whole} holds a JSON {@code null}, or there is no object then. */
  boolean wholeNullable;

  /** A record's set of names that are null and not absent, and the names it keeps track of. */
  Member nulls;

  private Set<String> tracked = Set.of();

  private final List<Member> all = new ArrayList<>();
  private final Constructor<?> constructor;

  ClassShape(Class<?> type) {
    this.type = type;
    Map<Integer, Member> byPosition = new TreeMap<>();
    for (Field field : type.getDeclaredFields()) {
      if (!Modifier.isStatic(field.getModifiers())) {
        add(field, byPosition);
      }
    }
    positions = List.copyOf(byPosition.values());
    properties.forEach(
        (name, member) -> {
          if (assumesNull(name, member)) {
            assumed.put(name, member);
          }
        });
    try {
      constructor =
          type.isRecord()
              ? type.getDeclaredConstructor(
                  Arrays.stream(type.getRecordComponents())
                      .map(RecordComponent::getType)
                      .toArray(Class<?>[]::new))
              : type.getDeclaredConstructor();
      constructor.setAccessible(true);
    } catch (NoSuchMethodException e) {
      throw new JsonException(type.getName() + " has no constructor to use", e);
    }
  }

  private void add(Field field, Map<Integer, Member> byPosition) {
    Property property = field.getAnnotation(Property.class);
    Position position = field.getAnnotation(Position.class);
    Member member =
        new Member(
            field,
            field.getGenericType(),
            all.size(),
            property != null && property.nullable() || position != null && position.nullable());
    boolean used = true;
    if (property != null) {
      properties.put(property.value(), member);
    } else if (position != null) {
      byPosition.put(position.value(), member);
    } else if (field.isAnnotationPresent(Presence.class)) {
      presence.put(field.getAnnotation(Presence.class).value(), member);
    } else if (field.isAnnotationPresent(OtherProperties.class)) {
      others = member;
    } else if (field.isAnnotationPresent(MatchingProperties.class)) {
      matching.put(Patterns.compile(field.getAnnotation(MatchingProperties.class).value()), member);
    } else if (field.isAnnotationPresent(RemainingItems.class)) {
      remaining = member;
    } else if (field.isAnnotationPresent(ExplicitNulls.class)) {
      nulls = member;
      tracked = Set.of(field.getAnnotation(ExplicitNulls.class).value());
    } else if (field.isAnnotationPresent(UnfitValues.class)) {
      unfit = member;
    } else if (field.isAnnotationPresent(Value.class)) {
      whole = member;
      wholeNullable = field.getAnnotation(Value.class).nullable();
    } else {
      used = type.isRecord();
    }
    if (used) {
      field.setAccessible(true);
      all.add(member);
    }
  }

  /** An array to collect the members' values in, by {@link Member#index()}. */
  Object[] values() {
    Object[] values = new Object[all.size()];
    for (Member member : all) {
      if (member.type == boolean.class) {
        values[member.index] = Boolean.FALSE;
      }
    }
    if (unfit != null) {
      values[unfit.index] = Map.of();
    }
    return values;
  }

  /** Notes that the JSON has a property or position. */
  @SuppressWarnings("unchecked")
  void markPresent(Object[] values, String name, boolean isNull) {
    Member flag = presence.get(name);
    if (flag != null) {
      values[flag.index] = Boolean.TRUE;
    }
    if (isNull && tracked.contains(name)) {
      if (values[nulls.index] == null) {
        values[nulls.index] = new LinkedHashSet<String>();
      }
      ((Set<String>) values[nulls.index]).add(name);
    }
  }

  boolean isTuple() {
    return !positions.isEmpty() || remaining != null;
  }

  /** The member for a position in a list, or {@code null}. */
  Member position(int position) {
    return position < positions.size() ? positions.get(position) : null;
  }

  /** The map for a property without a member of its own, or {@code null}. */
  Member mapFor(String name) {
    for (Map.Entry<Pattern, Member> each : matching.entrySet()) {
      if (each.getKey().matcher(name).find()) {
        return each.getValue();
      }
    }
    return others;
  }

  /** The map that holds a property without a member of its own, or {@code null}. */
  Member mapWith(String name, Object bean) {
    for (Member member : matching.values()) {
      if (member.get(bean) instanceof Map<?, ?> map && map.containsKey(name)) {
        return member;
      }
    }
    return others != null && others.get(bean) instanceof Map<?, ?> map && map.containsKey(name)
        ? others
        : null;
  }

  /** Says whether a null in Java always stands for a null in the JSON, so that absence needs a note. */
  boolean assumesNull(String name, Member member) {
    return member.nullable && !tracked.contains(name) && !presence.containsKey(name);
  }

  /** Says whether a member that is null in Java is null in the JSON too, and not absent. */
  boolean isExplicitNull(Object bean, String name, Member member) {
    if (!member.nullable) {
      return false;
    }
    if (tracked.contains(name)) {
      return nulls.get(bean) instanceof Set<?> names && names.contains(name);
    }
    Member flag = presence.get(name);
    return flag == null || Boolean.TRUE.equals(flag.get(bean));
  }

  Object create(Object[] values) {
    try {
      if (type.isRecord()) {
        return constructor.newInstance(values);
      }
      Object bean = constructor.newInstance();
      for (Member member : all) {
        member.field.set(bean, values[member.index]);
      }
      return bean;
    } catch (InvocationTargetException | InstantiationException | IllegalAccessException e) {
      throw new JsonException("Can't create a " + type.getName(), e);
    }
  }
}
