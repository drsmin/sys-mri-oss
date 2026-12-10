package com.acme.deposit;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 수신(계좌·이체) TO-BE — AS-IS bank-core 의 계좌 목록·이체를 사람이 옮긴 가상 예시(D-096). */
@SpringBootApplication
public class DepositApplication {

  public static void main(String[] args) {
    SpringApplication.run(DepositApplication.class, args);
  }
}
