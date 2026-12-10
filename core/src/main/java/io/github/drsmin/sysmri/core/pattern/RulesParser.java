package io.github.drsmin.sysmri.core.pattern;

import java.util.ArrayList;
import java.util.List;

/**
 * 규칙 파일 읽기(D-021). 줄 단위 INI 모양이라 의존성이 없고(폐쇄망), 사람이 고치기 쉽고, 검토 결정을 끝에 덧붙이기 쉽다.
 *
 * <pre>
 * format = sysmri-patterns/1
 * bundle = java-default
 * version = 2026.11.27
 * review.threshold = 80        # 선택
 * classify.floor = 60          # 선택
 *
 * [role SERVICE]               # 역할 판정. 줄마다 OR, 줄 안의 ';' 는 AND
 * match.strong = kind = FUNCTION ; owner.attr.java.supertypes has$= Service
 * match.name = kind = FUNCTION ; owner.name $= ServiceImpl
 *
 * [connector TX]               # 엣지 단계 {TX}
 * match = edge.tx.code ?
 *
 * [pattern P01]
 * name = JSP 폼 → 채널 MVC → 거래코드
 * group = Spring MVC 3계층
 * stages = SCREEN_JSP > CH_CONTROLLER > {TX} > SERVICE? > DAO > QUERY > TABLE
 *
 * [variant P01]                # 승인 변형(FR-84 ①)
 * stages = SCREEN_JSP > CH_CONTROLLER > {TX} > DAO > QUERY > TABLE
 * entry = jsp:/WEB-INF/jsp/account/balance.jsp
 * by = 홍길동
 * at = 2026-11-27T10:00:00Z
 * why = 단순 조회라 서비스 생략 허용
 *
 * [exception jsp:/WEB-INF/jsp/branch/branchList.jsp]   # 예외 표시(FR-84 ③)
 * by = … / at = … / why = …
 * </pre>
 */
final class RulesParser {

  private final String source;
  private final List<RoleRule> roles = new ArrayList<>();
  private final List<RoleRule> connectors = new ArrayList<>();
  private final List<PatternDef> patterns = new ArrayList<>();
  private final List<Variant> variants = new ArrayList<>();
  private final List<Exemption> exemptions = new ArrayList<>();
  private final int[] limits = {-1, -1};
  private String bundle;
  private String version;
  private String language;

  private RulesParser(String source) {
    this.source = source;
  }

  static PatternRules parse(String text, String source) {
    RulesParser p = new RulesParser(source);
    p.read(text);
    String name =
        (p.bundle == null ? "rules" : p.bundle) + "@" + (p.version == null ? "?" : p.version);
    return new PatternRules(
        List.of(name + " (" + source + ")"),
        p.limits,
        List.of(p.roles, p.connectors),
        p.patterns,
        p.variants,
        p.exemptions);
  }

  private void read(String text) {
    String[] lines = text.split("\r?\n", -1);
    Section current = null;
    int start = 0;
    for (int i = 0; i < lines.length; i++) {
      String line = strip(lines[i]);
      if (line.isEmpty()) {
        continue;
      }
      if (line.startsWith("[")) {
        finish(current, start);
        current = at(i, () -> Section.open(line));
        start = i;
      } else if (current == null) {
        at(i, () -> headerLine(line));
      } else {
        Section s = current;
        at(i, () -> s.add(line));
      }
    }
    finish(current, start);
  }

  /** 오류에 파일:줄(1부터)을 붙인다. */
  private <T> T at(int line, java.util.function.Supplier<T> step) {
    try {
      return step.get();
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(source + ":" + (line + 1) + ": " + e.getMessage(), e);
    }
  }

  private void at(int line, Runnable step) {
    at(
        line,
        () -> {
          step.run();
          return null;
        });
  }

  private void finish(Section s, int line) {
    if (s != null) {
      at(line, () -> finish(s));
    }
  }

  /** 줄 끝 주석({@code #}) 제거. 값 안의 {@code #} 는 앞에 공백이 없으면 남긴다. */
  private static String strip(String raw) {
    String s = raw.strip();
    if (s.startsWith("#")) {
      return "";
    }
    int hash = s.indexOf(" #");
    return hash >= 0 ? s.substring(0, hash).strip() : s;
  }

  private void headerLine(String line) {
    String[] kv = Section.keyValue(line);
    switch (kv[0]) {
      case "format" -> {
        if (!kv[1].startsWith("sysmri-patterns/1")) {
          throw new IllegalArgumentException("모르는 형식: " + kv[1]);
        }
      }
      case "bundle" -> bundle = kv[1];
      case "version" -> version = kv[1];
      case "language" -> language = kv[1];
      case "review.threshold" -> limits[0] = percent(kv[1]);
      case "classify.floor" -> limits[1] = percent(kv[1]);
      default -> {
        // 모르는 머리 키는 무시한다 — 뒤 버전 파일을 앞 버전이 읽을 수 있게
      }
    }
  }

  private static int percent(String v) {
    try {
      int n = Integer.parseInt(v.trim());
      if (n < 0 || n > 100) {
        throw new IllegalArgumentException("0~100 이어야 한다: " + v);
      }
      return n;
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("정수가 아니다: " + v, e);
    }
  }

  private void finish(Section s) {
    switch (s.type) {
      case "role" -> roles.addAll(s.roleRules(false));
      case "connector" -> connectors.addAll(s.roleRules(true));
      case "pattern" -> patterns.add(s.pattern().withDefaultLanguage(language));
      case "variant" -> variants.add(s.variant());
      case "exception" -> exemptions.add(new Exemption(s.name, s.provenance()));
      default -> throw new IllegalArgumentException("모르는 절: [" + s.type + "]");
    }
  }
}
