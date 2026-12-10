package io.github.drsmin.sysmri.core.infra;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 인프라·설정 분석(D-122) 판정. 언어 플러그인과 core 가 실은 인프라 사실({@link InfraFact})에서 컨테이너(Dockerfile·compose·
 * Kubernetes)·커넥션 풀·서버·시간 제한·HTTP 클라이언트를 모아, root 실행·태그·비밀값·프로브·자원 한도·JVM 힙 대 한도·풀 크기·대기·검증·수명· 시간
 * 제한 위험값을 본다. 같은 그래프·같은 기준 → 같은 답.
 *
 * @param items 사실(종류 → 위치 순)
 * @param findings 소견(중요도 → 확인 수준 → 규칙 → 위치 순)
 * @param skipped 기준 {@code infra.skip.profiles} 나 시험 폴더라 뺀 사실 수
 */
public record Infra(List<Infra.Item> items, List<InfraFinding> findings, int skipped) {

  public static final List<String> LEVELS = List.of("높음", "중간", "참고");

  /** 컨테이너 쪽 사실 종류. */
  public static final Set<String> CONTAINERS =
      Set.of(InfraFact.K_DOCKER, InfraFact.K_COMPOSE, InfraFact.K_K8S);

  /**
   * 사실 하나.
   *
   * @param kind {@link InfraFact} K_*
   * @param name 이름
   * @param language 언어 칸(중립 파일은 infra)
   * @param location 파일:줄
   * @param attrs 속성
   */
  public record Item(
      String kind, String name, String language, String location, Map<String, String> attrs) {

    public Item {
      attrs = Map.copyOf(attrs);
    }

    public String get(String key) {
      return attrs.get(key);
    }

    public boolean is(String key) {
      return "true".equals(attrs.get(key));
    }

    /** 숫자 값(없거나 숫자가 아니면 null). */
    public Long num(String key) {
      return InfraUnits.number(attrs.get(key));
    }

    public String path() {
      int i = location.lastIndexOf(':');
      return i < 0 ? location : location.substring(0, i);
    }

    /** 속성 근거 줄의 위치(없으면 사실 위치). */
    public String at(String key) {
      String l = attrs.get(InfraFact.line(key));
      return l == null ? location : path() + ":" + l;
    }
  }

  public Infra {
    items = List.copyOf(items);
    findings = List.copyOf(findings);
  }

  public static Infra of(CodeGraph graph, InfraConfig cfg) {
    return new InfraRun(graph, cfg).run();
  }

  public boolean empty() {
    return items.isEmpty();
  }

  public List<Item> of(Set<String> kinds) {
    return items.stream().filter(i -> kinds.contains(i.kind())).toList();
  }

  public List<Item> of(String kind) {
    return of(Set.of(kind));
  }

  public static int rank(String level) {
    int i = LEVELS.indexOf(level);
    return i < 0 ? LEVELS.size() : i;
  }

  public Map<String, Long> byLevel() {
    Map<String, Long> m = new LinkedHashMap<>();
    LEVELS.forEach(l -> m.put(l, 0L));
    findings.forEach(f -> m.merge(f.level(), 1L, Long::sum));
    return m;
  }

  public Map<Certainty, Long> byCertainty() {
    Map<Certainty, Long> m = new LinkedHashMap<>();
    for (Certainty c : Certainty.values()) {
      m.put(c, 0L);
    }
    findings.forEach(f -> m.merge(f.certainty(), 1L, Long::sum));
    return m;
  }

  public Map<InfraRule, Long> byRule() {
    Map<InfraRule, Long> m = new TreeMap<>();
    findings.forEach(f -> m.merge(f.rule(), 1L, Long::sum));
    return m;
  }
}
