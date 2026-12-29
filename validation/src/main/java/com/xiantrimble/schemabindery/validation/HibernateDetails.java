package com.xiantrimble.schemabindery.validation;

import com.xiantrimble.schemabindery.runtime.Violation;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.ValidationException;
import org.hibernate.validator.constraintvalidation.HibernateConstraintValidatorContext;

/** What only Hibernate Validator can do. Not loaded where the application has another framework. */
final class HibernateDetails {
  private HibernateDetails() {}

  /** Hands on the broken rule, with its place in the schema and the value's in the JSON. */
  static void attach(Violation violation, ConstraintValidatorContext context) {
    HibernateConstraintValidatorContext hibernate;
    try {
      hibernate = context.unwrap(HibernateConstraintValidatorContext.class);
    } catch (ValidationException e) {
      // It is there, but another framework is at work.
      return;
    }
    hibernate.withDynamicPayload(violation);
  }
}
