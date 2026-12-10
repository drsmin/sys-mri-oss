package com.bank.common.notice;

import com.bank.common.util.StringUtil;

/**
 * SMS 알림. 문자 게이트웨이 연동은 가상이라 비워 둔다.
 */
public class SmsNoticeSender implements NoticeSender {

    public void send(String acctNo, String message) {
        if (StringUtil.isEmpty(message)) {
            return;
        }
        // SMS 게이트웨이 호출 자리(가상)
    }
}
