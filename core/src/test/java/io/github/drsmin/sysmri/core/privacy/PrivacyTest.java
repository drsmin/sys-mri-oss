package io.github.drsmin.sysmri.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.model.EdgeOrigin;
import io.github.drsmin.sysmri.core.model.NodeKind;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.security.SastScan;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 개인정보 흐름 판정(D-120): 컬럼 사전·DDL 주석 → SQL → 진입점, 길 위 마스킹·암호화, 원문 사실, 기준 파일. */
class PrivacyTest {

  private static final String DDL =
      """
      CREATE TABLE TB_CUST (
        CUST_NO VARCHAR2(10) NOT NULL,
        CUST_NM VARCHAR2(50),
        RES_ID  VARCHAR2(13),
        CARD_NO VARCHAR2(64),
        EMAIL_YN CHAR(1)
      );
      COMMENT ON COLUMN TB_CUST.RES_ID IS '주민등록번호';
      COMMENT ON COLUMN TB_CUST.CARD_NO IS '카드번호(암호화)';
      """;

  private static CodeNode n(String id, NodeKind k, String name, String loc, Map<String, String> a) {
    return new CodeNode(id, k, "java", name, loc, a);
  }

  private static CodeEdge sql(String q, EdgeKind k, String cols) {
    return new CodeEdge(q, "table:TB_CUST", k, EdgeOrigin.STATIC, Map.of("sql.columns", cols));
  }

  /** 화면 → 컨트롤러 → DAO → SQL 세 개(조회·저장·마스킹 조회) + 원문 사실. */
  static CodeGraph graph() {
    List<CodeNode> nodes = new ArrayList<>();
    Map<String, String> table = new java.util.HashMap<>(Map.of("table.kind", "table"));
    table.putAll(PiiDdl.attributes(PiiDdl.parse(DDL).get("TB_CUST")));
    nodes.add(n("table:TB_CUST", NodeKind.TABLE, "TB_CUST", "db/schema.sql:1", table));
    nodes.add(n("e:list", NodeKind.ENTRYPOINT, "고객 조회", "web/cust.jsp:1", Map.of()));
    nodes.add(
        n(
            "m:ctl",
            NodeKind.FUNCTION,
            "CustController.list",
            "src/CustController.java:5",
            Map.of()));
    nodes.add(n("m:dao", NodeKind.FUNCTION, "CustDao.select", "src/CustDao.java:3", Map.of()));
    nodes.add(n("m:save", NodeKind.FUNCTION, "CustDao.insert", "src/CustDao.java:9", Map.of()));
    nodes.add(
        n("m:masked", NodeKind.FUNCTION, "CustDao.selectMasked", "src/CustDao.java:15", Map.of()));
    nodes.add(
        n(
            "q:list",
            NodeKind.QUERY,
            "cust.list",
            "mapper/cust.xml:3",
            Map.of(
                "sql.type",
                "SELECT",
                "text.sql",
                "SELECT C.CUST_NO, C.CUST_NM, DAMO.DEC(C.CARD_NO) AS CARD_NO, C.RES_ID FROM TB_CUST C WHERE C.RES_ID = ?")));
    nodes.add(
        n(
            "q:ins",
            NodeKind.QUERY,
            "cust.insert",
            "mapper/cust.xml:9",
            Map.of(
                "sql.type",
                "INSERT",
                "text.sql",
                "INSERT INTO TB_CUST (CUST_NO, RES_ID, CARD_NO) VALUES (?, ?, DAMO.ENC(?))")));
    nodes.add(
        n(
            "q:mask",
            NodeKind.QUERY,
            "cust.masked",
            "mapper/cust.xml:15",
            Map.of(
                "sql.type",
                "SELECT",
                "text.sql",
                "SELECT FN_MASK_NAME(CUST_NM) CUST_NM FROM TB_CUST")));
    // 원문 사실: 화면이 주민번호를 찍는다, 컨트롤러가 GET 으로 받는다
    nodes.add(
        fact(
            "web/cust.jsp:7",
            PiiScan.Fact.SCREEN,
            "el",
            PiiKind.RRN,
            "c.resId",
            "<td>${c.resId}</td>"));
    nodes.add(
        fact(
            "src/CustController.java:6",
            PiiScan.Fact.URL,
            "get",
            PiiKind.RRN,
            "juminNo",
            "@RequestParam String juminNo"));
    nodes.add(SastScan.marker("java", 4));
    nodes.add(
        n(
            "sast:java:src/CustController.java:8:log.sensitive",
            NodeKind.CONTAINER,
            "로그",
            "src/CustController.java:8",
            Map.of(
                SastScan.RULE, "log.sensitive", SastScan.EVIDENCE, "log.info(\"{}\", juminNo);")));
    return new CodeGraph(nodes, edges());
  }

