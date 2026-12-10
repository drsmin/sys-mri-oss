package io.github.drsmin.sysmri.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectInputStream;
import java.io.ObjectOutput;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 원본 응답의 직렬화 모양(D-048): 값 타입·원본 클래스·케이스 합치기·쌍둥이 원문. */
class WireShapeTest {

  @Test
  @SuppressWarnings("unchecked")
  void 케이스마다_본_모양을_합치고_원본_클래스는_직렬_필드째_적는다() {
    WireShape w = new WireShape();
    HashMap<String, Object> first = new HashMap<>();
    first.put("trnSeq", null);
    first.put("rows", new ArrayList<>());
    w.add(first);
    HashMap<String, Object> second = new HashMap<>();
    second.put("trnSeq", 7L);
    second.put("fee", new BigDecimal("500"));
    second.put("rows", new ArrayList<>(List.of(new WireSampleVO("A", 3L))));
    w.add(second);

    Map<String, Object> data = (Map<String, Object>) w.data();
    assertThat(data).containsEntry("kind", "map").containsEntry("type", "java.util.HashMap");
    Map<String, Object> entries = (Map<String, Object>) data.get("entries");
    // 처음엔 null 이던 키도 값을 본 쪽 타입으로
    assertThat(entries.get("trnSeq")).isEqualTo(Map.of("kind", "value", "type", "java.lang.Long"));
    assertThat(entries.get("fee"))
        .isEqualTo(Map.of("kind", "value", "type", "java.math.BigDecimal"));
    Map<String, Object> rows = (Map<String, Object>) entries.get("rows");
    Map<String, Object> item = (Map<String, Object>) rows.get("item");
    assertThat(item)
        .containsEntry("kind", "bean")
        .containsEntry("type", WireSampleVO.class.getName());
    assertThat((Map<String, Object>) item.get("fields")).containsKeys("name", "count", "note");

    Map<String, Object> twin = w.twins().get(WireSampleVO.class.getName());
    assertThat(twin).containsEntry("suid", 42L);
    String src = WireShape.twinSource(WireSampleVO.class.getName(), twin);
    assertThat(src)
        .contains(
            "package io.github.drsmin.sysmri.agent;",
            "public class WireSampleVO implements java.io.Serializable",
            "serialVersionUID = 42L",
            "private long count;",
            "private java.lang.String name;",
            "public WireSampleVO() {}")
        .doesNotContain("transient", "cache");
    assertThat(w.warnings()).isEmpty();
  }

  @Test
  void 중첩_클래스는_쌍둥이로_못_맞춘다고_적는다() {
    WireShape w = new WireShape();
    w.add(List.of(new Inner()));
    assertThat(w.warnings()).anyMatch(s -> s.contains("중첩 클래스"));
    assertThat(w.twins()).isEmpty();
  }

  /** 테스트 원본 클래스(아래 Wire*VO)의 소스 루트 — gradle 테스트는 모듈 폴더에서 돈다. */
  private static final List<Path> TEST_SOURCES = List.of(Path.of("src/test/java"));

  @Test
  @SuppressWarnings("unchecked")
  void 직접_직렬화는_원본_직렬화_메서드를_옮긴_쌍둥이가_원본과_같은_바이트를_낸다(@TempDir Path tmp) throws Exception {
    WireShape w = new WireShape();
    w.add(
        new ArrayList<>(
            List.of(
                new WireCustomVO("11000000000001", new BigDecimal("1500.50")),
                new WireCustomVO("11000000000002", null))));
    w.add(new WireExternalVO("A01", 3));
    Map<String, Object> custom = w.twins().get(WireCustomVO.class.getName());
    assertThat((List<String>) custom.get("custom")).containsExactly("readObject", "writeObject");
    // transient 필드도 쌍둥이 필드다 — 옮긴 writeObject 가 읽는다
    assertThat((List<Map<String, Object>>) custom.get("fields"))
        .extracting(f -> f.get("name"))
        .containsExactly("acctNo", "amount");
    assertThat(w.warnings()).isEmpty();

    TwinSources.Result r = TwinSources.build(w.twins(), w.samples(), TEST_SOURCES, tmp);
    assertThat(r.warnings()).isEmpty();
    String twin = r.sources().get("src/main/java/io/github/drsmin/sysmri/agent/WireCustomVO.java");
    assertThat(twin)
        .contains(
            "import java.io.ObjectOutputStream;",
            "serialVersionUID = 7L;",
            "private transient java.math.BigDecimal amount;",
            "out.writeUTF(amount == null ? \"\" : amount.toPlainString());",
            "private void readObject(ObjectInputStream in)")
        // 업무 메서드·쓰지 않는 import 는 옮기지 않는다
        .doesNotContain("masked", "org.junit", "import java.util.List;");
    assertThat(r.sources().get("src/main/java/io/github/drsmin/sysmri/agent/WireExternalVO.java"))
        .contains(
            "implements java.io.Externalizable", "public void writeExternal(ObjectOutput out)");
  }

