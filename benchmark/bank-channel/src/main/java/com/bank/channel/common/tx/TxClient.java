package com.bank.channel.common.tx;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Iterator;
import java.util.Map;

/**
 * 백엔드 거래 호출기. bank-core 의 /tx.do 에 거래코드 헤더를 붙여 POST 한다.
 * 빈 정의는 dispatcher-servlet.xml (coreUrl 주입).
 */
public class TxClient {

    private String coreUrl;

    public void setCoreUrl(String coreUrl) {
        this.coreUrl = coreUrl;
    }

    /**
     * 거래 실행. 응답 Map 의 키: errCode("0000" 정상), errMsg, data.
     */
    public Map call(String txCode, Map input) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(coreUrl + "/tx.do").openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("X-TX-CODE", txCode);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            OutputStream os = conn.getOutputStream();
            try {
                os.write(encode(input).getBytes("UTF-8"));
            } finally {
                os.close();
            }
            ObjectInputStream in = new ObjectInputStream(conn.getInputStream());
            try {
                return (Map) in.readObject();
            } finally {
                in.close();
            }
        } catch (IOException e) {
            throw new IllegalStateException("거래 호출 실패: " + txCode, e);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("거래 응답 해석 실패: " + txCode, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String encode(Map input) throws IOException {
        StringBuffer sb = new StringBuffer();
        for (Iterator it = input.entrySet().iterator(); it.hasNext();) {
            Map.Entry e = (Map.Entry) it.next();
            if (e.getValue() == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(URLEncoder.encode(String.valueOf(e.getKey()), "UTF-8"));
            sb.append('=');
            sb.append(URLEncoder.encode(String.valueOf(e.getValue()), "UTF-8"));
        }
        return sb.toString();
    }
}
