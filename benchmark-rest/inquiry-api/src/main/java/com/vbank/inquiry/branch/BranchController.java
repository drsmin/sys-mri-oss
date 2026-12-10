package com.vbank.inquiry.branch;

import com.vbank.inquiry.common.ApiResponse;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 지점 안내(정형 P07: 컨트롤러 → 서비스 → @Mapper). */
@RestController
public class BranchController {

  @Autowired private BranchService branchService;

  @GetMapping("/branch/list")
  public ApiResponse<List<BranchDto>> list(
      @RequestParam(value = "region", required = false) String region) {
    List<BranchDto> rows = branchService.branches(region);
    ApiResponse<List<BranchDto>> r = ApiResponse.of(rows);
    r.setTotalCount(rows.size());
    return r;
  }
}
