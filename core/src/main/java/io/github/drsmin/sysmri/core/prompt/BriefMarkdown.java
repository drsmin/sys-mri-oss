package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.fix.FixPrompt;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.guide.GuideBuild;
import io.github.drsmin.sysmri.core.stack.TechStack;
import io.github.drsmin.sysmri.core.text.Tr;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 거래 하나의 현대화 브리프 글(D-156): 목표 → 지금 구조 → 바꿀 것 → 목표 구조 → 전후 예시 → 옮기는 순서(먼저 AS-IS 회귀 테스트로 동작 고정) → 함께
 * 볼 소견 → 하지 않을 것 → 완료 기준. 문장은 {@link Tr} 로 — 영어 사전 {@code text/en/brief.txt}.
 */
final class BriefMarkdown {

  /** 전후 예시에 실을 SQL 문장 수. */
  private static final int SQLS = 4;

  /** 함께 볼 소견 수. */
  private static final int TASKS = 12;

  private final PromptMarkdown prompts;
  private final BriefSource src;
  private final GuideBuild build;
  private final Map<String, String> meta;
  private final TechStack stack;

  BriefMarkdown(PromptMarkdown prompts, BriefSource src, PromptBundle.Input in) {
    this.prompts = prompts;
    this.src = src;
    this.build = in.build();
    this.meta = in.meta();
    this.stack = in.analysis().stack();
  }

  ModernBrief.Brief brief(BriefTx t, List<BriefShifts.Shift> shifts, String file) {
    StringBuilder sb = new StringBuilder();
    sb.append("# ").append(Tr.f("현대화 브리프 — {0}", label(t))).append("\n\n");
    head(sb);
    goal(sb, t);
    asIs(sb, t);
    shifts(sb, shifts);
    BriefTargets.structure(sb, t);
    BriefTargets.libraries(sb, t, meta, stack);
    String ret = examples(sb, t);
    steps(sb, t);
    tasks(sb, t);
    dont(sb);
    done(sb, t, ret);
    return new ModernBrief.Brief(
        t.x().key(),
        file,
        t.x().name(),
        t.score() == null ? 0 : t.score().rank(),
        t.score() == null ? -1 : t.score().score(),
        t.score() != null && t.score().quickWin(),
        t.write(),
        t.mybatis() ? "mybatis" : "jdbc",
        shifts.stream().map(BriefShifts.Shift::id).toList(),
        t.files(),
        t.x().asis(),
        t.tasks().stream().map(FixTask::id).toList(),
        t.names().pkg(),
        sb.toString());
  }

  private void head(StringBuilder sb) {
    sb.append("> ")
        .append(
            Tr.f(
                "SYS-MRI 현대화 브리프 · 시스템 {0} · {1} · 대상 {2}. 자동 변환 결과가 아니라 사람과 코드 에이전트가 따라 옮기는 지침서다 — 전후 예시의 \"후\" 는 이 거래의 이름으로 채운 틀이고 검증 전이다.",
                meta.getOrDefault("system", "default"),
                meta.getOrDefault("date", ""),
                BriefCode.TARGET))
        .append("\n\n");
  }

  private static void goal(StringBuilder sb, BriefTx t) {
    sb.append("## ").append(Tr.t("목표")).append("\n\n");
    sb.append(
            Tr.f(
                "거래 {0} 의 백엔드를 {1} 로 옮긴다. 같은 입력에 같은 응답·같은 테이블 변경·같은 오류 코드를 낸다. 화면·채널·거래코드·URL·테이블은 그대로 두고 거래 하나씩 바꾼다(교살자 방식).",
                FixPrompt.code(t.x().key()), BriefCode.TARGET))
        .append("\n\n");
    sb.append(Tr.f("- 진입점: {0}", FixPrompt.code(t.x().location()))).append('\n');
    if (!t.x().codes().isEmpty()) {
      sb.append(Tr.f("- 거래코드·연계 ID: {0}", FixPrompt.code(String.join(", ", t.x().codes()))))
          .append('\n');
    }
    if (!t.x().route().isEmpty()) {
      sb.append(Tr.f("- URL: {0}", FixPrompt.code(t.x().route()))).append('\n');
    }
    if (!t.x().tables().isEmpty()) {
      sb.append(Tr.f("- 테이블(CRUD): {0}", String.join(", ", t.x().tables()))).append('\n');
    }
    if (!t.otherCodes().isEmpty()) {
      sb.append(
              Tr.f(
                  "- 같은 화면이 거래코드 {0} 도 부른다 — 그 거래는 제 브리프에서 따로 옮긴다",
                  FixPrompt.code(String.join(", ", t.otherCodes()))))
          .append('\n');
    }
    sb.append(t.write() ? Tr.t("- 쓰기 거래 — 트랜잭션 경계와 되돌림이 원본과 같아야 한다") : Tr.t("- 읽기 거래"))
        .append('\n');
    if (t.score() != null) {
      sb.append(
              Tr.f(
                  "- 난이도 {0}/100 · 현대화 순서 {1}{2}",
                  t.score().score(),
                  t.score().rank(),
                  t.score().quickWin() ? Tr.t(" · 빠른 성과 후보") : ""))
          .append('\n');
    }
    sb.append('\n');
  }

