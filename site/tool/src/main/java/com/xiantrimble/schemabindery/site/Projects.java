package com.xiantrimble.schemabindery.site;

import com.google.gson.Gson;
import com.xiantrimble.schemabindery.annotation.Catalog;
import com.xiantrimble.schemabindery.gson.SchemaAdapterFactory;
import com.xiantrimble.schemabindery.jsonb.SchemaDeserializer;
import com.xiantrimble.schemabindery.runtime.Json;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Runs the projects that Getting started shows, which Maven has built by now, and lists the settings
 * of the Maven plugin. Writes both as one JSON file.
 */
public final class Projects {
  private Projects() {}

  /** Takes the site's folder, the plugin's descriptor and the file to write. */
  public static void main(String[] args) throws Exception {
    Path site = Path.of(args[0]).normalize();
    Path shop = site.resolve("projects/shop");
    String schema = "book.json";
    if (!Files.readString(shop.resolve("src/main/json-schema").resolve(schema))
        .equals(Files.readString(site.resolve("examples/book").resolve(schema)))) {
      throw new IllegalStateException("The project and the example have a different " + schema);
    }
    Map<String, Object> out = new LinkedHashMap<>();
    Path guests = site.resolve("projects/gson/target/classes");
    // Without Jackson, as in a project that only has Gson.
    String gson =
        Examples.classPath(Catalog.class, Json.class, SchemaAdapterFactory.class, Gson.class);
    Path guestsOfJsonb = site.resolve("projects/jsonb/target/classes");
    String jsonb =
        Examples.classPath(
            Catalog.class,
            Json.class,
            SchemaDeserializer.class,
            jakarta.json.bind.Jsonb.class,
            jakarta.json.spi.JsonProvider.class,
            org.eclipse.yasson.JsonBindingProvider.class,
            org.eclipse.parsson.JsonProviderImpl.class);
    Path orders = site.resolve("projects/orders/target");
    Path people = site.resolve("projects/people/target");
    Path checking = site.resolve("projects/checking/target/classes");
    String jackson2 =
        Examples.classPath(
            Catalog.class,
            Json.class,
            com.xiantrimble.schemabindery.jackson2.SchemaModule.class,
            com.fasterxml.jackson.databind.ObjectMapper.class,
            com.fasterxml.jackson.core.JsonParser.class,
            com.fasterxml.jackson.annotation.JsonProperty.class);
    Map<String, String> frameworks =
        Map.of(
            "Jackson3", Examples.classPath(), "Jackson2", jackson2, "Gson", gson, "Jsonb", jsonb);
    String linked = people.resolve("classes") + File.pathSeparator + Examples.classPath();
    out.put(
        "output",
        Map.of(
            "checking", runAll(checking, frameworks, "With"),
            "checkingOwn", runAll(checking, frameworks, "OwnWith"),
            "orders", run(orders.resolve("classes"), linked, "com.example.orders.App"),
            "shop", run(shop.resolve("target/classes"), Examples.classPath(), "com.example.App"),
            "gson", run(guests, gson, "com.example.App"),
            "withoutFactory", run(guests, gson, "com.example.WithoutFactory"),
            "jsonb", run(guestsOfJsonb, jsonb, "com.example.App"),
            "withoutAdapter", run(guestsOfJsonb, jsonb, "com.example.WithoutAdapter")));
    out.put(
        "generated",
        Map.of(
            "person", generated(people, "com/example/people/PersonSchema.java"),
            "order", generated(orders, "com/example/orders/OrderSchema.java"),
            "courier", generated(orders, "com/example/orders/CourierSchema.java")));
    out.put("settings", settings(Path.of(args[1]).normalize()));
    Files.writeString(Path.of(args[2]).normalize(), Json.writePretty(out));
  }

  /** A file that the plugin generated, short and in full, as the examples have theirs. */
  private static Object generated(Path target, String path) throws IOException {
    String full =
        Files.readString(target.resolve("generated-sources/schema-bindery").resolve(path));
    return Map.of(
        "path", path, "full", full.strip(), "short", Trim.trim(full, Set.of(), Set.of()));
  }

  /** Runs the same program for each framework. The site shows the output once, for all of them. */
  private static String runAll(Path classes, Map<String, String> frameworks, String name)
      throws IOException, InterruptedException {
    Map<String, String> outputs = new LinkedHashMap<>();
    for (Map.Entry<String, String> each : frameworks.entrySet()) {
      String program = "com.example." + name + each.getKey();
      outputs.put(each.getKey(), run(classes, each.getValue(), program));
    }
    if (Set.copyOf(outputs.values()).size() != 1) {
      throw new IllegalStateException("The frameworks don't print the same: " + outputs);
    }
    return outputs.get("Jackson3");
  }

  private static String run(Path classes, String classPath, String program)
      throws IOException, InterruptedException {
    Process process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                classes + File.pathSeparator + classPath,
                program)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start();
    String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    if (process.waitFor() != 0 || text.isBlank()) {
      throw new IllegalStateException(program + " doesn't work");
    }
    return text.strip();
  }

  /** What can go under {@code <configuration>} for the goal {@code generate}. */
  private static List<Object> settings(Path descriptor) throws Exception {
    Element plugin =
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(descriptor.toFile())
            .getDocumentElement();
    Element goal =
        elements(plugin.getElementsByTagName("mojo"))
            .filter(mojo -> text(mojo, "goal").equals("generate"))
            .findFirst()
            .orElseThrow();
    Map<String, Element> values =
        elements(goal.getElementsByTagName("configuration").item(0).getChildNodes())
            .collect(Collectors.toMap(Element::getTagName, value -> value));
    List<Object> settings = new ArrayList<>();
    for (Element parameter : elements(goal.getElementsByTagName("parameter")).toList()) {
      if (!text(parameter, "editable").equals("true")) {
        continue;
      }
      String name = text(parameter, "name");
      Element value = values.get(name);
      if (!value.getTextContent().equals("${schemaBindery." + name + "}")) {
        throw new IllegalStateException(name + " has another name on Maven's command line");
      }
      settings.add(
          Map.of(
              "name", name,
              "description", text(parameter, "description"),
              "standard",
                  value
                      .getAttribute("default-value")
                      .replace("${project.basedir}/", "")
                      .replace("${project.build.directory}", "target")));
    }
    return settings;
  }

  private static String text(Element element, String child) {
    return element.getElementsByTagName(child).item(0).getTextContent();
  }

  private static Stream<Element> elements(NodeList nodes) {
    return IntStream.range(0, nodes.getLength())
        .mapToObj(nodes::item)
        .filter(Element.class::isInstance)
        .map(Element.class::cast);
  }
}
