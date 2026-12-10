package com.bank.channel.common.tx;

/**
 * 채널이 쓰는 백엔드 거래코드. 값은 bank-core 의 tx-mapping.xml 과 같아야 한다.
 * (분석기 주의: 호출 지점에는 리터럴이 아니라 이 상수가 온다 — 상수 값을 풀어야 백엔드와 이어진다.)
 */
public interface TxCodes {

    /** 고객 계좌 목록 */
    String ACCOUNT_LIST = "AC0101";

    /** 잔액 조회 (백엔드에서 DAO 직행 — 비정형) */
    String ACCOUNT_BALANCE = "AC0103";

    /** 계좌 이체 */
    String TRANSFER = "TR0201";
}
