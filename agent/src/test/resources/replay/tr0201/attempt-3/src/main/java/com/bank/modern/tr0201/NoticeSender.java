package com.bank.modern.tr0201;

/**
 * 거래 알림 발송 포트. 원본 com.bank.common.notice.NoticeSender 와 같은 모양 — 운영 어댑터(SMS·푸시)는 이 거래 밖에서 따로 옮긴다.
 */
public interface NoticeSender {

  void send(String acctNo, String message);
}
