package io.github.drsmin.sysmri.core.pattern;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * 사람 검토 흐름(FR-84): ① 변형 승인 ② 정식 패턴 등록 ③ 예외 표시. 결정은 {@link RulesWriter} 로 규칙 파일에 남기고(누가·언제·왜), 부른 쪽이
 * 규칙을 다시 읽어 분류만 다시 하면 된다(FR-85). LLM 은 이 클래스를 부르지 않는다 — 등록은 사람만 한다(FR-87).
 */
public final class PatternReview {

  private final PatternClassifier classifier;
  private final RulesWriter writer;

  public PatternReview(PatternClassifier classifier, RulesWriter writer) {
    this.classifier = classifier;
    this.writer = writer;
  }

  /** 지금 시각(초 단위, ISO-8601)으로 기록을 만든다. */
  public static Provenance now(String by, String why) {
    if (by == null || by.isBlank()) {
      throw new IllegalArgumentException("검토자(by)가 필요하다");
    }
    if (why == null || why.isBlank()) {
      throw new IllegalArgumentException("사유(why)가 필요하다");
    }
    return new Provenance(by, Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(), why);
  }

  /**
   * ① 진입점의 어긋난 흐름을 패턴의 허용 변형으로 승인한다. 이미 완전히 맞는 흐름은 건너뛴다.
   *
   * @param patternId 변형이 속할 패턴. null 이면 흐름마다 가장 가까운 패턴
   * @return 쓴 변형(단계 순서)
   */
  public List<String> approveVariant(String entry, String patternId, Provenance p)
      throws IOException {
    Transaction t = classifier.classify(classifier.resolveEntry(entry));
    if (patternId != null && rule(patternId) == null) {
      throw new IllegalArgumentException("없는 패턴: " + patternId);
    }
    List<String> written = new ArrayList<>();
    for (Flow f : t.flows()) {
      if (f.classified() && f.match().full()) {
        continue;
      }
      String target = patternId != null ? patternId : nearest(f);
      if (target == null) {
        throw new IllegalArgumentException(
            "가까운 패턴이 없다 — --pattern 으로 정하거나 새 패턴으로 등록한다: " + f.signature());
      }
      writer.variant(target, f.stageNames(), t.entry(), p);
      written.add(target + ": " + f.signature());
    }
    if (written.isEmpty()) {
      throw new IllegalArgumentException("승인할 어긋난 흐름이 없다: " + entry + " (" + t.level() + ")");
    }
    return written;
  }

  /** ② 새 정식 패턴을 등록한다. 같은 id 가 있으면 덮어쓴다(뒤 파일이 이긴다). */
  public void register(String id, String name, String group, String stages, Provenance p)
      throws IOException {
    PatternDef d = new PatternDef(id, name, group, Stage.parseAll(stages), false, p);
    writer.pattern(d);
  }

  /** ③ 의도된 비정형으로 표시한다(검토 대기열에서 빠진다). */
  public void except(String entry, Provenance p) throws IOException {
    writer.exemption(classifier.resolveEntry(entry), p);
  }

  private String nearest(Flow f) {
    return f.match() == null ? null : f.match().pattern().id();
  }

  private PatternDef rule(String id) {
    return classifier.rules().enabledPatterns().stream()
        .filter(d -> d.id().equals(id))
        .findFirst()
        .orElse(null);
  }
}
