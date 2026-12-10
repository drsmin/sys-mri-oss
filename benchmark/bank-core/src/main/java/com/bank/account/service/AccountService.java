package com.bank.account.service;

import java.util.List;
import java.util.Map;

/**
 * 계좌 서비스. 채널은 거래코드로 부른다(tx-mapping.xml).
 * 거래 메서드는 프레임워크 규약상 Map 하나를 받는다.
 */
public interface AccountService {

    /**
     * [AC0101] 고객의 해지되지 않은 계좌 목록. 입력 custNo, 원소는 AccountVO.
     */
    List getAccountList(Map input);

    /**
     * [BNKACC0102, MCI TCP] 계좌 개설. 입력 custNo, acctNm, initAmt. 반환 Map = acctNo(새 계좌번호)·openDtm(개설 일시 yyyyMMddHHmmss).
     */
    Map openAccount(Map input);
}
