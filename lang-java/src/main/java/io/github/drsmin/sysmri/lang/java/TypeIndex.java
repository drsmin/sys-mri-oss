package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.JavaModel.MethodDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 분석한 소스 전체의 타입 표. 이름 풀이(import·같은 패키지·중첩)와 상속을 따라가는 멤버 찾기를 맡는다. 표에 없는 타입은 라이브러리로 보고 null 을 돌려준다 —
 * 라이브러리 호출은 그래프에 넣지 않는다.
 */
final class TypeIndex {

  private final Map<String, TypeDecl> types = new LinkedHashMap<>();
  private final Map<String, ParsedFile> fileOf = new HashMap<>();
  private final Map<String, List<String>> supertypeCache = new HashMap<>();
  private final List<String> duplicates = new ArrayList<>();

  TypeIndex(List<ParsedFile> files) {
    for (ParsedFile file : files) {
      for (TypeDecl type : file.types()) {
        if (types.putIfAbsent(type.fqcn(), type) == null) {
          fileOf.put(type.fqcn(), file);
        } else {
          duplicates.add(type.fqcn() + " @ " + file.path());
        }
      }
    }
  }

  /** 같은 FQCN 이 두 번 나와 뒤의 것을 버린 목록(먼저 나온 경로가 이긴다). */
  List<String> duplicates() {
    return duplicates;
  }

  boolean owns(ParsedFile file, TypeDecl type) {
    return fileOf.get(type.fqcn()) == file;
  }

  TypeDecl type(String fqcn) {
    return fqcn == null ? null : types.get(fqcn);
  }

  ParsedFile fileOf(String fqcn) {
    return fileOf.get(fqcn);
  }

  /** {@code from} 타입 안에서 쓴 타입 이름을 FQCN 으로. 소스에 없는 타입이면 null. */
  String resolve(String name, TypeDecl from) {
    if (name == null || name.endsWith("[]") || name.endsWith("...")) {
      return null;
    }
    if (types.containsKey(name)) {
      return name;
    }
    int dot = name.indexOf('.');
    if (dot > 0) {
      String head = resolve(name.substring(0, dot), from);
      String nested = head == null ? null : head + name.substring(dot);
      return types.containsKey(nested) ? nested : null;
    }
    for (TypeDecl t = from; t != null; t = type(t.outer())) {
      if (t.fqcn().endsWith("." + name) || t.fqcn().equals(name)) {
        return t.fqcn();
      }
      if (types.containsKey(t.fqcn() + "." + name)) {
        return t.fqcn() + "." + name;
      }
    }
    return resolveByImports(name, fileOf.get(from.fqcn()));
  }

  private String resolveByImports(String name, ParsedFile file) {
    for (String imported : file.imports()) {
      if (imported.endsWith("." + name)) {
        // 명시 import 가 이긴다. 표에 없으면 라이브러리다.
        return types.containsKey(imported) ? imported : null;
      }
    }
    String samePackage = file.packageName().isEmpty() ? name : file.packageName() + "." + name;
    if (types.containsKey(samePackage)) {
      return samePackage;
    }
    for (String pkg : file.wildcardImports()) {
      if (types.containsKey(pkg + "." + name)) {
        return pkg + "." + name;
      }
    }
    return null;
  }

  /** 소스 안에서 풀린 상위 타입(extends 먼저). */
  List<String> supertypes(String fqcn) {
    return supertypeCache.computeIfAbsent(
        fqcn,
        k -> {
          TypeDecl t = types.get(k);
          List<String> out = new ArrayList<>();
          for (String name : t.supertypes()) {
            String resolved = resolve(name, t);
            if (resolved != null && !resolved.equals(k)) {
              out.add(resolved);
            }
          }
          return out;
        });
  }

  /** 이름·인자 수가 맞는 메서드. 자기 타입에 없으면 상위 타입을 따라간다. */
  List<Target> methods(String fqcn, String name, int argCount) {
    return methods(fqcn, name, argCount, new HashSet<>());
  }

