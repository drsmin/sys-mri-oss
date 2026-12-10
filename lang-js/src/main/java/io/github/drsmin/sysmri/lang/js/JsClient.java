package io.github.drsmin.sysmri.lang.js;

import io.github.drsmin.sysmri.lang.js.JsModel.Func;
import io.github.drsmin.sysmri.lang.js.JsModel.Import;
import java.util.List;
import java.util.Set;

/**
 * 파일이 브라우저 번들로 가는가(D-112). 언어 중립 속성 {@code ui.client} 의 근거 — core 프런트 소견(번들 비밀값·큰 클라이언트 컴포넌트)이 이것만
 * 본다.
 *
 * <ul>
 *   <li>{@code 'use server'}·서버 라우트 등록·서버 라이브러리 import → 아니다
 *   <li>{@code 'use client'} → 그렇다
 *   <li>Next.js: {@code app/} 은 서버 컴포넌트가 기본이라 아니다, {@code pages/api} 아니다, {@code pages/} 그렇다, 그 밖은
 *       훅을 쓰면 그렇다
 *   <li>Next 아닌 앱: 가장 가까운 package.json 이 화면 라이브러리(React·Vue…)를 쓰고 서버 라이브러리를 안 쓰면 그렇다, 둘 다 쓰면 JSX·훅이
 *       있는 파일만
 * </ul>
 */
final class JsClient {

  private static final Set<String> UI_LIBS =
      Set.of("react", "react-dom", "vue", "@angular/core", "svelte", "preact", "solid-js");

  private final Set<String> nextRoots;
  private final List<JsStack.Pkg> pkgs;

  JsClient(Set<String> nextRoots, List<JsStack.Pkg> pkgs) {
    this.nextRoots = nextRoots;
    this.pkgs = pkgs;
  }

  Set<String> nextRoots() {
    return nextRoots;
  }

  boolean client(JsFile f) {
    if (serverSide(f)) {
      return false;
    }
    if (f.directive().equals("use client")) {
      return true;
    }
    String next = nextRoot(f);
    if (next != null) {
      return nextClient(f, f.module().substring(next.length()));
    }
    JsStack.Pkg p = pkg(f);
    if (p == null || p.deps().stream().noneMatch(UI_LIBS::contains)) {
      return false;
    }
    boolean server = p.deps().stream().anyMatch(JsServerScan.SERVER_LIBS::contains);
    return !server || uiCode(f);
  }

  private static boolean serverSide(JsFile f) {
    if (f.directive().equals("use server") || !f.server().isEmpty()) {
      return true;
    }
    for (Import im : f.imports()) {
      if (JsServerScan.SERVER_LIBS.contains(im.source()) || im.source().equals("server-only")) {
        return true;
      }
    }
    return false;
  }

  private static boolean nextClient(JsFile f, String rel) {
    if (rel.startsWith("app/") || rel.startsWith("src/app/")) {
      return false;
    }
    if (rel.startsWith("pages/api/") || rel.startsWith("src/pages/api/")) {
      return false;
    }
    if (rel.startsWith("pages/") || rel.startsWith("src/pages/")) {
      return true;
    }
    return f.funcs().stream().anyMatch(fn -> !fn.body().hooks().isEmpty());
  }

  private static boolean uiCode(JsFile f) {
    for (Func fn : f.funcs()) {
      if (fn.body().jsx() > 0 || !fn.body().hooks().isEmpty()) {
        return true;
      }
    }
    return false;
  }

  /** Next 루트 접두({@code web/}·빈 값), 아니면 null. */
  private String nextRoot(JsFile f) {
    for (String root : nextRoots) {
      String prefix = root.isEmpty() ? "" : root + "/";
      if (f.path().startsWith(prefix)) {
        return prefix;
      }
    }
    return null;
  }

  /** 가장 가까운(가장 깊은) package.json. */
  private JsStack.Pkg pkg(JsFile f) {
    JsStack.Pkg best = null;
    for (JsStack.Pkg p : pkgs) {
      String prefix = p.dir().isEmpty() ? "" : p.dir() + "/";
      if (f.path().startsWith(prefix) && (best == null || p.dir().length() > best.dir().length())) {
        best = p;
      }
    }
    return best;
  }
}
