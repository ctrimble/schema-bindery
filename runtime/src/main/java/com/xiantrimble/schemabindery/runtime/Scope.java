package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.runtime.SchemaStore.Location;
import com.xiantrimble.schemabindery.runtime.SchemaStore.Resource;
import java.util.ArrayList;
import java.util.List;

/**
 * The resources that were entered on the way to a schema, for dynamic references to look through.
 *
 * <p>Only the first time a resource is entered matters, and only if it has something that a dynamic
 * reference can find. So for most schemas the scope stays empty. Two scopes that start at the same
 * empty one and hold the same are the same object.
 */
final class Scope {
  private final Scope outer;
  private final Resource resource;
  private final List<Scope> inner = new ArrayList<>(0);

  private Scope(Scope outer, Resource resource) {
    this.outer = outer;
    this.resource = resource;
  }

  static Scope empty() {
    return new Scope(null, null);
  }

  Scope enter(Resource entered) {
    if (!entered.recursiveAnchor && entered.dynamicAnchors.isEmpty()) {
      return this;
    }
    for (Scope at = this; at.outer != null; at = at.outer) {
      if (at.resource == entered) {
        return this;
      }
    }
    for (Scope next : inner) {
      if (next.resource == entered) {
        return next;
      }
    }
    Scope next = new Scope(this, entered);
    inner.add(next);
    return next;
  }

  /** Where a {@code $dynamicRef} leads: to the outermost schema with the name. */
  Location dynamic(Location start, String name) {
    Location target = start;
    if (SchemaStore.isDynamicTarget(start, name)) {
      for (Scope at = this; at.outer != null; at = at.outer) {
        Location found = at.resource.dynamicAnchors.get(name);
        target = found == null ? target : found;
      }
    }
    return target;
  }

  /** Where a {@code $recursiveRef} leads. */
  Location recursive(Location start) {
    Location target = start;
    if (start.resource.recursiveAnchor) {
      for (Scope at = this; at.outer != null; at = at.outer) {
        target = at.resource.recursiveAnchor ? at.resource.root : target;
      }
    }
    return target;
  }

  /** The resources from the outside in. */
  void addTo(List<Resource> resources) {
    if (outer != null) {
      outer.addTo(resources);
      resources.add(resource);
    }
  }
}