  private void asIs(StringBuilder sb, BriefTx t) {
    sb.append("## ").append(Tr.t("지금 구조 (AS-IS)")).append("\n\n");
    sb.append(Tr.t("| 층 | 원본 | 위치 |")).append('\n').append("| --- | --- | --- |\n");
    row(sb, t.screen().isEmpty() ? Tr.t("입구") : t.screen(), t.x().name(), t.x().location());
    t.controllers()
        .forEach(c -> row(sb, "CH_CONTROLLER", c.simple() + "#" + c.method(), c.location()));
    t.services().forEach(c -> row(sb, "SERVICE", c.simple() + "#" + c.method(), c.location()));
    t.daos().forEach(c -> row(sb, "DAO", c.simple() + "#" + c.method(), c.location()));
    for (String q : t.queries().stream().limit(8).toList()) {
      row(sb, "QUERY", q, "");
    }
    if (t.queries().size() > 8) {
      row(sb, "QUERY", Tr.f("… 외 {0}개", t.queries().size() - 8), "");
    }
    for (String tb : t.x().tables()) {
      row(sb, "TABLE", tb, "");
    }
    sb.append('\n');
    if (!src.available()) {
      sb.append(Tr.t("(원문 폴더가 없어 원문 조각 없이 그래프로만 썼다 — --src 또는 --root 를 주면 전후 예시에 원본 코드가 실린다)"))
          .append("\n\n");
    }
  }

  private static void row(StringBuilder sb, String layer, String name, String where) {
    sb.append("| ")
        .append(layer)
        .append(" | ")
        .append(FixPrompt.code(name))
        .append(" | ")
        .append(where.isEmpty() ? "" : FixPrompt.code(where))
        .append(" |\n");
  }

  private static void shifts(StringBuilder sb, List<BriefShifts.Shift> shifts) {
    sb.append("## ").append(Tr.t("바꿀 것 한눈에")).append("\n\n");
    if (shifts.isEmpty()) {
      sb.append(BriefShifts.noSource()).append("\n\n");
      return;
    }
    sb.append(Tr.t("| 옛 방식 | 근거 | Boot 3 에서 |")).append('\n').append("| --- | --- | --- |\n");
    for (BriefShifts.Shift s : shifts) {
      String where = s.where().isEmpty() ? "" : FixPrompt.code(s.where());
      if (s.count() > 1) {
        where += Tr.f(" 외 {0}곳", s.count() - 1);
      }
      sb.append("| ")
          .append(Tr.t(s.what()))
          .append(" | ")
          .append(where)
          .append(" | ")
          .append(Tr.t(s.to()))
          .append(" |\n");
    }
    sb.append('\n');
  }

  // ── 전후 예시 ──────────────────────────────────────────────

  /** 전후 예시를 쓰고 새 서비스 반환 타입을 돌려준다. */
  private String examples(StringBuilder sb, BriefTx t) {
    sb.append("## ").append(Tr.t("전후 예시")).append("\n\n");
    sb.append(
            Tr.t(
                "\"전\" 은 이 거래의 원본 그대로, \"후\" 는 같은 이름으로 채운 Boot 3 틀이다. 업무 본문(검사·계산·오류 코드)은 원본을 줄 단위로 옮긴다."))
        .append("\n\n");
    BriefTx.Layer s = t.service();
    String ret = "void";
    int n = 0;
    if (s != null) {
      ret = BriefCode.newReturn(BriefCode.returnType(s.code().text()), t.names());
      serviceExample(sb, t, s, ++n);
    }
    if (!t.statements().isEmpty()) {
      sqlExample(sb, t, ++n);
    }
    entryExample(sb, t, ret, ++n);
    recordsExample(sb, t, s, ret, ++n);
    return ret;
  }

