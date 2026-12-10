package io.github.drsmin.sysmri.app.cli;

/** 사용자가 고칠 수 있는 입력 오류(종료 코드 2). */
final class CliException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  CliException(String message) {
    super(message);
  }

  CliException(String message, Throwable cause) {
    super(message, cause);
  }
}
