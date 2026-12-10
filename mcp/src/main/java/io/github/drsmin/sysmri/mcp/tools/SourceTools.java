package io.github.drsmin.sysmri.mcp.tools;

import static io.github.drsmin.sysmri.mcp.tools.Schemas.integer;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.next;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.object;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.str;
import static io.github.drsmin.sysmri.mcp.tools.Schemas.strings;

import io.github.drsmin.sysmri.core.query.Unresolved;
import io.github.drsmin.sysmri.core.snapshot.SnapshotContext;
import io.github.drsmin.sysmri.core.snapshot.SnapshotDiffs;
import io.github.drsmin.sysmri.core.snapshot.SnapshotMaps;
import io.github.drsmin.sysmri.mcp.Tool;
import io.github.drsmin.sysmri.mcp.ToolArgs;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** 원문 조각(get_source)·스냅샷 상태(analysis_status)·분석이 끊긴 곳(list_unresolved)·두 스냅샷 차이(diff_snapshots). */
final class SourceTools {

  private final SnapshotContext ctx;

  SourceTools(SnapshotContext ctx) {
    this.ctx = ctx;
  }

  List<Tool> all() {
    return List.of(getSource(), analysisStatus(), listUnresolved(), diffSnapshots());
  }

  private Tool getSource() {
    return new Tool(
        "get_source",
        "그래프로 범위를 좁힌 뒤 원문을 확인한다 — location(파일:줄) 둘레 줄 또는 노드 id 의 선언 위치. 줄 번호가 붙는다. "
            + "분석 루트 밖 경로는 거절한다.",
        object(
            List.of(),
            "location",
            str("파일:줄(다른 도구 결과의 location 그대로). id 와 둘 중 하나"),
            "id",
            str("노드 id — 그 노드의 선언 위치를 연다"),
            "context_lines",
            integer("위아래로 보일 줄 수", 10, 100)),
        this::runSource);
  }

  private Map<String, Object> runSource(ToolArgs a) {
    String location;
    if (a.has("location")) {
      location = a.string("location");
    } else if (a.has("id")) {
      try {
        location = ctx.query().node(a.string("id")).location();
      } catch (IllegalArgumentException e) {
        throw Schemas.notFound(e);
      }
    } else {
      throw new IllegalArgumentException("location 또는 id 가 필요하다");
    }
    return ctx.source().around(location, a.integer("context_lines", 10, 100));
  }

  private Tool analysisStatus() {
    return new Tool(
        "analysis_status",
        "지금 서버가 읽는 스냅샷과 그래프 크기(노드·엣지 종류별 개수), 신뢰도별 엣지 수 — 결과를 얼마나 믿을지, 처음 붙었을 때 무엇이 있는지 볼 때 쓴다.",
        object(List.of()),
        a -> SnapshotMaps.status(ctx));
  }

  private Tool listUnresolved() {
    return new Tool(
        "list_unresolved",
        "분석이 끊기거나 하나로 정하지 못한 곳 — 결과를 어디까지 믿을지, 원문으로 확인할 곳을 고를 때 쓴다. kind: candidate(주입 근거가 "
            + "없어 구현 여럿을 후보로 이은 호출 지점, targets 가 후보)·ambiguous(오버로드·URL 이 여럿과 맞음)·sql(테이블로 이어지지 "
            + "않는 SQL: 시퀀스·프로시저·동적)·entry(나가는 흐름이 없는 화면·URL)·telegram(전문 길이가 레이아웃과 다름). 항목마다 "
            + "node·location(파일:줄)·reason. counts 는 갈래별 전체 수다.",
        object(
            List.of(),
            "kind",
            strings("갈래: candidate·ambiguous·sql·entry·telegram. 생략하면 전부"),
            "limit",
            integer("보일 항목 수(나머지는 total 로 개수만)", 50, 500)),
        this::runUnresolved);
  }

  private Map<String, Object> runUnresolved(ToolArgs a) {
    Set<String> kinds = new TreeSet<>();
    a.strings("kind").forEach(k -> kinds.add(Unresolved.kind(k)));
    Map<String, Object> m = Unresolved.map(ctx.query(), kinds, a.integer("limit", 50, 500));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> items = (List<Map<String, Object>>) m.get("items");
    if (!items.isEmpty()) {
      m.put("next", next("get_source", "끊긴 곳 원문", "location", items.get(0).get("location")));
    }
    return m;
  }

  private Tool diffSnapshots() {
    return new Tool(
        "diff_snapshots",
        "같은 시스템의 두 스냅샷(분석 시점·커밋) 그래프 차이 — 추가·삭제·바뀐 노드(화면·메서드·SQL·테이블…)와 연결(호출·읽기·쓰기…). "
            + "노드는 id, 연결은 출발·종류·도착으로 짝짓고, 같은 파일 안 줄 번호만 옮긴 것은 변화로 보지 않는다. 연결은 신뢰도가 바뀌면 changed. "
            + "\"이번 커밋에서 새로 생긴 호출·테이블 접근은\", \"없어진 화면은\" 질문에 쓴다(결과서 단위 비교는 mri_diff). base 를 비우면 띄울 때 "
            + "붙인 지난 분석, 그것도 없으면 저장소에서 head 바로 앞 스냅샷. available=false 면 견줄 스냅샷이 없다(snapshots·hint).",
        object(
            List.of(),
            "base",
            str("기준 스냅샷 id(비면 위 규칙)"),
            "head",
            str("대상 스냅샷 id(비면 지금 서버가 읽는 스냅샷)"),
            "kind",
            strings("목록에 실을 노드·엣지 종류(예: ENTRYPOINT, CALLS, WRITES). 수 집계는 늘 전체"),
            "limit",
            integer("갈래마다 보일 행 수", SnapshotDiffs.DEFAULT_LIMIT, 500)),
        a ->
            SnapshotDiffs.answer(
                ctx,
                a.string("base", ""),
                a.string("head", ""),
                a.strings("kind"),
                a.integer("limit", SnapshotDiffs.DEFAULT_LIMIT, 500)));
  }
}
