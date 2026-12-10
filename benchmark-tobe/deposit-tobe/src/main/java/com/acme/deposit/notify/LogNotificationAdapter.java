package com.acme.deposit.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 가상 어댑터: 알림을 로그로만 남긴다(운영에선 SMS 게이트웨이). */
@Component
class LogNotificationAdapter implements NotificationPort {

  private static final Logger log = LoggerFactory.getLogger(LogNotificationAdapter.class);

  @Override
  public void notifyWithdrawal(String accountNumber, String text) {
    log.info("출금 알림 {} {}", accountNumber, text);
  }
}
