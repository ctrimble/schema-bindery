package com.xiantrimble.schemabindery.validation;

import com.xiantrimble.schemabindery.runtime.Binder;
import com.xiantrimble.schemabindery.runtime.Violation;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.List;

/** Has the runtime check an object, and reports what it finds. */
public final class MatchesSchemaValidator implements ConstraintValidator<MatchesSchema, Object> {
  private static final Binder BINDER = Binder.create();
  private static final boolean HIBERNATE = hasHibernateValidator();

  private Class<?> type;
  private boolean ownMessage;

  /** For the validation framework. */
  public MatchesSchemaValidator() {}

  @Override
  public void initialize(MatchesSchema constraint) {
    type = constraint.value();
    ownMessage = !constraint.message().isEmpty();
  }

  @Override
  public boolean isValid(Object value, ConstraintValidatorContext context) {
    if (value == null) {
      return true;
    }
    List<Violation> violations =
        type == void.class ? BINDER.validate(value) : BINDER.validate(value, type);
    if (violations.isEmpty()) {
      return true;
    }
    if (ownMessage) {
      return false;
    }
    context.disableDefaultConstraintViolation();
    for (Violation violation : violations) {
      if (HIBERNATE) {
        HibernateDetails.attach(violation, context);
      }
      Path.of(context.buildConstraintViolationWithTemplate(literally(violation.message())))
          .add(Binder.path(value, violation))
          .report();
    }
    return false;
  }

  /** Keeps the framework from filling in what looks like a parameter or an expression. */
  private static String literally(String message) {
    return message.replaceAll("[\\\\{}$]", "\\\\$0");
  }

  private static boolean hasHibernateValidator() {
    try {
      Class.forName(
          "org.hibernate.validator.constraintvalidation.HibernateConstraintValidatorContext",
          false,
          MatchesSchemaValidator.class.getClassLoader());
      return true;
    } catch (ClassNotFoundException | LinkageError e) {
      return false;
    }
  }
}
