package io.github.drsmin.sysmri.core.prompt;

import io.github.drsmin.sysmri.core.difficulty.DifficultyResult;
import io.github.drsmin.sysmri.core.difficulty.TransactionScore;
import io.github.drsmin.sysmri.core.fix.FixTask;
import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.pattern.Flow;
import io.github.drsmin.sysmri.core.pattern.Step;
import io.github.drsmin.sysmri.core.pattern.Transaction;
import io.github.drsmin.sysmri.core.query.GraphQuery;
import io.github.drsmin.sysmri.core.query.QueryOptions;
import io.github.drsmin.sysmri.core.query.TraceResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 거래 하나의 현대화 재료(D-156): 프롬프트 묶음의 거래 재료(D-155 {@link PromptTx}) 위에 층별 코드(입구·서비스·DAO·SQL 문장), 난이도·순서
 * (D-025), 쓰기 여부, 새 코드 이름.
 *
 * @param x 경로·파일·테이블·AS-IS 회귀 테스트
 * @param score 난이도(없으면 null)
 * @param controllers 채널 컨트롤러 단계
 * @param services 서비스 단계(대표 먼저)
 * @param daos DAO 단계
 * @param statements 경로 위 SQL 문장(원문이 있을 때)
 * @param queries 경로 위 SQL id(원문이 없어도)
 * @param files 대표 코드 범위가 지나는 파일(진입점 파일 먼저)
 * @param screen 입구 단계 이름(SCREEN_JSP·SCREEN_RIA·API_ENDPOINT·BATCH_JOB 등)
 * @param mci MCI 경유 단계가 있나
 * @param names 새 코드 이름
 * @param tasks 이 거래 경로의 고칠 소견
 */
