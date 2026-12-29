package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.annotation.ExplicitNulls;
import com.xiantrimble.schemabindery.annotation.MatchingProperties;
import com.xiantrimble.schemabindery.annotation.OtherProperties;
import com.xiantrimble.schemabindery.annotation.Position;
import com.xiantrimble.schemabindery.annotation.Presence;
import com.xiantrimble.schemabindery.annotation.Property;
import com.xiantrimble.schemabindery.annotation.RemainingItems;
import com.xiantrimble.schemabindery.annotation.Value;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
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
  final Map<String, Member> presence = new HashMap<>();
  final Map<Pattern, Member> matching = new LinkedHashMap<>();
  final List<Member> positions;
  Member others;
  Member remaining;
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
    // A base class's members come first, as its own generated file lists them.
    Deque<Class<?>> classes = new ArrayDeque<>();
    for (Class<?> c = type; c != null && c != Object.class && c != Record.class; c = c.getSuperclass()) {
      classes.push(c);
    }
    for (Class<?> c : classes) {
      for (Field field : c.getDeclaredFields()) {
        if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
          continue;
        }
        add(field, byPosition);
      }
    }
    positions = List.copyOf(byPosition.values());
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
    return values;
  }

  /** Notes that the JSON has a property or position. */
  @SuppressWarnings("unchecked")
  void markPresent(Object[] values, String name, Object value) {
    Member flag = presence.get(name);
    if (flag != null) {
      values[flag.index] = Boolean.TRUE;
    }
    if (value == null && tracked.contains(name)) {
      if (values[nulls.index] == null) {
        values[nulls.index] = new LinkedHashSet<String>();
      }
      ((Set<String>) values[nulls.index]).add(name);
    }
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
