/* 가상 XML 화면 B형 런타임 공통 함수. $x 는 런타임이 주는 객체. */
function x_isEmpty(v) {
    return v == null || String(v).replace(/\s/g, "") == "";
}
