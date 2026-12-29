package com.xiantrimble.schemabindery.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.xiantrimble.schemabindery.runtime.SchemaStore;
import com.xiantrimble.schemabindery.runtime.Validator;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks the rules themselves, before any class is generated. */
class ValidatorSuiteTest {
  @Test
  void agreesWithTheOfficialSuite() {
    List<String> wrong = new ArrayList<>();
    int count = 0;
    for (Suite.Case c : Suite.cases()) {
      try {
        SchemaStore store = new SchemaStore(c.draft());
        c.others().forEach(store::add);
        SchemaStore.Document document = store.add("schema.json", c.schema());
        Validator validator = new Validator(store);
        for (Suite.Instance i : c.instances()) {
          count++;
          if (validator.isValid(document.location(), i.data()) != i.valid()) {
            wrong.add(c + " / " + i.description());
          }
        }
      } catch (RuntimeException e) {
        wrong.add(c + " threw " + e);
      }
    }
    System.out.println("Checked " + count + " values, " + wrong.size() + " wrong");
    assertEquals("", String.join("\n", wrong));
  }
}
