package com.acme.inquiry.branch;

/** 지점 한 건(AS-IS BranchDto 와 같은 이름). */
public record Branch(String branchCd, String branchNm, String region, String telNo) {}
