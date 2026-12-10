/*
 * 가상 RIA 런타임 공통 스크립트. 모든 화면이 <Include src="lib::common.js"/> 로 넣는다.
 * (특정 상용 제품이 아니라 SYS-MRI 벤치마크용으로 만든 가상 형식이다.)
 */

var gv_coreUrl = "svc::tx.do";   // 런타임 설정에서 bank-core /tx.do 로 풀린다

/**
 * 백엔드 거래 호출. 거래코드는 bank-core 의 tx-mapping.xml 에 있어야 한다.
 * @param svcId     콜백에서 구분할 이름
 * @param txCode    거래코드 (예 "AC0101")
 * @param inDs      입력 데이터셋 id
 * @param outDs     출력 데이터셋 id
 * @param callback  완료 시 부를 함수 이름
 */
function fn_tx(svcId, txCode, inDs, outDs, callback)
{
    this.transaction(svcId, gv_coreUrl, "input=" + inDs, outDs + "=data",
                     "", callback, true, { "X-TX-CODE": txCode });
}

function fn_isEmpty(val)
{
    return val == null || String(val).replace(/\s/g, "") == "";
}
