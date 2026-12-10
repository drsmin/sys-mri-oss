package com.acme.deposit.notify;

/** 고객 알림(SMS·푸시). AS-IS NoticeSender 에 해당한다. 구현은 운영 어댑터. */
public interface NotificationPort {

  void notifyWithdrawal(String accountNumber, String text);
}
