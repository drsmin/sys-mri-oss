package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;

import io.github.drsmin.sysmri.core.agent.AgentCostMaps;
import io.github.drsmin.sysmri.core.agent.AgentEvalMaps;
import io.github.drsmin.sysmri.core.agent.AgentMeasuredMaps;
import io.github.drsmin.sysmri.core.agent.AgentRagMaps;
import io.github.drsmin.sysmri.core.agent.AgentRule;
import io.github.drsmin.sysmri.core.agent.AgentTuningMaps;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.mcp.Tool;
import java.util.List;

/**
 * LLM 에이전트(LangChain·LangGraph) 구조와 튜닝 포인트(D-108) 도구. 결과서 "에이전트 구조와 튜닝 포인트" 장과 같은 값({@link
 * SnapshotContext#agentTuning()}).
 */
final class AgentTools {

  private static final int MAX_LIMIT = 300;

  private final SnapshotContext ctx;

  AgentTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(
        agentGraph(), agentFindings(), agentTrace(), agentCost(), agentEval(), agentRag());
  }

  private Tool agentGraph() {
    return new Tool(
        "agent_graph",
        "LLM 에이전트 구조: LangGraph StateGraph·프리빌트(create_react_agent·create_agent·AgentExecutor 등)마다 노드·전이(edges: "
            + "from·to·how=static|conditional|command)·순환(cycle)·도구·모델 설정 id·하위 에이전트, 루프 상한(limit)·메시지 자르기(trim)·"
            + "사람 승인(hitl)·재시도 근거 위치, 그리고 도구(설명 길이·인자)·모델 설정(model·temperature·timeout·max_retries·"
            + "bind_tools 등)·프롬프트(길이·자리 표시자·앞부분) 목록. \"이 에이전트 흐름이 어떻게 되나\", \"어떤 도구를 쓰나\", "
            + "\"모델 설정이 어디 있나\" 질문에 쓴다. 근거 위치(파일:줄)로 원문(read_source)을 열어 고친다.",
        object(List.of(), "agent", str("에이전트 이름·id 에 든 낱말(비면 전부)")),
        a -> AgentTuningMaps.graph(ctx.agentTuning(), a.string("agent", "")));
  }

  private Tool agentFindings() {
    return new Tool(
        "agent_findings",
        "LLM 에이전트 튜닝 소견: 키 하드코딩·사람 승인 없는 위험 도구·루프 상한 없음·메시지 무한 누적·모델 타임아웃 없음·반복문 안 모델 "
            + "호출·도구 과다·도구 설명 부실·temperature·가벼운 노드에 비싼 모델·문자열 파싱·프롬프트 길이·중복·캐시 배치. 소견마다 "
            + "규칙·중요도·확인 수준·대상·위치·에이전트·근거·왜·권고. \"이 에이전트 어디를 튜닝하나\", \"토큰·비용 줄일 곳\", \"운영 전에 "
            + "고칠 것\" 질문에 쓴다. 확인 수준을 답에 밝힌다: 확정(실측) = 실행 트레이스 값이 기준을 넘음(근거의 '실측:' 뒤), "
            + "확정(문장) = 원문에 그 설정이 있음(또는 없음), 추정 = 구조로 미루어 본 것(실행 설정·트레이스로 확인). trace.* 규칙은 "
            + "트레이스로만 보이는 소견(실행 단계 많음·실패·느린 노드·큰 입력). 규칙: "
            + String.join(", ", AgentRule.ids()),
        object(
            List.of(),
            "rule",
            str("이 규칙만(예 loop.limit, 비면 전부)"),
            "level",
            str("이 중요도 이상만: 높음·중간·참고(비면 전부)"),
            "certainty",
            str("이 확인 수준만: measured(확정 실측)·statement(확정 문장)·inferred(추정), 비면 전부"),
            "q",
            str("대상 이름·파일·에이전트에 든 낱말(비면 전부)"),
            "limit",
            integer("소견 행 수", 50, MAX_LIMIT)),
        a ->
            AgentTuningMaps.answer(
                ctx.agentTuning(),
                a.string("rule", ""),
                a.string("level", ""),
                a.string("certainty", ""),
                a.string("q", ""),
                a.integer("limit", 50, MAX_LIMIT)));
  }

  private Tool agentTrace() {
    return new Tool(
        "agent_trace",
        "LLM 에이전트 실행 트레이스 실측(서버를 --agent-trace 로 띄웠을 때): LangSmith 런·OpenTelemetry(OTLP)·Jaeger JSON 을 "
            + "정적 에이전트 그래프에 겹친 표들 — 에이전트별 실행 수·단계·모델/도구 호출 수·시간·토큰, 노드별 실행·p95·시간 비중·호출당 "
            + "토큰, 모델별 호출·실패·다시 부름·p95·입력/출력 토큰·캐시 비율, 도구별 실패·실행을 끝낸 실패, 대화(스레드)별 입력 토큰 증가, "
            + "못 맞춘 실행. \"어느 노드가 느리나\", \"토큰이 어디서 많이 드나\", \"실제로 몇 번 도나\" 질문에 쓴다. 소견은 "
            + "agent_findings(certainty=measured).",
        object(List.of()),
        a -> AgentMeasuredMaps.answer(ctx.agentTuning().measured()));
  }

  private Tool agentCost() {
    return new Tool(
        "agent_cost",
        "LLM 에이전트 비용·지연 추정(서버를 --agent-trace 로 띄웠을 때): 트레이스 토큰 × 모델 단가표(오프라인 기본표, 기준 파일 "
            + "agent.price.* 가 먼저)로 실행(대화 한 턴)당 평균·p95·최대 비용, 1천 회당·월 비용, 실행 시간 중 모델 대기·도구 몫, "
            + "구간(노드×모델·도구)별 시간 비중·비용 비중·출력 토큰/초, 그리고 절감 어림 — 프롬프트 캐시(같은 대화 앞 호출 입력을 "
            + "캐시로 읽음)·가벼운 구간을 싼 모델로 바꾸기. \"이 에이전트 한 번에 얼마 드나\", \"어디가 느린가\", \"비용을 어떻게 "
            + "줄이나\" 질문에 쓴다. 답에 '어림'임과 단가 기준일을 밝히고, 싼 모델 교체는 평가 세트로 품질을 확인한 뒤라고 말한다.",
        object(List.of()),
        a -> AgentCostMaps.answer(ctx.agentTuning().measured().cost()));
  }

  private Tool agentEval() {
    return new Tool(
        "agent_eval",
        "LLM 에이전트 평가 회귀(D-116): 서버를 --cases <평가 세트.json> --agent-trace <튜닝 뒤 트레이스> 로 띄웠으면 케이스마다 "
            + "기준 실행과 새 실행을 견준 판정(나빠짐·확인 필요·실행 없음·좋아짐·같음)과 축별 근거(답 같음/비슷/달라짐·꼭/금지 말·"
            + "도구 빠짐/순서 바뀜·새로 실패·비용·지연 비율), 기준 답과 새 답. --cases 없이 --agent-trace 만이면 트레이스에서 뽑은 "
            + "평가 세트 후보(실제 대화 입력·앞 대화 수·도구 순서·토큰·시간·실패·답). \"튜닝 뒤 답이 나빠졌나\", \"모델을 바꿔도 "
            + "되나\", \"시험 세트로 쓸 대화가 뭐가 있나\" 질문에 쓴다. '확인 필요'는 사람이 볼 것이지 실패가 아니라고 밝힌다.",
        object(
            List.of(),
            "level",
            str("이 판정만: 나빠짐·확인 필요·실행 없음·좋아짐·같음·뺌(비면 전부)"),
            "limit",
            integer("케이스 수", 50, MAX_LIMIT)),
        a -> {
          int limit = a.integer("limit", 50, MAX_LIMIT);
          if (ctx.agentEval() != null) {
            return AgentEvalMaps.answer(ctx.agentEval(), a.string("level", ""), limit);
          }
          if (ctx.agentEvalSet() != null) {
            return AgentEvalMaps.answer(ctx.agentEvalSet(), limit);
          }
          return java.util.Map.of("summary", "트레이스가 없다 — 서버를 --agent-trace (와 --cases) 로 띄운다");
        });
  }

  private Tool agentRag() {
    return new Tool(
        "agent_rag",
        "RAG 파이프라인(LangChain·LlamaIndex): 청크 나누기(크기·겹침·단위)·임베딩 모델·벡터 저장소(색인 메서드·디스크/메모리/벡터 DB·거리)·"
            + "검색(k·검색 방식·fetch_k·점수 하한·메타데이터 필터·BM25 섞음)·리랭커(top_n) 부품을 위치·쓰는 에이전트와 함께, 그리고 "
            + "rag.* 소견(청크 크기·겹침, k 과다, 리랭커 없음, 거르기 없음, 임베딩 모델, 메모리 저장소, 요청마다 다시 색인, 검색 느림(실측)). "
            + "--agent-trace 면 검색 단계 호출 수·p95·평균 문서 수·본문 글자(measured). \"검색 품질을 어떻게 올리나\", \"k 를 얼마로\", "
            + "\"리랭커가 있나\", \"청크 크기가 적당한가\" 질문에 쓴다. '(기본값)'은 원문에 안 써서 프레임워크 기본값이 쓰인다는 뜻이다.",
        object(List.of()),
        a -> AgentRagMaps.answer(ctx.agentTuning()));
  }
}
