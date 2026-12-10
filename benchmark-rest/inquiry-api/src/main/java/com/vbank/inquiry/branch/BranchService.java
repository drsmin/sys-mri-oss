package com.vbank.inquiry.branch;

import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class BranchService {

  @Autowired private BranchMapper branchMapper;

  /** 지역 코드가 비면 전체. 앞뒤 공백은 지운다. */
  public List<BranchDto> branches(String region) {
    String r = region == null ? null : region.trim();
    return branchMapper.selectBranchList(r == null || r.isEmpty() ? null : r);
  }
}