  private void serviceExample(StringBuilder sb, BriefTx t, BriefTx.Layer s, int n) {
    sb.append("### ")
        .append(n)
        .append(". ")
        .append(Tr.t("서비스 — 설정자 주입·Map → 생성자 주입·record·@Transactional"))
        .append("\n\n");
    List<String> classLines = src.lines(PromptTx.file(s.location()));
    before(sb, s.code(), "java");
    BriefSource.Snippet bean = src.bean(t.module(), s.owner());
    if (bean != null) {
      before(sb, bean, "xml");
    }
    after(sb, BriefTemplates.service(t, s, BriefCode.setters(classLines)), "java");
  }

  private void sqlExample(StringBuilder sb, BriefTx t, int n) {
    List<BriefSource.Statement> sts = t.statements().stream().limit(SQLS).toList();
    sb.append("### ")
        .append(n)
        .append(". ")
        .append(
            t.mybatis()
                ? Tr.t("SQL — iBATIS 동적 SQL → MyBatis 3 매퍼")
                : Tr.t("SQL — iBATIS 문장 → JdbcClient 저장소"))
        .append("\n\n");
    for (BriefSource.Statement st : sts) {
      String xml =
          "<"
              + st.kind()
              + " "
              + st.head()
              + ">\n"
              + BriefCode.dedent(st.body())
              + "\n</"
              + st.kind()
              + ">";
      before(sb, new BriefSource.Snippet(st.path(), st.line(), List.of(xml.split("\n"))), "xml");
    }
    if (t.mybatis()) {
      after(sb, BriefTemplates.mapper(t, sts), "java");
      after(sb, BriefTemplates.mapperXml(t, sts), "xml");
      sb.append(
              Tr.t(
                  "동적 태그 대응: isNotEmpty → <if test=\"x != null and x != ''\">, isEqual → <if test=\"x == 'v'\">, dynamic → <where>, iterate → <foreach>, #x# → #{x}, $x$ → ${x}(치환은 허용 값으로 거른다)."))
          .append("\n\n");
    } else {
      after(sb, BriefTemplates.repository(t, sts), "java");
    }
    if (t.statements().size() > sts.size()) {
      sb.append(Tr.f("(나머지 SQL {0}개도 같은 방식 — 문장은 그대로, 바인딩만)", t.statements().size() - sts.size()))
          .append("\n\n");
    }
    for (BriefSource.Statement st : t.statements()) {
      if (!BriefCode.substitutions(st.body()).isEmpty()) {
        sb.append(
                Tr.f(
                    "주의: {0} 에 문자열 치환 {1} 이 있다 — 바인딩으로 바꾸거나 허용 값 목록으로 거른다.",
                    FixPrompt.code(st.id()),
                    FixPrompt.code(String.join(", ", BriefCode.substitutions(st.body())))))
            .append("\n\n");
      }
    }
  }

  private void entryExample(StringBuilder sb, BriefTx t, String ret, int n) {
    sb.append("### ")
        .append(n)
        .append(". ")
        .append(Tr.t("입구 — 화면 컨트롤러·거래코드 → @RestController"))
        .append("\n\n");
    if (!t.controllers().isEmpty()) {
      before(sb, t.controllers().get(0).code(), "java");
    } else {
      sb.append(
              Tr.f(
                  "전: 채널 Java 없이 화면 {0} 이 거래코드 {1} 를 바로 부른다.",
                  FixPrompt.code(t.x().location()), FixPrompt.code(t.x().key())))
          .append("\n\n");
    }
    after(sb, BriefTemplates.controller(t, ret), "java");
    sb.append(
            Tr.t(
                "옛 화면·채널은 바꾸지 않는다. 옮기는 동안 옛 입구(거래코드)는 호환 입구(/tx.do, D-048)가 새 서비스로 잇고, 새 화면만 REST 를 쓴다."))
        .append("\n\n");
  }

  private void recordsExample(StringBuilder sb, BriefTx t, BriefTx.Layer s, String ret, int n) {
    String body = s == null ? "" : s.code().text();
    List<String> keys = BriefCode.inputKeys(body);
    List<String> fields = new ArrayList<>();
    if (ret.equals(t.names().response())) {
      fields.addAll(BriefCode.resultKeys(body));
    } else if (ret.contains(t.names().row())) {
      t.statements().stream()
          .filter(st -> !st.write())
          .findFirst()
          .ifPresent(st -> fields.addAll(BriefCode.aliases(st.body())));
    }
    sb.append("### ").append(n).append(". ").append(Tr.t("요청·응답 — Map → record")).append("\n\n");
    after(sb, BriefTemplates.records(t, keys, ret, fields), "java");
  }

