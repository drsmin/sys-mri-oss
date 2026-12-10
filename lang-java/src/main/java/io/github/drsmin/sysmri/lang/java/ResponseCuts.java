package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.JavaModel.CallSite;
import io.github.drsmin.sysmri.lang.java.JavaModel.IntSum;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.ValueRef;
import io.github.drsmin.sysmri.lang.java.TypeIndex.Target;
import io.github.drsmin.sysmri.lang.java.WebModel.LayoutField;
import io.github.drsmin.sysmri.lang.java.WebModel.TelegramLayout;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 채널이 MCI 응답 전문을 자르는 위치(D-033). 인터페이스 ID 를 보내는 메서드와 그 메서드가 부르는 <b>같은 타입</b> 메서드에서 문자열을 정수
 * 식(리터럴·{@code final} 정수 상수의 덧셈) 위치로 자르는 {@code substring} 을 모아 응답 레이아웃 필드 경계와 맞춘다.
 *
 * <p>전문 앞 공통 헤더 길이는 모르므로, 자르는 위치를 레이아웃 필드에 가장 많이 맞추는 시작 위치(딱 맞음 2점·시작만 필드 경계 1점, 같으면 앞 위치)를 본문 시작으로
 * 본다. 그 앞을 자르는 것은 헤더 읽기라 뺀다. 끝 없이 자르면 그 필드는 레이아웃을 넘는 바이트까지 읽는다.
 */
final class ResponseCuts {

  /**
   * 메서드 하나가 본문을 자르는 모양.
   *
   * @param method 자르는 메서드
   * @param line 첫 본문 자르기 줄
   * @param attrs {@code telegram.code.reads}(본문 기준 {@code 시작-끝}, 끝 없음은 빈 칸)·{@code code.offset}(본문
   *     시작)· {@code read.fields}·{@code match}·{@code mismatch}·{@code read.open}(끝까지 읽는 필드)
   */
  record Reads(MethodDecl method, int line, Map<String, String> attrs) {}

  /** 자르기 하나: 시작·끝(없으면 -1)·줄. */
  private record Cut(int begin, int end, int line) {
    boolean open() {
      return end < 0;
    }
  }

  private final JavaLinker java;
  private final TypeIndex index;

  ResponseCuts(JavaLinker java) {
    this.java = java;
    this.index = java.index();
  }

  /** 보내는 메서드에서 닿는 같은 타입 메서드의 본문 자르기. 레이아웃 필드에 하나도 안 맞으면 빈 목록. */
  List<Reads> of(MethodDecl sender, TypeDecl type, ParsedFile file, TelegramLayout layout) {
    Map<MethodDecl, List<Cut>> byMethod = collect(sender, type, file);
    List<Cut> all = new ArrayList<>();
    byMethod.values().forEach(all::addAll);
    int base = base(all, layout);
    List<Reads> out = new ArrayList<>();
    if (base < 0) {
      return out;
    }
    for (Map.Entry<MethodDecl, List<Cut>> e : byMethod.entrySet()) {
      Reads r = describe(e.getKey(), e.getValue(), base, layout);
      if (r != null) {
        out.add(r);
      }
    }
    return out;
  }

  private Map<MethodDecl, List<Cut>> collect(MethodDecl sender, TypeDecl type, ParsedFile file) {
    Map<MethodDecl, List<Cut>> out = new LinkedHashMap<>();
    List<MethodDecl> queue = new ArrayList<>(List.of(sender));
    Set<MethodDecl> seen = new HashSet<>();
    while (!queue.isEmpty()) {
      MethodDecl m = queue.remove(0);
      if (!seen.add(m)) {
        continue;
      }
      for (CallSite c : m.calls()) {
        Cut cut = cut(c, type, file);
        if (cut != null) {
          out.computeIfAbsent(m, k -> new ArrayList<>()).add(cut);
          continue;
        }
        for (Target t : java.targets(c, type)) {
          if (t.owner().fqcn().equals(type.fqcn())) {
            queue.add(t.method());
          }
        }
      }
    }
    return out;
  }

