package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import com.xiantrimble.schemabindery.runtime.TokenReader.Token;
import java.util.List;
import java.util.function.Supplier;

/**
 * Checks the values that a parser gives, one after another.
 *
 * <p>This is what the adapters' validating parsers have in common. Each of them passes on what its
 * library's parser comes to, and turns a {@link JsonException} from here into an error of that
 * library.
 *
 * <p>The first token that starts a value starts the check. If more values follow side by side, each
 * is checked by itself with a {@link TokenValidator}. Names around them don't matter, and once the
 * object or array around them ends, the rest is nobody's business here.
 *
 * <p>A value that failed isn't checked any further, so that a reader of several values can go on with
 * the next one.
 */
public final class StreamValidator {
  private final Validator validator;
  private final Location schema;
  private final OnViolation onViolation;

  private TokenValidator check;

  /** How many objects and arrays of the value are open. */
  private int open;

  /** The rest of the value goes unchecked. */
  private boolean failed;

  /** The parser has left the object or array that it was in at the start. */
  private boolean outside;

  /** Checks by any schema of a store. */
  public StreamValidator(Validator validator, Location schema, OnViolation onViolation) {
    this.validator = validator;
    this.schema = schema;
    this.onViolation = onViolation;
  }

  /** Checks by the schema that a class was generated from. */
  public StreamValidator(Class<?> generated, OnViolation onViolation) {
    this(
        SchemaCatalog.containing(generated).validator(),
        SchemaCatalog.containing(generated).location(generated),
        onViolation);
  }

  /** The rules that the value read last breaks, or the value being read has broken so far. */
  public List<Violation> violations() {
    return check == null ? List.of() : check.violations();
  }

  /** How many objects and arrays of the value being read are open. */
  public int depth() {
    return open;
  }

  /** An object starts. */
  public void startObject() {
    start(Token.START_OBJECT);
  }

  /** An array starts. */
  public void startArray() {
    start(Token.START_ARRAY);
  }

  /** The name of a property. */
  public void name(String name) {
    if (open > 0) {
      pass(Token.NAME, name, null);
    }
  }

  /**
   * A string, a number, {@code true}, {@code false} or {@code null}.
   *
   * @param value gives it as {@link TokenValidator#value} wants it, if a schema cares
   */
  public void value(Supplier<?> value) {
    if (isValue()) {
      pass(Token.OTHER, null, value);
    }
  }

  /** The innermost object ends. */
  public void endObject() {
    end(Token.END_OBJECT);
  }

  /** The innermost array ends. */
  public void endArray() {
    end(Token.END_ARRAY);
  }

  /** Whether what starts here is a value to check, or inside one. */
  private boolean isValue() {
    if (open == 0 && !outside) {
      check = validator.tokens(schema, onViolation);
      failed = false;
    }
    return !outside;
  }

  private void start(Token token) {
    if (isValue()) {
      open++;
      pass(token, null, null);
    }
  }

  private void end(Token token) {
    if (open == 0) {
      outside = true;
    } else {
      open--;
      pass(token, null, null);
    }
  }

  private void pass(Token token, String name, Supplier<?> value) {
    if (failed) {
      return;
    }
    try {
      switch (token) {
        case START_OBJECT -> check.startObject();
        case NAME -> check.name(name);
        case END_OBJECT -> check.endObject();
        case START_ARRAY -> check.startArray();
        case END_ARRAY -> check.endArray();
        default -> check.value(value);
      }
    } catch (JsonException e) {
      failed = true;
      throw e;
    }
  }
}
