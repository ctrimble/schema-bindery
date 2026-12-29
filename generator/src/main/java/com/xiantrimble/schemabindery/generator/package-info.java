/**
 * Generates Java source from JSON Schema documents.
 *
 * <p>{@link com.xiantrimble.schemabindery.generator.Shapes} is the one place that decides which Java
 * type a schema gets. The metadata and the checks at run time don't depend on its choices, so a rule
 * can be modeled another way without losing anything.
 */
package com.xiantrimble.schemabindery.generator;
