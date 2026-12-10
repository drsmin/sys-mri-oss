/* 채널 공통 스크립트 (jQuery 1.8 기반). */

var BANK = BANK || {};

/** 날짜 입력값 yyyy-MM-dd → yyyyMMdd */
BANK.toYmd = function (val) {
    return (val || "").replace(/-/g, "");
};

/** 금액 천 단위 콤마 */
BANK.comma = function (num) {
    return String(num).replace(/\B(?=(\d{3})+(?!\d))/g, ",");
};
