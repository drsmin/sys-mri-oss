package io.github.drsmin.sysmri.lang.php;

import io.github.drsmin.sysmri.lang.php.PhpModel.Cls;
import io.github.drsmin.sysmri.lang.php.PhpModel.Func;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 프로젝트 전체 이름표: 클래스·메서드·함수·상속(D-142). PHP 클래스·함수 이름은 대소문자를 가리지 않아 소문자 열쇠로 찾는다. */
final class PhpIndex {

  /**
   * 찾은 함수.
   *
   * @param file 파일
   * @param func 함수
   */
  record Hit(PhpFile file, Func func) {}

  private final List<PhpFile> files;
  private final Map<String, Cls> classes = new LinkedHashMap<>();
  private final Map<String, PhpFile> fileOf = new HashMap<>();
  private final Map<String, List<Cls>> bySimple = new HashMap<>();
  private final Map<String, Hit> methods = new HashMap<>();
  private final Map<String, Hit> functions = new HashMap<>();
  private final Map<String, List<Hit>> byMethodName = new HashMap<>();

  PhpIndex(List<PhpFile> files) {
    this.files = List.copyOf(files);
    for (PhpFile f : files) {
      for (Cls c : f.classes()) {
        String key = key(c.fqn());
        if (classes.putIfAbsent(key, c) == null) {
          fileOf.put(key, f);
          bySimple.computeIfAbsent(key(c.simple()), k -> new ArrayList<>()).add(c);
        }
      }
      for (Func fn : f.funcs()) {
        Hit h = new Hit(f, fn);
        if (fn.cls() != null) {
          methods.putIfAbsent(key(fn.cls()) + "::" + key(fn.name()), h);
          byMethodName.computeIfAbsent(key(fn.name()), k -> new ArrayList<>()).add(h);
        } else {
          String q = f.ns().isEmpty() ? fn.name() : f.ns() + "\\" + fn.name();
          functions.putIfAbsent(key(q), h);
          functions.putIfAbsent(key(fn.name()), h);
        }
      }
    }
  }

  static String key(String s) {
    return s.toLowerCase(Locale.ROOT);
  }

  List<PhpFile> files() {
    return files;
  }

  Cls cls(String fqn) {
    return fqn == null ? null : classes.get(key(fqn));
  }

  java.util.Collection<Cls> classes() {
    return classes.values();
  }

  PhpFile fileOf(Cls c) {
    return fileOf.get(key(c.fqn()));
  }

  /** 짧은 이름이 하나뿐인 클래스(없거나 여럿이면 null). 접미 이름공간({@code Api\X})도 받는다. */
  Cls bySimple(String name) {
    String n = name.startsWith("\\") ? name.substring(1) : name;
    Cls exact = cls(n);
    if (exact != null) {
      return exact;
    }
    String simple = n.substring(n.lastIndexOf('\\') + 1);
    List<Cls> hits = bySimple.getOrDefault(key(simple), List.of());
    if (n.contains("\\")) {
      List<Cls> suffix = hits.stream().filter(c -> key(c.fqn()).endsWith("\\" + key(n))).toList();
      return suffix.size() == 1 ? suffix.get(0) : null;
    }
    return hits.size() == 1 ? hits.get(0) : null;
  }

  /** 자기 → 트레이트 → 부모 순(돌고 도는 상속은 한 번만). */
  List<Cls> lineage(Cls start) {
    List<Cls> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    Cls c = start;
    while (c != null && seen.add(key(c.fqn()))) {
      out.add(c);
      for (String tr : c.traits()) {
        Cls tc = cls(tr);
        if (tc != null && seen.add(key(tc.fqn()))) {
          out.add(tc);
        }
      }
      c = cls(c.parent());
    }
    return out;
  }

  /** 상속 줄의 모든 이름(프로젝트 밖 부모 FQN 포함). */
  List<String> ancestry(Cls start) {
    List<String> out = new ArrayList<>();
    for (Cls c : lineage(start)) {
      out.add(c.fqn());
      out.addAll(c.ifaces());
      if (c.parent() != null && cls(c.parent()) == null) {
        out.add(c.parent());
      }
    }
    return out;
  }

  /** 클래스(와 조상·트레이트)의 메서드. */
  Hit method(String clsFqn, String name) {
    Cls c = cls(clsFqn);
    if (c == null) {
      return null;
    }
    for (Cls l : lineage(c)) {
      Hit h = methods.get(key(l.fqn()) + "::" + key(name));
      if (h != null) {
        return h;
      }
    }
    return null;
  }

  /** 속성 타입(조상까지). */
  String prop(String clsFqn, String name) {
    Cls c = cls(clsFqn);
    if (c == null) {
      return null;
    }
    for (Cls l : lineage(c)) {
      String t = l.props().get(name);
      if (t != null) {
        return t;
      }
    }
    return null;
  }

  /** 문자열 속성 기본값(조상까지). */
  String strProp(Cls c, String name) {
    for (Cls l : lineage(c)) {
      String v = l.strProps().get(name);
      if (v != null) {
        return v;
      }
    }
    return null;
  }

  /** 인터페이스·추상 클래스를 구현한 클래스가 하나뿐이면 그 클래스. */
  Cls soleImplementor(String fqn) {
    Cls target = cls(fqn);
    if (target == null || !(target.kind().equals("interface") || target.kind().equals("class"))) {
      return null;
    }
    List<Cls> hits = new ArrayList<>();
    for (Cls c : classes.values()) {
      if (c != target
          && !c.kind().equals("interface")
          && ancestry(c).stream().anyMatch(a -> key(a).equals(key(fqn)))) {
        hits.add(c);
      }
    }
    return hits.size() == 1 ? hits.get(0) : null;
  }

  Hit function(String ns, String name) {
    String n = name.startsWith("\\") ? name.substring(1) : name;
    Hit h = ns.isEmpty() ? null : functions.get(key(ns + "\\" + n));
    return h != null ? h : functions.get(key(n));
  }

  /** 프로젝트에 하나뿐인 메서드 이름. */
  Hit uniqueMethod(String name) {
    List<Hit> hits = byMethodName.getOrDefault(key(name), List.of());
    return hits.size() == 1 ? hits.get(0) : null;
  }

  /** 로그인 사용자 모델: {@code Illuminate\Foundation\Auth\User} 를 물려받은 프로젝트 클래스가 하나뿐이면 그 FQN. */
  String authUser() {
    if (authUser == null) {
      List<Cls> hits =
          classes.values().stream()
              .filter(c -> c.kind().equals("class") && extendsAny(c, "Foundation\\Auth\\User"))
              .toList();
      authUser = hits.size() == 1 ? hits.get(0).fqn() : "";
    }
    return authUser.isEmpty() ? null : authUser;
  }

  private String authUser;

  /** 상속 줄 어딘가의 이름이 접미로 맞나({@code \Model}). */
  boolean extendsAny(Cls c, String... suffixes) {
    for (String a : ancestry(c)) {
      String k = key(a);
      for (String s : suffixes) {
        if (k.equals(key(s)) || k.endsWith("\\" + key(s))) {
          return true;
        }
      }
    }
    return false;
  }
}
