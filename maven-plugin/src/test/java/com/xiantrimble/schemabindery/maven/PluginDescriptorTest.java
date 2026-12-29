package com.xiantrimble.schemabindery.maven;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.xiantrimble.schemabindery.generator.Setting;
import java.io.InputStream;
import java.util.Map;
import java.util.TreeMap;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class PluginDescriptorTest {
  @Test
  void bothGoalsOfferEverySetting() throws Exception {
    for (String goal : new String[] {"generate", "generate-test"}) {
      Map<String, Element> parameters = parameters(goal);
      for (Setting setting : Setting.values()) {
        assertTrue(parameters.containsKey(setting.parameter()), goal + " lacks " + setting);
      }
    }
  }

  @Test
  void everyParameterIsExplained() throws Exception {
    for (String goal : new String[] {"generate", "generate-test"}) {
      parameters(goal)
          .forEach(
              (name, parameter) ->
                  assertFalse(
                      text(parameter, "editable").equals("true")
                          && text(parameter, "description").isEmpty(),
                      name));
    }
  }

  private static Map<String, Element> parameters(String goal) throws Exception {
    try (InputStream in =
        GenerateMojo.class.getResourceAsStream("/META-INF/maven/plugin.xml")) {
      NodeList mojos =
          DocumentBuilderFactory.newInstance()
              .newDocumentBuilder()
              .parse(in)
              .getElementsByTagName("mojo");
      Map<String, Element> out = new TreeMap<>();
      for (int i = 0; i < mojos.getLength(); i++) {
        Element mojo = (Element) mojos.item(i);
        if (text(mojo, "goal").equals(goal)) {
          NodeList parameters = mojo.getElementsByTagName("parameter");
          for (int k = 0; k < parameters.getLength(); k++) {
            Element parameter = (Element) parameters.item(k);
            out.put(text(parameter, "name"), parameter);
          }
        }
      }
      return out;
    }
  }

  private static String text(Element element, String name) {
    return element.getElementsByTagName(name).item(0).getTextContent();
  }
}
