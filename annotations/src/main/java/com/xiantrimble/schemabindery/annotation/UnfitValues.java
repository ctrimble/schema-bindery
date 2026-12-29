package com.xiantrimble.schemabindery.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The map that holds what the other members can't, such as a text where a number belongs. Its keys
 * are JSON Pointers from the object it is in.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface UnfitValues {}
