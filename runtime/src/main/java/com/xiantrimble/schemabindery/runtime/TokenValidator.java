package com.xiantrimble.schemabindery.runtime;

import com.xiantrimble.schemabindery.runtime.Validator.Node;
import com.xiantrimble.schemabindery.runtime.Validator.Run;
import com.xiantrimble.schemabindery.runtime.Validator.Seen;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Checks one JSON value while it comes in token by token.
 *
 * <p>It sits between a parser and whatever reads from it. An adapter for a JSON library calls one
 * method for each token, and passes the token on. {@link Validator#tokens} makes one for each
 * value.
 *
 * <p><b>How it works.</b> Every object or array that is open has a {@link Level}. That holds one
 * {@link Evaluation} for each schema that applies to it, such as the schema itself, what it refers
 * to and each option of a {@code oneOf}. All of them see every token. What a token settles is
 * settled there, and the rest when the object or array closes. A schema whose turn is only known
 * then, such as a {@code then}, is checked along, and its problems count if its turn comes.
 *
 * <p><b>What it keeps.</b> For each open object or array the counts, the names of its properties
 * and the state of its schemas. Values are kept only for {@code uniqueItems}, and for an {@code
 * enum} or {@code const} that lists objects or arrays, and only the values these are about.
 * Problems are kept that only count if a schema's turn comes, and those that were found.
 *
 * <p>The methods throw {@link SchemaViolationException} as {@link OnViolation} says. After that the
 * check is over, and {@link #violations} has what was found. Not for use from several threads.
 */
public final class TokenValidator {
  // Whether anyone needs to know what is wrong with a value, or only that something is.

  /** Only the answer matters, as with the options of a {@code oneOf}. */
  private static final int QUIET = 0;

  /** The problems count if something else turns out to be so, as with a {@code then}. */
  private static final int MAYBE = 1;

  /** Whatever is wrong is wrong with the whole. */
  private static final int CERTAIN = 2;

  // What the schema around one is going to do with the answer.

  /** Nothing. It is the schema for the whole value. */
  private static final int WHOLE = 0;

  /** It fails too. */
  private static final int PART = 1;

  /** It counts them, for {@code contains}. */
  private static final int COUNTED = 2;

  /** It matters if no other rule turns out to be about this part, for {@code unevaluated...}. */
  private static final int LEFT_OVER = 3;

  /** For a value that breaks rules, if it doesn't matter which or they were reported. */
  private static final Problems UNNAMED = new Problems();

  private final Validator validator;
  private final Node root;
  private final OnViolation onViolation;
  private final List<Violation> violations = new ArrayList<>();
  private final Scope outermost = Scope.empty();
  private final Run run = new Run(null);

  private Level[] levels = new Level[8];
  private int depth;
  private boolean complete;

  /** The schemas for the value that comes next, and who asks. */
  private Asked next = new Asked();

  private boolean prepared;

  /** The newest evaluation by each schema's number, to check a value only once by each schema. */
  private Evaluation[] newest = new Evaluation[16];

  /** How many objects and arrays there were so far. */
  private long opened;

  TokenValidator(Validator validator, Node root, OnViolation onViolation) {
    this.validator = validator;
    this.root = root;
    this.onViolation = onViolation;
  }

  /** The rules that were certainly broken so far. */
  public List<Violation> violations() {
    return Collections.unmodifiableList(violations);
  }

  /** Whether the value is over. */
  public boolean isComplete() {
    return complete;
  }

  /** An object starts. */
  public void startObject() {
    start(true);
  }

  /** An array starts. */
  public void startArray() {
    start(false);
  }

  /**
   * The name of a property.
   *
   * @throws JsonException if the object has it already, as it isn't clear then what it holds
   */
  public void name(String name) {
    Level level = top();
    if (!level.names.add(name)) {
      throw new JsonException("The key \"" + name + "\" is there twice");
    }
    level.name = name;
    for (int i = 0; i < level.count; i++) {
      Evaluation by = level.evaluations[i];
      if (isSettled(by)) {
        continue;
      }
      ContainerRules rules = by.rules;
      if (rules.propertyNames != null && !passes(rules.propertyNames, name, by.scope)) {
        fail(by, "propertyNames", () -> Validator.badName(name));
      }
      if (rules.maxProperties != null && level.names.size() > rules.maxProperties && stops(by)) {
        tooMany(by, level.names.size(), "property", "maxProperties", rules.maxProperties);
      }
    }
  }

  /**
   * A string, a number, {@code true}, {@code false} or {@code null}.
   *
   * @param value gives the value as a {@code String}, {@code Number}, {@code Boolean} or {@code
   *     null}. It is only asked if a schema cares.
   */
  public void value(Supplier<?> value) {
    prepare();
    prepared = false;
    Level around = depth == 0 ? null : top();
    boolean kept = around != null && (around.content != null || around.unique);
    if (next.count > 0 || kept) {
      Object json = value.get();
      for (int i = 0; i < next.count; i++) {
        Evaluation asker = next.askers[i];
        if (asker == null || !isSettled(asker)) {
          answer(asker, next.uses[i], check(next.nodes[i], json, asker, next.uses[i]));
        }
      }
      if (kept) {
        keep(around, json);
      }
    }
    if (depth == 0) {
      finish();
    }
  }

  /** The innermost object ends. */
  public void endObject() {
    end();
  }

  /** The innermost array ends. */
  public void endArray() {
    end();
  }

  // What comes next

  /** The schemas for one value, each with the evaluation around it that asks and what for. */
  private static final class Asked {
    Evaluation[] askers = new Evaluation[4];
    int[] uses = new int[4];
    Node[] nodes = new Node[4];
    int count;

    void add(Evaluation asker, int use, Node node) {
      if (count == askers.length) {
        askers = Arrays.copyOf(askers, count * 2);
        uses = Arrays.copyOf(uses, count * 2);
        nodes = Arrays.copyOf(nodes, count * 2);
      }
      askers[count] = asker;
      uses[count] = use;
      nodes[count++] = node;
    }
  }

  /** Finds the schemas for the next value. */
  private void prepare() {
    if (prepared) {
      return;
    }
    if (complete) {
      throw new IllegalStateException("The value is over");
    }
    prepared = true;
    next.count = 0;
    if (depth == 0) {
      next.add(null, WHOLE, root);
      return;
    }
    Level level = top();
    if (!level.object) {
      level.index++;
    }
    for (int i = 0; i < level.count; i++) {
      Evaluation by = level.evaluations[i];
      if (!isSettled(by)) {
        if (level.object) {
          member(by, level.name);
        } else {
          item(by, level.index);
        }
      }
    }
  }

  private void member(Evaluation by, String name) {
    ContainerRules rules = by.rules;
    boolean known = false;
    Node property = rules.properties.get(name);
    if (property != null) {
      known = true;
      part(by, property);
    }
    if (!rules.patterns.isEmpty()) {
      for (Map.Entry<Pattern, Node> pattern : rules.patterns.entrySet()) {
        if (pattern.getKey().matcher(name).find()) {
          known = true;
          part(by, pattern.getValue());
        }
      }
    }
    if (!known && rules.otherProperties != null) {
      known = true;
      part(by, rules.otherProperties);
    }
    if (known) {
      if (by.seen != null) {
        by.seen.properties.add(name);
      }
    } else {
      leftOver(by, rules.unevaluatedProperties);
    }
  }

  private void item(Evaluation by, int index) {
    ContainerRules rules = by.rules;
    Node node = index < rules.prefix.size() ? rules.prefix.get(index) : rules.items;
    if (node != null) {
      part(by, node);
      if (by.seen != null) {
        by.seen.items.set(index);
      }
    } else {
      leftOver(by, rules.unevaluatedItems);
    }
    if (rules.contains != null) {
      next.add(by, COUNTED, rules.contains);
    }
    if (rules.maxItems != null && index >= rules.maxItems && stops(by)) {
      tooMany(by, index + 1, "item", "maxItems", rules.maxItems);
    }
  }

  private void part(Evaluation by, Node node) {
    if (!node.acceptsAll()) {
      next.add(by, PART, node);
    }
  }

  private void leftOver(Evaluation by, Node node) {
    // The schema false needs no look at the value. Its turn comes at the end.
    if (node != null && !isFalse(node) && !node.acceptsAll()) {
      next.add(by, LEFT_OVER, node);
    }
  }

  private static boolean isFalse(Node node) {
    return Boolean.FALSE.equals(node.location.schema());
  }

  // Single values

  private boolean passes(Node node, Object json, Scope scope) {
    run.start(scope, null);
    return node.test(json, "", run, null);
  }

  /** Checks a value that isn't an object or array. Gives null if nothing is wrong. */
  private Problems check(Node node, Object json, Evaluation asker, int use) {
    Scope scope = asker == null ? outermost : asker.scope;
    if (passes(node, json, scope)) {
      return null;
    }
    int voice = voice(asker, use);
    if (voice == QUIET) {
      return UNNAMED;
    }
    // Once more, for the words. Most values are fine and never need their place written out.
    List<Violation> found = new ArrayList<>();
    run.start(scope, found);
    node.test(json, path(depth), run, null);
    if (voice == MAYBE) {
      Problems out = new Problems();
      out.own.addAll(found);
      return out;
    }
    for (Violation violation : found) {
      report(violation);
    }
    return UNNAMED;
  }

  // Objects and arrays

  /** An object or array that is open. */
  private static final class Level {
    boolean object;
    final Names names = new Names();
    String name;
    int index;

    /** The schemas that apply, with those that one needs before it. */
    Evaluation[] evaluations = new Evaluation[4];

    int count;

    /** Who asked for this value to be checked, and the evaluation with the answer for each. */
    Asked asked = new Asked();

    Evaluation[] answers = new Evaluation[4];

    /** Whether the items must differ. */
    boolean unique;

    /** What the value holds, if some rule has to compare it. */
    Object content;
  }

  /** One schema and one object or array. */
  private static final class Evaluation {
    final Node node;
    final ContainerRules rules;
    final Scope scope;
    final int voice;
    final long value;

    /** What the schema's own rules and those that hold in place were about, if anyone asks. */
    final Seen seen;

    /** Another evaluation of the same value by the same schema. */
    Evaluation other;

    boolean failed;
    boolean finished;

    /** Set if the answer depends on itself. */
    JsonException endless;

    /** What is wrong, if that isn't certain to count. */
    Problems problems;

    // Of the schemas for the same value. Each is null if there is none.
    Evaluation[] must;
    Evaluation[] any;
    Evaluation[] one;
    Evaluation not;
    Evaluation condition;
    Evaluation then;
    Evaluation otherwise;
    Evaluation[] dependent;

    int matches;
    Set<String> items;
    boolean repeats;
    List<LeftOver> leftOver;

    Evaluation(
        Node node, ContainerRules rules, Scope scope, int voice, long value, boolean evaluates) {
      this.node = node;
      this.rules = rules;
      this.scope = scope;
      this.voice = voice;
      this.value = value;
      this.seen = evaluates ? new Seen() : null;
    }
  }

  /** A part that no rule of its schema is about so far, and what is wrong if that stays so. */
  private record LeftOver(String name, int index, Problems problems) {}

  /**
   * Broken rules that may come to count. Several schemas can need the same one, and each of those
   * be needed by several again. So they refer to its problems and don't copy them, and each is
   * reported once.
   */
  private static final class Problems {
    final List<Violation> own = new ArrayList<>(1);
    final List<Problems> others = new ArrayList<>(0);
    boolean reported;
  }

  private Level top() {
    return levels[depth - 1];
  }

  private void start(boolean object) {
    prepare();
    prepared = false;
    if (depth == levels.length) {
      levels = Arrays.copyOf(levels, depth * 2);
    }
    Level around = depth == 0 ? null : top();
    Level level = levels[depth];
    if (level == null) {
      level = levels[depth] = new Level();
    }
    depth++;
    opened++;
    level.object = object;
    level.names.clear();
    level.index = -1;
    level.count = 0;
    level.unique = false;
    level.content = null;
    Asked asked = next;
    next = level.asked;
    level.asked = asked;
    if (level.answers.length < asked.count) {
      level.answers = new Evaluation[asked.askers.length];
    }
    for (int i = 0; i < asked.count; i++) {
      Evaluation asker = asked.askers[i];
      level.answers[i] =
          asker != null && isSettled(asker)
              ? null
              : open(
                  asked.nodes[i],
                  asker == null ? outermost : asker.scope,
                  voice(asker, asked.uses[i]));
    }
    boolean compared = around != null && (around.content != null || around.unique);
    for (int i = 0; i < level.count; i++) {
      Evaluation by = level.evaluations[i];
      if (!isSettled(by)) {
        level.unique |= !object && by.rules.uniqueItems;
        compared |=
            by.rules.allowed != null && by.rules.listsSuch(object)
                || by.rules.hasConstant && by.rules.isConstantSuch(object);
      }
    }
    if (compared) {
      level.content = object ? new LinkedHashMap<String, Object>() : new ArrayList<>();
    }
  }

  /** Starts to check the innermost object or array by a schema, and by all that it leads to. */
  private Evaluation open(Node node, Scope around, int voice) {
    Level level = top();
    ContainerRules rules = node.containerRules();
    Scope scope = around.enter(node.location.resource);
    if (rules.number >= newest.length) {
      newest = Arrays.copyOf(newest, Math.max(rules.number + 1, newest.length * 2));
    }
    Evaluation before = newest[rules.number];
    if (before != null && before.value != opened) {
      before = null;
    }
    for (Evaluation same = before; same != null; same = same.other) {
      if (same.scope == scope && same.voice >= voice) {
        // This is also what ends a reference that leads back to where it came from.
        return same;
      }
    }
    Evaluation by = new Evaluation(node, rules, scope, voice, opened, validator.evaluates);
    by.other = before;
    newest[rules.number] = by;
    whole(by, level.object);
    if (rules.inPlace && !isSettled(by)) {
      int maybe = Math.min(voice, MAYBE);
      int fixed = rules.must.size();
      by.must = openAll(rules.must, scope, voice, rules.dynamic == null ? fixed : fixed + 1);
      if (rules.dynamic != null) {
        by.must[fixed] = open(rules.dynamic.apply(scope), scope, voice);
      }
      by.any = rules.any == null ? null : openAll(rules.any, scope, QUIET, rules.any.size());
      by.one = rules.one == null ? null : openAll(rules.one, scope, QUIET, rules.one.size());
      by.not = openIf(rules.not, scope, QUIET);
      by.condition = openIf(rules.condition, scope, QUIET);
      by.then = openIf(rules.then, scope, maybe);
      by.otherwise = openIf(rules.otherwise, scope, maybe);
      if (level.object && !rules.dependent.isEmpty()) {
        by.dependent = new Evaluation[rules.dependent.size()];
        for (int i = 0; i < by.dependent.length; i++) {
          by.dependent[i] = open(rules.dependent.get(i).getValue(), scope, maybe);
        }
      }
    }
    if (level.count == level.evaluations.length) {
      level.evaluations = Arrays.copyOf(level.evaluations, level.count * 2);
    }
    level.evaluations[level.count++] = by;
    return by;
  }

  private Evaluation[] openAll(List<Node> nodes, Scope scope, int voice, int size) {
    Evaluation[] out = new Evaluation[size];
    for (int i = 0; i < nodes.size(); i++) {
      out[i] = open(nodes.get(i), scope, voice);
    }
    return out;
  }

  private Evaluation openIf(Node node, Scope scope, int voice) {
    return node == null ? null : open(node, scope, voice);
  }

  /** What the first token settles. */
  private void whole(Evaluation by, boolean object) {
    ContainerRules rules = by.rules;
    if (!rules.allows) {
      fail(by, "", () -> Validator.NOT_ALLOWED);
      return;
    }
    String type = object ? "object" : "array";
    if (!rules.types.isEmpty() && !rules.types.contains(type)) {
      fail(by, "type", () -> Validator.wrongType(type, rules.types));
    }
    if (rules.allowed != null && !rules.listsSuch(object)) {
      fail(by, "enum", () -> Validator.notIn(rules.allowed));
    }
    if (rules.hasConstant && !rules.isConstantSuch(object)) {
      fail(by, "const", () -> Validator.notThe(rules.constant));
    }
  }

  private void end() {
    Level level = top();
    for (int i = 0; i < level.count; i++) {
      Evaluation by = level.evaluations[i];
      if (!isSettled(by)) {
        try {
          close(by, level);
        } catch (Endless e) {
          // Only matters if the answer is needed. A schema for a case that isn't there may do this.
          by.endless = e;
        }
      }
      by.items = null;
      by.finished = true;
    }
    depth--;
    Asked asked = level.asked;
    for (int i = 0; i < asked.count; i++) {
      Evaluation by = level.answers[i];
      Evaluation asker = asked.askers[i];
      if (by != null && (asker == null || !isSettled(asker))) {
        if (by.endless != null) {
          throw by.endless;
        }
        Problems problems = by.problems == null ? UNNAMED : by.problems;
        answer(asker, asked.uses[i], by.failed ? problems : null);
      }
    }
    Object content = level.content;
    level.content = null;
    if (depth == 0) {
      finish();
    } else if (content != null) {
      keep(top(), content);
    }
  }

  /** What only the last token settles. */
  private void close(Evaluation by, Level level) {
    ContainerRules rules = by.rules;
    if (level.object) {
      int size = level.names.size();
      size(by, size, "property", "Properties", rules.minProperties, rules.maxProperties);
      has(by, level, rules.required, "required");
      needs(by, level, rules.dependentRequired, "dependentRequired");
      needs(by, level, rules.dependencies, "dependencies");
    } else {
      size(by, level.index + 1, "item", "Items", rules.minItems, rules.maxItems);
      if (rules.contains != null) {
        int found = by.matches;
        if (found < rules.minContains) {
          fail(by, "contains", () -> Validator.tooFewMatches(found, rules.minContains));
        } else if (rules.maxContains != null && found > rules.maxContains) {
          fail(by, "maxContains", () -> Validator.tooManyMatches(found, rules.maxContains));
        }
      }
    }
    if (rules.allowed != null
        && rules.listsSuch(level.object)
        && rules.allowed.stream().noneMatch(option -> Json.equal(option, level.content))) {
      fail(by, "enum", () -> Validator.notIn(rules.allowed));
    }
    if (rules.hasConstant
        && rules.isConstantSuch(level.object)
        && !Json.equal(rules.constant, level.content)) {
      fail(by, "const", () -> Validator.notThe(rules.constant));
    }
    if (rules.inPlace && !isSettled(by)) {
      combine(by, level);
    }
    if (rules.unevaluatedItems != null || rules.unevaluatedProperties != null) {
      leftOvers(by, level);
    }
  }

  private void size(
      Evaluation by, int size, String unit, String keyword, Integer min, Integer max) {
    if (min != null && size < min) {
      fail(by, "min" + keyword, () -> Validator.tooFew(size, unit, min));
    } else if (max != null && size > max) {
      tooMany(by, size, unit, "max" + keyword, max);
    }
  }

  private void tooMany(Evaluation by, int size, String unit, String keyword, int max) {
    fail(by, keyword, () -> Validator.tooMany(size, unit, max));
  }

  private void has(Evaluation by, Level level, List<?> names, String keyword) {
    for (Object name : names) {
      if (!level.names.contains(name)) {
        fail(by, keyword, () -> Validator.hasNo(name), (String) name);
      }
    }
  }

  private void needs(Evaluation by, Level level, Map<String, List<?>> all, String keyword) {
    if (!all.isEmpty()) {
      all.forEach(
          (name, names) -> {
            if (level.names.contains(name)) {
              has(by, level, names, keyword);
            }
          });
    }
  }

  /** Puts together what the schemas for the same value say. */
  private void combine(Evaluation by, Level level) {
    ContainerRules rules = by.rules;
    if (by.must != null) {
      for (Evaluation each : by.must) {
        take(by, each);
      }
    }
    if (by.any != null && matches(by, by.any, by.seen == null ? 1 : by.any.length) == 0) {
      fail(by, "anyOf", () -> Validator.noOption(rules.any.size()));
    }
    if (by.one != null) {
      int matches = matches(by, by.one, 2);
      if (matches != 1) {
        fail(
            by,
            "oneOf",
            () -> matches > 1 ? Validator.SEVERAL_OPTIONS : Validator.noOption(rules.one.size()));
      }
    }
    if (by.not != null && holds(by.not)) {
      fail(by, "not", () -> Validator.FORBIDDEN);
    }
    if (by.condition != null) {
      boolean met = holds(by.condition);
      if (met) {
        look(by, by.condition);
      }
      Evaluation turn = met ? by.then : by.otherwise;
      if (turn != null) {
        take(by, turn);
      }
    }
    if (by.dependent != null) {
      for (int i = 0; i < by.dependent.length; i++) {
        if (level.names.contains(rules.dependent.get(i).getKey())) {
          take(by, by.dependent[i]);
        }
      }
    }
  }

  /** The answer of a schema depends on itself. */
  private static final class Endless extends JsonException {
    private static final long serialVersionUID = 1L;

    Endless(Node node) {
      super("The check at " + node.location + " goes round in circles");
    }
  }

  private static boolean holds(Evaluation by) {
    if (!by.finished || by.endless != null) {
      throw new Endless(by.node);
    }
    return !by.failed;
  }

  /** Counts the options that hold, up to where more make no difference. */
  private static int matches(Evaluation by, Evaluation[] options, int enough) {
    int matches = 0;
    for (Evaluation option : options) {
      if (holds(option)) {
        matches++;
        look(by, option);
        if (matches == enough) {
          break;
        }
      }
    }
    return matches;
  }

  /** Has a schema fail if another one that it needs fails. */
  private void take(Evaluation by, Evaluation needed) {
    if (holds(needed)) {
      look(by, needed);
    } else {
      failWith(by, needed.problems);
    }
  }

  /** What a schema that holds has looked at counts for the one around it. */
  private static void look(Evaluation by, Evaluation other) {
    if (by.seen != null) {
      by.seen.add(other.seen);
    }
  }

  private void leftOvers(Evaluation by, Level level) {
    if (by.leftOver != null) {
      for (LeftOver part : by.leftOver) {
        boolean looked =
            level.object
                ? by.seen.properties.contains(part.name)
                : by.seen.items.get(part.index);
        if (!looked) {
          failWith(by, part.problems);
        }
      }
    }
    if (level.object && by.rules.unevaluatedProperties != null) {
      boolean never = isFalse(by.rules.unevaluatedProperties);
      level.names.forEach(
          name -> {
            if (by.seen.properties.add(name) && never && !isSettled(by)) {
              refuse(by, by.rules.unevaluatedProperties, Dialect.escape(name));
            }
          });
    } else if (!level.object && by.rules.unevaluatedItems != null) {
      int size = level.index + 1;
      if (isFalse(by.rules.unevaluatedItems)) {
        int i = by.seen.items.nextClearBit(0);
        for (; i < size && !isSettled(by); i = by.seen.items.nextClearBit(i + 1)) {
          refuse(by, by.rules.unevaluatedItems, Integer.toString(i));
        }
      }
      by.seen.items.set(0, size);
    }
  }

  /** A part of the innermost object or array is there, and a schema says that it mustn't be. */
  private void refuse(Evaluation by, Node never, String part) {
    by.failed = true;
    if (by.voice != QUIET) {
      add(
          by,
          new Violation(
              path(depth - 1) + "/" + part,
              never.location.toString(),
              Validator.NOT_ALLOWED,
              null));
    }
  }

  // Answers

  private static int voice(Evaluation asker, int use) {
    return switch (use) {
      case WHOLE -> CERTAIN;
      case PART -> asker.voice;
      case LEFT_OVER -> Math.min(asker.voice, MAYBE);
      default -> QUIET;
    };
  }

  /**
   * Tells a schema what came of a part of its value.
   *
   * @param problems what is wrong, or null if nothing is
   */
  private void answer(Evaluation asker, int use, Problems problems) {
    if (use == COUNTED) {
      if (problems == null) {
        asker.matches++;
        if (asker.rules.containsMarks && asker.seen != null) {
          asker.seen.items.set(top().index);
        }
        Integer max = asker.rules.maxContains;
        int found = asker.matches;
        if (max != null && found > max && stops(asker)) {
          fail(asker, "maxContains", () -> Validator.tooManyMatches(found, max));
        }
      }
    } else if (use == PART && problems != null) {
      failWith(asker, problems);
    } else if (use == LEFT_OVER && problems != null) {
      if (asker.leftOver == null) {
        asker.leftOver = new ArrayList<>();
      }
      asker.leftOver.add(new LeftOver(top().name, top().index, problems));
    }
  }

  /** Keeps a value for the rules that compare. */
  @SuppressWarnings("unchecked")
  private void keep(Level around, Object json) {
    if (around.content instanceof Map<?, ?> map) {
      ((Map<String, Object>) map).put(around.name, json);
    } else if (around.content instanceof List<?> list) {
      ((List<Object>) list).add(json);
    }
    if (around.unique) {
      String normal = Json.normalize(json);
      for (int i = 0; i < around.count; i++) {
        Evaluation by = around.evaluations[i];
        if (!by.rules.uniqueItems || isSettled(by)) {
          continue;
        }
        if (by.items == null) {
          by.items = new HashSet<>();
        }
        if (!by.items.add(normal) && !by.repeats) {
          by.repeats = true;
          fail(by, "uniqueItems", () -> Validator.SAME_ITEM);
        }
      }
    }
  }

  /** Whether the first problem is all that matters about a schema. */
  private boolean stops(Evaluation by) {
    return by.voice == QUIET || onViolation == OnViolation.FAIL_FAST;
  }

  /** Whether nothing that follows can change what comes of a schema. */
  private boolean isSettled(Evaluation by) {
    return by.failed && stops(by);
  }

  private void fail(Evaluation by, String keyword, Supplier<String> message) {
    fail(by, keyword, message, null);
  }

  /** A rule about the innermost object or array is broken. */
  private void fail(Evaluation by, String keyword, Supplier<String> message, String missing) {
    by.failed = true;
    if (by.voice != QUIET) {
      String rule = keyword.isEmpty() ? "" : "/" + Dialect.escape(keyword);
      add(by, new Violation(path(depth - 1), by.node.location + rule, message.get(), missing));
    }
  }

  private void add(Evaluation by, Violation violation) {
    if (by.voice == CERTAIN) {
      report(violation);
    } else {
      problems(by).own.add(violation);
    }
  }

  /** What a schema needs is broken. */
  private void failWith(Evaluation by, Problems problems) {
    by.failed = true;
    if (problems == null || problems == UNNAMED || by.voice == QUIET) {
      return;
    }
    if (by.voice == CERTAIN) {
      report(problems);
    } else {
      problems(by).others.add(problems);
    }
  }

  private static Problems problems(Evaluation by) {
    if (by.problems == null) {
      by.problems = new Problems();
    }
    return by.problems;
  }

  private void report(Problems problems) {
    if (!problems.reported) {
      problems.reported = true;
      for (Violation violation : problems.own) {
        report(violation);
      }
      for (Problems other : problems.others) {
        report(other);
      }
    }
  }

  private void report(Violation violation) {
    violations.add(violation);
    if (onViolation == OnViolation.FAIL_FAST) {
      throw new SchemaViolationException(violations);
    }
  }

  private void finish() {
    complete = true;
    if (onViolation == OnViolation.FAIL_AT_END && !violations.isEmpty()) {
      throw new SchemaViolationException(violations);
    }
  }

  /** The way to what the innermost of this many levels is at, as a JSON Pointer. */
  private String path(int count) {
    StringBuilder out = new StringBuilder();
    for (int i = 0; i < count; i++) {
      out.append('/');
      if (levels[i].object) {
        out.append(Dialect.escape(levels[i].name));
      } else {
        out.append(levels[i].index);
      }
    }
    return out.toString();
  }

  /** The names in one object. Most objects have few, and then a set isn't worth its while. */
  private static final class Names {
    private static final int FEW = 16;

    private final String[] few = new String[FEW];
    private int size;
    private Set<String> many;

    boolean add(String name) {
      if (many == null && size == FEW) {
        many = new HashSet<>(Arrays.asList(few));
      }
      if (many != null) {
        boolean added = many.add(name);
        size = many.size();
        return added;
      }
      if (contains(name)) {
        return false;
      }
      few[size++] = name;
      return true;
    }

    boolean contains(Object name) {
      if (many != null) {
        return many.contains(name);
      }
      for (int i = 0; i < size; i++) {
        if (few[i].equals(name)) {
          return true;
        }
      }
      return false;
    }

    int size() {
      return size;
    }

    void forEach(Consumer<String> action) {
      if (many != null) {
        many.forEach(action);
      } else {
        for (int i = 0; i < size; i++) {
          action.accept(few[i]);
        }
      }
    }

    void clear() {
      size = 0;
      many = null;
    }
  }
}
