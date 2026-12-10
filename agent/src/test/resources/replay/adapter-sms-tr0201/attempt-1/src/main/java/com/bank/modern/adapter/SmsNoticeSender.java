package com.bank.modern.adapter;

import com.bank.modern.tr0201.NoticeSender;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SMS 알림 운영 어댑터(원본 com.bank.common.notice.SmsNoticeSender). 문구가 비면(null·공백) 보내지 않는다 — 원본 StringUtil.isEmpty 와 같은
 * 판단. 문자 게이트웨이 연동은 원본처럼 가상이다.
 */
@Component
public class SmsNoticeSender implements NoticeSender {

  private final String gateway;

  public SmsNoticeSender(@Value("${sysmri.sms.gateway:http://sms-gw.example/send}") String gateway) {
    this.gateway = gateway;
  }

  @Override
  public void send(String acctNo, String message) {
    if (message == null || message.trim().isEmpty()) {
      return;
    }
    // SMS 게이트웨이 호출 자리(가상) — gateway
  }

  String gateway() {
    return gateway;
  }
}
