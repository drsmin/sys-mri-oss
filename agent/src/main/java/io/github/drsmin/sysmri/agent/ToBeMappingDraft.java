package io.github.drsmin.sysmri.agent;

import java.util.Map;

/**
 * 매핑 초안(D-096): AS-IS 기록에서 아는 것(입력 키·출력 필드·오류 코드·외부 연동·테이블)을 모두 적고, TO-BE 쪽 이름은 같은 이름으로(같으면 그대로 두면
 * 된다), 모르는 진입점은 {@code TODO}. 사람이 이 파일만 채우면 JUnit 생성과 리플레이가 같이 따른다.
 */
final class ToBeMappingDraft {

  private ToBeMappingDraft() {}

  static String of(AsIsRecord r) {
    if (r.api()) {
      return api(r);
    }
    StringBuilder sb = new StringBuilder();
    sb.append("# SYS-MRI AS-IS → TO-BE 매핑 — 거래 ")
        .append(r.tx())
        .append(' ')
        .append(r.name())
        .append('\n');
    sb.append("# AS-IS: ")
        .append(r.legacy())
        .append(" (원본을 실제로 돌려 기록한 케이스 ")
        .append(r.cases().size())
        .append("개, record.json)\n");
    sb.append("# 이 파일 하나를 JUnit 생성(sysmri tobe-tests)과 리플레이(sysmri tobe-replay)가 같이 따른다. UTF-8.\n");
    sb.append("# TODO 로 시작하는 값은 아직 안 채운 것으로 본다. 이름이 AS-IS 와 같으면 그 줄은 그대로 두거나 지워도 된다.\n\n");
    sb.append("asis.tx = ").append(r.tx()).append('\n');
    sb.append("# 원본 성공 코드\nasis.success = ").append(r.successCode()).append("\n\n");

    sb.append("## TO-BE 진입점\n");
    sb.append("# Spring Boot 애플리케이션 클래스 — 생성한 JUnit 이 @SpringBootTest 로 띄운다\n");
    sb.append("tobe.app = TODO.TodoApplication\n");
    sb.append(
        "# 방식 1-a: 서비스 빈 메서드를 바로 부른다(FQCN#메서드). 단순 타입 매개변수 이름이 컴파일에 안 남았으면 tobe.call.args 에 순서대로\n");
    sb.append("tobe.call = TODO.TodoService#method\n");
    sb.append("#tobe.call.args = \n");
    sb.append("# 방식 1-b·2: 컨트롤러. MockMvc JUnit 과 실행 중인 서버 리플레이가 쓴다. {이름} 은 경로 변수(TO-BE 입력 이름)\n");
    sb.append(
        "#   GET·DELETE 는 나머지 입력을 쿼리로, POST·PUT 은 JSON 본문으로. 바꾸려면 tobe.http.body = json|form|query\n");
    sb.append("#tobe.http = POST /api/TODO\n\n");

    sb.append("## 입력 이름: AS-IS 키 = TO-BE 이름 (값을 - 로 두면 보내지 않는다)\n");
    for (String k : r.inputKeys()) {
      sb.append("in.").append(k).append(" = ").append(k).append('\n');
    }
    sb.append("\n## 출력 이름: AS-IS 필드 = TO-BE 필드 (원본 응답 data 의 필드)\n");
    for (String k : r.outputFields()) {
      sb.append("out.").append(k).append(" = ").append(k).append('\n');
    }
    sb.append("# HTTP 응답 본문에서 자리(점 경로): 성공 data(비면 본문 전체)·오류 코드(기본 code)·메시지(기본 message)\n");
    sb.append("#out.data = \n#out.error = code\n#out.message = message\n\n");

    sb.append("## 오류 코드: AS-IS 코드 = TO-BE 코드 (쉼표로 여럿). 코드 없는 예외는 SYSTEM_ERROR 와 같게 본다\n");
    for (Map.Entry<String, String> e : r.errorCodes().entrySet()) {
      sb.append("# ").append(e.getValue()).append('\n');
      sb.append("err.").append(e.getKey()).append(" = ").append(e.getKey()).append('\n');
    }
    sb.append("\n## 값·날짜 대응(선택)\n");
    sb.append("# value.<AS-IS 필드>.<AS-IS 값> = <TO-BE 값>   예) value.status.01 = ACTIVE\n");
    sb.append(
        "# date.<AS-IS 필드> = <AS-IS 날짜 형식>          예) date.openDt = yyyyMMdd (TO-BE 가 LocalDate 일 때)\n\n");

    sb.append(
        "## 외부 연동: ext.<AS-IS 포트.메서드> = <TO-BE 인터페이스 FQCN>#<메서드> — 비면 비교하지 않는다(JUnit 만, 리플레이는 못 본다)\n");
    for (String p : r.ports()) {
      sb.append("ext.").append(p).append(" = \n");
    }
    sb.append("\n## 거래 뒤 테이블 차이를 볼 테이블(원본 거래가 쓴 것)\n");
    sb.append("db.tables = ").append(String.join(", ", r.tables())).append("\n\n");
    sb.append("## 가림: 비교에서 뺄 경로(쉼표). data[].x 는 목록 원소마다. 메시지 문구까지 같아야 하면 errMsg 를 지운다\n");
    sb.append("ignore = errMsg\n");
    return sb.toString();
  }

