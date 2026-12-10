package com.acme.inquiry.branch;

/** 옛 화면이 그대로 쓰는 응답 봉투 — 지점 API 는 URL·봉투를 AS-IS 와 같게 둔다(채널 수정 없이 교체). */
public record LegacyResponse<T>(String rtnCd, String rtnMsg, T rtnData, int totalCount) {}
