package io.github.drsmin.sysmri.core.store;

/** 저장소를 열거나 읽고 쓰다 실패했다. 메시지는 사용자가 무엇을 하면 되는지까지 쓴다. */
public class StoreException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public StoreException(String message) {
    super(message);
  }

  public StoreException(String message, Throwable cause) {
    super(message, cause);
  }
}
