package com.xiantrimble.schemabindery.tests;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.bval.jsr.ApacheValidationProvider;
import org.hibernate.validator.HibernateValidator;

/** The implementations of Jakarta Validation to try things with. */
final class Validators {
  static final Map<String, Validator> ALL = new LinkedHashMap<>();

  static {
    ALL.put(
        "Hibernate Validator",
        Validation.byProvider(HibernateValidator.class)
            .configure()
            .buildValidatorFactory()
            .getValidator());
    ALL.put(
        "Apache BVal",
        Validation.byProvider(ApacheValidationProvider.class)
            .configure()
            .buildValidatorFactory()
            .getValidator());
  }

  private Validators() {}
}
