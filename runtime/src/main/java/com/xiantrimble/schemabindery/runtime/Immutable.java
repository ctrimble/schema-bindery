package com.xiantrimble.schemabindery.runtime;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Copies for generated records. Unlike the JDK's own copies, these can hold {@code null}. */
public final class Immutable {
  private Immutable() {}

  /** A copy that can't change, or {@code null}. */
  public static <T> List<T> list(List<T> list) {
    return list == null ? null : Collections.unmodifiableList(new ArrayList<>(list));
  }

  /** A copy that can't change, or {@code null}. */
  public static <T> Map<String, T> map(Map<String, T> map) {
    return map == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(map));
  }

  /** A copy that can't change. It is empty if there is nothing to copy. */
  public static <T> List<T> listOrEmpty(List<T> list) {
    return list == null ? List.of() : list(list);
  }

  /** A copy that can't change. It is empty if there is nothing to copy. */
  public static <T> Map<String, T> mapOrEmpty(Map<String, T> map) {
    return map == null ? Map.of() : map(map);
  }

  /** A copy that can't change. It is empty if there is nothing to copy. */
  public static Set<String> names(Set<String> names) {
    return names == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(names));
  }
}
