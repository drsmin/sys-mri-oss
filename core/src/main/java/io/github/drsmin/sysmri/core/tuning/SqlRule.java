package io.github.drsmin.sysmri.core.tuning;

import java.util.Arrays;
import java.util.List;

/**
 * SQL 튜닝 규칙(D-102). 규칙이 소견을 낼지와 확인 수준은 코드가 정하고, 중요도·끄기는 결과서 기준 파일({@code sql.<id>.level}·{@code
 * .off})이 정한다. {@code index} 가 true 면 "인덱스를 못 탄다" 계열이라, 실행 계획에 전체 스캔이 잡힌 SQL 이면 확정(실측)으로 올린다.
 */
public enum SqlRule {
  SUBST(
      "subst",
      "문자열 치환(${})",
      false,
      "바인드 변수 대신 값을 SQL 문자열에 이어 붙인다 — SQL 주입 위험이고, 값마다 새 SQL 이라 하드 파싱·공유 풀 낭비.",
      "#{} 바인드로 바꾼다. 정렬 컬럼·테이블 이름처럼 바인드가 안 되는 곳은 허용 목록으로 걸러 넣는다."),
  WRITE_NO_WHERE(
      "write.nowhere",
      "WHERE 없는 변경·삭제",
      false,
      "UPDATE·DELETE 에 WHERE 가 없어 테이블 전체를 바꾼다.",
      "의도한 전체 변경인지 확인하고, 아니면 키 조건을 넣는다. 대량이면 나눠서 커밋한다."),
  WHERE_OPTIONAL(
      "where.optional",
      "조건이 모두 선택",
      false,
      "WHERE 조건이 전부 동적 태그(<if> 등) 안이라, 값 없이 부르면 조건 없이 실행된다.",
      "필수 조건(기간·키) 하나는 태그 밖에 두거나, 서비스에서 빈 조건 호출을 막는다."),
  SELECT_NO_WHERE(
      "select.nowhere",
      "조건·건수 제한 없는 조회",
      false,
      "WHERE·건수 제한(LIMIT·ROWNUM·FETCH) 없이 테이블을 읽는다 — 데이터가 늘면 전체 스캔·대량 전송.",
      "코드성 작은 테이블이면 캐시하고, 아니면 조건이나 페이징을 넣는다."),
  PAGING_OPTIONAL(
      "paging.optional",
      "페이징이 선택",
      false,
      "건수 제한(LIMIT·ROWNUM)이 동적 태그 안에만 있어, 페이징 값 없이 부르면 전부 읽는다.",
      "엑셀 내려받기 등 전체 조회는 상한을 두거나 별도 SQL·배치로 나눈다."),
  LIKE_LEADING(
      "like.leading",
      "앞 % LIKE",
      true,
      "LIKE 값이 % 로 시작해 B-tree 인덱스 범위 스캔을 못 한다.",
      "앞 일치(값%)로 바꾸거나 전문 검색 인덱스·검색 전용 컬럼을 쓴다."),
  COLUMN_FUNCTION(
      "column.function",
      "조건 컬럼 가공",
      true,
      "조건절에서 컬럼에 함수·연산을 씌워 그 컬럼의 인덱스를 못 쓴다(함수 기반 인덱스가 없다면).",
      "가공을 값(바인드) 쪽으로 옮기거나(예: DATE_FORMAT(col) = ? → col BETWEEN ? AND ?) 함수 기반 인덱스를 검토한다."),
  IMPLICIT_CONVERSION(
      "implicit.conversion",
      "묵시적 형변환 의심",
      true,
      "코드·여부·일자 성격의 컬럼(_CD·_YN·_DT 등)을 숫자 리터럴과 견준다 — 문자 컬럼이면 형변환으로 인덱스를 못 쓴다.",
      "리터럴을 컬럼 타입과 같게('01') 쓰고, 테이블 정의서로 컬럼 타입을 확인한다."),
  OR_CONDITION(
      "or",
      "OR 조건",
      true,
      "조건절의 OR 는 인덱스를 하나로 못 묶어 전체 스캔이 되기 쉽다. (? IS NULL OR col = ?) 꼴의 선택 조건도 같다.",
      "같은 컬럼이면 IN 으로, 다른 컬럼이면 UNION ALL 로 나누거나 동적 태그로 조건을 고른다."),
  NOT_IN_SUBQUERY(
      "not.in.subquery",
      "NOT IN (서브쿼리)",
      true,
      "NOT IN 서브쿼리는 NULL 이 하나라도 있으면 결과가 0건이 되고, 안티 조인이 안 되면 행마다 서브쿼리를 돈다.",
      "NOT EXISTS 로 바꾼다."),
  NEGATION(
      "negation",
      "부정 조건",
      true,
      "<>·!=·NOT IN·NOT LIKE 는 인덱스 범위 스캔을 못 한다.",
      "가능한 값을 긍정 조건(IN·범위)으로 바꾸거나, 이 조건 말고 선택도 높은 조건이 있는지 본다."),
  SCALAR_SUBQUERY(
      "scalar.subquery",
      "SELECT 절 서브쿼리",
      false,
      "SELECT 목록의 서브쿼리는 결과 행마다 실행된다.",
      "조인(필요하면 집계 인라인 뷰)으로 바꾼다. 건수가 적고 캐시가 잘 되면 두어도 된다."),
  SELECT_FUNCTION(
      "select.function",
      "SELECT 절 사용자 함수",
      false,
      "SELECT 목록의 사용자 함수(FN_ 등)는 결과 행마다 불리고, 함수 안 SQL 은 실행 계획에 안 보인다.",
      "코드명 조회 같은 함수는 조인·스칼라 캐시로 바꾸고, 대량 조회에서는 빼는 것을 검토한다."),
  CARTESIAN(
      "cartesian",
      "조인 조건 누락 의심",
      false,
      "FROM 에 쉼표로 늘어놓은 테이블 중 다른 테이블과 잇는 조건이 없는 것이 있다 — 카티전 곱.",
      "빠진 조인 조건을 넣고, ANSI JOIN ... ON 으로 바꿔 조건 누락을 드러나게 한다."),
  SELECT_STAR(
      "select.star",
      "SELECT *",
      false,
      "필요 없는 컬럼까지 읽어 전송량이 늘고, 인덱스만으로 끝낼 조회를 테이블까지 가게 한다. 컬럼이 늘면 결과 매핑이 깨진다.",
      "쓰는 컬럼만 나열한다."),
  UNION(
      "union",
      "UNION(중복 제거)",
      false,
      "UNION 은 합친 결과를 정렬해 중복을 지운다.",
      "두 결과가 겹칠 일이 없으면 UNION ALL 로 바꾼다."),
  DISTINCT(
      "distinct",
      "조인 + DISTINCT",
      false,
      "조인 결과에 DISTINCT 를 씌웠다 — 조인이 행을 불린 것을 정렬로 덮고 있을 수 있다.",
      "조인 조건·카디널리티를 확인해 EXISTS 나 집계로 바꾼다."),
  LOOP_SELECT(
      "loop.select",
      "반복문 안 조회(N+1)",
      false,
      "반복문(for·while·forEach) 안에서 조회 SQL 을 부른다 — 목록 건수만큼 DB 왕복.",
      "목록을 한 번에 읽는 SQL(IN·조인)로 바꾸거나 결과를 미리 읽어 맵으로 찾는다."),
  LOOP_WRITE(
      "loop.write",
      "반복문 안 변경(배치 미사용)",
      false,
      "반복문 안에서 INSERT·UPDATE·DELETE 를 한 건씩 부른다.",
      "JDBC 배치(MyBatis ExecutorType.BATCH)나 다중 행 INSERT·MERGE 로 묶는다."),
  INDEX_MISSING(
      "index.missing",
      "조건 컬럼 인덱스 없음",
      true,
      "DDL 을 보니 조건절(WHERE·ON)의 컬럼 중 어느 것으로도 시작하는 인덱스가 없다 — 이 테이블은 전체 스캔이 된다. 복합 인덱스의 2번째 이후 컬럼만 조건에 있어도 같다.",
      "선택도 높은 조건 컬럼(키·기간)으로 시작하는 인덱스를 검토하거나, 이미 있는 인덱스의 선두 컬럼 조건을 넣는다. 작은 코드 테이블이면 두어도 된다."),
  MEASURED_SLOW(
      "measured.slow",
      "실측 느린 SQL",
      false,
      "운영에서 잰 평균 시간이 기준을 넘는다.",
      "실행 계획을 떠서 접근 경로를 확인하고, 같은 SQL 의 다른 소견부터 고친다."),
  MEASURED_FULLSCAN(
      "measured.fullscan",
      "실측 전체 스캔",
      true,
      "실행 계획에 전체 스캔이 있거나, 읽은 행이 돌려준 행보다 훨씬 많다.",
      "조건 컬럼 인덱스를 검토하고, 이 SQL 의 '인덱스를 못 탄다' 소견을 먼저 고친다.");

  private final String id;
  private final String title;
  private final boolean index;
  private final String why;
  private final String advice;

  SqlRule(String id, String title, boolean index, String why, String advice) {
    this.id = id;
    this.title = title;
    this.index = index;
    this.why = why;
    this.advice = advice;
  }

  /** 기준 파일·JSON 의 이름. */
  public String id() {
    return id;
  }

  /** 사람이 읽는 이름. */
  public String title() {
    return title;
  }

  /** 인덱스를 못 타는 계열인가(실행 계획 전체 스캔이면 확정으로 올린다). */
  public boolean index() {
    return index;
  }

  /** 왜 문제인가. */
  public String why() {
    return why;
  }

  /** 권고. */
  public String advice() {
    return advice;
  }

  /** 규칙 이름 목록(문서 순서). */
  public static List<String> ids() {
    return Arrays.stream(values()).map(SqlRule::id).toList();
  }

  /** 이름으로. 모르면 예외. */
  public static SqlRule of(String id) {
    for (SqlRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException("모르는 SQL 튜닝 규칙: " + id + ". 있는 것: " + ids());
  }
}