  private List<Target> methods(String fqcn, String name, int argCount, Set<String> seen) {
    TypeDecl t = type(fqcn);
    if (t == null || !seen.add(fqcn)) {
      return List.of();
    }
    List<Target> found = new ArrayList<>();
    for (MethodDecl m : t.members().methods()) {
      if (m.name().equals(name) && arityMatches(m, argCount)) {
        found.add(new Target(t, m));
      }
    }
    if (!found.isEmpty()) {
      return found;
    }
    for (String sup : supertypes(fqcn)) {
      List<Target> inherited = methods(sup, name, argCount, seen);
      if (!inherited.isEmpty()) {
        return inherited;
      }
    }
    return List.of();
  }

  /** 이름이 맞는 메서드(인자 수 무관). 자기 타입에 없으면 상위 타입을 따라간다 — 설정 파일이 메서드 이름만 줄 때 쓴다. */
  List<Target> methodsNamed(String fqcn, String name) {
    Set<String> seen = new HashSet<>();
    List<String> queue = new ArrayList<>(List.of(fqcn));
    while (!queue.isEmpty()) {
      TypeDecl t = type(queue.remove(0));
      if (t == null || !seen.add(t.fqcn())) {
        continue;
      }
      List<Target> found = new ArrayList<>();
      for (MethodDecl m : t.members().methods()) {
        if (m.name().equals(name)) {
          found.add(new Target(t, m));
        }
      }
      if (!found.isEmpty()) {
        return found;
      }
      queue.addAll(supertypes(t.fqcn()));
    }
    return List.of();
  }

  /** 지금 푸는 이어 붙인 상수(서로 참조하는 고리를 끊는다). */
  private final Set<String> folding = new HashSet<>();

  /**
   * 문자열 상수 값: 이 타입 → 상위 타입(상수 인터페이스 구현 포함) 순. 리터럴 상수가 아니면 {@code DIR + "list"} 처럼 이어 붙인 조각을 선언한 타입
   * 기준으로 풀어 잇는다(D-059, 다른 클래스 상수 포함). 하나라도 못 풀거나 고리면 null.
   */
  String constant(String fqcn, String name) {
    Set<String> seen = new HashSet<>();
    List<String> queue = new ArrayList<>(List.of(fqcn));
    while (!queue.isEmpty()) {
      TypeDecl t = type(queue.remove(0));
      if (t == null || !seen.add(t.fqcn())) {
        continue;
      }
      String v = t.members().constants().get(name);
      if (v != null) {
        return v;
      }
      List<JavaModel.ValueRef> sum = t.members().constantSums().get(name);
      if (sum != null) {
        return fold(t, name, sum);
      }
      queue.addAll(supertypes(t.fqcn()));
    }
    return null;
  }

  private String fold(TypeDecl t, String name, List<JavaModel.ValueRef> parts) {
    String key = t.fqcn() + "#" + name;
    if (!folding.add(key)) {
      return null;
    }
    try {
      Map<String, String> staticImports = fileOf.get(t.fqcn()).staticImports();
      StringBuilder b = new StringBuilder();
      for (JavaModel.ValueRef p : parts) {
        String s = value(p, t, staticImports);
        if (s == null) {
          return null;
        }
        b.append(s);
      }
      return b.toString();
    } finally {
      folding.remove(key);
    }
  }

  /**
   * 문자열 값 하나: 리터럴은 그대로, 상수는 자기·바깥·상위 타입 → 정적 import → 적힌 타입 순으로 찾는다. 못 찾으면 null.
   *
   * @param staticImports 그 파일의 정적 import(멤버 이름 → 타입)
   */
  String value(JavaModel.ValueRef v, TypeDecl type, Map<String, String> staticImports) {
    if (!v.parts().isEmpty()) {
      StringBuilder b = new StringBuilder();
      for (JavaModel.ValueRef p : v.parts()) {
        String s = value(p, type, staticImports);
        if (s == null) {
          return null;
        }
        b.append(s);
      }
      return b.toString();
    }
    if (v.literal() != null) {
      return v.literal();
    }
    if (v.owner() == null) {
      for (TypeDecl t = type; t != null; t = type(t.outer())) {
        String c = constant(t.fqcn(), v.name());
        if (c != null) {
          return c;
        }
      }
      String holder = staticImports.get(v.name());
      return holder == null ? null : constant(holder, v.name());
    }
    String owner = resolve(v.owner(), type);
    return owner == null ? null : constant(owner, v.name());
  }

