package com.xiantrimble.schemabindery.runtime;

/**
 * Marks the classes that {@link Binder} reads and writes, for frameworks that find an adapter by the
 * type it is for. JSON-B is one. Generated classes only implement it if the generator is told to.
 */
public interface SchemaValue {}
