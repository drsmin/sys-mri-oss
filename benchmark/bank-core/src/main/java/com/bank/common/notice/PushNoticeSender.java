package com.bank.common.notice;

/**
 * 앱 푸시 알림. 푸시 서버 연동은 가상이라 비워 둔다.
 */
public class PushNoticeSender implements NoticeSender {

    public void send(String acctNo, String message) {
        // 푸시 서버 호출 자리(가상)
    }
}
