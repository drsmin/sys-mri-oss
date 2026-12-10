package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 사람이 쓰는 업무 케이스 파일(D-028, tsv). 자동 케이스는 입력 모양(공백·빈 값·없는 값)을 훑을 뿐 잔액 경계·수수료 구간·중간 실패 롤백 같은 업무 상황은 못
 * 만든다 — 그건 업무를 아는 사람이 적는다. 기대 결과는 적지 않는다: 원본을 돌려 얻는다.
 *
 * <pre>
 * # 주석
 * label        fromAcctNo      amount   memo
 * 잔액 경계     11000000000001  319500
 * 메모 101자    (빈 칸)          (빈 칸)  @repeat(101,가)
 * </pre>
 *
 * 첫 줄(주석 뺀)은 머리글 {@code label} + 입력 키. 칸이 비면 기준 케이스 값, {@code @none} 은 보내지 않음, {@code @empty} 는 빈
 * 문자열, {@code @repeat(N,글자)} 는 글자를 N 번. label 이 {@code @base} 인 줄은 케이스가 아니라 기준 케이스 값을 정한다 — 자동
 * 변형(공백·빈 값…)도 그 값에서 출발한다(D-029).
 */
public final class CaseFile {

  private static final Pattern REPEAT = Pattern.compile("@repeat\\((\\d+),(.*)\\)");

  /**
   * @param label 사람이 읽는 설명
   * @param input 기준 케이스에서 바꿀 키(값 null = 보내지 않음)
   */
  public record Row(String label, Map<String, String> input) {

    /** 기준 값 줄의 label. */
    public static final String BASE = "@base";

    public Row {
      input = Collections.unmodifiableMap(new LinkedHashMap<>(input));
    }

    /** 기준 케이스 값을 정하는 줄인가. */
    public boolean base() {
      return BASE.equals(label);
    }
  }

  private CaseFile() {}

  public static List<Row> read(Path file) throws IOException {
    List<String> header = null;
    List<Row> out = new ArrayList<>();
    int no = 0;
    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      no++;
      if (line.isBlank() || line.stripLeading().startsWith("#")) {
        continue;
      }
      List<String> cells = List.of(line.split("\t", -1));
      if (header == null) {
        if (!cells.get(0).strip().equals("label")) {
          throw new IllegalArgumentException(file + ":" + no + ": 머리글 첫 칸은 label 이다");
        }
        header = cells.stream().map(String::strip).toList();
        continue;
      }
      Map<String, String> in = new LinkedHashMap<>();
      for (int i = 1; i < Math.min(cells.size(), header.size()); i++) {
        String v = cells.get(i);
        if (v.isEmpty()) {
          continue;
        }
        in.put(header.get(i), value(v));
      }
      out.add(new Row(cells.get(0).strip(), in));
    }
    return out;
  }

  static String value(String v) {
    switch (v.strip()) {
      case "@none":
        return null;
      case "@empty":
        return "";
      default:
        Matcher m = REPEAT.matcher(v.strip());
        return m.matches() ? m.group(2).repeat(Integer.parseInt(m.group(1))) : v;
    }
  }
}
