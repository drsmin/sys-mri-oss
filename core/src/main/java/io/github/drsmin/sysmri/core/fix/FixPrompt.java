package io.github.drsmin.sysmri.core.fix;

import io.github.drsmin.sysmri.core.text.Tr;

/**
 * 작업 카드 하나를 코드 에이전트에 바로 붙여 넣을 프롬프트로(D-152, 웹 "에이전트 작업" 화면의 복사 단추). 지시서 전체 대신 이 작업 하나 — 대상 판·핵심
 * 규칙·카드·보고 형식. 작업 단위 프롬프트 묶음(다음 단계)도 이 글을 쓴다.
 */
public final class FixPrompt {

  private FixPrompt() {}

  public static String of(FixPlan p, FixTask t, FixSource src) {
    StringBuilder sb = new StringBuilder();
    sb.append(Tr.f("이 저장소의 분석 소견 하나를 고친다: {0}", t.id())).append("\n\n");
    String stack = p.meta().getOrDefault("stack", "");
    if (!stack.isEmpty()) {
      sb.append(Tr.f("- 대상 판 {0} — 이 판에서 컴파일되는 API 만 쓴다.", stack)).append('\n');
    }
    sb.append(
            t.inferred()
                ? Tr.t("- 확인 수준이 추정이다. 입력이 어디서 오는지 코드를 따라가 맞는지 먼저 판단하고, 아니면 고치지 말고 오탐으로 보고한다.")
                : Tr.t("- 확인 수준이 확정이다. 수정 방향대로 고친다."))
        .append('\n');
    sb.append(
            Tr.t("- 카드가 가리키는 곳만 고친다. 업무 동작·다른 시스템과의 약속(전문·API·테이블)이 바뀌어야 하면 고치지 말고 사람 확인으로 보고한다."))
        .append('\n');
    sb.append(Tr.t("- 비밀값은 읽어 출력하거나 보고에 쓰지 않는다. 시험이 있으면 고친 뒤 돌린다.")).append("\n\n");
    FixCard.write(sb, p, t, src);
    sb.append(Tr.t("끝나면 한 줄로 보고한다:")).append('\n');
    sb.append("`")
        .append(t.id())
        .append(Tr.t(": 해소 — 한 일 · 확인한 법` 또는 `"))
        .append(t.id())
        .append(Tr.t(": 오탐|받아들임|사람 확인 필요|못 고침 — 이유`"))
        .append('\n');
    return sb.toString();
  }

  /** 작업 카드 하나(작업 단위 프롬프트 묶음 D-155 이 소견 목록에 쓴다). */
  public static void card(StringBuilder sb, FixPlan p, FixTask t, FixSource src) {
    FixCard.write(sb, p, t, src);
  }

  /** 고친 뒤 확인 명령({@code sysmri <분야> … --rule … --q … --json}). */
  public static String verifyCli(FixPlan p, FixTask t) {
    return FixVerify.cli(p, t);
  }

  /** 소견 값(제목·중요도·확인 수준) — 영어 범위면 영어로. */
  public static String value(String ko) {
    return FixText.v(ko);
  }

  /** 분야 이름. */
  public static String area(FixArea a) {
    return FixText.area(a);
  }

  /** 백틱 감싸기(비면 "(없음)"). */
  public static String code(String s) {
    return FixMarkdown.code(s);
  }
}
