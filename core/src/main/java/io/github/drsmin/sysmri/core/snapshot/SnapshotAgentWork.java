package io.github.drsmin.sysmri.core.snapshot;

import io.github.drsmin.sysmri.core.fix.FixArea;
import io.github.drsmin.sysmri.core.fix.FixJson;
import io.github.drsmin.sysmri.core.fix.FixPlan;
import io.github.drsmin.sysmri.core.fix.FixSource;
import io.github.drsmin.sysmri.core.guide.AgentGuide;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.guide.GuideMaps;
import io.github.drsmin.sysmri.core.guide.GuideMarkdown;
import io.github.drsmin.sysmri.core.mri.MriInput;
import io.github.drsmin.sysmri.core.prompt.PromptBundle;
import io.github.drsmin.sysmri.core.store.SnapshotRef;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 서버 스냅샷의 에이전트 작업(D-125·D-152): 작업 지시서(지난 스냅샷 대비·판단·카드별 프롬프트)와 지침 파일(AGENTS.md·CLAUDE.md). 웹 "에이전트
 * 작업" 화면과 MCP {@code fix_plan}·{@code agent_guide} 가 같은 계산을 쓴다.
 */
public final class SnapshotAgentWork {

  private SnapshotAgentWork() {}

  static Map<String, String> meta(SnapshotContext ctx) {
    Map<String, String> meta = new LinkedHashMap<>();
    meta.put("시스템", ctx.ref().systemId());
    meta.put("스냅샷", ctx.ref().snapshotId());
    meta.put(
        "src",
        ctx.sourceRoot() != null
            ? "--src " + ctx.sourceRoot()
            : "--db <스냅샷 저장소> --snapshot " + ctx.ref().snapshotId());
    return meta;
  }

  /** 결과서와 같은 입력(기준·트레이스·커버리지·SQL 튜닝). */
  static MriInput input(SnapshotContext ctx, Map<String, String> meta) {
    MriInput in =
        SnapshotReports.plain(ctx, meta)
            .withAgentTraces(ctx.agentTraces())
            .withCoverage(ctx.coverage());
    return ctx.sqlTuningInReport() ? in.withSqlTuning(ctx.sqlTuning()) : in;
  }

  /** 거르지 않은 작업 지시서(한국어 값). */
  public static FixPlan plan(SnapshotContext ctx) {
    Map<String, String> meta = meta(ctx);
    return FixPlan.of(input(ctx, meta), meta);
  }

  public static FixSource source(SnapshotContext ctx) {
    return ctx.sourceRoot() == null ? FixSource.none() : FixSource.of(ctx.sourceRoot());
  }

  /**
   * 작업 지시서 물음.
   *
   * @param area 분야 목록(쉼표, 비면 전부)
   * @param level 이 중요도 이상(비면 전부)
   * @param limit 작업 행 수
   * @param prev 견줄 지난 스냅샷 문맥(없으면 null — 해소 표시 없음)
   * @param decisions 판단 파일 내용(ID → "판단 — 이유")
   * @param prompts 작업마다 붙여 넣을 프롬프트를 싣나
   */
  public record PlanAsk(
      String area,
      String level,
      int limit,
      SnapshotContext prev,
      Map<String, String> decisions,
      boolean prompts) {}

  /** 작업 지시서 답. */
  public static Map<String, Object> fixPlanAnswer(SnapshotContext ctx, PlanAsk q) {
    FixPlan p = plan(ctx);
    if (q.prev() != null) {
      p = p.compare(q.prev().ref().snapshotId(), plan(q.prev()));
    }
    p = p.filter(FixArea.parse(q.area()), q.level()).withDecisions(q.decisions());
    return FixJson.answer(p, source(ctx), q.limit(), q.prompts());
  }

