package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.agent.TraceJson;
import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 거래별 Boot 3 현대화 브리프 묶음(D-156): 거래 하나 = Markdown 하나. 사람과 코드 에이전트가 따라 옮기는 지침서 — 지금 구조, 바꿀 것, 목표
 * 구조(거래별 패키지·라이브러리 대응), 이 거래 원문으로 만든 전후 예시, 옮기는 순서(먼저 AS-IS 회귀 테스트로 동작 고정, 끝에 AS-IS 기록으로 TO-BE 시험),
 * 완료 기준. 자동 변환이 아니다 — 금융권이 바로 믿고 쓸 수 있는 것은 방법·예시·틀·목표 구조라서(사용자 판단 11-30).
 *
 * <p>재료는 프롬프트 묶음(D-155)과 같다({@link PromptBundle.Input}). 순서는 현대화 난이도(D-025)의 순위.
 *
 * @param meta 시스템·스냅샷·작성일·원문 인자·대상 판
 * @param briefs 거래별 브리프(현대화 순서)
 * @param readme 목차 글
 * @param transactions 전체 거래 수(상한 앞)
 */
public record ModernBrief(
    Map<String, String> meta, List<Brief> briefs, String readme, int transactions) {

  /** 형식 이름(JSON 답·묶음의 briefs.json). */
  public static final String FORMAT = "sysmri-modern-brief/1";

  /** 묶음 목차 파일 이름. */
  public static final String README = "README.md";

  /** 묶음 안 기계 판독 목차. */
  public static final String INDEX_JSON = "briefs.json";

  /** 묶음 안 브리프 폴더. */
  public static final String FOLDER = "briefs";

  /**
   * 브리프 하나.
   *
   * @param id 거래 대표 코드(거래코드·URL·이름)
   * @param file 묶음 안 경로({@code briefs/01-tr0201.md})
   * @param title 거래 이름(원문 값)
   * @param rank 현대화 순서(0 = 난이도 없음)
   * @param score 난이도 0~100(-1 = 없음)
   * @param quickWin 빠른 성과 후보
   * @param write 쓰기 거래
   * @param persistence 새 SQL 층: jdbc(JdbcClient)·mybatis(MyBatis 3)
   * @param shifts 바꿀 것 id
   * @param files 지나는 파일
   * @param asis AS-IS 회귀 테스트 자료 폴더
   * @param tasks 경로 위 고칠 소견 ID
   * @param pkg 새 패키지
   * @param markdown 글
   */
  public record Brief(
      String id,
      String file,
      String title,
      int rank,
      int score,
      boolean quickWin,
      boolean write,
      String persistence,
      List<String> shifts,
      List<String> files,
      List<String> asis,
      List<String> tasks,
      String pkg,
      String markdown) {
    public Brief {
      shifts = List.copyOf(shifts);
      files = List.copyOf(files);
      asis = List.copyOf(asis);
      tasks = List.copyOf(tasks);
    }
  }

  /**
   * 고를 것.
   *
   * @param limit 브리프 수 상한
   * @param only 이 거래(코드·이름·파일 이름) 하나만(비면 전부)
   */
  public record Ask(int limit, String only) {
    public static Ask all() {
      return new Ask(Integer.MAX_VALUE, "");
    }
  }

  public ModernBrief {
    meta = Collections.unmodifiableMap(new LinkedHashMap<>(meta));
    briefs = List.copyOf(briefs);
  }

  /** 묶음을 만든다(말 범위는 부르는 쪽 — 영어 판은 {@code Tr.direct} 안에서). */
  public static ModernBrief of(PromptBundle.Input in, Ask ask) {
    Map<String, String> m = new LinkedHashMap<>(in.meta());
    String stack = in.plan().meta().getOrDefault("stack", "");
    if (!stack.isEmpty()) {
      m.putIfAbsent("stack", stack);
    }
    m.putIfAbsent("target", BriefCode.TARGET);
    List<Transaction> all = in.analysis().patterns().transactions();
    List<PromptTx> txs = PromptTx.all(in.analysis().graph(), all);
    PromptBundle.Input mi =
        new PromptBundle.Input(in.analysis(), in.plan(), in.source(), in.build(), in.root(), m);
    BriefSource src = new BriefSource(in.source(), in.root());
    BriefMarkdown w = new BriefMarkdown(new PromptMarkdown(mi, PromptTx.sharedFiles(txs)), src, mi);
    DifficultyResult d = in.analysis().difficulty();
    List<FixTask> open = in.plan().open();
    List<Integer> order = new ArrayList<>();
    for (int i = 0; i < txs.size(); i++) {
      order.add(i);
    }
    order.sort(
        Comparator.comparingInt((Integer i) -> rank(d, txs.get(i).entry()))
            .thenComparing(i -> txs.get(i).key()));
    String only = ask.only() == null ? "" : ask.only().strip();
    List<Brief> out = new ArrayList<>();
    Set<String> used = new HashSet<>();
    int n = 0;
    for (int i : order) {
      PromptTx x = txs.get(i);
      String name = x.slug();
      for (int k = 2; !used.add(name); k++) {
        name = x.slug() + "-" + k;
      }
      String file = FOLDER + "/" + String.format("%02d-%s.md", ++n, name);
      if (!only.isEmpty() && !matches(x, file, only) || out.size() >= Math.max(0, ask.limit())) {
        continue;
      }
      BriefTx t =
          BriefTx.of(
              x,
              all.get(i),
              in.analysis().graph(),
              d,
              src,
              open.stream().filter(x::touches).toList());
      out.add(w.brief(t, BriefShifts.of(t, src), file));
      if (!only.isEmpty()) {
        break;
      }
    }
    return new ModernBrief(m, out, BriefIndex.write(m, out, txs.size()), txs.size());
  }

  private static int rank(DifficultyResult d, String entry) {
    if (d == null) {
      return Integer.MAX_VALUE;
    }
    return d.find(entry).map(s -> s.rank()).orElse(Integer.MAX_VALUE);
  }

  private static boolean matches(PromptTx x, String file, String only) {
    String o = only.toLowerCase(Locale.ROOT);
    return x.key().equalsIgnoreCase(only)
        || x.name().equalsIgnoreCase(only)
        || x.codes().stream().anyMatch(c -> c.equalsIgnoreCase(only))
        || file.equals(only)
        || file.endsWith("/" + only)
        || file.endsWith("-" + o + ".md");
  }

  /** 묶음 안 파일 → 글(목차 먼저). */
  public Map<String, String> files() {
    Map<String, String> f = new LinkedHashMap<>();
    f.put(README, readme);
    briefs.forEach(b -> f.put(b.file(), b.markdown()));
    return f;
  }

  /**
   * 답 지도(웹·MCP·briefs.json).
   *
   * @param markdown 글을 싣나(목록만이면 false)
   */
  public Map<String, Object> answer(boolean markdown) {
    Map<String, Object> a = new LinkedHashMap<>();
    a.put("format", FORMAT);
    a.put("meta", new LinkedHashMap<>(meta));
    Map<String, Object> sum = new LinkedHashMap<>();
    sum.put("transactions", transactions);
    sum.put("shown", briefs.size());
    sum.put("withAsis", briefs.stream().filter(b -> !b.asis().isEmpty()).count());
    sum.put("write", briefs.stream().filter(Brief::write).count());
    sum.put("quickWins", briefs.stream().filter(Brief::quickWin).count());
    a.put("summary", sum);
    List<Object> rows = new ArrayList<>();
    for (Brief b : briefs) {
      Map<String, Object> r = new LinkedHashMap<>();
      r.put("id", b.id());
      r.put("file", b.file());
      r.put("title", b.title());
      r.put("rank", b.rank());
      r.put("score", b.score());
      r.put("quickWin", b.quickWin());
      r.put("write", b.write());
      r.put("persistence", b.persistence());
      r.put("shifts", b.shifts());
      r.put("files", b.files());
      r.put("asis", b.asis());
      r.put("tasks", b.tasks());
      r.put("package", b.pkg());
      r.put("lines", b.markdown().split("\n", -1).length);
      if (markdown) {
        r.put("markdown", b.markdown());
      }
      rows.add(r);
    }
    a.put("briefs", rows);
    if (markdown) {
      a.put("readme", readme);
    }
    return a;
  }

  /** zip 바이트: README.md·briefs.json·briefs/…. */
  public byte[] zip() {
    Map<String, String> f = files();
    f.put(INDEX_JSON, TraceJson.write(answer(false)) + "\n");
    return PromptArchive.zip(f);
  }

  /** 한 줄 요약(CLI). */
  public String summary() {
    return Tr.f(
        "현대화 브리프 {0}개(AS-IS 회귀 테스트 있음 {1} · 쓰기 거래 {2}) — 전체 거래 {3}개",
        briefs.size(),
        briefs.stream().filter(b -> !b.asis().isEmpty()).count(),
        briefs.stream().filter(Brief::write).count(),
        transactions);
  }
}
