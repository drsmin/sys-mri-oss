package io.github.drsmin.sysmri.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 여러 거래를 한 앱으로 모을 때 같은 HTTP 메서드·경로를 두 거래가 잡았는지 본다(D-043) — 그러면 앱이 뜨지 않는다. 컨트롤러 원문의 매핑 애노테이션을 읽는
 * 근사다(클래스 {@code @RequestMapping} + 메서드 {@code @Get/Post/Put/Delete/PatchMapping} 의 첫 경로).
 */
final class HttpRoutes {

  private static final Pattern CONTROLLER = Pattern.compile("@(Rest)?Controller\\b");
  private static final Pattern MAPPING =
      Pattern.compile(
          "@(Get|Post|Put|Delete|Patch|Request)Mapping\\b(?:\\s*\\(\\s*(?:(?:value|path)\\s*=\\s*)?\\{?\\s*\"([^\"]*)\")?");
  private static final Pattern CLASS =
      Pattern.compile("(?m)^\\s*(?:(?:public|final|abstract)\\s+)*class\\s+\\w+");

  private HttpRoutes() {}

  /** 컨트롤러 원문이 잡은 "메서드 경로" 목록(컨트롤러가 아니면 빈 목록). */
  static List<String> of(String source) {
    if (!CONTROLLER.matcher(source).find()) {
      return List.of();
    }
    Matcher cls = CLASS.matcher(source);
    int body = cls.find() ? cls.start() : 0;
    String prefix = "";
    List<String> out = new ArrayList<>();
    Matcher m = MAPPING.matcher(source);
    while (m.find()) {
      String path = m.group(2) == null ? "" : m.group(2);
      if (m.start() < body) {
        if (m.group(1).equals("Request")) {
          prefix = path;
        }
        continue;
      }
      String verb =
          m.group(1).equals("Request") ? "ANY" : m.group(1).toUpperCase(java.util.Locale.ROOT);
      out.add(verb + " " + join(prefix, path));
    }
    return out;
  }

  private static String join(String a, String b) {
    String s = ("/" + a + "/" + b).replaceAll("/+", "/");
    return s.length() > 1 && s.endsWith("/") ? s.substring(0, s.length() - 1) : s;
  }

  /** 두 거래가 같은 경로를 잡았으면 거절한다. */
  static void check(List<SharedPorts.Module> modules) {
    Map<String, String> owner = new LinkedHashMap<>();
    List<String> clash = new ArrayList<>();
    for (SharedPorts.Module m : modules) {
      for (Map.Entry<String, String> f : m.files().entrySet()) {
        if (!f.getKey().startsWith("src/main/java/") || !f.getKey().endsWith(".java")) {
          continue;
        }
        for (String r : of(f.getValue())) {
          String prev = owner.putIfAbsent(r, m.manifest().tx());
          String path = r.substring(r.indexOf(' ') + 1);
          if (prev != null && !prev.equals(m.manifest().tx())) {
            clash.add(r + " (" + prev + " · " + m.manifest().tx() + ")");
          }
          anyClash(owner, r, path, m.manifest().tx(), clash);
        }
      }
    }
    if (!clash.isEmpty()) {
      throw new IllegalArgumentException("두 거래가 같은 HTTP 경로를 잡았다(한 앱으로 띄울 수 없다): " + clash);
    }
  }

  /** {@code @RequestMapping}(메서드 무관)은 같은 경로의 어느 메서드와도 부딪친다. */
  private static void anyClash(
      Map<String, String> owner, String route, String path, String tx, List<String> clash) {
    for (Map.Entry<String, String> e : owner.entrySet()) {
      String other = e.getKey();
      boolean samePath = other.substring(other.indexOf(' ') + 1).equals(path);
      boolean oneAny = route.startsWith("ANY ") != other.startsWith("ANY ");
      if (samePath && oneAny && !e.getValue().equals(tx)) {
        clash.add(route + " · " + other + " (" + e.getValue() + " · " + tx + ")");
      }
    }
  }
}
