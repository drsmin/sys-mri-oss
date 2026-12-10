package com.acme.inquiry.inquiry;

/** 답변 등록 요청. AS-IS 본문 키 inqNo·answer·uptUserId → inquiryNo·answer·answeredBy. */
public record AnswerRequest(String inquiryNo, String answer, String answeredBy) {}