  private static void before(StringBuilder sb, BriefSource.Snippet s, String lang) {
    if (s == null || s.isEmpty()) {
      sb.append(Tr.t("전: (원문 없음)")).append("\n\n");
      return;
    }
    sb.append(Tr.f("전 — 원본 {0}", FixPrompt.code(s.where()))).append("\n\n");
    sb.append("```").append(lang).append('\n').append(s.text()).append("\n```\n\n");
  }

  private static void after(StringBuilder sb, String code, String lang) {
    sb.append(Tr.t("후 — Boot 3 틀(검증 전)")).append("\n\n");
    sb.append("```").append(lang).append('\n').append(code.stripTrailing()).append("\n```\n\n");
  }

  // ── 순서·소견·완료 ──────────────────────────────────────────────

  private void steps(StringBuilder sb, BriefTx t) {
    sb.append("## ").append(Tr.t("옮기는 순서")).append("\n\n");
    sb.append("1. ").append(Tr.t("**먼저 지금 동작을 고정한다.**")).append(' ');
    if (t.x().asis().isEmpty()) {
      sb.append(Tr.t("이 거래를 지키는 AS-IS 회귀 테스트가 없다 — 원본을 돌려 기록한 회귀 JUnit 을 지금 모듈에 넣는다(D-098):"))
          .append("\n\n   ```\n   ")
          .append("sysmri asis-tests " + quote(t.x().key()))
          .append(
              Tr.f(" --src <원문 폴더> --project {0} --out <기록 폴더> --legacy-cp <원본 클래스패스>", t.module()))
          .append("\n   ```\n");
    } else {
      sb.append(Tr.t("아래 AS-IS 회귀 테스트가 지금 코드에서 모두 통과하는지 본다:")).append('\n');
      for (String a : t.x().asis()) {
        sb.append("   - ").append(FixPrompt.code(prompts.asisCommand(a))).append('\n');
      }
    }
    sb.append("2. ")
        .append(
            Tr.f(
                "새 패키지 {0} 를 목표 구조대로 만든다(Boot 3 모듈 하나에 거래별 패키지).", FixPrompt.code(t.names().pkg())))
        .append('\n');
    sb.append("3. ").append(Tr.t("요청·응답 record 를 만든다 — 키 이름은 원본 그대로.")).append('\n');
    sb.append("4. ")
        .append(
            t.mybatis()
                ? Tr.t("매퍼로 SQL 을 옮긴다 — 문장은 그대로, 동적 태그만 MyBatis 3 로.")
                : Tr.t("저장소로 SQL 을 옮긴다 — 문장은 그대로, 바인딩만 :이름 으로."))
        .append('\n');
    sb.append("5. ")
        .append(Tr.t("서비스 본문을 원본에서 줄 단위로 옮긴다 — 검사 순서·trim·기본값·오류 코드·외부 호출 순서까지 같게."))
        .append('\n');
    sb.append("6. ").append(Tr.t("입구(@RestController)를 붙이고, 옛 거래코드 입구는 호환 입구로 잇는다.")).append('\n');
    sb.append("7. ")
        .append(Tr.t("AS-IS 기록으로 TO-BE 테스트를 만들어 돌린다(D-096):"))
        .append("\n\n   ```\n   ")
        .append("sysmri tobe-tests --record ")
        .append(Tr.t("<기록 폴더>"))
        .append(
            "/records/" + t.x().key().replaceAll("[^A-Za-z0-9가-힣]+", "-").replaceAll("^-|-$", ""))
        .append(
            Tr.t(
                " --project <TO-BE 프로젝트> --tobe-cp <TO-BE 클래스·라이브러리> --run --junit-cp @agent/build/harness/junit.cp --out <폴더>"))
        .append("\n   ```\n\n");
    sb.append(
            Tr.t(
                "자동 생성까지 차등 비교해 보려면(선택): sysmri modernize 가 원본을 돌린 결과와 생성 코드를 케이스마다 견준다(D-026) — 결과는 사람이 검토한다."))
        .append("\n\n");
  }

