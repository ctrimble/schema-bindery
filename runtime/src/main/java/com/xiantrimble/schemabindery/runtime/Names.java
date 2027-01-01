package com.xiantrimble.schemabindery.runtime;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** The names in one object. Most objects have few, and then a set isn't worth its while. */
final class Names {
  private static final int FEW = 16;

  private final String[] few = new String[FEW];
  private int size;
  private Set<String> many;

  boolean add(String name) {
    if (many == null && size == FEW) {
      many = new HashSet<>(Arrays.asList(few));
    }
    if (many != null) {
      boolean added = many.add(name);
      size = many.size();
      return added;
    }
    if (contains(name)) {
      return false;
    }
    few[size++] = name;
    return true;
  }

  boolean contains(Object name) {
    if (many != null) {
      return many.contains(name);
    }
    for (int i = 0; i < size; i++) {
      if (few[i].equals(name)) {
        return true;
      }
    }
    return false;
  }

  int size() {
    return size;
  }

  void forEach(Consumer<String> action) {
    if (many != null) {
      many.forEach(action);
    } else {
      for (int i = 0; i < size; i++) {
        action.accept(few[i]);
      }
    }
  }

  void clear() {
    size = 0;
    many = null;
  }
}