  /**
   * 웹 판: 영어면 문장(제목·근거·왜·수정 방향·프롬프트)은 영어로 쓰되 중요도·확인 수준 값과 건수 열쇠는 한국어 그대로 둔다 — 화면은 한국어 값으로 거르고 보일 때만
   * 바꾼다(D-132).
   */
  public static Map<String, Object> fixPlanAnswer(SnapshotContext ctx, PlanAsk q, boolean english) {
    if (!english) {
      return fixPlanAnswer(ctx, q);
    }
    Map<String, Object> ko =
        fixPlanAnswer(
            ctx, new PlanAsk(q.area(), q.level(), q.limit(), q.prev(), q.decisions(), false));
    Map<String, Object> en =
        io.github.drsmin.sysmri.core.text.Tr.direct(() -> fixPlanAnswer(ctx, q));
    en.put("summary", ko.get("summary"));
    java.util.List<?> koRows = (java.util.List<?>) ko.get("tasks");
    java.util.List<?> enRows = (java.util.List<?>) en.get("tasks");
    for (int i = 0; i < Math.min(koRows.size(), enRows.size()); i++) {
      @SuppressWarnings("unchecked")
      Map<String, Object> e = (Map<String, Object>) enRows.get(i);
      Map<?, ?> k = (Map<?, ?>) koRows.get(i);
      e.put("level", k.get("level"));
      e.put("certainty", k.get("certainty"));
    }
    return en;
  }

  /**
   * 같은 저장소의 다른 스냅샷 문맥(지난 스냅샷 대비). 빈 값 = 띄울 때 붙인 지난 분석, 없으면 저장소에서 지금 것 바로 앞 스냅샷(둘 다 없으면 null),
   * {@code none} = 견주지 않음.
   *
   * @throws IllegalArgumentException 저장소에 없는 스냅샷
   */
  public static SnapshotContext snapshot(SnapshotContext ctx, String id) {
    if (id == null || id.isBlank()) {
      if (ctx.previous() != null) {
        return ctx.previous();
      }
      Object base = SnapshotDiffs.choices(ctx).get("defaultBase");
      return base == null ? null : snapshot(ctx, base.toString());
    }
    if (id.equals("none")) {
      return null;
    }
    if (ctx.previous() != null && ctx.previous().ref().snapshotId().equals(id)) {
      return ctx.previous();
    }
    SnapshotRef ref = new SnapshotRef(ctx.ref().systemId(), id.strip());
    if (ref.equals(ctx.ref())) {
      return ctx;
    }
    return ctx.snapshotGraph(ref)
        .map(g -> ctx.sibling(ref, g, null))
        .orElseThrow(() -> new IllegalArgumentException("저장소에 없는 스냅샷: " + id));
  }

  /** 지침 파일 재료. */
  public static AgentGuide guide(SnapshotContext ctx) {
    Map<String, String> meta = meta(ctx);
    MriInput in = input(ctx, meta);
    FixPlan plan = FixPlan.of(in, meta);
    Map<String, String> m = new LinkedHashMap<>();
    m.put("system", ctx.ref().systemId());
    m.put("snapshot", ctx.ref().snapshotId());
    m.put("date", LocalDate.now().toString());
    m.put("src", meta.get("src"));
    return AgentGuide.of(in, plan, GuideBuild.scan(ctx.sourceRoot(), ctx.techStack()), m);
  }

  /** 지침 파일 답(지금 말 범위에서 쓴 글 포함). */
  public static Map<String, Object> guideAnswer(SnapshotContext ctx, GuideMarkdown.Kind kind) {
    AgentGuide g = guide(ctx);
    return GuideMaps.answer(g, kind, GuideMarkdown.write(g, kind));
  }

  /** 지침 파일 글 하나(영어면 영어 판). */
  public static String guideMarkdown(
      SnapshotContext ctx, GuideMarkdown.Kind kind, boolean english) {
    AgentGuide g = guide(ctx);
    return english
        ? io.github.drsmin.sysmri.core.text.Tr.direct(() -> GuideMarkdown.write(g, kind))
        : GuideMarkdown.write(g, kind);
  }

