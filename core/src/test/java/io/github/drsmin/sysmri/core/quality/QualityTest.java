package io.github.drsmin.sysmri.core.quality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.security.SastText;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 코드 품질·테스트(D-123) core: 클래스·함수 범위, 복잡도, 중복, 커버리지 보고서, 거래 ↔ 시험 잇기, 규칙·기준 키. */
class QualityTest {

  static final String SERVICE =
      """
      package com.vbank.transfer;

      public class TransferService {
        private final Dao dao;

        /** 이체. */
        @Transactional
        public String transfer(String from, String to, long amount, String memo,
            String channel, String teller, String branch, String approver) throws BizException {
          if (amount <= 0 || from == null) { // 검증
            throw new BizException("E1");
          }
          for (int i = 0; i < 3; i++) {
            if (dao.lock(from) && dao.lock(to)) {
              break;
            }
          }
          String s = amount > 100 ? "big" : "small";
          Runnable r = () -> { dao.log(s); };
          return dao.move(from, to, amount);
        }

        public long balance(String acct) {
          return dao.balance(acct);
        }
      }
      """;

  static final String JS =
      """
      export function list(req, res) {
        if (req.q && req.page) { return res.json([]); }
        items.forEach((x) => { if (x) { count++; } });
      }
      const save = async (req, res) => {
        return res.ok ?? false;
      };
      function Dao(db) {
        this.find = function (id, cb) {
          if (id) { cb(); }
        };
      }
      app.get('/a', (req, res) => { res.send('x'); });
      """;

  static final String PY =
      """
      class Teller:
          def __init__(self, db):
              self.db = db

          def deposit(self, acct, amount, memo=None, *, when=None):
              if amount <= 0 or acct is None:
                  raise ValueError(
                      "bad"
                  )
              return self.db.add(acct, amount)


      def helper(x):
          return [y for y in x if y]
      """;

