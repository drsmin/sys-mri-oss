package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * MCI 수신부 응답 흉내(D-030·031): TCP 는 응답코드·String.valueOf 본문(응답 레이아웃이 있으면 채널이 읽은 필드), HTTP 는 채널이 역직렬화할
 * 수 있나(채널 클래스로더가 있으면 그것으로 실제로).
 */
class MciReplyTest {

  private static final Telegram LAYOUT =
      new Telegram("ACC0102", List.of(new Telegram.Field("custNo", 10, false)));
  private static final Boundary TCP = new Boundary(Boundary.Kind.MCI_TCP, "BNKACC0102", LAYOUT);
  private static final Boundary HTTP = new Boundary(Boundary.Kind.MCI_HTTP, "BNKTRH0301", null);
  private static final Telegram RESPONSE =
      new Telegram("ACC0102R", List.of(new Telegram.Field("acctNo", 14, false)));
  private static final Boundary TCP_RSP =
      new Boundary(Boundary.Kind.MCI_TCP, "BNKACC0102", LAYOUT, RESPONSE, null);
  private static final ClassLoader CL = MciReplyTest.class.getClassLoader();

  record Opened(String acctNo) {}

  /** 원본 쪽 공유 VO 흉내. */
  public static final class SharedVo implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  /** 새 코드가 만든 직렬화 가능한 DTO(채널은 모른다). */
  public static final class NewDto implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  @Test
  void TCP_는_정상이면_00_과_String_valueOf_본문_오류면_99_와_빈_본문이다() {
    MciReply r = MciReply.target(TCP, Map.of(), null);
    assertThat(r.of(true, "11000000000101", CL))
        .containsExactly(Map.entry("rspCode", "00"), Map.entry("body", "11000000000101"));
    // 서비스 경계 값(acctNo)이 같아도 record 를 돌려주면 응답 전문 본문이 달라진다
    assertThat(r.of(true, new Opened("11000000000101"), CL))
        .containsEntry("body", "Opened[acctNo=11000000000101]");
    assertThat(r.of(true, null, CL)).containsEntry("body", "");
    assertThat(r.of(false, "무시", CL))
        .containsExactly(Map.entry("rspCode", "99"), Map.entry("body", ""));
  }

  @Test
  void TCP_반환이_Map_이고_응답_레이아웃이_있으면_수신부가_레이아웃으로_조립한다() {
    Telegram rsp =
        new Telegram(
            "R",
            List.of(
                new Telegram.Field("acctNo", 14, false),
                new Telegram.Field("cnt", 5, true),
                new Telegram.Field("memo", 4, false)));
    MciReply r =
        MciReply.target(
            new Boundary(Boundary.Kind.MCI_TCP, "BNKACC0102", LAYOUT, rsp, null), Map.of(), null);
    Map<String, Object> data = new HashMap<>();
    data.put("acctNo", " 110 ");
    data.put("cnt", 7L);
    data.put("extra", "무시");
    // 문자는 공백·숫자는 0 채움, 없는 키(memo)는 빈 값, 레이아웃에 없는 키는 싣지 않는다
    assertThat(rsp.format(data)).isEqualTo("110           00007    ");
    assertThat(r.of(true, data, CL))
        .containsExactly(
            Map.entry("rspCode", "00"),
            Map.entry("fields", Map.of("acctNo", "110", "cnt", "00007", "memo", "")));
    // Map 이 아니면 String.valueOf 그대로(원본 수신부 규칙)
    assertThat(r.of(true, "110", CL))
        .containsEntry("fields", Map.of("acctNo", "110", "cnt", "", "memo", ""));
  }

  @Test
  void TCP_응답_레이아웃이_있으면_채널이_읽은_필드와_넘친_길이를_비교한다() {
    MciReply r = MciReply.target(TCP_RSP, Map.of(), null);
    Map<String, Object> ok = r.of(true, "11000000000101", CL);
    assertThat(ok)
        .containsExactly(
            Map.entry("rspCode", "00"), Map.entry("fields", Map.of("acctNo", "11000000000101")));
    // 채널은 앞뒤 공백을 떼므로 뒤 공백 차이는 같은 응답이다 — 본문 문자열 비교였다면 달랐다
    assertThat(r.of(true, "11000000000101  ", CL)).isEqualTo(ok);
    assertThat(r.of(true, "1100000000010", CL).get("fields"))
        .isEqualTo(Map.of("acctNo", "1100000000010"));
    // 레이아웃보다 길면 채널이 앞 14바이트만 읽는다 — 하이픈 넣은 계좌번호
    Map<String, Object> dashed = r.of(true, "110-00000000101", CL);
    assertThat(dashed.get("fields")).isEqualTo(Map.of("acctNo", "110-0000000010"));
    assertThat(dashed.get("overflow").toString()).contains("15바이트", "ACC0102R", "14바이트");
    assertThat(r.of(false, "무시", CL)).containsExactly(Map.entry("rspCode", "99"));
  }

