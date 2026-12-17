package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.fix.FixSource;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.mri.MriInput;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 작업 단위 프롬프트 묶음(D-155): 코드 에이전트에 하나씩 그대로 붙여 넣을 Markdown 파일들. 소견 하나 = 프롬프트 하나(작업 지시서 D-125 의 카드 +
 * 목표·관련 파일·닿는 거래·완료 기준), 거래 하나 = 프롬프트 하나(그 거래의 코드 경로에 걸린 소견 전부 + 흐름·관련 파일·AS-IS 회귀 테스트로 지금 동작 고정·완료
 * 기준). 맨 앞 {@code README.md} 가 목차.
 *
 * <p>글은 만들 때의 말 범위로 쓴다 — 영어 판은 부르는 쪽이 {@code Tr.direct} 안에서 {@link #of} 를 부른다.
 *
 * @param meta 시스템·스냅샷·작성일·원문 인자({@code src})·대상 판({@code stack})
 * @param prompts 거래별(소견 많은 순) → 소견별(고칠 순서)
 * @param readme 목차 글
 * @param findings 소견별 전체 수(거르기 뒤, 종류·상한 앞)
 * @param transactions 거래별 전체 수(종류·상한 앞)
 */
public record PromptBundle(
    Map<String, String> meta, List<Prompt> prompts, String readme, int findings, int transactions) {

  /** 형식 이름(JSON 답·묶음의 prompts.json). */
  public static final String FORMAT = "sysmri-agent-prompts/1";

  /** 묶음 목차 파일 이름. */
  public static final String README = "README.md";

  /** 프롬프트 종류. */
  public enum Kind {
    TRANSACTION("transaction", "transactions"),
    FINDING("finding", "findings");

    private final String id;
    private final String folder;

    Kind(String id, String folder) {
      this.id = id;
      this.folder = folder;
    }

    public String id() {
      return id;
    }

    /** 묶음 안 폴더. */
    public String folder() {
      return folder;
    }

    /** {@code finding,transaction}·{@code all}·빈 값(= 둘 다). */
    public static Set<Kind> parse(String s) {
      if (s == null || s.isBlank() || s.strip().equals("all") || s.strip().equals("both")) {
        return EnumSet.allOf(Kind.class);
      }
      Set<Kind> out = EnumSet.noneOf(Kind.class);
      for (String p : s.split(",")) {
        String v = p.strip().toLowerCase(Locale.ROOT);
        if (v.isEmpty()) {
          continue;
        }
        Kind k =
            switch (v) {
              case "finding", "findings", "소견" -> FINDING;
              case "transaction", "transactions", "tx", "거래" -> TRANSACTION;
              default ->
                  throw new IllegalArgumentException(
                      io.github.drsmin.sysmri.core.text.Tr.f(
                          "프롬프트 종류는 finding·transaction·all 중 하나: {0}", p.strip()));
            };
        out.add(k);
      }
      return out.isEmpty() ? EnumSet.allOf(Kind.class) : out;
    }
  }

  /**
   * 프롬프트 하나.
   *
   * @param id 소견 ID 또는 거래 대표 코드(거래코드·URL·이름)
   * @param file 묶음 안 경로({@code transactions/01-tr0201.md})
   * @param title 제목(소견 제목·거래 이름 — 원문 값)
   * @param level 가장 높은 중요도(한국어 값)
   * @param certainty 확인 수준(소견만, 한국어 값)
   * @param tasks 담긴 소견 ID
   * @param files 관련 파일
   * @param asis 지금 동작을 지키는 AS-IS 회귀 테스트 자료 폴더
   * @param markdown 붙여 넣을 글
   */
  public record Prompt(
      Kind kind,
      String id,
      String file,
      String title,
      String level,
      String certainty,
      List<String> tasks,
      List<String> files,
      List<String> asis,
      String markdown) {
    public Prompt {
      tasks = List.copyOf(tasks);
      files = List.copyOf(files);
      asis = List.copyOf(asis);
    }
  }

  /**
   * 고를 것.
   *
   * @param kinds 종류
   * @param limit 종류마다 프롬프트 수 상한
   * @param only 이 ID(소견 ID·거래 코드·파일 이름) 하나만(비면 전부)
   */
  public record Ask(Set<Kind> kinds, int limit, String only) {
    public static Ask all() {
      return new Ask(EnumSet.allOf(Kind.class), Integer.MAX_VALUE, "");
    }
  }

  public PromptBundle {
    meta = Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    prompts = List.copyOf(prompts);
  }

  /**
   * 만들 재료.
   *
   * @param analysis 결과서와 같은 분석 입력
   * @param plan 거르고 판단까지 붙인 작업 지시서 — 고칠 일({@link FixPlan#open()})만 싣는다
   * @param source 원문 조각(찾을 줄·원문 몇 줄)
   * @param build 빌드·시험 명령
   * @param root 원문 폴더(없으면 null — AS-IS 회귀 테스트 클래스 이름을 못 찾고 자료 폴더만 쓴다)
   * @param meta 시스템·스냅샷·작성일·원문 인자
   */
  public record Input(
      MriInput analysis,
      FixPlan plan,
      FixSource source,
      GuideBuild build,
      Path root,
      Map<String, String> meta) {}

  /** 묶음을 만든다. */
  public static PromptBundle of(Input in, Ask ask) {
    FixPlan plan = in.plan();
    Map<String, String> m = new LinkedHashMap<>(in.meta());
    String stack = plan.meta().getOrDefault("stack", "");
    if (!stack.isEmpty()) {
      m.putIfAbsent("stack", stack);
    }
    List<FixTask> open = plan.open();
    List<PromptTx> txs =
        PromptTx.all(in.analysis().graph(), in.analysis().patterns().transactions());
    PromptMarkdown w =
        new PromptMarkdown(
            new Input(in.analysis(), plan, in.source(), in.build(), in.root(), m),
            PromptTx.sharedFiles(txs));

    List<Prompt> out = new ArrayList<>();
    List<Map.Entry<PromptTx, List<FixTask>>> hit = new ArrayList<>();
    for (PromptTx t : txs) {
      List<FixTask> ts = open.stream().filter(t::touches).toList();
      if (!ts.isEmpty()) {
        hit.add(Map.entry(t, ts));
      }
    }
    hit.sort(
        Comparator.comparingLong(
                (Map.Entry<PromptTx, List<FixTask>> e) ->
                    -e.getValue().stream().filter(x -> x.level().equals("높음")).count())
            .thenComparingInt(e -> -e.getValue().size())
            .thenComparing(e -> e.getKey().key()));
    if (ask.kinds().contains(Kind.TRANSACTION)) {
      int n = 0;
      java.util.Set<String> used = new java.util.HashSet<>();
      for (Map.Entry<PromptTx, List<FixTask>> e : hit) {
        n++;
        String slug = e.getKey().slug();
        String name = slug;
        for (int i = 2; !used.add(name); i++) {
          name = slug + "-" + i;
        }
        String file = Kind.TRANSACTION.folder() + "/" + String.format("%02d-%s.md", n, name);
        out.add(w.transaction(e.getKey(), e.getValue(), file));
      }
    }
    if (ask.kinds().contains(Kind.FINDING)) {
      int n = 0;
      for (FixTask t : open) {
        n++;
        String file = Kind.FINDING.folder() + "/" + String.format("%03d-%s.md", n, t.id());
        List<PromptTx> by =
            hit.stream().filter(e -> e.getValue().contains(t)).map(Map.Entry::getKey).toList();
        out.add(w.finding(t, by, file));
      }
    }
    List<Prompt> picked = pick(out, ask);
    return new PromptBundle(
        m, picked, w.index(picked, open.size(), hit.size()), open.size(), hit.size());
  }

  private static List<Prompt> pick(List<Prompt> all, Ask ask) {
    String only = ask.only() == null ? "" : ask.only().strip();
    if (!only.isEmpty()) {
      return all.stream()
          .filter(
              p ->
                  p.id().equalsIgnoreCase(only)
                      || p.file().equals(only)
                      || p.file().endsWith("/" + only)
                      || p.file().endsWith("-" + only.toLowerCase(Locale.ROOT) + ".md"))
          .limit(1)
          .toList();
    }
    List<Prompt> out = new ArrayList<>();
    for (Kind k : Kind.values()) {
      all.stream().filter(p -> p.kind() == k).limit(Math.max(0, ask.limit())).forEach(out::add);
    }
    return out;
  }

  /** 묶음 안 파일 → 글(목차 포함, 경로 순서). */
  public Map<String, String> files() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put(README, readme);
    prompts.forEach(p -> m.put(p.file(), p.markdown()));
    return m;
  }
}