  static List<CodeEdge> edges() {
    return List.of(
        new CodeEdge("e:list", "m:ctl", EdgeKind.ROUTES_TO),
        new CodeEdge("m:ctl", "m:dao", EdgeKind.CALLS),
        new CodeEdge("m:ctl", "m:save", EdgeKind.CALLS),
        new CodeEdge("m:ctl", "m:masked", EdgeKind.CALLS),
        new CodeEdge("m:dao", "q:list", EdgeKind.EXECUTES),
        new CodeEdge("m:save", "q:ins", EdgeKind.EXECUTES),
        new CodeEdge("m:masked", "q:mask", EdgeKind.EXECUTES),
        sql("q:list", EdgeKind.READS, "CARD_NO,CUST_NM,CUST_NO,RES_ID"),
        sql("q:ins", EdgeKind.WRITES, "CARD_NO,CUST_NO,RES_ID"),
        sql("q:mask", EdgeKind.READS, "CUST_NM"));
  }

  static CodeNode fact(
      String loc, PiiScan.Fact f, String variant, PiiKind k, String name, String ev) {
    return new CodeNode(
        PiiScan.PREFIX + "java:" + loc + ":" + f.id(),
        NodeKind.CONTAINER,
        "java",
        f.id(),
        loc,
        Map.of(
            PiiScan.FACT,
            f.id(),
            PiiScan.VARIANT,
            variant,
            PiiScan.KIND,
            k.id(),
            PiiScan.NAME,
            name,
            PiiScan.CERTAINTY,
            "statement",
            PiiScan.EVIDENCE,
            ev));
  }

  @Test
  void dictionaryUsesWordBoundariesCommentsAndValueSuffixes() {
    PiiDict d = PiiDict.DEFAULT;
    assertThat(d.kind("JUMIN_NO")).isEqualTo(PiiKind.RRN);
    assertThat(d.kind("custJuminNo")).isEqualTo(PiiKind.RRN);
    assertThat(d.kind("vo.getAcctNo()")).isEqualTo(PiiKind.ACCOUNT);
    assertThat(d.kind("className")).isNull(); // ssn 이 낱말 안에 있을 뿐
    assertThat(d.kind("EMAIL_YN")).isNull(); // 수신 여부
    assertThat(d.kind("TEL_CD")).isNull();
    assertThat(d.kind("hpNo")).isEqualTo(PiiKind.PHONE);
    assertThat(d.kind("telephone")).isEqualTo(PiiKind.PHONE);
    assertThat(d.kind("IP_ADDR")).isNull();
    assertThat(d.kind("InetAddress")).isNull(); // D-134 네트워크 주소
    assertThat(d.kind("OTel")).isNull(); // D-134 OpenTelemetry
    assertThat(d.kind("HOME_ADDR")).isEqualTo(PiiKind.ADDRESS);
    assertThat(d.kind("USERNAME")).isNull(); // 로그인 아이디
    assertThat(d.kind("USER_NM")).isEqualTo(PiiKind.NAME);
    assertThat(d.kind("userName")).isEqualTo(PiiKind.NAME);
    assertThat(d.kindOfComment("고객 주민등록번호")).isEqualTo(PiiKind.RRN);
    assertThat(d.kindOfComment("이메일 수신 여부")).isNull();
    assertThat(PiiDict.encryptedName("JUMIN_NO_ENC")).isTrue();
  }

  @Test
  void columnsFlowToEntriesWithMaskingAndStorageEvidence() {
    Privacy p = Privacy.of(graph(), PrivacyConfig.defaults());
    assertThat(p.columns())
        .extracting(
            c ->
                c.key()
                    + "/"
                    + c.kind().id()
                    + "/"
                    + c.basis()
                    + "/"
                    + c.stored()
                    + "/"
                    + c.masked())
        .containsExactly(
            "TB_CUST.CARD_NO/card/주석 \"카드번호(암호화)\"/SQL 함수/없음",
            "TB_CUST.CUST_NM/name/이름/-/일부",
            "TB_CUST.RES_ID/rrn/주석 \"주민등록번호\"/없음/없음");
    assertThat(p.exposures())
        .singleElement()
        .satisfies(
            e -> {
              assertThat(e.entry()).isEqualTo("고객 조회");
              assertThat(e.unmasked()).isTrue();
            });
    assertThat(p.findings())
        .extracting(
            f ->
                f.rule().id()
                    + "/"
                    + f.variant()
                    + "/"
                    + f.kind().id()
                    + "/"
                    + f.level()
                    + "/"
                    + f.certainty().label())
        .containsExactly(
            "screen/el/rrn/높음/확정(문장)",
            "url/get/rrn/높음/확정(문장)",
            "store.plain/insert/rrn/높음/추정",
            "select.unmasked/rrn/rrn/높음/추정",
            "ddl.plain//rrn/높음/추정",
            "store.plain/where/rrn/중간/추정");
    PrivacyFinding sel = p.findings().get(3);
    assertThat(sel.evidence()).isEqualTo("SELECT CARD_NO(카드번호), CUST_NM(성명), RES_ID(주민등록번호)");
    assertThat(sel.note()).contains("복호화");
    assertThat(sel.entries()).containsExactly("고객 조회");
    assertThat(p.findings().get(1).owner()).isEqualTo("CustController.list");
    assertThat(p.logs()).containsExactly("src/CustController.java:8");
    assertThat(p.scanned()).containsEntry("java", 4);
  }

