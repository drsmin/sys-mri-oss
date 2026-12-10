package io.github.drsmin.sysmri.agent;

import java.nio.file.Path;
import java.util.List;

/**
 * 현대화할 REST API 하나의 분석 묶음(D-095): 화면 없는 Boot + MyBatis 3 백엔드에서 HTTP 핸들러 하나가 곧 거래다 — 채널 → 백엔드
 * 경계(거래코드·MCI) 대신 핸들러의 HTTP 계약(메서드·경로·매개변수·응답 JSON)을 그대로 지킨다.
 *
 * @param entry 진입점 id({@code api:<경로>})
 * @param name 진입점 이름({@code POST /a/b})
 * @param pattern 대표 패턴 id(P07·P08 등, 분류가 없으면 빈 문자열)
 * @param verb 검증에 쓸 HTTP 메서드
 * @param path 경로 틀({@code /inquiry/{inqNo}})
 * @param handlerClass 핸들러 클래스(FQCN)
 * @param handlerMethod 핸들러 메서드 이름
 * @param handlerFile 핸들러 클래스 원문(분석 루트 기준)
 * @param params 핸들러 매개변수(경로 변수·쿼리·JSON 본문)
 * @param bodyKeys 본문이 Map·DTO 일 때 쓰는 키(SQL 바인드 변수·조건 식·{@code get("…")}·DTO 필드)
 * @param queries 실행하는 SQL
 * @param tables 닿는 테이블(대문자 이름)
 * @param module 원본 모듈 폴더(절대 경로)
 * @param sourceFiles 핸들러에서 닿는 원본 .java 파일(분석 루트 기준, 핸들러 먼저)
 */
public record ApiSlice(
    String entry,
    String name,
    String pattern,
    String verb,
    String path,
    String handlerClass,
    String handlerMethod,
    String handlerFile,
    List<Param> params,
    List<String> bodyKeys,
    List<SliceQuery> queries,
    List<String> tables,
    Path module,
    List<String> sourceFiles) {

  public ApiSlice {
    params = List.copyOf(params);
    bodyKeys = List.copyOf(bodyKeys);
    queries = List.copyOf(queries);
    tables = List.copyOf(tables);
    sourceFiles = List.copyOf(sourceFiles);
  }

  /** 핸들러 매개변수 하나. */
  public enum Kind {
    PATH,
    QUERY,
    BODY
  }

  /**
   * @param kind 경로 변수·쿼리(폼) 값·JSON 본문
   * @param name 이름(본문은 매개변수 이름)
   * @param type 선언 타입 원문({@code Map<String, String>}·{@code BranchDto})
   * @param required 꼭 있어야 하나
   */
  public record Param(Kind kind, String name, String type, boolean required) {}

  /** 본문 매개변수(없으면 null). */
  public Param body() {
    return params.stream().filter(p -> p.kind() == Kind.BODY).findFirst().orElse(null);
  }

  /** 테이블을 바꾸는 SQL 이 있나 — 있으면 요청 뒤 테이블 상태도 비교한다. */
  public boolean writes() {
    return queries.stream()
        .anyMatch(q -> SqlTexts.isWrite(q.sql().isBlank() ? q.source() : q.sql()));
  }

  /** 파일·패키지 이름에 쓰는 짧은 이름: 경로의 단어를 이어 붙인다({@code /inquiry/list} → {@code inquirylist}). */
  public String slug() {
    String s = path.replaceAll("\\{[^}]*}", "").replaceAll("[^A-Za-z0-9]", "").toLowerCase();
    String m = handlerMethod.toLowerCase().replaceAll("[^a-z0-9]", "");
    // 경로 변수가 있으면(/inquiry/{inqNo}) 같은 앞부분의 다른 API 와 겹치지 않게 메서드 이름을 붙인다
    return s.isEmpty() ? m : path.contains("{") ? s + m : s;
  }
}
