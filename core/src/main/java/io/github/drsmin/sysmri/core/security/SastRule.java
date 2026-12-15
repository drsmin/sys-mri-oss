package io.github.drsmin.sysmri.core.security;

import java.util.Arrays;
import java.util.List;

/**
 * 코드 보안 점검 규칙(D-119). 소견을 낼지·확인 수준은 코드(언어 플러그인의 규칙 표와 {@link SastScan})가 정하고, 중요도·끄기는 결과서 기준
 * 파일({@code sast.<id>.level[.<갈래>]}·{@code .off})이 정한다. CWE 는 금융보안원·행안부 시큐어코딩 점검표와 맞춰 보려고 붙인다.
 */
public enum SastRule {
  SQL_INJECTION(
      "sql.injection",
      "SQL 인젝션",
      "CWE-89",
      "사용자 입력이 바인드 변수가 아니라 SQL 문자열에 그대로 이어 붙는다 — 조건을 바꿔 남의 데이터를 읽거나 바꿀 수 있다.",
      "PreparedStatement·#{} 바인드로 바꾼다. 정렬 컬럼·테이블 이름처럼 바인드가 안 되는 자리는 허용 목록으로 걸러 넣는다."),
  CMD_INJECTION(
      "cmd.injection",
      "OS 명령 실행",
      "CWE-78",
      "바깥에서 온 값이 섞인 문자열로 운영체제 명령을 실행한다 — ; | && 로 다른 명령을 덧붙일 수 있다.",
      "명령 실행을 없애거나 라이브러리 호출로 바꾼다. 꼭 필요하면 셸 없이 인자 배열로 넘기고, 값은 허용 목록으로 검사한다."),
  CODE_INJECTION(
      "code.injection",
      "코드·식 주입",
      "CWE-94",
      "문자열을 코드·식(eval·스크립트 엔진·SpEL·템플릿)으로 실행한다 — 입력이 섞이면 서버에서 임의 코드가 돈다.",
      "eval 류를 없애고 정해진 연산만 하는 코드로 바꾼다. 템플릿은 파일 템플릿에 값만 넘긴다."),
  PATH_TRAVERSAL(
      "path.traversal",
      "경로 조작",
      "CWE-22",
      "요청 값으로 파일 경로를 만든다 — ../ 로 정해진 폴더 밖 파일(설정·키·다른 고객 파일)을 읽거나 덮어쓸 수 있다.",
      "파일 이름은 서버가 정한 id 로 바꾸고, 꼭 받아야 하면 정규화한 경로가 기준 폴더 아래인지 확인한다(../·절대 경로 거절)."),
  XSS(
      "xss",
      "크로스사이트 스크립트(XSS)",
      "CWE-79",
      "요청 값·데이터를 HTML 이스케이프 없이 화면에 쓴다 — 스크립트가 심겨 세션 탈취·화면 위조에 쓰인다.",
      "출력 위치에 맞게 이스케이프한다(<c:out>·fn:escapeXml·th:text·React 기본 출력). HTML 을 꼭 넣어야 하면 DOMPurify 등으로 거른다."),
  OPEN_REDIRECT(
      "redirect.open",
      "열린 리다이렉트",
      "CWE-601",
      "요청 값으로 받은 주소로 그대로 보낸다 — 은행 주소로 시작하는 피싱 링크에 쓰인다.",
      "돌아갈 주소는 서버가 정한 목록·상대 경로만 허용한다."),
  SSRF(
      "ssrf",
      "서버 측 요청 위조(SSRF)",
      "CWE-918",
      "요청 값으로 만든 주소를 서버가 직접 부른다 — 내부망·클라우드 메타데이터 같은 닿으면 안 되는 곳을 부를 수 있다.",
      "부를 수 있는 호스트를 허용 목록으로 정하고, 사설 IP·메타데이터 주소를 막는다."),
  SECRET(
      "secret.hardcoded",
      "비밀값 하드코딩",
      "CWE-798",
      "비밀번호·키·토큰이 소스·설정 파일에 평문으로 있다 — 저장소·배포물을 본 누구나 쓸 수 있고, 바꾸려면 배포를 다시 해야 한다.",
      "환경 변수·비밀 저장소(Vault·KMS)나 암호화된 설정(Jasypt ENC(...))으로 옮기고, 이미 커밋된 값은 폐기·재발급한다."),
  CRYPTO_WEAK(
      "crypto.weak",
      "취약한 암호·해시",
      "CWE-327",
      "깨졌거나 약한 알고리즘(MD5·SHA-1·DES·3DES·RC4·ECB 모드)을 쓴다 — 비밀번호·개인정보 보호에 쓰면 복원·위조될 수 있다.",
      "해시는 SHA-256 이상(비밀번호는 bcrypt·PBKDF2·Argon2 + salt), 암호는 AES-GCM(또는 CBC + HMAC)과 무작위 IV 로 바꾼다."),
  RANDOM_WEAK(
      "random.weak",
      "예측 가능한 난수",
      "CWE-330",
      "보안 값(토큰·OTP·임시 비밀번호·salt)에 예측 가능한 난수(Random·Math.random·random 모듈)를 쓴 것으로 보인다.",
      "SecureRandom·secrets 모듈·crypto.randomBytes 로 바꾼다."),
  DESERIALIZE(
      "deserialize",
      "안전하지 않은 역직렬화",
      "CWE-502",
      "객체 역직렬화(ObjectInputStream·XMLDecoder·pickle·yaml.load 등)를 쓴다 — 믿을 수 없는 바이트가 들어오면 서버에서 코드가 돈다.",
      "JSON 같은 데이터 형식으로 바꾸고, 꼭 써야 하면 허용 클래스 필터(ObjectInputFilter)·safe_load 를 쓴다."),
  TLS_INSECURE(
      "tls.insecure",
      "인증서 검증 끔",
      "CWE-295",
      "HTTPS 인증서·호스트 이름 검증을 끈다 — 중간자가 통신을 엿보거나 바꿀 수 있다.",
      "검증을 켜고, 사설 인증서는 신뢰 저장소(truststore)에 넣어 해결한다."),
  XXE(
      "xxe",
      "XML 외부 개체(XXE)",
      "CWE-611",
      "XML 파서를 외부 개체·DTD 를 막지 않고 만든다 — 바깥 XML 을 읽으면 서버 파일·내부망이 새어 나갈 수 있다.",
      "disallow-doctype-decl 기능을 켜거나 XMLConstants.ACCESS_EXTERNAL_DTD·ACCESS_EXTERNAL_SCHEMA 를 빈 값으로 둔다."),
  LOG_SENSITIVE(
      "log.sensitive",
      "로그에 민감값",
      "CWE-532",
      "비밀번호·주민번호·계좌·카드번호·토큰으로 보이는 변수를 로그·표준 출력에 쓴다 — 로그를 보는 사람·시스템으로 개인정보가 샌다.",
      "로그에서 빼거나 마스킹 함수를 거쳐 쓴다(앞뒤 몇 자리만). 운영 로그 수준에서 디버그 출력이 꺼지는지도 확인한다."),
  CSRF_OFF(
      "csrf.disabled",
      "CSRF 방어 끔",
      "CWE-352",
      "프레임워크의 CSRF 방어를 끈다 — 세션 쿠키로 인증하는 화면이면 다른 사이트가 사용자 몰래 요청을 보낼 수 있다.",
      "쿠키 세션을 쓰는 화면은 CSRF 토큰을 켠다. 토큰(헤더) 인증만 쓰는 API 라 끈 것이면 그 근거를 남긴다."),
  CORS_ANY(
      "cors.any",
      "모든 출처 허용(CORS *)",
      "CWE-942",
      "모든 출처(*)의 브라우저 요청을 허용한다 — 인증 정보와 함께면 다른 사이트가 응답을 읽을 수 있다.",
      "허용 출처를 업무 도메인 목록으로 정한다."),
  DEBUG_ON(
      "debug.on",
      "디버그·오류 상세 노출",
      "CWE-489",
      "디버그 모드·스택 트레이스 노출이 켜져 있다 — 오류 화면으로 내부 구조·경로·설정이 보이고, 디버거로 코드가 실행되기도 한다.",
      "운영 설정에서 끄고(debug=False·include-stacktrace=never), 오류는 공통 오류 화면으로 보낸다."),
  /** 외부 도구(SARIF·SonarQube·SpotBugs, D-144) 소견 중 위 규칙에 맞출 CWE·규칙 이름이 없는 것. */
  EXTERNAL(
      "external",
      "외부 도구 소견",
      "—",
      "외부 정적 분석 도구(SonarQube·Semgrep·SpotBugs·스패로우 등)가 낸 보안 소견 중 sys-mri 규칙에 대응하는 것이 없는 것이다 — 도구의 규칙 설명을 따른다.",
      "도구의 규칙 설명(규칙 id)을 보고 판단한다. 반복되면 그 도구의 규칙 id 를 sys-mri 규칙에 대응시키는 대응표를 기준 파일에 더한다.");

  private final String id;
  private final String title;
  private final String cwe;
  private final String why;
  private final String advice;

  SastRule(String id, String title, String cwe, String why, String advice) {
    this.id = id;
    this.title = title;
    this.cwe = cwe;
    this.why = why;
    this.advice = advice;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  public String cwe() {
    return cwe;
  }

  public String why() {
    return why;
  }

  public String advice() {
    return advice;
  }

  /** id 로. 모르면 예외. */
  public static SastRule of(String id) {
    for (SastRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException(
        "모르는 보안 규칙: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(SastRule::id).toList();
  }
}
