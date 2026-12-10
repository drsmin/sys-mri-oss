package com.bank.modern.adapter;

import com.bank.common.util.StringUtil;
import com.bank.modern.port.NoticeSender;
import org.springframework.stereotype.Component;

/** SMS 알림 운영 어댑터(원본 com.bank.common.notice.SmsNoticeSender). */
@Component
public class SmsNoticeSender implements NoticeSender {

  @Override
  public void send(String acctNo, String message) {
    if (StringUtil.isEmpty(message)) {
      return;
    }
    // SMS 게이트웨이 호출 자리(가상)
  }
}