  @Test
  void 응답_레이아웃은_EUC_KR_바이트로_자른다() {
    Telegram t =
        new Telegram(
            "R", List.of(new Telegram.Field("nm", 4, false), new Telegram.Field("cd", 2, false)));
    assertThat(t.read("홍길01")).containsExactly(Map.entry("nm", "홍길"), Map.entry("cd", "01"));
    assertThat(t.read("홍")).containsExactly(Map.entry("nm", "홍"), Map.entry("cd", ""));
    assertThat(t.overflow("홍길01")).isNull();
    assertThat(t.overflow("홍길01    ")).isNull();
    assertThat(t.overflow("홍길동01")).contains("8바이트");
  }

  @Test
  void HTTP_채널_클래스로더가_있으면_그_로더로_실제로_역직렬화한다() {
    // 채널 로더에 테스트 클래스가 있으면 새 DTO 라도 읽는다(근사는 원본 응답에 없던 클래스라 막는다)
    assertThat(MciReply.target(HTTP, Map.of(), CL).of(true, List.of(new NewDto()), CL))
        .doesNotContainKey("channel");
    // 채널 로더 = JDK 만: 원본 응답의 공유 VO 는 운영 채널에 공유 jar 로 있다고 보고 이름·직렬 버전을 배운다
    ClassLoader jdkOnly = ClassLoader.getPlatformClassLoader();
    Map<String, Long> known = new TreeMap<>();
    MciReply legacy = MciReply.legacy(HTTP, known, jdkOnly);
    assertThat(legacy.of(true, List.of(new SharedVo()), CL)).doesNotContainKey("channel");
    assertThat(known).containsExactly(Map.entry(SharedVo.class.getName(), 1L));
    MciReply target = MciReply.target(HTTP, known, jdkOnly);
    assertThat(target.of(true, List.of(new SharedVo()), CL)).doesNotContainKey("channel");
    assertThat(target.of(true, new NewDto(), CL).get("channel"))
        .asString()
        .contains("채널 클래스패스에 없는 클래스", NewDto.class.getName());
    // 같은 이름이라도 직렬 버전이 원본과 다르면 채널이 InvalidClassException 으로 못 읽는다
    MciReply drifted = MciReply.target(HTTP, Map.of(SharedVo.class.getName(), 2L), jdkOnly);
    assertThat(drifted.of(true, new SharedVo(), CL).get("channel"))
        .asString()
        .contains("직렬 버전이 원본과 다른 클래스", "원본 2", "새 코드 1");
  }

  @Test
  void HTTP_는_직렬화가_안_되거나_채널에_없는_클래스면_읽지_못한다() {
    Map<String, Long> known = new TreeMap<>();
    MciReply legacy = MciReply.legacy(HTTP, known, null);
    List<Object> rows = new ArrayList<>(List.of(new SharedVo()));
    assertThat(legacy.of(true, rows, CL)).containsExactly(Map.entry("rspCode", "00"));
    assertThat(known).containsOnlyKeys(SharedVo.class.getName());

    MciReply target = MciReply.target(HTTP, known, null);
    assertThat(target.of(true, List.of(new SharedVo()), CL)).doesNotContainKey("channel");
    assertThat(target.of(true, List.of(new HashMap<>(Map.of("trnSeq", 1L))), CL))
        .doesNotContainKey("channel");
    assertThat(target.of(true, List.of(new Opened("1")), CL).get("channel").toString())
        .contains("읽지 못함", "NotSerializableException");
    assertThat(target.of(true, List.of(new NewDto()), CL).get("channel").toString())
        .contains("채널에 없는 클래스", NewDto.class.getName());
    assertThat(target.of(false, null, CL)).containsExactly(Map.entry("http", "500"));
  }

  @Test
  void 거래코드_경계는_응답을_싣지_않는다() {
    assertThat(MciReply.target(new Boundary(Boundary.Kind.TX, "AC0101", null), Map.of(), null))
        .isNull();
  }
}
