<%@ taglib prefix="c" uri="http://java.sun.com/jsp/jstl/core" %>
<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%--
  메인 화면의 "내 계좌" 위젯. 비정형: 채널 컨트롤러를 거치지 않고 브라우저가 백엔드 게이트웨이(/tx.do)를
  직접 부른다(거래코드 헤더). 채널 서버 우회라 인증·로깅 공통 처리가 빠진다.
--%>
<c:set var="ctx" value="${pageContext.request.contextPath}"/>
<script type="text/javascript" src="${ctx}/js/jquery-1.8.3.min.js"></script>
<script type="text/javascript">
var CORE_URL = "http://bank-core.internal:8080/core";

$(function () {
    $.ajax({
        url: CORE_URL + "/tx.do",
        type: "POST",
        headers: { "X-TX-CODE": "AC0101" },
        data: { custNo: $("#loginCustNo").val() },
        success: function (res) {
            $("#myAcctCount").text(res && res.data ? res.data.length : 0);
        }
    });
});
</script>
<div class="widget">
    <input type="hidden" id="loginCustNo" value="${sessionScope.custNo}"/>
    내 계좌 <span id="myAcctCount">-</span>개
</div>
