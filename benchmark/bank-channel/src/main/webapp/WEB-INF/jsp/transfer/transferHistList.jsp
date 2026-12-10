<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="http://java.sun.com/jsp/jstl/core" %>
<c:set var="ctx" value="${pageContext.request.contextPath}"/>
<html>
<head>
<title>이체 내역 조회</title>
<script type="text/javascript" src="${ctx}/js/jquery-1.8.3.min.js"></script>
<script type="text/javascript" src="${ctx}/js/bank-common.js"></script>
<script type="text/javascript">
$(document).ready(function () {
    $("#btnSearch").click(function () {
        fnSearch();
    });
});

function fnSearch() {
    if ($("#acctNo").val() == "") {
        alert("계좌번호를 입력하세요.");
        return;
    }
    $.ajax({
        url: "${ctx}/transfer/histList.json",
        type: "POST",
        dataType: "json",
        data: {
            acctNo: $("#acctNo").val(),
            fromDt: BANK.toYmd($("#fromDt").val()),
            toDt: BANK.toYmd($("#toDt").val())
        },
        success: function (res) {
            var $tbody = $("#histTable tbody").empty();
            if (!res.success || res.list == null || res.list.length == 0) {
                $tbody.append("<tr><td colspan='4'>조회된 내역이 없습니다.</td></tr>");
                return;
            }
            $.each(res.list, function (i, h) {
                $tbody.append("<tr><td>" + h.trnSeq + "</td><td>" + h.fromAcctNo + "</td><td>"
                    + h.toAcctNo + "</td><td align='right'>" + BANK.comma(h.amount) + "</td></tr>");
            });
        },
        error: function () {
            alert("조회 중 오류가 발생했습니다.");
        }
    });
}
</script>
</head>
<body>
<h2>이체 내역 조회</h2>
계좌번호 <input type="text" id="acctNo" maxlength="14"/>
기간 <input type="text" id="fromDt" placeholder="yyyy-MM-dd"/> ~ <input type="text" id="toDt" placeholder="yyyy-MM-dd"/>
<button type="button" id="btnSearch">조회</button>

<table id="histTable" border="1">
    <thead>
        <tr><th>거래번호</th><th>출금계좌</th><th>입금계좌</th><th>금액</th></tr>
    </thead>
    <tbody></tbody>
</table>
</body>
</html>
