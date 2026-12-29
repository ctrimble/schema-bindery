package com.xiantrimble.schemabindery.runtime;

import java.lang.reflect.Type;

/** Handles Java types that aren't generated and that this library doesn't know. */
public interface Converter {
  /** Refuses every type. */
  Converter NONE =
      new Converter() {
        @Override
        public Object read(Object json, Type type) {
          throw new JsonException("Don't know how to turn JSON into " + type.getTypeName());
        }

        @Override
        public Object write(Object value) {
          throw new JsonException("Don't know how to write " + value.getClass().getName());
        }
      };

  /** Turns JSON, held in plain Java values, into an object of the type. */
  Object read(Object json, Type type);

  /** Turns an object into JSON held in plain Java values. */
  Object write(Object value);
}
