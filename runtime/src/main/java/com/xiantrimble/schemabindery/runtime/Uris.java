package com.xiantrimble.schemabindery.runtime;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves references as RFC 3986 says. {@link java.net.URI} refuses some legal references and
 * resolves an empty one wrongly.
 */
final class Uris {
  private static final Pattern PARTS =
      Pattern.compile("^(?:([^:/?#]+):)?(?://([^/?#]*))?([^?#]*)(?:\\?([^#]*))?(?:#(.*))?$",
          Pattern.DOTALL);

  private Uris() {}

  static String resolve(String base, String reference) {
    Matcher r = match(reference);
    Matcher b = match(base);
    if (r.group(1) != null) {
      return join(r.group(1), r.group(2), dots(r.group(3)), r.group(4), r.group(5));
    }
    if (r.group(2) != null) {
      return join(b.group(1), r.group(2), dots(r.group(3)), r.group(4), r.group(5));
    }
    String path = r.group(3);
    if (path.isEmpty()) {
      String query = r.group(4) != null ? r.group(4) : b.group(4);
      return join(b.group(1), b.group(2), b.group(3), query, r.group(5));
    }
    if (!path.startsWith("/")) {
      String basePath = b.group(3);
      path =
          b.group(2) != null && basePath.isEmpty()
              ? "/" + path
              : basePath.substring(0, basePath.lastIndexOf('/') + 1) + path;
    }
    return join(b.group(1), b.group(2), dots(path), r.group(4), r.group(5));
  }

  /** The part before {@code #}. */
  static String withoutFragment(String uri) {
    int hash = uri.indexOf('#');
    return hash < 0 ? uri : uri.substring(0, hash);
  }

  /** The decoded part after {@code #}, or an empty string. */
  static String fragment(String uri) {
    int hash = uri.indexOf('#');
    return hash < 0 ? "" : decode(uri.substring(hash + 1));
  }

  private static String decode(String text) {
    if (text.indexOf('%') < 0) {
      return text;
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
    for (int i = 0; i < bytes.length; i++) {
      if (bytes[i] == '%' && i + 2 < bytes.length) {
        int high = Character.digit(bytes[i + 1], 16);
        int low = Character.digit(bytes[i + 2], 16);
        if (high >= 0 && low >= 0) {
          out.write(high * 16 + low);
          i += 2;
          continue;
        }
      }
      out.write(bytes[i]);
    }
    return out.toString(StandardCharsets.UTF_8);
  }

  private static Matcher match(String uri) {
    Matcher matcher = PARTS.matcher(uri);
    if (!matcher.matches()) {
      throw new JsonException("Not a URI reference: " + uri);
    }
    return matcher;
  }

  private static String join(
      String scheme, String authority, String path, String query, String fragment) {
    StringBuilder out = new StringBuilder();
    if (scheme != null) {
      out.append(scheme).append(':');
    }
    if (authority != null) {
      out.append("//").append(authority);
    }
    out.append(path);
    if (query != null) {
      out.append('?').append(query);
    }
    if (fragment != null) {
      out.append('#').append(fragment);
    }
    return out.toString();
  }

  private static String dots(String path) {
    if (!path.contains("./") && !path.endsWith("/.") && !path.endsWith("/..")) {
      return path;
    }
    java.util.ArrayDeque<String> out = new java.util.ArrayDeque<>();
    String[] parts = path.split("/", -1);
    boolean absolute = path.startsWith("/");
    for (int i = absolute ? 1 : 0; i < parts.length; i++) {
      boolean last = i == parts.length - 1;
      if (parts[i].equals("..")) {
        out.pollLast();
        if (last) {
          out.addLast("");
        }
      } else if (parts[i].equals(".")) {
        if (last) {
          out.addLast("");
        }
      } else {
        out.addLast(parts[i]);
      }
    }
    return (absolute ? "/" : "") + String.join("/", out);
  }
}
