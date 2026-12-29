package com.xiantrimble.schemabindery.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * An object of a generated class follows its JSON Schema. Reports every rule that is broken, each
 * with the path of the Java property it is about. {@code null} is fine.
 *
 * <p>The generator puts this on its classes with {@code --validation}, and then {@code
 * validator.validate(order)} checks the whole order. {@code @Valid} on a property that holds one
 * does too. Without that option it can go on the property itself.
 */
@Documented
@Constraint(validatedBy = MatchesSchemaValidator.class)
@Retention(RetentionPolicy.RUNTIME)
@Target({
  ElementType.TYPE,
  ElementType.FIELD,
  ElementType.METHOD,
  ElementType.PARAMETER,
  ElementType.CONSTRUCTOR,
  ElementType.ANNOTATION_TYPE,
  ElementType.TYPE_USE
})
public @interface MatchesSchema {
  /**
   * The generated class whose schema counts. By default it is the object's own. Name a union here if
   * the value must also follow what the schema says around the union's options.
   */
  Class<?> value() default void.class;

  /** What to say in place of the messages about each broken rule. There is one violation then. */
  String message() default "";

  /** The groups this belongs to. */
  Class<?>[] groups() default {};

  /** Whatever the application attaches. */
  Class<? extends Payload>[] payload() default {};
}
