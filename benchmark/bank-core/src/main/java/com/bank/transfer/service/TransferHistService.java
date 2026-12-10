package com.bank.transfer.service;

import java.util.List;
import java.util.Map;

/**
 * 이체 내역 서비스. 채널은 MCI 인터페이스 ID 로 부른다(mci-interface.xml).
 */
public interface TransferHistService {

    /**
     * [BNKTRH0301] 계좌의 기간별 이체 내역. 입력 acctNo, fromDt, toDt(yyyyMMdd). 원소는 TransferVO.
     */
    List getTransferHistList(Map input);
}
