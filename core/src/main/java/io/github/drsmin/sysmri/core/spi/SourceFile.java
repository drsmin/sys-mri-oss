package io.github.drsmin.sysmri.core.spi;

import java.nio.file.Path;
import java.util.Objects;

/**
 * 분석할 원본 파일 하나.
 *
 * <p>jar 같은 바이너리는 core 가 내용을 메모리에 싣지 않는다(D-157): {@code content} 는 빈 문자열이고 {@code origin} 이 디스크
 * 위치다. 플러그인은 필요한 부분만 그 파일에서 흘려 읽는다. 시험처럼 바이트를 직접 넘길 때는 {@code origin} 이 null 이고 바이트를 ISO-8859-1
 * 문자열로 담는다(D-022).
 *
 * @param path 분석 루트 기준 상대 경로, 구분자는 {@code /}. 노드 location 의 앞부분이 된다
 * @param content 파일 내용(바이너리를 디스크에 둔 채 넘기면 빈 문자열)
 * @param origin 내용을 싣지 않은 바이너리의 디스크 경로, 아니면 null
 */
public record SourceFile(String path, String content, Path origin) {

  public SourceFile {
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(content, "content");
  }

  /** 내용을 담은 파일. */
  public SourceFile(String path, String content) {
    this(path, content, null);
  }

  /** 노드·엣지 location 표기: {@code 경로:줄}. */
  public String location(int line) {
    return path + ":" + line;
  }
}