record BriefTx(
    PromptTx x,
    TransactionScore score,
    List<Layer> controllers,
    List<Layer> services,
    List<Layer> daos,
    List<BriefSource.Statement> statements,
    List<String> queries,
    List<String> files,
    String screen,
    boolean mci,
    BriefCode.Names names,
    List<FixTask> tasks) {

  /** 층 하나(메서드). {@code code} = 원문 메서드 조각(원문 없으면 빈 조각). */
  record Layer(String id, String owner, String method, String location, BriefSource.Snippet code) {
    String simple() {
      return owner.substring(owner.lastIndexOf('.') + 1);
    }
  }

  /** 한 거래에 실을 층별 상한. */
  private static final int MAX = 4;

  static BriefTx of(
      PromptTx x,
      Transaction t,
      CodeGraph g,
      DifficultyResult difficulty,
      BriefSource src,
      List<FixTask> tasks) {
    Map<String, Layer> ctl = new LinkedHashMap<>();
    String[] screen = {""};
    boolean mci = entrySide(t, src, ctl, screen);
    Set<String> scope = scope(g, x);
    Map<String, Layer> svc = new LinkedHashMap<>();
    Map<String, Layer> dao = new LinkedHashMap<>();
    layers(g, scope, src, ctl, svc, dao);
    List<String> queries = new ArrayList<>();
    List<BriefSource.Statement> sts = new ArrayList<>();
    statements(g, scope, src, queries, sts);
    Layer primary = svc.values().stream().findFirst().orElse(null);
    Layer near = primary != null ? primary : dao.values().stream().findFirst().orElse(null);
    BriefCode.Names names =
        near == null
            ? BriefCode.names("", "", x.key())
            : BriefCode.names(near.owner(), near.method(), x.key());
    TransactionScore score = difficulty == null ? null : difficulty.find(x.entry()).orElse(null);
    return new BriefTx(
        x,
        score,
        List.copyOf(ctl.values()),
        List.copyOf(svc.values()),
        List.copyOf(dao.values()),
        sts,
        queries,
        files(g, scope, x),
        screen[0],
        mci,
        names,
        tasks);
  }

  /** 흐름의 입구 쪽: 채널 컨트롤러·화면 단계·MCI 경유. MCI 단계가 있으면 true. */
  private static boolean entrySide(
      Transaction t, BriefSource src, Map<String, Layer> ctl, String[] screen) {
    boolean mci = false;
    for (Flow f : t.flows()) {
      for (Step s : f.steps()) {
        String st = s.stage();
        if (st.equals("CH_CONTROLLER")) {
          put(ctl, s.ref(), s.location(), src);
        } else if (screen[0].isEmpty()
            && (st.startsWith("SCREEN_") || st.endsWith("_ENDPOINT") || st.equals("BATCH_JOB"))) {
          screen[0] = st;
        }
        mci |= st.contains("MCI");
      }
    }
    return mci;
  }

  /** 범위의 함수를 서비스·DAO 로(이름 끝으로, 범위 첫 함수는 서비스). */
  private static void layers(
      CodeGraph g,
      Set<String> scope,
      BriefSource src,
      Map<String, Layer> ctl,
      Map<String, Layer> svc,
      Map<String, Layer> dao) {
    for (String id : scope) {
      CodeNode n = g.nodes().get(id);
      if (n == null || n.kind() != NodeKind.FUNCTION || ctl.containsKey(id)) {
        continue;
      }
      String owner = owner(id);
      if (owner.matches(".*(Dao|DAO|Mapper|Repository)$")) {
        put(dao, id, n.location(), src);
      } else if (svc.isEmpty() || owner.matches(".*(ServiceImpl|Service|Biz|Bo)$")) {
        put(svc, id, n.location(), src);
      }
    }
  }

  private static void statements(
      CodeGraph g,
      Set<String> scope,
      BriefSource src,
      List<String> queries,
      List<BriefSource.Statement> sts) {
    for (String id : scope) {
      CodeNode n = g.nodes().get(id);
      if (n == null || n.kind() != NodeKind.QUERY) {
        continue;
      }
      queries.add(n.name());
      BriefSource.Statement st = src.statement(n.location());
      if (st != null && sts.size() < MAX * 2) {
        sts.add(st);
      }
    }
  }

  /**
   * 이 거래 대표 코드의 백엔드 범위: 경로 위 거래코드 연결({@code tx.code}·{@code mci.id} = 대표 코드)이 가리키는 노드에서 다시 따라간 노드.
   * 한 화면이 거래코드 여럿을 부르면 대표 코드 것만 — 나머지 코드는 제 브리프에서 옮긴다. 연결을 못 찾으면 진입점 경로 전부.
   */
  private static Set<String> scope(CodeGraph g, PromptTx x) {
    String key = x.key();
    String target = null;
    for (CodeEdge e : g.edges()) {
      if (x.nodes().contains(e.from())
          && x.nodes().contains(e.to())
          && (key.equals(e.attributes().get("tx.code"))
              || key.equals(e.attributes().get("mci.id")))) {
        target = e.to();
        break;
      }
    }
    if (target == null) {
      return x.nodes();
    }
    Set<String> out = new LinkedHashSet<>();
    out.add(target);
    TraceResult tr = new GraphQuery(g).traceFrom(target, QueryOptions.DEFAULT);
    tr.paths().forEach(p -> out.addAll(p.nodes()));
    return out;
  }

  private static List<String> files(CodeGraph g, Set<String> scope, PromptTx x) {
    Set<String> out = new LinkedHashSet<>();
    out.add(PromptTx.file(x.location()));
    for (String id : scope) {
      CodeNode n = g.nodes().get(id);
      if (n != null && n.kind() != NodeKind.TABLE) {
        String f = PromptTx.file(n.location());
        if (!f.isEmpty()) {
          out.add(f);
        }
      }
    }
    return List.copyOf(out);
  }

  private static String owner(String id) {
    String body = id.replaceFirst("^[a-z]+:", "").replaceFirst("\\(.*$", "");
    int hash = body.indexOf('#');
    return hash < 0 ? body : body.substring(0, hash);
  }

  private static void put(Map<String, Layer> m, String id, String location, BriefSource src) {
    if (m.size() >= MAX || m.containsKey(id)) {
      return;
    }
    String body = id.replaceFirst("^[a-z]+:", "").replaceFirst("\\(.*$", "");
    int hash = body.indexOf('#');
    String owner = hash < 0 ? body : body.substring(0, hash);
    String method = hash < 0 ? "" : body.substring(hash + 1);
    m.put(id, new Layer(id, owner, method, location, src.method(location)));
  }

  /** 쓰기 거래인가: 원문 SQL 이 있으면 그 문장으로, 없으면 테이블 CRUD 로. */
  boolean write() {
    if (!statements.isEmpty()) {
      return statements.stream().anyMatch(BriefSource.Statement::write);
    }
    return x.tables().stream().anyMatch(t -> t.matches(".*\\([^)]*[CUD][^)]*\\)$"));
  }

  /** 같은 진입점이 부르는 다른 거래코드. */
  List<String> otherCodes() {
    return x.codes().stream().filter(c -> !c.equals(x.key())).toList();
  }

  /** 동적 SQL 이 있으면 MyBatis 3, 아니면 JdbcClient. */
  boolean mybatis() {
    return statements.stream().anyMatch(s -> BriefCode.dynamic(s.body()));
  }

  Layer service() {
    return services.isEmpty() ? null : services.get(0);
  }

  /** 서비스(없으면 진입점)가 있는 모듈. */
  String module() {
    String loc = service() == null ? x.location() : service().location();
    return io.github.drsmin.sysmri.core.quality.QualityScan.module(PromptTx.file(loc))
        .replace("(전체)", ".");
  }
}
