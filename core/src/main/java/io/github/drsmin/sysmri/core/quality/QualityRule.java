package io.github.drsmin.sysmri.core.quality;

import java.util.Arrays;
import java.util.List;

/**
 * 코드 품질·테스트 점검 규칙(D-123). 소견을 낼지·확인 수준은 코드가, 중요도·끄기는 결과서 기준 파일({@code
 * quality.<id>.level[.<갈래>]}·{@code .off})이 정한다.
 */
public enum QualityRule {
  CLASS_LARGE(
      "class.large",
      "거대 클래스",
      "한 클래스의 줄 수나 메서드 수가 기준(quality.class.lines·class.methods)을 넘었다. 여러 업무 책임이 한 곳에 몰려 고칠 때마다 영향 범위가 넓고, 여러 사람이 같은 파일을 동시에 고쳐 충돌·회귀가 잦다.",
      "업무 단위(조회·등록·검증·외부 연동)로 클래스를 나누고, 공통 처리는 도우미·전략 객체로 뺀다. 나누기 전에 회귀 테스트(sysmri asis-tests)로 지금 동작을 고정한다."),
  FILE_LARGE(
      "file.large",
      "거대 파일",
      "클래스 없이 함수만 모은 모듈(파이썬·JS)이 기준(quality.file.lines)보다 길다. 읽고 고칠 범위를 가늠하기 어렵고 이름 충돌·순환 import 가 생기기 쉽다.",
      "기능별 모듈로 나누고 공개 함수만 밖으로 낸다."),
  METHOD_LONG(
      "method.long",
      "긴 메서드",
      "메서드 하나가 기준(quality.method.lines)보다 길다. 한 메서드가 여러 단계를 다 해서 읽기·시험·재사용이 어렵고, 한 줄 고침이 다른 단계를 깨기 쉽다.",
      "입력 검증·조회·계산·저장·응답 조립 단계를 이름 있는 메서드로 뽑아낸다(Extract Method)."),
  METHOD_COMPLEX(
      "method.complex",
      "복잡한 메서드",
      "순환 복잡도(분기 if·for·while·case·catch·&&·|| 수 + 1)가 기준(quality.complexity)을 넘었다. 경로 수만큼 시험 케이스가 필요해 빠진 경로에서 장애가 나고, 고칠 때 모든 분기를 머리에 담아야 한다.",
      "조건 묶음을 이름 있는 메서드·다형성·표 조회로 바꾸고, 바꾸기 전에 경로별 특성 테스트를 만든다."),
  METHOD_PARAMS(
      "method.params",
      "매개변수가 많다",
      "매개변수가 기준(quality.params)보다 많아 부를 때 자리를 헷갈리고(같은 타입 자리 바뀜), 한 메서드가 너무 많은 것을 안다.",
      "함께 다니는 값은 요청 객체(VO·record)로 묶는다."),
  DUP_CODE(
      "dup.code",
      "중복 코드",
      "같은 코드 덩어리(주석·공백 뺀 의미 있는 줄 quality.dup.lines 이상)가 여러 곳에 복사돼 있다. 한 곳만 고치면 나머지에 같은 결함이 남고, 업무 규칙이 바뀔 때 고칠 곳을 다 찾아야 한다.",
      "공통 메서드·공통 컴포넌트로 뽑고, 다른 파일 사이 복사는 업무 공통 모듈로 옮긴다. 의도한 복사(채널별 분리 등)면 기준에서 끈다."),
  TEST_NONE(
      "test.none",
      "테스트 없는 거래",
      "거래를 처리하는 메서드(화면·API·배치 진입점이 부르는 것)에 닿는 시험 코드가 없다: 시험 메서드의 호출 그래프·시험이 부르는 URL·AS-IS 회귀 테스트(D-098)·시험 코드가 쓰는 클래스 이름 어디에도 이어지지 않는다. 고친 뒤 깨진 것을 운영에서 처음 알게 된다.",
      "테이블을 쓰는 거래부터 회귀 테스트를 만든다 — 지금 동작을 기록해 JUnit 으로 넣는 sysmri asis-tests(D-098)를 쓰면 손으로 기대값을 적지 않아도 된다."),
  TEST_RATIO(
      "test.ratio",
      "시험 코드가 없거나 적다",
      "모듈에 시험 코드가 없거나, 시험 코드 줄 수가 업무 코드의 기준 비율(quality.test.ratio.min)보다 적다. 리팩터링·라이브러리 올림·현대화 때 안전망이 없다.",
      "변경이 잦은 거래·공통 모듈부터 시험을 더하고, CI 에서 커버리지(JaCoCo·coverage.py·Istanbul)를 함께 낸다."),
  HOTSPOT(
      "hotspot",
      "복잡한데 시험 없는 거래 메서드",
      "거래 흐름 위에 있는 복잡한 메서드(순환 복잡도 quality.complexity 이상)인데 시험 코드가 닿지 않는다. 고칠 확률과 깨질 확률이 함께 높은 곳 — 장애·회귀가 가장 먼저 나는 자리다.",
      "현대화·변경 전에 이 메서드부터 경로별 특성 테스트로 동작을 고정하고 나서 나눈다."),
  COVERAGE_LOW(
      "coverage.low",
      "실행 커버리지가 낮다",
      "커버리지 보고서(--coverage)로 잰 파일의 줄 커버리지가 기준(quality.coverage.min)보다 낮거나, 거래 처리 메서드가 시험에서 한 줄도 실행되지 않았다.",
      "실행되지 않은 분기에 시험을 더한다. 커버리지 수치보다 테이블을 쓰는 거래·복잡한 메서드가 실행되는지를 먼저 본다.");

  private final String id;
  private final String title;
  private final String why;
  private final String advice;

  QualityRule(String id, String title, String why, String advice) {
    this.id = id;
    this.title = title;
    this.why = why;
    this.advice = advice;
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

  public static QualityRule of(String id) {
    for (QualityRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException(
        "모르는 코드 품질 규칙: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(QualityRule::id).toList();
  }
}
