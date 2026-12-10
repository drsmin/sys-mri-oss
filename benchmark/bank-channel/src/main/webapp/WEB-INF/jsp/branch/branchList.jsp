<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ page import="java.sql.*, javax.sql.DataSource, javax.naming.InitialContext" %>
<%--
  지점 안내. 비정형: 컨트롤러·서비스·DAO 없이 JSP 스크립틀릿이 JDBC 로 DB 를 직접 읽는다.
  (채널에 DB 가 붙어 있는 레거시. 분석기는 JSP 안 SQL 문자열을 QUERY 노드로 만들어야 한다.)
--%>
<html>
<head>
<title>지점 안내</title>
</head>
<body>
<h2>지점 안내</h2>
<table border="1">
    <tr><th>지점코드</th><th>지점명</th><th>전화</th></tr>
<%
    Connection conn = null;
    PreparedStatement ps = null;
    ResultSet rs = null;
    try {
        DataSource ds = (DataSource) new InitialContext().lookup("java:comp/env/jdbc/channelDS");
        conn = ds.getConnection();
        ps = conn.prepareStatement("SELECT BRANCH_CD, BRANCH_NM, TEL_NO FROM TB_BRANCH WHERE USE_YN = 'Y' ORDER BY BRANCH_CD");
        rs = ps.executeQuery();
        while (rs.next()) {
%>
    <tr>
        <td><%= rs.getString("BRANCH_CD") %></td>
        <td><%= rs.getString("BRANCH_NM") %></td>
        <td><%= rs.getString("TEL_NO") %></td>
    </tr>
<%
        }
    } finally {
        if (rs != null) { rs.close(); }
        if (ps != null) { ps.close(); }
        if (conn != null) { conn.close(); }
    }
%>
</table>
</body>
</html>
