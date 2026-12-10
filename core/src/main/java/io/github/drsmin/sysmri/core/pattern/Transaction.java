package io.github.drsmin.sysmri.core.pattern;

import io.github.drsmin.sysmri.core.query.TraceResult;
import java.util.ArrayList;
import java.util.List;

/**
 * 거래(FR-80): 진입점 하나에서 테이블까지의 경로 묶음과 그 분류(FR-82).
 *
 * @param entry 진입점 id
 * @param name 진입점 이름
 * @param location 진입점 위치
 * @param flows 흐름(단계 순서가 같은 경로 묶음, 처음 나온 순서)
 * @param endpoints 닿는 테이블과 CRUD
 * @param truncated 경로 상한에 걸려 일부만 봤나
 * @param pattern 대표 패턴(분류된 흐름 중 일치율이 가장 높은 것). 미분류면 null
 * @param level FULL·VARIANT·PARTIAL·NONE
 * @param rate 거래 일치율 = 흐름 일치율의 최솟값
 * @param exemption 예외 표시(FR-84 ③). 없으면 null
 */
public record Transaction(
    String entry,
    String name,
    String location,
    List<Flow> flows,
    List<TraceResult.Endpoint> endpoints,
    boolean truncated,
    PatternDef pattern,
    Level level,
    int rate,
    Exemption exemption) {

  /** 일치 수준(벤치마크 {@code patterns.tsv} 의 match 칸). */
  public enum Level {
    /** 모든 흐름이 패턴과 완전히 같다. */
    FULL,
    /** 모든 흐름이 정식 패턴 또는 승인 변형과 같고, 승인 변형이 하나 이상 있다. */
    VARIANT,
    /** 가장 가까운 패턴에서 단계가 빠지거나 더해졌다. */
    PARTIAL,
    /** 미분류. */
    NONE
  }

  /** 검토 사유(FR-83). */
  public enum Reason {
    /** 테이블·외부 연동까지 이어진 경로가 없다. */
    NO_FLOW,
    /** 어느 패턴에도 분류 하한 이상 맞지 않는 흐름이 있다. */
    UNCLASSIFIED,
    /** 필수 단계가 빠졌거나 순서가 다른 흐름이 있다 — 일치율과 상관없이. */
    MISSING_REQUIRED,
    /** 일치율이 임계값보다 낮다. */
    LOW_RATE
  }

  public Transaction {
    flows = List.copyOf(flows);
    endpoints = List.copyOf(endpoints);
  }

  /** 임계값 {@code threshold} 기준 검토 사유. 예외 표시여도 사유는 보인다. */
  public List<Reason> reasons(int threshold) {
    List<Reason> out = new ArrayList<>();
    if (flows.isEmpty()) {
      out.add(Reason.NO_FLOW);
    }
    if (flows.stream().anyMatch(f -> !f.classified())) {
      out.add(Reason.UNCLASSIFIED);
    }
    if (flows.stream().anyMatch(f -> f.classified() && f.match().missingRequired())) {
      out.add(Reason.MISSING_REQUIRED);
    }
    if (rate < threshold && level != Level.VARIANT && level != Level.FULL) {
      out.add(Reason.LOW_RATE);
    }
    return out;
  }

  /** 검토 대기열에 올라가나: 사유가 있고 예외 표시가 아니다. */
  public boolean needsReview(int threshold) {
    return exemption == null && !reasons(threshold).isEmpty();
  }

  /** 대표 패턴 id. 미분류면 null. */
  public String patternId() {
    return pattern == null ? null : pattern.id();
  }
}
