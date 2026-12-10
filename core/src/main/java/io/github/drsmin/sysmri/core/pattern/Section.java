package io.github.drsmin.sysmri.core.pattern;

import java.util.ArrayList;
import java.util.List;

/** 규칙 파일의 절 하나({@code [종류 이름]} + {@code 키 = 값} 줄들). 같은 키가 여러 번 나올 수 있다. */
final class Section {

  final String type;
  final String name;
  private final List<String[]> entries = new ArrayList<>();

  private Section(String type, String name) {
    this.type = type;
    this.name = name;
  }

  static Section open(String line) {
    if (!line.endsWith("]")) {
      throw new IllegalArgumentException("절 머리는 '[종류 이름]': " + line);
    }
    String[] t = line.substring(1, line.length() - 1).strip().split("\\s+", 2);
    if (t.length < 2 || t[1].isBlank()) {
      throw new IllegalArgumentException("절 이름이 없다: " + line);
    }
    return new Section(t[0], t[1].strip());
  }

  static String[] keyValue(String line) {
    int eq = line.indexOf('=');
    if (eq <= 0) {
      throw new IllegalArgumentException("'키 = 값' 이 아니다: " + line);
    }
    return new String[] {line.substring(0, eq).strip(), line.substring(eq + 1).strip()};
  }

  void add(String line) {
    entries.add(keyValue(line));
  }

  private String one(String key) {
    String v = null;
    for (String[] e : entries) {
      if (e[0].equals(key)) {
        v = e[1];
      }
    }
    return v;
  }

  private String need(String key) {
    String v = one(key);
    if (v == null || v.isBlank()) {
      throw new IllegalArgumentException("[" + type + " " + name + "] 에 " + key + " 가 없다");
    }
    return v;
  }

  List<RoleRule> roleRules(boolean connector) {
    List<RoleRule> out = new ArrayList<>();
    for (String[] e : entries) {
      Tier tier;
      if (connector && e[0].equals("match")) {
        tier = Tier.STRONG;
      } else if (!connector && e[0].startsWith("match.")) {
        tier = Tier.ofKey(e[0].substring("match.".length()));
      } else {
        continue;
      }
      List<Condition> conds = new ArrayList<>();
      for (String c : e[1].split(";")) {
        conds.add(Condition.parse(c));
      }
      out.add(new RoleRule(name, tier, conds));
    }
    if (out.isEmpty()) {
      throw new IllegalArgumentException(
          "["
              + type
              + " "
              + name
              + "] 에 "
              + (connector ? "match" : "match.strong|name|package")
              + " 가 없다");
    }
    return out;
  }

  PatternDef pattern() {
    boolean disabled = "true".equalsIgnoreCase(one("disabled"));
    String stages = disabled && one("stages") == null ? "" : need("stages");
    return new PatternDef(
        name,
        one("name"),
        one("group"),
        stages.isEmpty() ? List.of() : Stage.parseAll(stages),
        disabled,
        provenance(),
        one("language"));
  }

  Variant variant() {
    List<String> stages = Stage.parseAll(need("stages")).stream().map(Stage::name).toList();
    return new Variant(name, stages, one("entry"), provenance());
  }

  Provenance provenance() {
    return new Provenance(one("by"), one("at"), one("why"));
  }
}