  private static void tasks(StringBuilder sb, BriefTx t) {
    if (t.tasks().isEmpty()) {
      return;
    }
    sb.append("## ").append(Tr.t("옮기며 함께 볼 소견")).append("\n\n");
    sb.append(
            Tr.t(
                "옮기는 변경에는 동작을 바꾸는 수정을 섞지 않는다. 아래 소견은 옮긴 코드에서도 그대로 남는지 보고, 고치는 것은 따로(프롬프트 묶음의 거래별 프롬프트) 한다."))
        .append("\n\n");
    sb.append(Tr.t("| ID | 중요도 | 위치 | 제목 |")).append('\n').append("| --- | --- | --- | --- |\n");
    for (FixTask k : t.tasks().stream().limit(TASKS).toList()) {
      sb.append("| ")
          .append(FixPrompt.code(k.id()))
          .append(" | ")
          .append(FixPrompt.value(k.level()))
          .append(" | ")
          .append(FixPrompt.code(k.location()))
          .append(" | ")
          .append(FixPrompt.value(k.title()).replace("|", "\\|"))
          .append(" |\n");
    }
    if (t.tasks().size() > TASKS) {
      sb.append(Tr.f("| … | | | 외 {0}건 |", t.tasks().size() - TASKS)).append('\n');
    }
    sb.append('\n');
  }

  private static void dont(StringBuilder sb) {
    sb.append("## ").append(Tr.t("하지 않을 것")).append("\n\n");
    sb.append(Tr.t("- 업무 규칙·오류 코드·문구를 \"고치지\" 않는다 — 바꿀 규칙이면 옮긴 뒤 따로 결정한다.")).append('\n');
    sb.append(Tr.t("- SQL 을 옮기면서 튜닝하지 않는다(문장 그대로). 튜닝은 옮긴 뒤 sql-tuning 소견으로.")).append('\n');
    sb.append(Tr.t("- 거래코드·URL·테이블·컬럼 이름과 다른 시스템과의 약속(전문·API)을 바꾸지 않는다.")).append('\n');
    sb.append(Tr.t("- 화면·채널·MCI 를 함께 바꾸지 않는다 — 거래 하나씩.")).append("\n\n");
  }

  private void done(StringBuilder sb, BriefTx t, String ret) {
    sb.append("## ").append(Tr.t("완료 기준")).append("\n\n");
    sb.append("- [ ] ").append(Tr.t("AS-IS 회귀 테스트가 옮기기 전 지금 코드에서 통과한다")).append('\n');
    sb.append("- [ ] ")
        .append(Tr.t("AS-IS 기록으로 만든 TO-BE 테스트가 모든 케이스에서 통과한다(응답·테이블 변경·오류 코드)"))
        .append('\n');
    sb.append("- [ ] ")
        .append(
            Tr.f(
                "새 패키지에 옛 방식이 없다: {0} 가 빈 결과",
                FixPrompt.code(
                    "grep -rnE \"javax\\.|com\\.ibatis|SqlMapClient|ModelAndView\" src/main/java/"
                        + t.names().folder())))
        .append('\n');
    build.commands().stream()
        .filter(c -> c.kind().equals("test"))
        .findFirst()
        .ifPresentOrElse(
            c ->
                sb.append("- [ ] ")
                    .append(Tr.f("지금 모듈 빌드·시험이 그대로 통과한다: {0}", FixPrompt.code(c.command())))
                    .append('\n'),
            () ->
                sb.append("- [ ] ")
                    .append(Tr.t("지금 모듈 빌드·시험이 그대로 통과한다(AGENTS.md 의 명령)"))
                    .append('\n'));
    sb.append("- [ ] ")
        .append(
            Tr.f(
                "새 서비스 메서드 {0} 의 반환·예외가 원본과 같은 모양이다",
                FixPrompt.code(t.names().service() + "#" + t.names().method() + " → " + ret)))
        .append('\n');
    sb.append("- [ ] ").append(Tr.t("보고: 바꾼 파일, 원본과 다르게 둔 곳과 이유, 남은 소견")).append("\n");
  }

  static String label(BriefTx t) {
    String k = t.x().key();
    return k.equals(t.x().name()) || t.x().codes().isEmpty()
        ? t.x().name()
        : k + " " + t.x().name();
  }

  private static String quote(String s) {
    return s.matches("[\\w.\\-:/]+") ? s : "'" + s.replace("'", "'\\''") + "'";
  }
}
