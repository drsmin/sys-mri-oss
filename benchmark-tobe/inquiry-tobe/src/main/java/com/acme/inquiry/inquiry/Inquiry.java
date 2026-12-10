package com.acme.inquiry.inquiry;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;

/** 문의 한 건(목록이면 내용·답변은 비운다). 등록일은 CHAR(8) → LocalDate. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Inquiry(
    String inquiryNo,
    String customerNo,
    String title,
    String content,
    String status,
    String answer,
    LocalDate registeredOn) {}