  /** 지침 파일 답(영어면 영어 판). */
  public static Map<String, Object> guideAnswer(
      SnapshotContext ctx, GuideMarkdown.Kind kind, boolean english) {
    return english
        ? io.github.drsmin.sysmri.core.text.Tr.direct(() -> guideAnswer(ctx, kind))
        : guideAnswer(ctx, kind);
  }

  /**
   * 작업 단위 프롬프트 묶음 물음(D-155).
   *
   * @param kind finding·transaction·all
   * @param only 프롬프트 하나(소견 ID·거래 코드·파일 이름, 비면 전부)
   */
  public record PromptAsk(
      String area,
      String level,
      String kind,
      int limit,
      String only,
      Map<String, String> decisions) {}

  /** 묶음(영어면 영어 글). 거르기·판단은 한국어 값으로 먼저 끝낸다. */
  public static PromptBundle prompts(SnapshotContext ctx, PromptAsk q, boolean english) {
    Map<String, String> meta = meta(ctx);
    MriInput in = input(ctx, meta);
    FixPlan p =
        FixPlan.of(in, meta)
            .filter(FixArea.parse(q.area()), q.level())
            .withDecisions(q.decisions() == null ? Map.of() : q.decisions());
    Map<String, String> m = new LinkedHashMap<>();
    m.put("system", ctx.ref().systemId());
    m.put("snapshot", ctx.ref().snapshotId());
    m.put("date", LocalDate.now().toString());
    m.put("src", meta.get("src"));
    PromptBundle.Ask ask =
        new PromptBundle.Ask(PromptBundle.Kind.parse(q.kind()), q.limit(), q.only());
    GuideBuild build = GuideBuild.scan(ctx.sourceRoot(), ctx.techStack());
    FixPlan plan = p;
    java.util.function.Supplier<PromptBundle> make =
        () ->
            PromptBundle.of(
                new PromptBundle.Input(in, plan, source(ctx), build, ctx.sourceRoot(), m), ask);
    return english ? io.github.drsmin.sysmri.core.text.Tr.direct(make) : make.get();
  }

  /**
   * 거래별 Boot 3 현대화 브리프 물음(D-156).
   *
   * @param only 브리프 하나(거래 코드·이름·파일 이름, 비면 전부)
   */
  public record BriefAsk(int limit, String only, Map<String, String> decisions) {}

  /** 현대화 브리프 묶음(영어면 영어 글). 함께 볼 소견은 판단 끝난 것을 뺀 고칠 소견. */
  public static io.github.drsmin.sysmri.core.prompt.ModernBrief briefs(
      SnapshotContext ctx, BriefAsk q, boolean english) {
    Map<String, String> meta = meta(ctx);
    MriInput in = input(ctx, meta);
    FixPlan plan =
        FixPlan.of(in, meta).withDecisions(q.decisions() == null ? Map.of() : q.decisions());
    Map<String, String> m = new LinkedHashMap<>();
    m.put("system", ctx.ref().systemId());
    m.put("snapshot", ctx.ref().snapshotId());
    m.put("date", LocalDate.now().toString());
    m.put("src", meta.get("src"));
    GuideBuild build = GuideBuild.scan(ctx.sourceRoot(), ctx.techStack());
    io.github.drsmin.sysmri.core.prompt.ModernBrief.Ask ask =
        new io.github.drsmin.sysmri.core.prompt.ModernBrief.Ask(
            q.limit(), q.only() == null ? "" : q.only());
    java.util.function.Supplier<io.github.drsmin.sysmri.core.prompt.ModernBrief> make =
        () ->
            io.github.drsmin.sysmri.core.prompt.ModernBrief.of(
                new PromptBundle.Input(in, plan, source(ctx), build, ctx.sourceRoot(), m), ask);
    return english ? io.github.drsmin.sysmri.core.text.Tr.direct(make) : make.get();
  }
}
