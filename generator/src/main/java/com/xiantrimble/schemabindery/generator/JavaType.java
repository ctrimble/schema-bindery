package com.xiantrimble.schemabindery.generator;

import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;

/** The Java type of a value, before it has a name. */
sealed interface JavaType {
  /** {@code Object}: any JSON value. */
  record Any() implements JavaType {}

  /** No value at all. */
  record Never() implements JavaType {}

  /** A type of the JDK. The numbers go from narrow to wide. */
  enum Scalar implements JavaType {
    STRING, BOOLEAN, INTEGER, LONG, BIG_INTEGER, DECIMAL;

    boolean isNumber() {
      return compareTo(INTEGER) >= 0;
    }
  }

  /** {@code List<item>}. */
  record ListOf(JavaType item) implements JavaType {}

  /** {@code Map<String, value>}. */
  record MapOf(JavaType value) implements JavaType {}

  /** A generated type. */
  record Generated(Key key, Form form) implements JavaType {}

  /** What a generated type looks like. */
  enum Form {
    /** A class with a member per property. */
    OBJECT,
    /** A class with a member per position of an array. */
    TUPLE,
    /** An enum. */
    ENUM,
    /** A class around a string, with constants for the values that the schema names. */
    TEXT,
    /** A sealed interface. */
    UNION,
    /** A class around a document's single value. */
    WRAPPER,
    /** An interface with the properties that several records share. */
    SHARED
  }

  /**
   * Identifies a generated type by the schema it is for.
   *
   * @param part true if the type covers only the objects, or only the arrays, of a schema that
   *     allows other values too
   */
  record Key(Location schema, Form form, boolean part) {}

  JavaType ANY = new Any();
  JavaType NEVER = new Never();
}