  @Test
  void maskingOnTheCallPathAndCryptoHandlersCloseFindings() {
    CodeGraph g = graph();
    List<CodeNode> nodes = new ArrayList<>(g.nodes().values());
    nodes.add(
        new CodeNode(
            PiiScan.PREFIX + "java:src/CustController.java:7:mask",
            NodeKind.CONTAINER,
            "java",
            "mask",
            "src/CustController.java:7",
            Map.of(PiiScan.FACT, "mask", PiiScan.EVIDENCE, "MaskUtil.rrn(c)")));
    nodes.replaceAll(
        x ->
            x.id().equals("q:ins")
                ? n(
                    x.id(),
                    x.kind(),
                    x.name(),
                    x.location(),
                    Map.of(
                        "sql.type", "INSERT",
                        "text.sql", x.attributes().get("text.sql"),
                        "sql.handlers", "juminNo=com.bank.EncTypeHandler"))
                : x);
    Privacy p = Privacy.of(new CodeGraph(nodes, List.copyOf(g.edges())), PrivacyConfig.defaults());
    assertThat(p.findings()).noneMatch(f -> f.rule() == PrivacyRule.SELECT_UNMASKED);
    assertThat(p.findings())
        .noneMatch(f -> f.rule() == PrivacyRule.STORE_PLAIN && f.variant().equals("insert"));
    assertThat(p.columns())
        .filteredOn(c -> c.column().equals("RES_ID"))
        .extracting(PiiColumn::stored, PiiColumn::masked)
        .containsExactly(org.assertj.core.groups.Tuple.tuple("타입 핸들러", "코드"));
  }

  @Test
  void criteriaWidenDictionaryOverrideColumnsAndChangeLevels() {
    MriCriteria k =
        MriCriteria.parse(
            """
            format = sysmri-mri-criteria/1
            privacy.column.TB_CUST.CUST_NM = none
            privacy.column.TB_CUST.CUST_NO = rrn
            privacy.screen.level.rrn = 참고
            privacy.url.off = true
            privacy.cipher.len = 10
            """,
            "t");
    Privacy p = Privacy.of(graph(), k.privacy());
    assertThat(p.columns())
        .extracting(PiiColumn::column)
        .containsExactly("CARD_NO", "CUST_NO", "RES_ID");
    assertThat(p.findings()).noneMatch(f -> f.rule() == PrivacyRule.URL);
    assertThat(p.findings())
        .noneMatch(f -> f.rule() == PrivacyRule.DDL_PLAIN && f.evidence().contains("RES_ID"));
    assertThat(p.findings())
        .filteredOn(f -> f.rule() == PrivacyRule.SCREEN)
        .extracting(PrivacyFinding::level)
        .containsExactly("참고");
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\nprivacy.column.X.Y = nope\n", "t"))
        .hasMessageContaining("nope");
    assertThatThrownBy(
            () ->
                MriCriteria.parse("format = sysmri-mri-criteria/1\nprivacy.nope.level = 높음\n", "t"))
        .hasMessageContaining("privacy.nope.level");
  }

  @Test
  void answerFiltersByKindAndCertainty() {
    Privacy p = Privacy.of(graph(), PrivacyConfig.defaults());
    Map<String, Object> m =
        PrivacyMaps.answer(p, new PrivacyMaps.Filter("", "rrn", "", "statement", ""), 10);
    assertThat(m.get("matched")).isEqualTo(2);
    assertThat(m.get("logsInCodeSecurity")).isEqualTo(1);
    assertThat(PrivacyMaps.sheets(p)).extracting(s -> s.title()).contains("개인정보 지도");
    assertThat(p.byCertainty().get(Certainty.STATEMENT)).isEqualTo(2);
  }

  @Test
  void sqlReadsSelectListWritesAndPlainCompares() {
    PiiSql s =
        PiiSql.of(
            "UPDATE TB_CUST SET HP_NO = ?, CARD_NO = XX1.ENC_VARCHAR2_INS(?, 11, 'NORMAL') WHERE RES_ID = ?");
    assertThat(s.written("CARD_NO")).startsWith("XX1.ENC");
    assertThat(s.written("HP_NO")).isEqualTo("?");
    assertThat(s.written("RES_ID")).isNull();
    assertThat(s.plainCompare("RES_ID")).isEqualTo("RES_ID = ?");
    PiiSql q = PiiSql.of("SELECT A.*, DECODE(X, 1, 'a') FROM T A WHERE DAMO.DEC(A.RES_ID) = ?");
    assertThat(q.star()).isTrue();
    assertThat(q.plainCompare("RES_ID")).isNull();
    assertThat(PiiSql.CRYPTO.matcher("DECODE(X, 1, 'a')").find()).isFalse();
    assertThat(PiiDdl.parse("CREATE TABLE `t` (`ssn` varchar(13) COMMENT '주민번호') ENGINE=InnoDB;"))
        .containsKey("T");
  }
}
