package io.github.drsmin.sysmri.mcp.tools;

import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotSystems;
import io.github.drsmin.sysmri.mcp.Tool;
import java.util.ArrayList;
import java.util.List;

/**
 * SYS-MRI 가 지금 노출하는 MCP 도구 목록(요구사항 §6 중 core 가 지원하는 것). 아직 core 가 없는 도구(diff_snapshots 등)는
 * docs/todo.md.
 */
public final class SysmriTools {

  /** initialize 응답의 사용 안내. */
  public static final String INSTRUCTIONS =
      """
      SYS-MRI 코드 그래프(화면·URL → 메서드 → SQL → 테이블, 전문·거래코드 연결) 질의 서버. 그래프를 통째로 주지 않는다.
      보통 순서: find_nodes(이름) 또는 search(SQL·문자열 낱말)로 id 를 찾고 → impact_of / trace_flow / find_paths / \
      change_impact 로 묻고 → get_source 로 근거 원문을 본다. 화면·테이블 목록은 find_nodes 에 query 없이 kind 만 준다.
      거래 패턴(정형·비정형) 질문은 list_patterns(구조 한눈에)·list_review_queue(표준에서 벗어난 거래)·get_transaction(거래 하나의 \
      단계·어긋남)으로 답한다. 분류는 버전 붙은 규칙 파일 기준이라 답에 규칙 버전(rules)을 함께 밝힌다.
      기술 스택·버전·지원 종료(EOL) 질문은 tech_stack 한 번으로 답한다 — 항목마다 근거 파일:줄과 목록 기준일(eolAsOf)이 있다.
      CVE·취약 라이브러리 질문은 vulnerabilities(오프라인 번들, 답에 데이터 기준일 asOf 를 밝힌다)로 답한다.
      현대화 우선순위·난이도 질문은 difficulty_scores(거래·모듈 점수와 구성 요소, 쉬운 것부터 = 현대화 순서)로 답한다. 점수는 가중치 \
      파일로 계산한 결정론 값이라 바꾸지 말고, entry 로 받은 항목 근거로 이유를 설명한다.
      "지난번보다 무엇이 바뀌었나" 질문은 mri_diff(결과서 "지난 분석 대비"와 같은 비교)로 답한다. ruleGaps 가 있으면 규칙 판 차이를 밝힌다.
      "분기마다 어떻게 변해 왔나" 질문은 mri_trend(결과서 "분석 추이": 회차별 지표·앞 회차 대비 변화 수)로 답한다.
      "분석이 어디서 끊겼나", "어디를 원문으로 확인해야 하나" 질문은 list_unresolved(후보 호출·모호한 연결·테이블 없는 SQL·막힌 화면·전문 길이 어긋남)로 답한다.
      "이번 커밋에서 새로 생긴·없어진 호출·테이블 접근은" 질문은 diff_snapshots(저장소의 두 스냅샷 그래프 차이)로 답한다.
      SQL 성능·튜닝 질문(인덱스 못 타는 조건·${} 치환·N+1·느린 SQL)은 sql_tuning 으로 답하고, 소견마다 확인 수준(확정(실측)·확정(문장)·추정)을 밝힌다.
      코드 보안 질문(SQL 인젝션·XSS·하드코딩 비밀값·약한 암호 등 시큐어코딩)은 code_security 로 답하고, 확인 수준과 점검 한계를 밝힌다.
      개인정보 질문(주민번호·카드·계좌가 어디로 나가나, 마스킹·암호화 빠진 곳)은 privacy_flow 로 답한다.
      배치 질문(몇 시에 무엇이 도나, 배치 선후·충돌, 온라인과 부딪히는 배치)은 batch_schedule 로 답한다.
      인프라 질문(Dockerfile·K8s 점검, 커넥션 풀·타임아웃 설정, OOMKilled 위험)은 infra_config 로 답한다.
      코드 품질 질문(테스트 없는 거래, 거대 클래스·복잡한 메서드, 중복 코드, 리팩터링 우선순위)은 code_quality 로 답한다.
      담당자 질문(이 업무 누가 아나, 담당자가 빠지면 위험한 곳, 인수인계 순서)은 code_ownership 으로 답하고 사람 평가가 아님을 밝힌다.
      규모 질문(소스 줄 수, 화면·API·거래 수, 기능점수, 사업 규모·개발비 가늠)은 system_size 로 답한다.
      "무엇부터 고치나", "고칠 목록", "소견을 고쳐줘" 처럼 고치는 작업이면 fix_plan(분야 전부를 고칠 순서로, id·위치·수정 방향·확인 방법)으로 시작한다.
      결과의 location 은 파일:줄 근거, confidence 는 high(소스·설정 근거)·medium(구현 하나뿐)·low(후보). \
      candidate:true 는 확인이 필요한 후보다. truncated:true 면 잘린 것이니 limit·kinds 로 좁혀 다시 부른다.""";

  private SysmriTools() {}

  /**
   * 여러 시스템을 띄운 서버의 도구(D-091): 도구마다 인자 {@code system} 과 {@code list_systems}. 시스템이 하나면 {@link
   * #all(SnapshotContext)} 와 같다.
   */
  public static List<Tool> all(SnapshotSystems systems) {
    return SystemTools.all(systems);
  }

  /** initialize 응답의 사용 안내 — 여러 시스템이면 고르는 법을 덧붙인다. */
  public static String instructions(SnapshotSystems systems) {
    if (!systems.multiple()) {
      return INSTRUCTIONS;
    }
    return INSTRUCTIONS
        + "\n이 서버는 시스템 여럿("
        + String.join(", ", systems.ids())
        + ")을 본다. 도구마다 인자 system 으로 고르고(생략하면 "
        + systems.defaultId()
        + "), 어느 시스템인지 모르면 list_systems 를 먼저 부른다. 답 맨 앞의 system 이 답한 시스템이다.";
  }

  /** 컨텍스트 하나에 붙는 도구 전부. */
  public static List<Tool> all(SnapshotContext ctx) {
    List<Tool> tools = new ArrayList<>();
    tools.addAll(new NodeTools(ctx).all());
    tools.addAll(new FlowTools(ctx).all());
    tools.addAll(new PatternTools(ctx).all());
    tools.addAll(new StackTools(ctx).all());
    tools.addAll(new DifficultyTools(ctx).all());
    tools.addAll(new MriTools(ctx).all());
    tools.addAll(new SqlTools(ctx).all());
    tools.addAll(new SecurityTools(ctx).all());
    tools.addAll(new SizeTools(ctx).all());
    tools.addAll(new AgentTools(ctx).all());
    tools.addAll(new SourceTools(ctx).all());
    return tools;
  }
}
