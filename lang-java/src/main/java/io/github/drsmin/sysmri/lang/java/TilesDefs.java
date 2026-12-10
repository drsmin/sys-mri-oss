package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.WebModel.TilesDef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 한 모듈의 타일즈 정의(D-057). 뷰 이름 → 그 정의가 그리는 화면 경로들(템플릿 먼저, 다음 put-attribute 값 순). 이름이 같은 정의가 먼저, 다음
 * 와일드카드({@code *} 는 {@code /} 밖 한 마디, {@code **} 는 아무거나, {@code WILDCARD:}·{@code REGEXP:} 접두) 정의를
 * 적힌 순서로 대고, {@code {1}} 자리표시자를 맞은 마디로 채운다. 속성 값이 다른 정의 이름이면 그 정의를 따라 풀고, {@code extends} 는 부모
 * 템플릿·속성을 물려받는다(자식이 덮는다).
 */
final class TilesDefs {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)}");

  private final Map<String, TilesDef> exact = new LinkedHashMap<>();
  private final List<TilesDef> patterns = new ArrayList<>();

  void addAll(List<TilesDef> defs) {
    for (TilesDef d : defs) {
      if (isPattern(d.name())) {
        patterns.add(d);
      } else {
        exact.putIfAbsent(d.name(), d);
      }
    }
  }

  /** 뷰 이름이 정의면 그리는 화면 경로들(정의가 없으면 null — 다음 리졸버로 넘긴다). */
  List<String> resolve(String view) {
    Map<String, String> def = definition(view, new HashSet<>());
    if (def == null) {
      return null;
    }
    Set<String> out = new LinkedHashSet<>();
    expand(def, out, new HashSet<>(Set.of(view)));
    return List.copyOf(out);
  }

  /** 정의 하나를 템플릿(키 {@code ""})·속성 표로(extends 를 물려받아). */
  private Map<String, String> definition(String name, Set<String> seen) {
    if (!seen.add(name)) {
      return null;
    }
    TilesDef d = exact.get(name);
    List<String> groups = List.of();
    if (d == null) {
      for (TilesDef p : patterns) {
        Matcher m = regex(p.name()).matcher(name);
        if (m.matches()) {
          d = p;
          groups = new ArrayList<>();
          for (int i = 1; i <= m.groupCount(); i++) {
            groups.add(m.group(i));
          }
          break;
        }
      }
    }
    if (d == null) {
      return null;
    }
    Map<String, String> out = new LinkedHashMap<>();
    if (d.parent() != null) {
      Map<String, String> parent = definition(fill(d.parent(), groups), seen);
      if (parent != null) {
        out.putAll(parent);
      }
    }
    if (d.template() != null) {
      out.put("", fill(d.template(), groups));
    }
    for (Map.Entry<String, String> a : d.attributes().entrySet()) {
      out.put(a.getKey(), fill(a.getValue(), groups));
    }
    return out;
  }

  private void expand(Map<String, String> def, Set<String> out, Set<String> seen) {
    for (String v : def.values()) {
      if (v.startsWith("/")) {
        out.add(v);
      } else if (seen.add(v)) {
        Map<String, String> nested = definition(v, new HashSet<>());
        if (nested != null) {
          expand(nested, out, seen);
        }
      }
    }
  }

  private static boolean isPattern(String name) {
    return name.startsWith("WILDCARD:") || name.startsWith("REGEXP:") || name.contains("*");
  }

  private static Pattern regex(String name) {
    if (name.startsWith("REGEXP:")) {
      return Pattern.compile(name.substring("REGEXP:".length()));
    }
    String glob = name.startsWith("WILDCARD:") ? name.substring("WILDCARD:".length()) : name;
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < glob.length(); i++) {
      char c = glob.charAt(i);
      if (c == '*') {
        boolean twice = i + 1 < glob.length() && glob.charAt(i + 1) == '*';
        sb.append(twice ? "(.*)" : "([^/]*)");
        i += twice ? 1 : 0;
      } else {
        sb.append(Pattern.quote(String.valueOf(c)));
      }
    }
    return Pattern.compile(sb.toString());
  }

  private static String fill(String value, List<String> groups) {
    Matcher m = PLACEHOLDER.matcher(value);
    StringBuilder sb = new StringBuilder();
    while (m.find()) {
      int i = Integer.parseInt(m.group(1));
      String g = i >= 1 && i <= groups.size() ? groups.get(i - 1) : m.group();
      m.appendReplacement(sb, Matcher.quoteReplacement(g));
    }
    m.appendTail(sb);
    return sb.toString();
  }
}
