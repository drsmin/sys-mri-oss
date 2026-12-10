package com.vbank.inquiry.branch;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BranchMapper {

  List<BranchDto> selectBranchList(@Param("region") String region);
}
