package com.bank.common.realname;

/**
 * 대외계 실명확인 어댑터. 대외 기관 연동은 가상이라 고객번호 끝자리로 결과를 정한다(9 = 불일치, 8 = 확인 불가, 그 밖 = 일치).
 */
public class KftcRealNameVerifier implements RealNameVerifier {

    public String verify(String custNo) {
        // 대외 기관 전문 송수신 자리(가상)
        if (custNo == null || custNo.length() == 0) {
            return "02";
        }
        char last = custNo.charAt(custNo.length() - 1);
        if (last == '9') {
            return "01";
        }
        return last == '8' ? "02" : "00";
    }
}
