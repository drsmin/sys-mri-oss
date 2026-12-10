package io.github.drsmin.sysmri.core.store;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** 계약 테스트용 작은 은행 그래프: 이체 화면 → 컨트롤러 → 서비스 → DAO → SQL → 테이블. */
public final class SampleGraphs {

  public static final String SCREEN = "jsp:/transfer/form.jsp";
  public static final String CONTROLLER = "java:com.bank.web.TransferController#submit";
  public static final String SERVICE = "java:com.bank.service.AccountTransferService#transfer";
  public static final String DAO = "java:com.bank.dao.AccountDao#updateBalance";
  public static final String SQL = "sqlmap:Account.updateBalance";
  public static final String TABLE = "table:TB_ACCOUNT";
  public static final String SELECT_SQL = "sqlmap:Account.selectBalance";

  private SampleGraphs() {}

  /** 노드 7개, 엣지 6개. 값에 탭·줄바꿈·한국어를 섞어 이스케이프와 왕복을 같이 본다. */
  public static CodeGraph bank() {
    return new CodeGraph(nodes(), edges());
  }

  /** {@link #bank()} 와 같은 내용을 다른 순서로. 덤프는 같아야 한다. */
  public static CodeGraph bankShuffled(long seed) {
    List<CodeNode> nodes = new ArrayList<>(nodes());
    List<CodeEdge> edges = new ArrayList<>(edges());
    Collections.shuffle(nodes, new Random(seed));
    Collections.shuffle(edges, new Random(seed + 1));
    return new CodeGraph(nodes, edges);
  }

  /** 노드 {@code count} 개짜리 FUNCTION 묶음(상한·대량 쓰기 확인용). */
  public static CodeGraph manyFunctions(int count) {
    List<CodeNode> nodes = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      String id = String.format("java:com.bank.gen.Batch%04d#run", i);
      nodes.add(
          new CodeNode(
              id,
              NodeKind.FUNCTION,
              "java",
              "run",
              "src/com/bank/gen/Batch" + i + ".java:1",
              Map.of()));
    }
    return new CodeGraph(nodes, List.of());
  }

  private static List<CodeNode> nodes() {
    return List.of(
        new CodeNode(
            SCREEN,
            NodeKind.ENTRYPOINT,
            "jsp",
            "이체 화면",
            "web/transfer/form.jsp:1",
            Map.of("text.literals", "/transfer/submit.do\t계좌이체")),
        new CodeNode(
            CONTROLLER,
            NodeKind.FUNCTION,
            "java",
            "submit",
            "src/com/bank/web/TransferController.java:21",
            Map.of("java.visibility", "public")),
        new CodeNode(
            SERVICE,
            NodeKind.FUNCTION,
            "java",
            "AccountTransferService.transfer",
            "src/com/bank/service/AccountTransferService.java:40",
            Map.of("text.comment", "출금 계좌에서 입금 계좌로 이체한다", "java.visibility", "public")),
        new CodeNode(
            DAO,
            NodeKind.FUNCTION,
            "java",
            "updateBalance",
            "src/com/bank/dao/AccountDao.java:15",
            Map.of()),
        new CodeNode(
            SQL,
            NodeKind.QUERY,
            "sql",
            "Account.updateBalance",
            "res/sqlmap/Account.xml:30",
            Map.of(
                "sql.type", "UPDATE",
                "text.sql",
                    "UPDATE TB_ACCOUNT\n   SET BAL_AMT = BAL_AMT - #amt#\n WHERE ACNO = #acno#")),
        new CodeNode(
            SELECT_SQL,
            NodeKind.QUERY,
            "sql",
            "Account.selectBalance",
            "res/sqlmap/Account.xml:12",
            Map.of(
                "sql.type",
                "SELECT",
                "text.sql",
                "SELECT BAL_AMT FROM TB_ACCOUNT WHERE ACNO = #acno#")),
        new CodeNode(
            TABLE, NodeKind.TABLE, "sql", "TB_ACCOUNT", "res/sqlmap/Account.xml:30", Map.of()));
  }

  private static List<CodeEdge> edges() {
    return List.of(
        new CodeEdge(
            SCREEN,
            CONTROLLER,
            EdgeKind.ROUTES_TO,
            EdgeOrigin.STATIC,
            Map.of("location", "web/transfer/form.jsp:12")),
        new CodeEdge(CONTROLLER, SERVICE, EdgeKind.CALLS),
        new CodeEdge(
            SERVICE, DAO, EdgeKind.CALLS, EdgeOrigin.RUNTIME, Map.of("runtime.count", "3")),
        new CodeEdge(DAO, SQL, EdgeKind.EXECUTES),
        new CodeEdge(SQL, TABLE, EdgeKind.WRITES),
        new CodeEdge(SELECT_SQL, TABLE, EdgeKind.READS));
  }
}