  @Test
  void 자바_클래스와_메서드_범위_복잡도_매개변수() {
    QualityCurly.Result r = QualityCurly.scan(SastText.of(SERVICE, SastText.Style.C), true);
    assertThat(r.types())
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.name()).isEqualTo("TransferService");
              assertThat(t.start()).isEqualTo(3);
              assertThat(t.methods()).isEqualTo(2);
            });
    assertThat(r.functions())
        .extracting(QualityFact.Function::name)
        .containsExactly("TransferService.transfer", "TransferService.balance");
    QualityFact.Function t = r.functions().get(0);
    assertThat(t.start()).isEqualTo(8);
    assertThat(t.end()).isEqualTo(21);
    assertThat(t.params()).isEqualTo(8);
    // if·||·for·if·&&·?: 6 + 1 (주석 안 낱말·제네릭은 안 센다)
    assertThat(t.complexity()).isEqualTo(7);
  }

  @Test
  void JS_함수_꼴과_생성자_함수_안_메서드는_제_몫만() {
    QualityCurly.Result r = QualityCurly.scan(SastText.of(JS, SastText.Style.C), false);
    assertThat(r.functions())
        .extracting(QualityFact.Function::name)
        .containsExactlyInAnyOrder("list", "save", "find", "Dao");
    QualityFact.Function list = byName(r.functions(), "list");
    assertThat(list.complexity()).isEqualTo(4); // if·&&·if(람다 안) + 1
    assertThat(list.params()).isEqualTo(2);
    assertThat(byName(r.functions(), "save").complexity()).isEqualTo(2); // ??
    QualityFact.Function dao = byName(r.functions(), "Dao");
    assertThat(dao.span()).isEqualTo(5);
    assertThat(dao.lines()).isEqualTo(2); // 안쪽 find 3줄을 뺌
    assertThat(dao.complexity()).isEqualTo(1);
  }

  @Test
  void 파이썬_들여쓰기로_몸체_끝() {
    QualityCurly.Result r = QualityPy.scan(SastText.of(PY, SastText.Style.PY));
    assertThat(r.types())
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.name()).isEqualTo("Teller");
              assertThat(t.end()).isEqualTo(10);
              assertThat(t.methods()).isEqualTo(2);
            });
    QualityFact.Function d = byName(r.functions(), "Teller.deposit");
    assertThat(d.start()).isEqualTo(5);
    assertThat(d.end()).isEqualTo(10);
    assertThat(d.params()).isEqualTo(4); // self·* 뺌
    assertThat(d.complexity()).isEqualTo(3); // if·or + 1
    assertThat(byName(r.functions(), "helper").complexity()).isEqualTo(3); // for·if + 1
  }

  @Test
  void 사실_인코딩은_되돌아온다() {
    List<QualityFact.Function> fs =
        List.of(
            new QualityFact.Function("A.b@x", 3, 9, 4, 2),
            new QualityFact.Function("c", 1, 20, 2, 0, 12));
    assertThat(QualityFact.parseFunctions(QualityFact.functions(fs))).isEqualTo(fs);
  }

  @Test
  void 중복은_다른_파일_사이_같은_덩어리를_늘려_잡는다() {
    String block = String.join("\n", lines("int a%d = load(%d);", 14));
    List<QualityScan.Text> ts =
        List.of(
            new QualityScan.Text(
                "src/main/java/A.java", "class A {\nvoid x() {\n" + block + "\n}\n}\n"),
            new QualityScan.Text(
                "src/main/java/B.java", "class B {\n// 다른 주석\nvoid y() {\n" + block + "\n}\n}\n"),
            new QualityScan.Text(
                "src/test/java/ATest.java", "class ATest {\nvoid t() {\n" + block + "\n}\n}\n"));
    List<CodeNode> ns = QualityScan.scan(ts);
    List<CodeNode> dups =
        ns.stream()
            .filter(n -> n.attributes().get(QualityFact.KIND).equals(QualityFact.K_DUP))
            .toList();
    assertThat(dups)
        .singleElement()
        .satisfies(
            d -> {
              assertThat(d.attributes().get(QualityFact.DUP_LINES)).isEqualTo("14");
              assertThat(d.attributes().get(QualityFact.DUP_AT))
                  .isEqualTo("src/main/java/A.java:3-16,src/main/java/B.java:4-17");
            });
    assertThat(QualityScan.testPath("src/test/java/ATest.java")).isTrue();
    assertThat(QualityScan.testPath("app/__tests__/x.js")).isTrue();
    assertThat(QualityScan.testPath("tests/test_api.py")).isTrue();
    assertThat(QualityScan.testPath("src/main/java/Atest.java")).isFalse();
    assertThat(QualityScan.testPath("scripts/test-cloud-save.mjs")).isTrue();
    assertThat(QualityScan.testPath("src/a.test.mts")).isTrue();
    assertThat(QualityScan.testPath("scripts/latest.mjs")).isFalse();
    assertThat(QualityScan.external("app/assets/vendor/jquery.js")).isTrue();
    String mbg =
        "public class OExample {\n  protected abstract static class GeneratedCriteria {\n  }\n}\n";
    CodeNode gen =
        QualityScan.scan(List.of(new QualityScan.Text("src/main/java/OExample.java", mbg))).stream()
            .filter(n -> n.attributes().get(QualityFact.KIND).equals(QualityFact.K_FILE))
            .findFirst()
            .orElseThrow();
    assertThat(gen.attributes()).containsEntry(QualityFact.GENERATED, "true");
    assertThat(QualityTests.tails("/api/v1/items/{id}"))
        .anyMatch(p -> p.matcher("/items/_").matches())
        .noneMatch(p -> p.matcher("/api/v1/items/_").matches());
  }

  private static List<String> lines(String fmt, int n) {
    List<String> out = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      out.add(String.format(fmt, i, i));
    }
    return out;
  }

  @Test
  void 커버리지_보고서_세_형식() {
    QualityCoverage jacoco =
        QualityCoverage.of(
            """
            <?xml version="1.0"?><!DOCTYPE report><report name="x"><package name="com/vbank/transfer">
            <class name="com/vbank/transfer/TransferService"/>
            <sourcefile name="TransferService.java"><line nr="10" mi="0" ci="3" mb="0" cb="0"/>
            <line nr="11" mi="2" ci="0"/><line nr="23" mi="3" ci="0"/></sourcefile></package></report>
            """);
    assertThat(jacoco.range("app/src/main/java/com/vbank/transfer/TransferService.java", 8, 21))
        .containsExactly(1, 2);
    assertThat(jacoco.range("Other.java", 1, 9)).isNull();
    QualityCoverage cob =
        QualityCoverage.of(
            """
            <coverage><packages><package><classes><class filename="app/teller.py">
            <lines><line number="5" hits="0"/><line number="6" hits="2"/></lines></class></classes></package></packages></coverage>
            """);
    assertThat(cob.range("svc/app/teller.py", 1, 100)).containsExactly(1, 2);
    QualityCoverage lcov =
        QualityCoverage.of("SF:/home/ci/repo/src/a.js\nDA:1,1\nDA:2,0\nend_of_record\n");
    assertThat(lcov.range("src/a.js", 1, 2)).containsExactly(1, 2);
    assertThatThrownBy(() -> QualityCoverage.of("hello")).hasMessageContaining("형식");
  }

  // ── 거래 ↔ 시험 ──

  private static CodeNode fn(String id, String loc, Map<String, String> a) {
    return new CodeNode(
        id, NodeKind.FUNCTION, "java", id.replaceAll(".*\\.(\\w+)#", "$1."), loc, a);
  }

  private static CodeGraph graph(List<QualityScan.Text> extra) {
    List<QualityScan.Text> ts = new ArrayList<>();
    ts.add(
        new QualityScan.Text("svc/src/main/java/com/vbank/transfer/TransferService.java", SERVICE));
    ts.add(
        new QualityScan.Text(
            "svc/src/main/java/com/vbank/AcctController.java",
            "class AcctController {\n  String list(String q) {\n    return svc.balance(q);\n  }\n"
                + "  String open(String q) {\n    return svc.transfer(q);\n  }\n"
                + "  String hist(String q) {\n    return svc.balance(q);\n  }\n}\n"));
    ts.add(
        new QualityScan.Text(
            "svc/src/test/java/com/vbank/AcctControllerTest.java",
            "class AcctControllerTest {\n  void list() {\n    mvc.perform(get(\"/acct/list.do?x=1\"));\n  }\n}\n"));
    ts.addAll(extra);
    List<CodeNode> ns = new ArrayList<>(QualityScan.scan(ts));
    String svc = "java:com.vbank.transfer.TransferService";
    String ctl = "java:com.vbank.AcctController";
    String svcPath = "svc/src/main/java/com/vbank/transfer/TransferService.java";
    ns.add(fn(svc + "#transfer", svcPath + ":8", Map.of()));
    ns.add(fn(svc + "#balance", svcPath + ":23", Map.of()));
    String ctlPath = "svc/src/main/java/com/vbank/AcctController.java";
    ns.add(fn(ctl + "#list", ctlPath + ":2", Map.of("http.routes", "GET /acct/list.do")));
    ns.add(fn(ctl + "#open", ctlPath + ":5", Map.of("http.routes", "POST /acct/open.do")));
    ns.add(fn(ctl + "#hist", ctlPath + ":8", Map.of("http.routes", "GET /acct/hist/{id}")));
    ns.add(fn("java:com.vbank.SvcTest#t", "svc/src/test/java/com/vbank/SvcTest.java:3", Map.of()));
    ns.add(new CodeNode("q:move", NodeKind.QUERY, "sql", "move", "m.xml:1", Map.of()));
    ns.add(new CodeNode("table:TB_ACCT", NodeKind.TABLE, "sql", "TB_ACCT", "ddl:1", Map.of()));
    List<CodeEdge> es =
        List.of(
            new CodeEdge(ctl + "#list", svc + "#balance", EdgeKind.CALLS),
            new CodeEdge(ctl + "#open", svc + "#transfer", EdgeKind.CALLS),
            new CodeEdge(ctl + "#hist", svc + "#balance", EdgeKind.CALLS),
            new CodeEdge(svc + "#transfer", "q:move", EdgeKind.EXECUTES),
            new CodeEdge("q:move", "table:TB_ACCT", EdgeKind.WRITES),
            new CodeEdge("java:com.vbank.SvcTest#t", svc + "#balance", EdgeKind.CALLS));
    return new CodeGraph(ns, es);
  }

  @Test
  void 기준_주소에_붙이는_상대_URL_도_시험_연결로_본다() {
    // D-134: sys-mri 자체 점검 — 서버 시험이 base.resolve("api/logout") 처럼 앞 / 없이 부른다.
    Quality q =
        Quality.of(
            graph(
                List.of(
                    new QualityScan.Text(
                        "app/src/test/java/a/WebTest.java",
                        "class WebTest {\n  void t() {\n    post(s, \"acct/open.do\", null);\n  }\n}\n"))),
            QualityConfig.defaults());
    assertThat(q.transactions())
        .extracting(t -> t.name() + "=" + t.how())
        .contains("AcctController.open=URL(시험 파일)");
  }

  @Test
  void 거래마다_시험_연결과_소견() {
    QualityConfig low = QualityConfig.of(crit("quality.complexity = 5"));
    Quality q = Quality.of(graph(List.of()), low);
    assertThat(q.transactions())
        .extracting(t -> t.name() + "=" + t.state() + ":" + t.how())
        .containsExactly(
            "AcctController.open=NONE:",
            "AcctController.hist=INDIRECT:간접(아래 메서드만)",
            "AcctController.list=TESTED:URL(시험 파일)");
    assertThat(q.transactions().get(0).writes()).isTrue();
    assertThat(q.findings())
        .filteredOn(f -> f.rule() == QualityRule.TEST_NONE)
        .extracting(f -> f.variant() + "/" + f.level())
        .containsExactly("write/높음", "indirect/참고");
    // 복잡도 7 인 transfer 는 거래 흐름 위인데 시험이 안 닿는다
    assertThat(q.findings())
        .filteredOn(f -> f.rule() == QualityRule.HOTSPOT)
        .singleElement()
        .satisfies(f -> assertThat(f.target()).isEqualTo("TransferService.transfer"));
    assertThat(q.findings())
        .filteredOn(f -> f.rule() == QualityRule.METHOD_PARAMS)
        .singleElement()
        .satisfies(f -> assertThat(f.certainty()).isEqualTo(Certainty.STATEMENT));
    assertThat(q.modules()).singleElement().satisfies(m -> assertThat(m.name()).isEqualTo("svc"));
    assertThat(q.summary().testFiles()).isEqualTo(1);
  }

  @Test
  void AS_IS_회귀_테스트와_커버리지_실측() {
    QualityScan.Text asis =
        new QualityScan.Text(
            "svc/src/test/resources/sysmri/asis/acctopen/asis.properties",
            "# SYS-MRI AS-IS 회귀 테스트 설정(D-098) — POST /acct/open.do AcctController#open (com.vbank.AcctController#open)\n"
                + "sysmri.tx=POST /acct/open.do\n");
    Quality q = Quality.of(graph(List.of(asis)), QualityConfig.defaults());
    assertThat(q.transactions())
        .filteredOn(t -> t.name().equals("AcctController.open"))
        .singleElement()
        .satisfies(
            t -> {
              assertThat(t.state()).isEqualTo(Quality.State.TESTED);
              assertThat(t.how()).isEqualTo("AS-IS 회귀 테스트");
              assertThat(t.tests()).containsExactly("asis/acctopen/asis.properties");
            });
    QualityCoverage cov =
        QualityCoverage.of(
            "SF:svc/src/main/java/com/vbank/AcctController.java\nDA:2,0\nDA:3,0\nDA:5,4\nDA:6,4\nDA:8,0\nDA:9,0\nend_of_record\n");
    Quality m = Quality.of(graph(List.of()), QualityConfig.defaults(), cov);
    assertThat(m.transactions())
        .extracting(t -> t.name() + "=" + t.state() + " " + t.coverage())
        .containsExactly(
            "AcctController.hist=NOT_RUN 0/1줄",
            "AcctController.list=NOT_RUN 0/1줄",
            "AcctController.open=RUN 1/1줄");
    assertThat(m.findings())
        .filteredOn(f -> f.certainty() == Certainty.MEASURED)
        .extracting(f -> f.rule().id() + "/" + f.variant())
        .containsExactlyInAnyOrder("test.none/read", "coverage.low/tx");
    assertThat(m.summary().executable()).isEqualTo(6); // 머리 줄(def)도 파일 합계엔 든다
  }

  @Test
  void 기준_키_검사와_끄기() {
    MriCriteria k = crit("quality.test.none.off = true\nquality.dup.lines = 20");
    QualityConfig c = QualityConfig.of(k);
    assertThat(c.dupLines()).isEqualTo(20);
    assertThat(Quality.of(graph(List.of()), c).findings())
        .noneMatch(f -> f.rule() == QualityRule.TEST_NONE);
    assertThatThrownBy(() -> crit("quality.nope.level = 높음"))
        .hasMessageContaining("quality.nope.level");
    assertThatThrownBy(() -> crit("quality.complexity = x")).hasMessageContaining("숫자");
    assertThat(Quality.of(new CodeGraph(List.of(), List.of()), QualityConfig.defaults()).empty())
        .isTrue();
  }

  private static MriCriteria crit(String lines) {
    return MriCriteria.parse("format = sysmri-mri-criteria/1\n" + lines + "\n", "t");
  }

  private static QualityFact.Function byName(List<QualityFact.Function> fs, String name) {
    return fs.stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
  }
}