  private static Reads describe(MethodDecl m, List<Cut> cuts, int base, TelegramLayout layout) {
    List<String> reads = new ArrayList<>();
    List<String> fields = new ArrayList<>();
    List<String> mismatch = new ArrayList<>();
    String open = null;
    int first = -1;
    for (Cut c : cuts) {
      if (c.begin() < base) {
        continue; // 헤더 읽기
      }
      int b = c.begin() - base;
      Integer end = c.open() ? null : c.end() - base;
      first = first < 0 ? c.line() : first;
      reads.add(b + "-" + (end == null ? "" : end));
      LayoutField f = aligned(layout, b, end);
      if (f == null) {
        mismatch.add("본문 " + b + "~" + (end == null ? "끝" : end) + " 가 레이아웃 필드 경계와 다름");
      } else {
        fields.add(f.name());
        open = end == null ? f.name() : open;
      }
    }
    if (reads.isEmpty()) {
      return null;
    }
    Map<String, String> attrs = new TreeMap<>();
    attrs.put("telegram.code.reads", String.join(",", reads));
    attrs.put("telegram.code.offset", Integer.toString(base));
    attrs.put("telegram.read.fields", String.join(",", fields));
    attrs.put("telegram.match", Boolean.toString(mismatch.isEmpty()));
    if (!mismatch.isEmpty()) {
      attrs.put("telegram.mismatch", String.join("; ", mismatch));
    }
    if (open != null) {
      attrs.put("telegram.read.open", open);
    }
    return new Reads(m, first, attrs);
  }

  /** {@code String.substring(정수 식[, 정수 식])} 이면 그 자르기. */
  private Cut cut(CallSite c, TypeDecl type, ParsedFile file) {
    if (!"substring".equals(c.name())
        || !(c.receiver() instanceof TypeRef t)
        || !"String".equals(t.name())
        || c.argCount() < 1
        || c.argCount() > 2) {
      return null;
    }
    Integer begin = value(c.intSums().get(0), type, file);
    Integer end = c.argCount() == 2 ? value(c.intSums().get(1), type, file) : Integer.valueOf(-1);
    return begin == null || end == null ? null : new Cut(begin, end, c.line());
  }

  private static int base(List<Cut> cuts, TelegramLayout layout) {
    Set<Integer> starts = new HashSet<>();
    int start = 0;
    for (LayoutField f : layout.fields()) {
      starts.add(start);
      start += f.length();
    }
    Set<Integer> candidates = new TreeSet<>();
    for (Cut c : cuts) {
      starts.stream().filter(s -> c.begin() >= s).forEach(s -> candidates.add(c.begin() - s));
    }
    int best = -1;
    int bestScore = 0;
    for (int base : candidates) {
      int score = 0;
      for (Cut c : cuts) {
        score += score(c, base, layout, starts);
      }
      if (score > bestScore) {
        best = base;
        bestScore = score;
      }
    }
    return best;
  }

  private static int score(Cut c, int base, TelegramLayout layout, Set<Integer> starts) {
    if (c.begin() < base) {
      return 0;
    }
    if (aligned(layout, c.begin() - base, c.open() ? null : c.end() - base) != null) {
      return 2;
    }
    return starts.contains(c.begin() - base) ? 1 : 0;
  }

  /** 본문 [begin, end) 이 딱 맞는 필드. 끝이 없으면 마지막 필드만 맞는다(끝까지 읽는다). */
  private static LayoutField aligned(TelegramLayout layout, int begin, Integer end) {
    int start = 0;
    List<LayoutField> fields = layout.fields();
    for (int i = 0; i < fields.size(); i++) {
      LayoutField f = fields.get(i);
      if (begin == start && (end == null ? i == fields.size() - 1 : end == start + f.length())) {
        return f;
      }
      start += f.length();
    }
    return null;
  }

  /** 정수 합 식의 값. 상수를 하나라도 못 풀면 null. */
  private Integer value(IntSum sum, TypeDecl type, ParsedFile file) {
    if (sum == null) {
      return null;
    }
    int v = sum.literal();
    for (ValueRef r : sum.refs()) {
      Integer c = constant(r, type, file);
      if (c == null) {
        return null;
      }
      v += c;
    }
    return v;
  }

  /** 상수는 자기·바깥·상위 타입 → 정적 import → 적힌 타입 순(WebLinker 문자열 상수와 같은 순서). */
  private Integer constant(ValueRef v, TypeDecl type, ParsedFile file) {
    if (v.owner() == null) {
      for (TypeDecl t = type; t != null; t = index.type(t.outer())) {
        Integer c = index.intConstant(t.fqcn(), v.name());
        if (c != null) {
          return c;
        }
      }
      String holder = file.staticImports().get(v.name());
      return holder == null ? null : index.intConstant(holder, v.name());
    }
    String owner = index.resolve(v.owner(), type);
    return owner == null ? null : index.intConstant(owner, v.name());
  }
}
