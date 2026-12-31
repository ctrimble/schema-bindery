package com.xiantrimble.schemabindery.runtime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Copies for the builders of generated classes that can change. Two objects from one builder then
 * don't share a list.
 */
public final class Mutable {
  private Mutable() {}

  /** A copy, or {@code null}. */
  public static <T> List<T> list(List<T> list) {
    return list == null ? null : new ArrayList<>(list);
  }

  /** A copy, or {@code null}. */
  public static <T> Map<String, T> map(Map<String, T> map) {
    return map == null ? null : new LinkedHashMap<>(map);
  }

  /** A copy. It is empty if there is nothing to copy. */
  public static <T> List<T> listOrEmpty(List<T> list) {
    return list == null ? new ArrayList<>() : list(list);
  }

  /** A copy. It is empty if there is nothing to copy. */
  public static <T> Map<String, T> mapOrEmpty(Map<String, T> map) {
    return map == null ? new LinkedHashMap<>() : map(map);
  }
}
