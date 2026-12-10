package io.github.drsmin.sysmri.web;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

/**
 * 명령어 없이 쓰는 실행 화면(D-139, {@code sysmri ui})이 부르는 일. 웹은 분석을 어떻게 돌리는지 모른다 — app 이 이것을 구현해 {@link
 * WebServer.Extras} 로 넘긴다. 답은 화면에 그대로 보낼 맵. 입력이 틀리면 {@link IllegalArgumentException}(400), 지금 할 수
 * 없으면 {@link IllegalStateException}(409).
 */
public interface Launcher {

  /** 작업 폴더·최근 경로·지난 선택·기본값·분석해 둔 시스템·작업 목록. */
  Map<String, Object> state();

  /** 폴더 고르기: 그 폴더의 하위 폴더(path 가 비면 드라이브·홈). */
  Map<String, Object> browse(String path) throws IOException;

  /** 분석을 맡긴다(화면이 보낸 선택 그대로). 답은 작업. */
  Map<String, Object> submit(Map<String, Object> request) throws IOException;

  /** 작업 하나(단계·로그 꼬리). 없으면 null. */
  Map<String, Object> job(String id);

  /** 돌고 있거나 기다리는 작업을 멈춘다. 없으면 null. */
  Map<String, Object> cancel(String id);

  /** 시스템 결과 폴더 안의 파일(내려받기). 폴더 밖·없는 파일이면 null. */
  Path file(String system, String name);

  /** 시스템 결과 폴더를 탐색기로 연다. */
  void openFolder(String system) throws IOException;
}
