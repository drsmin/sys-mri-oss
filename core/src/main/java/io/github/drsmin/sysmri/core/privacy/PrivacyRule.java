package io.github.drsmin.sysmri.core.privacy;

import java.util.Arrays;
import java.util.List;

/**
 * 개인정보 흐름 점검 규칙(D-120). 소견을 낼지·확인 수준은 코드가, 중요도·끄기는 결과서 기준 파일({@code privacy.<id>.level[.<종류|갈래>]}·
 * {@code .off})이 정한다. 법령 문구는 점검 단서이지 법률 판단이 아니다 — 근거 조항은 기관 내부 기준으로 다시 맞춘다.
 */
public enum PrivacyRule {
  STORE_PLAIN(
      "store.plain",
      "저장 암호화 흔적 없음",
      "고유식별정보·카드·계좌번호를 쓰는(INSERT·UPDATE) SQL 과 그 호출 경로에 암호화 함수·암호화 타입 핸들러가 보이지 않는다. 검색 조건에 평문 값을 그대로 견주는 SQL 도 평문 저장의 흔적이다.",
      "DB 암호화 제품(컬럼 암호화 API·플러그인)·애플리케이션 암호화 모듈로 저장하고, 검색은 암호화한 값 또는 별도 검색용 해시로 한다. DB 투명 암호화(TDE)·플러그인 방식이면 그 적용 목록과 대조해 이 소견을 닫는다.",
      "개인정보보호법 제24조·제24조의2, 개인정보의 안전성 확보조치 기준 제7조(암호화), 전자금융감독규정 제13조(전산자료 보호)"),
  SELECT_UNMASKED(
      "select.unmasked",
      "마스킹 없이 조회",
      "화면·API·거래가 부르는 SQL 이 개인정보 컬럼을 SELECT 하는데, SQL 에도 그 호출 경로의 코드에도 마스킹(표시제한)이 보이지 않는다. 결과가 화면·응답에 실리면 원래 값이 그대로 나간다.",
      "업무에 원래 값이 꼭 필요한지 따져 표시제한(예: 주민번호 뒷 6자리·카드번호 가운데 6자리·이름 가운데 글자)을 서버에서 건다. 원래 값이 필요한 화면은 권한·조회 사유·접속 기록을 남긴다.",
      "개인정보보호법 제29조(안전조치의무), 개인정보의 안전성 확보조치 기준 제5조(접근 권한)·제8조(접속기록), 금융분야 개인정보보호 가이드라인 표시제한"),
  SELECT_STAR(
      "select.star",
      "개인정보 테이블 SELECT *",
      "개인정보 컬럼이 있는 테이블을 SELECT * 로 읽어 화면·API·거래로 내보낸다. 쓰지 않는 개인정보까지 응답·로그·캐시에 실릴 수 있다(최소 처리 원칙).",
      "필요한 컬럼만 고른다. 개인정보 컬럼은 꼭 필요할 때만, 마스킹해서 읽는다.",
      "개인정보보호법 제3조(최소 처리)·제16조(최소 수집)"),
  SCREEN(
      "screen",
      "화면에 마스킹 없이 출력",
      "화면 템플릿(JSP·Thymeleaf·JSX·Vue)이 개인정보 필드를 표시제한 없이 그대로 찍는다. 숨은 입력값(hidden)도 페이지 소스에 남는다.",
      "출력 앞에 서버에서 마스킹한 값을 넘기거나 공통 마스킹 태그·함수(fn:mask 등)를 쓴다. 원래 값이 필요한 화면은 권한·접속 기록을 둔다.",
      "개인정보의 안전성 확보조치 기준 제5조, 금융분야 개인정보보호 가이드라인 표시제한"),
  URL(
      "url",
      "URL·쿼리 문자열로 전달",
      "개인정보를 GET 쿼리 문자열·경로 변수로 주고받는다. 웹 서버 접근 로그·프록시·브라우저 기록·Referer 에 평문으로 남는다.",
      "POST 본문으로 옮기고 전송 구간은 TLS 로 한다. 식별에는 개인정보 대신 내부 일련번호·토큰을 쓴다.",
      "개인정보의 안전성 확보조치 기준 제7조(전송 시 암호화)"),
  EXTERNAL(
      "external",
      "외부 전송·파일 내려받기",
      "개인정보로 보이는 값이 외부 HTTP 호출·파일(엑셀·CSV) 쓰기·메일·브라우저 저장소로 나간다. 제3자 제공·위탁 범위와 암호화·다운로드 사유 기록을 확인해야 한다.",
      "보내는 항목을 최소로 하고 전송 구간 암호화·수신처 허용 목록을 확인한다. 파일 내려받기는 마스킹·암호(비밀번호) 걸기·다운로드 사유와 기록을 남기고, 브라우저 저장소에는 개인정보를 두지 않는다.",
      "개인정보보호법 제17조(제3자 제공)·제26조(위탁), 개인정보의 안전성 확보조치 기준 제7조·제8조"),
  DDL_PLAIN(
      "ddl.plain",
      "컬럼 길이로 본 평문 저장 의심",
      "암호화해야 할 개인정보 컬럼의 길이가 원래 값 길이 정도라 암호문(보통 원래 값보다 길다)이 들어가기 어렵다 — 평문으로 저장할 가능성이 높다.",
      "암호화 저장 여부를 DB 암호화 적용 목록과 대조하고, 평문이면 암호문 길이에 맞게 컬럼을 늘려 암호화 이행 계획에 넣는다. 형태 보존 암호화(FPE)를 쓰면 해당 없다.",
      "개인정보보호법 제24조의2, 개인정보의 안전성 확보조치 기준 제7조");

  private final String id;
  private final String title;
  private final String why;
  private final String advice;
  private final String law;

  PrivacyRule(String id, String title, String why, String advice, String law) {
    this.id = id;
    this.title = title;
    this.why = why;
    this.advice = advice;
    this.law = law;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  public String why() {
    return why;
  }

  public String advice() {
    return advice;
  }

  /** 관련 법령·기준(점검 단서). */
  public String law() {
    return law;
  }

  public static PrivacyRule of(String id) {
    for (PrivacyRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException(
        "모르는 개인정보 규칙: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(PrivacyRule::id).toList();
  }
}
