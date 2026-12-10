<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="http://java.sun.com/jsp/jstl/core" %>
<%@ taglib prefix="fmt" uri="http://java.sun.com/jsp/jstl/fmt" %>
<html>
<head>
<title>잔액 조회</title>
</head>
<body>
<h2>잔액 조회</h2>
<form name="balanceForm" method="post" action="<c:url value='/account/balance.do'/>">
    계좌번호 <input type="text" name="acctNo" maxlength="14"/>
    <input type="submit" value="조회"/>
</form>
<c:if test="${not empty balance}">
    <p>계좌 <c:out value="${balance.acctNo}"/> 잔액
       <fmt:formatNumber value="${balance.balance}" pattern="#,##0"/>원</p>
</c:if>
</body>
</html>
