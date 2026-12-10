package com.bank.channel.common.mci;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Iterator;
import java.util.Map;

/**
 * MCI 허브 호출기. 인터페이스 ID 와 공통 헤더(채널 코드·거래 고유번호)를 붙여 허브로 보낸다.
 * 허브가 인터페이스 표(bank-core mci-interface.xml)로 백엔드에 넘긴다.
 */
public class MciClient {

    private static final String CHANNEL_CODE = "VBK";

    private String hubUrl;

    public void setHubUrl(String hubUrl) {
        this.hubUrl = hubUrl;
    }

    /**
     * 전문 송수신. 응답 Map 의 키: rspCode("00" 정상), body.
     */
    public Map send(String interfaceId, Map body) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(hubUrl).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("X-MCI-IF-ID", interfaceId);
            conn.setRequestProperty("X-MCI-GUID", buildGuid());
            conn.setRequestProperty("X-MCI-CHANNEL", CHANNEL_CODE);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(toQuery(body).getBytes("UTF-8"));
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
            throw new IllegalStateException("MCI 송신 실패: " + interfaceId, e);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("MCI 응답 해석 실패: " + interfaceId, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 거래 고유번호: 채널코드 + 시각 + 난수 4자리. */
    private String buildGuid() {
        String now = new SimpleDateFormat("yyyyMMddHHmmssSSS").format(new Date());
        int rnd = (int) (Math.random() * 10000);
        return CHANNEL_CODE + now + String.valueOf(10000 + rnd).substring(1);
    }

    private String toQuery(Map body) throws IOException {
        StringBuffer sb = new StringBuffer();
        for (Iterator it = body.entrySet().iterator(); it.hasNext();) {
            Map.Entry e = (Map.Entry) it.next();
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(e.getKey()).append('=');
            sb.append(URLEncoder.encode(String.valueOf(e.getValue()), "UTF-8"));
        }
        return sb.toString();
    }
}
