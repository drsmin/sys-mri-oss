<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="http://java.sun.com/jsp/jstl/core" %>
<%@ taglib prefix="fmt" uri="http://java.sun.com/jsp/jstl/fmt" %>
<html>
<head>
<title>계좌 조회</title>
</head>
<body>
<h2>계좌 조회</h2>

<form name="searchForm" method="get" action="<c:url value='/account/list.do'/>">
    고객번호 <input type="text" name="custNo" value="<c:out value='${custNo}'/>" maxlength="10"/>
    <input type="submit" value="조회"/>
</form>

<c:if test="${not empty errMsg}">
    <p class="error"><c:out value="${errMsg}"/></p>
</c:if>

<table border="1">
    <tr>
        <th>계좌번호</th><th>계좌명</th><th>고객명</th><th>잔액</th><th>상태</th><th>개설일</th>
    </tr>
    <c:forEach var="acct" items="${accountList}">
    <tr>
        <td><c:out value="${acct.acctNo}"/></td>
        <td><c:out value="${acct.acctNm}"/></td>
        <td><c:out value="${acct.custNm}"/></td>
        <td align="right"><fmt:formatNumber value="${acct.balance}" pattern="#,##0"/></td>
        <td><c:out value="${acct.status}"/></td>
        <td><c:out value="${acct.openDt}"/></td>
    </tr>
    </c:forEach>
    <c:if test="${empty accountList}">
    <tr><td colspan="6">조회된 계좌가 없습니다.</td></tr>
    </c:if>
</table>
</body>
</html>
