package io.github.drsmin.sysmri.core.mri;

import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.batch.BatchMaps;
import io.github.drsmin.sysmri.core.batch.BatchRule;
import io.github.drsmin.sysmri.core.contrib.ContribMaps;
import io.github.drsmin.sysmri.core.contrib.ContribRule;
import io.github.drsmin.sysmri.core.infra.InfraMaps;
import io.github.drsmin.sysmri.core.infra.InfraRule;
import io.github.drsmin.sysmri.core.mri.MriFigure.Box;
import io.github.drsmin.sysmri.core.mri.MriFigure.Label;
import io.github.drsmin.sysmri.core.mri.MriFigure.Lane;
import io.github.drsmin.sysmri.core.mri.MriFigure.Link;
import io.github.drsmin.sysmri.core.mri.MriFigure.Mark;
import io.github.drsmin.sysmri.core.mri.MriReport.Bar;
import io.github.drsmin.sysmri.core.mri.MriReport.Bars;
import io.github.drsmin.sysmri.core.mri.MriReport.Block;
import io.github.drsmin.sysmri.core.mri.MriReport.Cards;
import io.github.drsmin.sysmri.core.mri.MriReport.Chapter;
import io.github.drsmin.sysmri.core.mri.MriReport.Diagram;
import io.github.drsmin.sysmri.core.mri.MriReport.Finding;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowLine;
import io.github.drsmin.sysmri.core.mri.MriReport.FlowStep;
import io.github.drsmin.sysmri.core.mri.MriReport.Flows;
import io.github.drsmin.sysmri.core.mri.MriReport.Heading;
import io.github.drsmin.sysmri.core.mri.MriReport.Metric;
import io.github.drsmin.sysmri.core.mri.MriReport.SheetOnly;
import io.github.drsmin.sysmri.core.mri.MriReport.Table;
import io.github.drsmin.sysmri.core.mri.MriReport.Text;
import io.github.drsmin.sysmri.core.privacy.PrivacyMaps;
import io.github.drsmin.sysmri.core.privacy.PrivacyRule;
import io.github.drsmin.sysmri.core.quality.QualityMaps;
import io.github.drsmin.sysmri.core.quality.QualityRule;
import io.github.drsmin.sysmri.core.report.Sheet;
import io.github.drsmin.sysmri.core.security.SastMaps;
import io.github.drsmin.sysmri.core.security.SastRule;
import io.github.drsmin.sysmri.core.size.SizeMaps;
import io.github.drsmin.sysmri.core.text.EnglishTexts;
import io.github.drsmin.sysmri.core.text.Tr;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import io.github.drsmin.sysmri.core.tuning.SqlRule;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 결과서 영어 판(D-148). 모델은 한국어로 만든다(요지·지난 분석 비교가 한국어 문장·열쇠로 맞물린다) — 만들면서 {@link Tr#record} 로 모은 (한국어 →
 * 영어) 쌍으로 다 만든 모델의 사본을 영어로 바꾼다. 렌더러(HTML·PDF·시트)는 {@link Tr#direct} 안에서 부른다.
 */
public final class MriEnglish {

  private MriEnglish() {}

  /** {@code english} 면 영어로 바꾼 사본, 아니면 그대로 만든 것. */
  public static MriReport build(boolean english, Supplier<MriReport> build) {
    if (!english) {
      return build.get();
    }
    Tr.Recorded<MriReport> r = Tr.record(build);
    return translate(r.value(), translator(r.pairs()));
  }

  /** 장 하나(mri-diff·mri-trend 표). */
  public static Chapter chapter(boolean english, Supplier<Chapter> build) {
    if (!english) {
      return build.get();
    }
    Tr.Recorded<Chapter> r = Tr.record(build);
    return chapter(r.value(), translator(r.pairs()));
  }

  /** 그림 하나. */
  public static MriFigure figure(boolean english, Supplier<MriFigure> build) {
    if (!english) {
      return build.get();
    }
    Tr.Recorded<MriFigure> r = Tr.record(build);
    return figure(r.value(), translator(r.pairs()));
  }

  /** 모은 쌍 + 점검 6종 규칙 문구(D-147 영어 판)·확인 수준 이름. 규칙 문구는 소견 문장 안에 이어 붙어 나온다. */
  static Tr.Translator translator(Map<String, String> pairs) {
    Map<String, String> all = new LinkedHashMap<>(SEEDS);
    all.putAll(pairs);
    return Tr.translator(all);
  }

  private static final Map<String, String> SEEDS = seeds();

  private static Map<String, String> seeds() {
    Map<String, String> m = new LinkedHashMap<>();
    for (SastRule r : SastRule.values()) {
      rule(m, "sast." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    for (PrivacyRule r : PrivacyRule.values()) {
      rule(m, "privacy." + r.id(), r.title(), r.why(), r.advice(), r.law());
    }
    for (SqlRule r : SqlRule.values()) {
      rule(m, "sql." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    for (BatchRule r : BatchRule.values()) {
      rule(m, "batch." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    for (InfraRule r : InfraRule.values()) {
      rule(m, "infra." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    for (QualityRule r : QualityRule.values()) {
      rule(m, "quality." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    for (AgentRule r : AgentRule.values()) {
      rule(m, "agent." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    for (ContribRule r : ContribRule.values()) {
      rule(m, "contrib." + r.id(), r.title(), r.why(), r.advice(), null);
    }
    notes(m);
    for (Certainty c : Certainty.values()) {
      String en = Tr.direct(() -> Tr.t(c.label()));
      if (!en.equals(c.label())) {
        m.put(c.label(), en);
      }
    }
    return Map.copyOf(m);
  }

  /** 표 아래 확인 수준·범위 메모(D-150). 긴 문장이라 이어 붙은 값 안에서도 통째로 바꾼다. */
  private static void notes(Map<String, String> m) {
    String[][] ns = {
      {"sast", SastMaps.CERTAINTY_NOTE, SastMaps.LIMITS},
      {"privacy", PrivacyMaps.CERTAINTY_NOTE, PrivacyMaps.LIMITS},
      {"batch", BatchMaps.CERTAINTY_NOTE, BatchMaps.LIMITS},
      {"infra", InfraMaps.CERTAINTY_NOTE, InfraMaps.LIMITS},
      {"quality", QualityMaps.CERTAINTY_NOTE, QualityMaps.LIMITS},
      {"size", SizeMaps.CERTAINTY_NOTE, SizeMaps.LIMITS},
      {"contrib", ContribMaps.CERTAINTY_NOTE, ContribMaps.LIMITS}
    };
    for (String[] n : ns) {
      EnglishTexts.get(n[0] + ".certaintyNote").ifPresent(en -> m.put(n[1], en));
      EnglishTexts.get(n[0] + ".limits").ifPresent(en -> m.put(n[2], en));
    }
    EnglishTexts.get("contrib.reviewLimits").ifPresent(en -> m.put(ContribMaps.REVIEW_LIMITS, en));
  }

  private static void rule(
      Map<String, String> m, String key, String title, String why, String advice, String law) {
    String[][] fs = {{"title", title}, {"why", why}, {"advice", advice}, {"law", law}};
    for (String[] f : fs) {
      if (f[1] != null && !f[1].isEmpty()) {
        EnglishTexts.get(key + "." + f[0]).ifPresent(en -> m.putIfAbsent(f[1], en));
      }
    }
  }

  /** 인쇄용 HTML(영어 판이면 렌더러 문구도 영어). */
  public static String html(MriReport r, boolean pdf, boolean english) {
    return english ? Tr.direct(() -> MriHtml.render(r, pdf)) : MriHtml.render(r, pdf);
  }

  /** xlsx·md 시트(영어 판이면 시트 머리도 영어). */
  public static List<Sheet> sheets(MriReport r, boolean english) {
    return english ? Tr.direct(() -> MriSheets.of(r)) : MriSheets.of(r);
  }

  /**
   * 내보내기 표(웹 {@code /api/…/export}·CLI 표 파일)의 영어 사본. 만들 때 모은 쌍이 없으니 사전(통째·틀·이은 값 조각)과 규칙 영어
   * 판(D-147)으로만 바꾼다. 원문 값(이름·경로)은 그대로.
   */
  public static List<Sheet> exported(List<Sheet> sheets) {
    Tr.Translator t = exporter();
    return sheets.stream().map(s -> sheet(s, t)).toList();
  }

  /** 문장 하나(내보내기 제목 등)의 영어. */
  public static String exported(String ko) {
    return exporter().apply(ko);
  }

  private static volatile Tr.Translator exporter;

  /** 모은 쌍 없는 바꾸개(한 번 만들어 둔다 — 명령줄 글 출력은 줄마다 부른다). */
  private static Tr.Translator exporter() {
    Tr.Translator t = exporter;
    if (t == null) {
      t = translator(Map.of());
      exporter = t;
    }
    return t;
  }

  /** 렌더러 문구를 영어로(영어 판일 때만). */
  public static <T> T render(boolean english, Supplier<T> render) {
    return english ? Tr.direct(render) : render.get();
  }

  static MriReport translate(MriReport r, Tr.Translator t) {
    Map<String, String> meta = new LinkedHashMap<>();
    r.meta().forEach((k, v) -> meta.put(t.apply(k), t.template(t.apply(v))));
    return new MriReport(
        t.apply(r.title()),
        meta,
        r.metrics().stream().map(m -> metric(m, t)).toList(),
        r.findings().stream()
            .map(
                f ->
                    new Finding(
                        t.apply(f.level()),
                        t.apply(f.area()),
                        t.apply(f.finding()),
                        t.apply(f.action()),
                        f.key()))
            .toList(),
        r.chapters().stream().map(c -> chapter(c, t)).toList(),
        r.criteria());
  }

  static Chapter chapter(Chapter c, Tr.Translator t) {
    return new Chapter(t.apply(c.title()), c.blocks().stream().map(b -> block(b, t)).toList());
  }

  private static Metric metric(Metric m, Tr.Translator t) {
    return new Metric(t.apply(m.label()), t.apply(m.value()), t.apply(m.note()), m.tone());
  }

  private static Block block(Block b, Tr.Translator t) {
    return switch (b) {
      case Heading h -> new Heading(t.apply(h.text()));
      case Text x -> new Text(t.apply(x.text()));
      case Table x -> new Table(sheet(x.sheet(), t), x.total(), x.toneColumn());
      case SheetOnly x -> new SheetOnly(sheet(x.sheet(), t));
      case Bars x ->
          new Bars(
              t.apply(x.caption()),
              x.bars().stream()
                  .map(
                      bar ->
                          new Bar(
                              t.apply(bar.label()),
                              bar.value(),
                              bar.max(),
                              t.apply(bar.note()),
                              bar.tone()))
                  .toList());
      case Flows x ->
          new Flows(
              x.lines().stream()
                  .map(
                      l ->
                          new FlowLine(
                              t.apply(l.title()),
                              t.apply(l.sub()),
                              l.steps().stream()
                                  .map(s -> new FlowStep(t.apply(s.stage()), t.apply(s.name())))
                                  .toList()))
                  .toList());
      case Cards x -> new Cards(x.metrics().stream().map(m -> metric(m, t)).toList());
      case Diagram x ->
          new Diagram(
              t.apply(x.caption()),
              t.apply(x.note()),
              figure(x.figure(), t),
              x.data() == null ? null : sheet(x.data(), t));
    };
  }

  static Sheet sheet(Sheet s, Tr.Translator t) {
    return new Sheet(
        t.apply(s.title()),
        t.apply(s.note()),
        s.header().stream().map(t::apply).toList(),
        s.rows().stream().map(row -> row.stream().map(t::apply).toList()).toList());
  }

  static MriFigure figure(MriFigure f, Tr.Translator t) {
    if (f == null) {
      return null;
    }
    List<Lane> lanes =
        f.lanes().stream()
            .map(l -> new Lane(l.x(), l.y(), l.w(), l.h(), t.apply(l.title())))
            .toList();
    List<Link> links =
        f.links().stream()
            .map(l -> new Link(l.points(), t.apply(l.label()), l.at(), l.weight(), l.dashed()))
            .toList();
    List<Box> boxes =
        f.boxes().stream()
            .map(
                b ->
                    new Box(
                        b.x(), b.y(), b.w(), b.h(), t.apply(b.title()), t.apply(b.sub()), b.tone()))
            .toList();
    List<Mark> marks =
        f.marks().stream()
            .map(
                m ->
                    m instanceof Label l
                        ? (Mark)
                            new Label(
                                l.x(),
                                l.y(),
                                t.apply(l.text()),
                                l.size(),
                                l.anchor(),
                                l.bold(),
                                l.tone())
                        : m)
            .toList();
    return new MriFigure(f.width(), f.height(), lanes, links, boxes, marks);
  }
}
