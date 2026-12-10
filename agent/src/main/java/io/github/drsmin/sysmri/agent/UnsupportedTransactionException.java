package io.github.drsmin.sysmri.agent;

/** 이번 에이전트가 다룰 수 없는 거래(이유를 말한다). */
public final class UnsupportedTransactionException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public UnsupportedTransactionException(String message) {
    super(message);
  }
}
