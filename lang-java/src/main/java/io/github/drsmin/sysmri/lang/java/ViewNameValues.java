package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.JavaFileParser.Flags;
import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ValueRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.ViewCall;
import io.github.drsmin.sysmri.lang.java.JavaModel.ViewName;
import io.github.drsmin.sysmri.lang.java.JavaModel.ViewPart;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 뷰 이름 후보({@link ViewName})를 연결 때 문자열로 푼다(D-058 → D-059). 상수 조각은 {@link TypeIndex#value} 로, 다른 클래스
 * 도우미 호출({@link ViewCall})은 그 메서드의 뷰 후보(return 식)를 그 메서드가 선언된 타입 기준으로 다시 푼다. 조각 하나라도 못 풀면 그 후보를
 * 버리고, {@code redirect:} 는 다른 요청이라 뺀다 — 틀린 화면보다 빈 칸이 낫다.
 */
final class ViewNameValues {

  /** 한 핸들러에서 나오는 후보 상한(도우미가 겹쳐 폭발하지 않게). */
  private static final int MAX_ALTERNATIVES = 16;

  /** 도우미가 다시 도우미를 부르는 깊이 상한. */
  private static final int MAX_DEPTH = 4;

  private final TypeIndex index;

  /** 지금 펼치는 도우미(서로 부르는 고리를 끊는다). */
  private final Set<String> visiting = new HashSet<>();

  ViewNameValues(TypeIndex index) {
    this.index = index;
  }

  /** 핸들러가 고르는 뷰 이름(원문 순서·중복 없음). */
  List<String> of(MethodDecl m, TypeDecl owner) {
    if (m == null || owner == null || m.views().isEmpty()) {
      return List.of();
    }
    Set<String> out = new LinkedHashSet<>();
    for (String s : names(m.views(), owner, 0)) {
      if (!s.isEmpty() && !s.startsWith("redirect:")) {
        out.add(s);
      }
    }
    return List.copyOf(out);
  }

  private List<String> names(List<ViewName> views, TypeDecl owner, int depth) {
    Map<String, String> staticImports = index.fileOf(owner.fqcn()).staticImports();
    List<String> out = new ArrayList<>();
    for (ViewName v : views) {
      List<String> acc = List.of("");
      for (ViewPart p : v.parts()) {
        acc = concat(acc, part(p, owner, staticImports, depth));
        if (acc.isEmpty()) {
          break;
        }
      }
      for (String s : acc) {
        if (out.size() < MAX_ALTERNATIVES && !out.contains(s)) {
          out.add(s);
        }
      }
    }
    return out;
  }

  private List<String> part(
      ViewPart p, TypeDecl owner, Map<String, String> staticImports, int depth) {
    if (p instanceof ValueRef v) {
      String s = index.value(v, owner, staticImports);
      return s == null ? List.of() : List.of(s);
    }
    return call((ViewCall) p, owner, depth);
  }

  /** 도우미 호출 → 그 메서드들(이름·인자 수가 맞고 String 을 돌려주는 구현)의 뷰 후보. 추상 메서드·라이브러리 타입은 모른다. */
  private List<String> call(ViewCall c, TypeDecl owner, int depth) {
    if (depth >= MAX_DEPTH) {
      return List.of();
    }
    String fqcn = c.type() == null ? owner.fqcn() : index.resolve(c.type(), owner);
    if (fqcn == null) {
      return List.of();
    }
    List<String> out = new ArrayList<>();
    for (TypeIndex.Target t : index.methodsNamed(fqcn, c.method())) {
      MethodDecl m = t.method();
      String key = t.owner().fqcn() + "#" + m.name() + "/" + m.paramTypes().size();
      if (m.paramTypes().size() != c.argCount()
          || !"String".equals(m.returnType())
          || m.has(Flags.ABSTRACT)
          || !visiting.add(key)) {
        continue;
      }
      try {
        for (String s : names(m.views(), t.owner(), depth + 1)) {
          if (out.size() < MAX_ALTERNATIVES && !out.contains(s)) {
            out.add(s);
          }
        }
      } finally {
        visiting.remove(key);
      }
    }
    return out;
  }

  private static List<String> concat(List<String> left, List<String> right) {
    List<String> out = new ArrayList<>();
    for (String l : left) {
      for (String r : right) {
        if (out.size() < MAX_ALTERNATIVES) {
          out.add(l + r);
        }
      }
    }
    return out;
  }
}
