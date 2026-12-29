package com.xiantrimble.schemabindery.validation;

import com.xiantrimble.schemabindery.runtime.Step;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder.ContainerElementNodeBuilderCustomizableContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder.ContainerElementNodeBuilderDefinedContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder.LeafNodeBuilderCustomizableContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder.NodeBuilderCustomizableContext;
import jakarta.validation.ConstraintValidatorContext.ConstraintViolationBuilder.NodeBuilderDefinedContext;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Builds the path of a violation. Jakarta Validation's builder returns another type after each step,
 * with the same methods, so this holds on to those methods.
 */
record Path(
    Function<String, NodeBuilderCustomizableContext> property,
    Function<Class<?>, ContainerElementNodeBuilderCustomizableContext> element,
    Supplier<LeafNodeBuilderCustomizableContext> bean,
    Supplier<ConstraintValidatorContext> end) {

  static Path of(ConstraintViolationBuilder start) {
    return new Path(
        start::addPropertyNode,
        container -> start.addContainerElementNode(name(container), container, position(container)),
        start::addBeanNode,
        start::addConstraintViolation);
  }

  private static Path of(NodeBuilderCustomizableContext node) {
    return new Path(
        node::addPropertyNode,
        container -> node.addContainerElementNode(name(container), container, position(container)),
        node::addBeanNode,
        node::addConstraintViolation);
  }

  private static Path of(NodeBuilderDefinedContext node) {
    return new Path(
        node::addPropertyNode,
        container -> node.addContainerElementNode(name(container), container, position(container)),
        node::addBeanNode,
        node::addConstraintViolation);
  }

  private static Path of(ContainerElementNodeBuilderCustomizableContext node) {
    return new Path(
        node::addPropertyNode,
        container -> node.addContainerElementNode(name(container), container, position(container)),
        node::addBeanNode,
        node::addConstraintViolation);
  }

  private static Path of(ContainerElementNodeBuilderDefinedContext node) {
    return new Path(
        node::addPropertyNode,
        container -> node.addContainerElementNode(name(container), container, position(container)),
        node::addBeanNode,
        node::addConstraintViolation);
  }

  Path add(List<Step> steps) {
    Path path = this;
    for (Step step : steps) {
      path = path.add(step);
    }
    return path;
  }

  private Path add(Step step) {
    Object at = step.at();
    switch (step.kind()) {
      case MEMBER -> {
        NodeBuilderCustomizableContext node = property.apply(step.member());
        if (at == null) {
          return of(node);
        }
        return at instanceof Integer index
            ? of(node.inIterable().atIndex(index))
            : of(node.inIterable().atKey(at));
      }
      case ELEMENT -> {
        ContainerElementNodeBuilderCustomizableContext node =
            element.apply(at instanceof Integer ? List.class : Map.class);
        return at instanceof Integer index
            ? of(node.inIterable().atIndex(index))
            : of(node.inIterable().atKey(at));
      }
      case OBJECT -> {
        var node = bean.get().inIterable();
        var done = at instanceof Integer index ? node.atIndex(index) : node.atKey(at);
        return new Path(null, null, null, done::addConstraintViolation);
      }
    }
    throw new IllegalStateException();
  }

  void report() {
    end.get();
  }

  private static String name(Class<?> container) {
    return container == Map.class ? "<map value>" : "<list element>";
  }

  /** Which of the container's type parameters the element is. */
  private static int position(Class<?> container) {
    return container == Map.class ? 1 : 0;
  }
}
