/**
 * Generates Java source from JSON Schema documents.
 *
 * <p>{@link com.xiantrimble.schemason.generator.Generator} takes documents and gives back source files.
 * {@link com.xiantrimble.schemason.generator.SchemaFolder} does the same from folder to folder, and is
 * what the command line and the Maven plugin run.
 */
package com.xiantrimble.schemason.generator;

// Shapes is the one place that decides which Java type a schema gets. The metadata and the checks at run
// time don't depend on its choices, so a rule can be modeled another way without losing anything.
