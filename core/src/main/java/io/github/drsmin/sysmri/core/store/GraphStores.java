package io.github.drsmin.sysmri.core.store;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;

/** 설정 URL 하나로 저장소를 고른다(FR-77). 코드·재빌드 없이 {@code --store} 값만 바꾸면 된다. */
public final class GraphStores {

  /** 기본 저장소 URL 의 접두어. 파일 이름은 {@code <시스템>.sysmri.db}. */
  public static final String DEFAULT_SCHEME = "sqlite:";

  private GraphStores() {}

  /** 현재 클래스로더에서 URL 을 맡는 구현을 찾아 연다. */
  public static GraphStore open(String url) {
    return open(url, Thread.currentThread().getContextClassLoader());
  }

  /** 주어진 클래스로더에서 URL 을 맡는 구현을 찾아 연다. 없거나 둘 이상이면 무엇을 하라는 오류. */
  public static GraphStore open(String url, ClassLoader loader) {
    Objects.requireNonNull(url, "url");
    List<GraphStoreProvider> matches = new ArrayList<>();
    for (GraphStoreProvider provider : ServiceLoader.load(GraphStoreProvider.class, loader)) {
      if (provider.accepts(url)) {
        matches.add(provider);
      }
    }
    if (matches.isEmpty()) {
      throw new StoreException(
          "저장소 URL '" + redact(url) + "' 를 맡는 store 모듈이 classpath 에 없다. " + hint(url));
    }
    if (matches.size() > 1) {
      throw new StoreException(
          "저장소 URL '" + redact(url) + "' 를 맡는 구현이 여럿이다: " + names(matches) + ". 하나만 남긴다.");
    }
    return matches.get(0).open(url);
  }

  private static String hint(String url) {
    if (url.startsWith(DEFAULT_SCHEME)) {
      return "store-sqlite jar 를 lib/ 에 넣는다.";
    }
    if (url.startsWith("jdbc:")) {
      return "서버 DB 는 store-jdbc 모듈(13주 이후, D-011)과 해당 JDBC 드라이버가 필요하다.";
    }
    return "지원 형식: sqlite:<파일 경로> (기본), jdbc:postgresql://… · jdbc:oracle:thin:@… (서버 모드).";
  }

  private static String names(List<GraphStoreProvider> providers) {
    return providers.stream().map(p -> p.getClass().getName()).toList().toString();
  }

  /** 오류 메시지에 비밀번호가 새지 않게 {@code password=…} 와 {@code user:pass@} 를 가린다. */
  static String redact(String url) {
    return url.replaceAll("(?i)(password=)[^&;]*", "$1***")
        .replaceAll("//([^:/@]+):[^@/]*@", "//$1:***@");
  }
}
