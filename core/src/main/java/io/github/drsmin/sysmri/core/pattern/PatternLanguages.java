package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.model.CodeNode;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 언어에 묶인 패턴 거르기(D-111). 판정 줄이 모두 {@code language = X} 인 역할(예 JS 의 SCREEN_SPA)을 단계로 가진 패턴은, 흐름에 그 언어
 * 노드가 하나도 없으면 후보에서 뺀다 — Java JSP 거래가 "가장 가까운 패턴"으로 JS·Python 패턴을 받지 않게 한다. 언어를 안 가리는
 * 역할(SCREEN·QUERY·TABLE 등)만 있는 패턴은 그대로 모든 언어에 열려 있다. 패턴 자체에 {@code language} 가 있으면(묶음 머리 또는 패턴 절,
 * D-112) 역할과 상관없이 그 언어에 묶인다 — Python {@code PY03}(BATCH_JOB > QUERY > TABLE)처럼 언어 안 가리는 역할만 가진 패턴이
 * Java 화면 거래에 "가까운 패턴 50%" 로 붙던 문제.
 */
final class PatternLanguages {

  private final Map<String, Set<String>> byPattern = new HashMap<>();

  PatternLanguages(PatternRules rules) {
    Map<String, Set<String>> roleLangs = new HashMap<>();
    Set<String> open = new HashSet<>();
    for (RoleRule r : rules.roles()) {
      String lang = language(r);
      if (lang == null) {
        open.add(r.role());
      } else {
        roleLangs.computeIfAbsent(r.role(), k -> new HashSet<>()).add(lang);
      }
    }
    for (PatternDef p : rules.enabledPatterns()) {
      Set<String> langs = new HashSet<>();
      if (!p.language().isEmpty()) {
        byPattern.put(p.id(), Set.of(p.language()));
        continue;
      }
      for (Stage s : p.stages()) {
        if (!open.contains(s.name()) && roleLangs.containsKey(s.name())) {
          langs.addAll(roleLangs.get(s.name()));
        }
      }
      byPattern.put(p.id(), langs);
    }
  }

  /** 이 흐름(노드 id 들)에 이 패턴을 견줄 수 있나. */
  boolean fits(PatternDef p, Set<String> flowLangs) {
    Set<String> need = byPattern.getOrDefault(p.id(), Set.of());
    if (need.isEmpty()) {
      return true;
    }
    for (String l : need) {
      if (flowLangs.contains(l)) {
        return true;
      }
    }
    return false;
  }

  /** 이 패턴이 흐름의 언어 중 하나에 묶여 있나(언어 안 가리는 패턴이면 false). */
  boolean bound(PatternDef p, Set<String> flowLangs) {
    Set<String> need = byPattern.getOrDefault(p.id(), Set.of());
    return need.stream().anyMatch(flowLangs::contains);
  }

  static Set<String> languages(Map<String, CodeNode> nodes, List<String> ids) {
    Set<String> out = new HashSet<>();
    for (String id : ids) {
      CodeNode n = nodes.get(id);
      if (n != null && n.language() != null) {
        out.add(n.language());
      }
    }
    return out;
  }

  private static String language(RoleRule r) {
    for (Condition c : r.conditions()) {
      if ("language".equals(c.field()) && c.op() == Condition.Op.EQ) {
        return c.value();
      }
    }
    return null;
  }
}