  /** REST API 기록(D-097)의 초안: 경로는 AS-IS 그대로, 응답 봉투 자리는 기록에서 추정한 값. */
  private static String api(AsIsRecord r) {
    ApiShape shape = ApiShape.guess(r);
    StringBuilder sb = new StringBuilder();
    sb.append("# SYS-MRI AS-IS → TO-BE 매핑 — REST API ").append(r.http()).append('\n');
    sb.append("# AS-IS: ")
        .append(r.legacy())
        .append(" (원본을 실제로 돌려 기록한 케이스 ")
        .append(r.cases().size())
        .append("개, record.json)\n");
    sb.append("# 이 파일 하나를 JUnit 생성(sysmri tobe-tests)과 리플레이(sysmri tobe-replay)가 같이 따른다. UTF-8.\n");
    sb.append("# TODO 로 시작하는 값은 아직 안 채운 것으로 본다. 이름이 AS-IS 와 같으면 그 줄은 그대로 두거나 지워도 된다.\n\n");
    sb.append("asis.http = ").append(r.http()).append("\n\n");

    sb.append("## AS-IS 응답 봉투(기록에서 추정 — 틀리면 고친다)\n");
    sb.append("# asis.error 를 비우면 status·body 를 통째로 비교한다(봉투를 그대로 옮긴 TO-BE).\n");
    sb.append(
        "# 채우면 AS-IS 응답을 errCode·errMsg·data 로 줄여 TO-BE 의 out.error·out.message·out.data 와 맞춘다\n");
    sb.append("#   (HTTP 상태·봉투를 바꾼 TO-BE). 5xx 는 양쪽 다 SYSTEM_ERROR.\n");
    sb.append("asis.error = ").append(shape.error()).append('\n');
    sb.append("asis.message = ").append(shape.message()).append('\n');
    sb.append("asis.data = ").append(shape.data()).append('\n');
    sb.append("asis.success = ").append(shape.success()).append("\n\n");

    sb.append("## TO-BE 진입점\n");
    sb.append("# Spring Boot 애플리케이션 클래스 — 생성한 JUnit 이 @SpringBootTest 로 띄운다\n");
    sb.append("tobe.app = TODO.TodoApplication\n");
    sb.append("# 컨트롤러(MockMvc JUnit·서버 리플레이). 비우면 AS-IS 와 같은 경로. {이름} 은 경로 변수(TO-BE 입력 이름)\n");
    sb.append(
        "#   GET·DELETE 는 나머지 입력을 쿼리로, POST·PUT 은 JSON 본문으로. 바꾸려면 tobe.http.body = json|form|query\n");
    sb.append("tobe.http = \n");
    sb.append("# (선택) 서비스 빈 메서드를 바로 부른다 — asis.error 를 채운 비교에서만. FQCN#메서드\n");
    sb.append("#tobe.call = TODO.TodoService#method\n\n");

    sb.append("## 입력 이름: AS-IS 키 = TO-BE 이름 (경로 변수·쿼리·본문 필드를 한 맵으로 폈다. 값을 - 로 두면 보내지 않는다)\n");
    for (String k : r.inputKeys()) {
      sb.append("in.").append(k).append(" = ").append(k).append('\n');
    }
    sb.append("\n## 출력 이름: AS-IS 필드 = TO-BE 필드 (")
        .append(shape.error().isEmpty() ? "본문" : "data")
        .append(" 의 필드, 한 단계)\n");
    for (String k : r.outputFields()) {
      sb.append("out.").append(k).append(" = ").append(k).append('\n');
    }
    if (!shape.error().isEmpty()) {
      sb.append("# TO-BE 응답 본문에서 자리(점 경로): 성공 data(비면 본문 전체)·오류 코드·메시지(기본 message)\n");
      sb.append("#   out.error 를 비우면 2xx = 성공, 그 밖은 본문 code 또는 HTTP_<상태>(예 err.E002 = HTTP_404)\n");
      sb.append("out.data = ").append(shape.data()).append('\n');
      sb.append("out.error = ").append(shape.error()).append('\n');
      sb.append("out.message = ").append(shape.message()).append("\n\n");
      sb.append("## 오류 코드: AS-IS 코드 = TO-BE 코드 (쉼표로 여럿). 성공 코드도 다르면 err.<AS-IS 성공> = <TO-BE 성공>\n");
      for (Map.Entry<String, String> e : r.errorCodes().entrySet()) {
        sb.append("# ").append(e.getValue()).append('\n');
        sb.append("err.").append(e.getKey()).append(" = ").append(e.getKey()).append('\n');
      }
    }
    sb.append("\n## 값·날짜 대응(선택)\n");
    sb.append("# value.<AS-IS 필드>.<AS-IS 값> = <TO-BE 값>   예) value.useYn.Y = true\n");
    sb.append(
        "# date.<AS-IS 필드> = <AS-IS 날짜 형식>          예) date.regDt = yyyyMMdd (TO-BE 가 LocalDate 일 때)\n\n");
    sb.append("## 요청 뒤 테이블 차이를 볼 테이블(원본 API 가 쓴 것)\n");
    sb.append("db.tables = ").append(String.join(", ", r.tables())).append('\n');
    sb.append("# 검증 DB(H2) 모드 — AS-IS 를 돌린 모드\ndb.mode = MySQL\n\n");
    sb.append("## 가림: 비교에서 뺄 경로(쉼표). data[].x 는 목록 원소마다, db.<테이블>.added[].<컬럼> 은 넣은 행마다\n");
    sb.append("ignore = ").append(shape.error().isEmpty() ? "" : "errMsg").append('\n');
    return sb.toString();
  }
}