  /** 정수 상수 값: 이 타입 → 상위 타입 순. 없으면 null(D-033). */
  Integer intConstant(String fqcn, String name) {
    Set<String> seen = new HashSet<>();
    List<String> queue = new ArrayList<>(List.of(fqcn));
    while (!queue.isEmpty()) {
      TypeDecl t = type(queue.remove(0));
      if (t == null || !seen.add(t.fqcn())) {
        continue;
      }
      Integer v = t.members().intConstants().get(name);
      if (v != null) {
        return v;
      }
      queue.addAll(supertypes(t.fqcn()));
    }
    return null;
  }

  /** 모든 타입(선언 순). */
  Iterable<TypeDecl> types() {
    return types.values();
  }

  private static boolean arityMatches(MethodDecl m, int argCount) {
    int n = m.paramTypes().size();
    boolean varargs = n > 0 && m.paramTypes().get(n - 1).endsWith("...");
    return varargs ? argCount >= n - 1 : argCount == n;
  }

  /** 필드의 선언 타입(FQCN). 자기 타입 → 상위 타입 순. 소스 밖 타입이거나 필드가 없으면 null. */
  String fieldType(String fqcn, String field) {
    return fieldType(fqcn, field, new HashSet<>());
  }

  private String fieldType(String fqcn, String field, Set<String> seen) {
    TypeDecl t = type(fqcn);
    if (t == null || !seen.add(fqcn)) {
      return null;
    }
    String declared = t.members().fields().get(field);
    if (declared != null) {
      return resolve(declared, t);
    }
    for (String sup : supertypes(fqcn)) {
      String inherited = fieldType(sup, field, seen);
      if (inherited != null) {
        return inherited;
      }
    }
    return null;
  }

  /** {@code sub} 가 {@code sup} 이거나 소스 안에서 그 하위 타입인가(extends·implements 를 따라간다). */
  boolean isSubtype(String sub, String sup) {
    Set<String> seen = new HashSet<>();
    List<String> queue = new ArrayList<>(List.of(sub));
    while (!queue.isEmpty()) {
      String t = queue.remove(0);
      if (t.equals(sup)) {
        return true;
      }
      if (type(t) != null && seen.add(t)) {
        queue.addAll(supertypes(t));
      }
    }
    return false;
  }

  /** 필드를 선언한 타입(자기 → 상위 순). 없으면 null. */
  TypeDecl fieldOwner(String fqcn, String field) {
    Set<String> seen = new HashSet<>();
    List<String> queue = new ArrayList<>(List.of(fqcn));
    while (!queue.isEmpty()) {
      TypeDecl t = type(queue.remove(0));
      if (t == null || !seen.add(t.fqcn())) {
        continue;
      }
      if (t.members().fields().containsKey(field)) {
        return t;
      }
      queue.addAll(supertypes(t.fqcn()));
    }
    return null;
  }

  /** 필드가 이 타입(또는 상위)에 선언돼 있나. */
  boolean hasField(String fqcn, String field) {
    Set<String> seen = new HashSet<>();
    List<String> queue = new ArrayList<>(List.of(fqcn));
    while (!queue.isEmpty()) {
      TypeDecl t = type(queue.remove(0));
      if (t == null || !seen.add(t.fqcn())) {
        continue;
      }
      if (t.members().fields().containsKey(field)) {
        return true;
      }
      queue.addAll(supertypes(t.fqcn()));
    }
    return false;
  }

  /** 호출 대상 후보: 선언 타입과 메서드. */
  record Target(TypeDecl owner, MethodDecl method) {}
}