  @Test
  void 원본_소스가_없거나_옮긴_메서드가_원본의_다른_것을_쓰면_필드만인_쌍둥이로_두고_바이트가_다르다고_알린다(@TempDir Path tmp)
      throws Exception {
    WireShape w = new WireShape();
    w.add(new WireCustomVO("11000000000001", new BigDecimal("10")));
    TwinSources.Result none =
        TwinSources.build(w.twins(), w.samples(), List.of(), tmp.resolve("a"));
    assertThat(none.warnings())
        .anyMatch(s -> s.contains("원본 소스를 못 찾아"))
        .anyMatch(s -> s.contains("바이트") && s.contains("WireCustomVO"));

    WireShape h = new WireShape();
    h.add(new WireForeignVO("x"));
    TwinSources.Result foreign =
        TwinSources.build(h.twins(), h.samples(), TEST_SOURCES, tmp.resolve("b"));
    assertThat(foreign.warnings())
        .anyMatch(s -> s.contains("컴파일되지 않는다") && s.contains("WireWireCodec"));
    assertThat(foreign.sources().values()).noneMatch(s -> s.contains("writeObject"));
  }

  @Test
  void 직렬화_메서드가_부르는_같은_클래스_도우미와_정적_상수도_옮겨_바이트를_맞춘다(@TempDir Path tmp) throws Exception {
    WireShape h = new WireShape();
    h.add(new WireHelperVO("x"));
    TwinSources.Result r = TwinSources.build(h.twins(), h.samples(), TEST_SOURCES, tmp);
    assertThat(r.warnings()).isEmpty();
    String twin = r.sources().get("src/main/java/io/github/drsmin/sysmri/agent/WireHelperVO.java");
    assertThat(twin)
        .contains(
            "private static final String OPEN = \"[\";",
            "private String pack()",
            "private static String close(String v)",
            "out.writeUTF(pack());")
        // 직렬화와 상관없는 업무 메서드·상수는 옮기지 않는다
        .doesNotContain("shout", "UNUSED");
  }

  @Test
  void 호환_정보_파일과_쌍둥이를_생성_폴더에_쓰고_거래코드를_읽는다(@TempDir Path tmp) throws Exception {
    WireShape w = new WireShape();
    w.add(List.of(new WireSampleVO("A", 1L)));
    TransactionSlice s =
        new TransactionSlice(
            "jsp:/x.jsp",
            "샘플",
            "P01",
            new Boundary(Boundary.Kind.TX, "XX0101", null),
            List.of(),
            "com.bank.x.XServiceImpl",
            "getX",
            "X.java",
            List.of(),
            List.of(),
            tmp,
            tmp.resolve("schema.sql"),
            List.of(),
            List.of());
    List<String> files = LegacyCompat.write(tmp, s, "com.bank.modern.x", w);
    assertThat(files)
        .containsExactly(
            LegacyCompat.DIR + "XX0101.json",
            "src/main/java/io/github/drsmin/sysmri/agent/WireSampleVO.java");
    assertThat(Files.readString(tmp.resolve(files.get(0))))
        .contains("\"tx\":\"XX0101\"", "\"method\":\"getX\"", "\"single\":\"\"");
    assertThat(LegacyCompat.codes(LegacyCompat.files(tmp))).containsExactly("XX0101");
    assertThat(LegacyCompat.gateway("com.bank.modern"))
        .startsWith("package com.bank.modern.compat;")
        .contains("${sysmri.compat.legacy-url:}");
  }

