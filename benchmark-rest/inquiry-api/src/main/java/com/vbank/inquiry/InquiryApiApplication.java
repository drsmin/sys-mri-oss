package com.vbank.inquiry;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 고객 문의·지점 안내 REST 백엔드(가상). 화면(SPA)은 따로 배포한다. */
@SpringBootApplication
public class InquiryApiApplication {

  public static void main(String[] args) {
    SpringApplication.run(InquiryApiApplication.class, args);
  }
}
