package com.bank.common.notice;

/**
 * 거래 알림 발송. 구현체(SMS·푸시)는 실행 환경 설정(notice.sender)으로 고른다.
 */
public interface NoticeSender {

    void send(String acctNo, String message);
}