  static final class Inner implements Serializable {
    private static final long serialVersionUID = 1L;
  }
}

/** 원본 VO 흉내(최상위 클래스 — 중첩 클래스는 쌍둥이를 만들지 않는다). */
class WireSampleVO implements Serializable {
  private static final long serialVersionUID = 42L;
  private final String name;
  private final long count;
  private String note;
  private transient String cache;

  WireSampleVO(String name, long count) {
    this.name = name;
    this.count = count;
  }
}

/** 직접 직렬화 원본 VO 흉내: 금액을 문자열로 직접 쓴다(D-052). */
class WireCustomVO implements Serializable {
  private static final long serialVersionUID = 7L;
  private String acctNo;
  private transient BigDecimal amount;

  WireCustomVO(String acctNo, BigDecimal amount) {
    this.acctNo = acctNo;
    this.amount = amount;
  }

  /** 업무 메서드 — 쌍둥이에 옮기지 않는다. */
  String masked() {
    return acctNo.substring(0, 3) + "***";
  }

  private void writeObject(ObjectOutputStream out) throws IOException {
    out.defaultWriteObject();
    out.writeUTF(amount == null ? "" : amount.toPlainString()); // { 괄호가 든 주석 }
  }

  private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
    in.defaultReadObject();
    String s = in.readUTF();
    amount = s.isEmpty() ? null : new BigDecimal(s);
  }
}

/** Externalizable 원본 VO 흉내. */
class WireExternalVO implements Externalizable {
  private static final long serialVersionUID = 3L;
  private String code;
  private int count;

  public WireExternalVO() {}

  WireExternalVO(String code, int count) {
    this.code = code;
    this.count = count;
  }

  @Override
  public void writeExternal(ObjectOutput out) throws IOException {
    out.writeUTF("{" + code + "}");
    out.writeInt(count);
  }

  @Override
  public void readExternal(ObjectInput in) throws IOException {
    String s = in.readUTF();
    code = s.substring(1, s.length() - 1);
    count = in.readInt();
  }
}

/** 직렬화 메서드가 같은 클래스의 도우미(도우미가 또 도우미를 부름)·정적 상수를 쓴다 — 함께 옮기면 쌍둥이만으로 컴파일된다(D-053). */
class WireHelperVO implements Serializable {
  private static final long serialVersionUID = 5L;
  private static final String OPEN = "[";
  private static final String UNUSED = "x;y";
  private transient String value;

  WireHelperVO(String value) {
    this.value = value;
  }

  /** 업무 메서드 — 옮기지 않는다. */
  String shout() {
    return value.toUpperCase() + UNUSED;
  }

  private String pack() {
    return OPEN + close(value);
  }

  private static String close(String v) {
    return v + "]";
  }

  private static String unpack(String s) {
    return s.substring(OPEN.length(), s.length() - 1);
  }

  private void writeObject(ObjectOutputStream out) throws IOException {
    out.writeUTF(pack());
  }

  private void readObject(ObjectInputStream in) throws IOException {
    value = unpack(in.readUTF());
  }
}

/** 직렬화 메서드가 다른 클래스를 쓴다 — 옮겨도 쌍둥이만으로는 컴파일되지 않는다. */
class WireForeignVO implements Serializable {
  private static final long serialVersionUID = 6L;
  private transient String value;

  WireForeignVO(String value) {
    this.value = value;
  }

  private void writeObject(ObjectOutputStream out) throws IOException {
    out.writeUTF(WireWireCodec.pack(value));
  }
}

/** 원본 쪽 공통 유틸 흉내. */
final class WireWireCodec {
  private WireWireCodec() {}

  static String pack(String v) {
    return "<" + v + ">";
  }
}
