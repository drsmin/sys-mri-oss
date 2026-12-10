package com.bank.channel.common.mci;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;

/**
 * MCI TCP 송수신기. 전문 = 길이부(8바이트 숫자) + 공통 헤더(50) + 개별부.
 * 공통 헤더: 인터페이스 ID(10) + 채널 코드(3) + 거래 고유번호(30) + 응답코드(2) + 예비(5).
 */
public class MciTcpClient {

    public static final int HEADER_LENGTH = 50;

    private String host;

    private int port;

    private int timeoutMillis = 10000;

    public void setHost(String host) {
        this.host = host;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public void setTimeoutMillis(int timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    /**
     * 개별부를 받아 헤더를 붙여 보내고, 응답 전문 전체(길이부 제외)를 돌려준다.
     */
    public byte[] send(String interfaceId, String guid, byte[] body) {
        byte[] header = new TelegramBuilder()
                .text(interfaceId, 10).text("VBK", 3).text(guid, 30).text("", 2).text("", 5).toBytes();
        Socket socket = null;
        try {
            socket = new Socket(host, port);
            socket.setSoTimeout(timeoutMillis);
            OutputStream os = socket.getOutputStream();
            os.write(new TelegramBuilder().number(header.length + body.length, 8).toBytes());
            os.write(header);
            os.write(body);
            os.flush();
            return readTelegram(new DataInputStream(socket.getInputStream()));
        } catch (IOException e) {
            throw new IllegalStateException("MCI TCP 송신 실패: " + interfaceId, e);
        } finally {
            closeQuietly(socket);
        }
    }

    private byte[] readTelegram(DataInputStream in) throws IOException {
        byte[] len = new byte[8];
        in.readFully(len);
        byte[] data = new byte[Integer.parseInt(new String(len, "US-ASCII").trim())];
        in.readFully(data);
        return data;
    }

    private void closeQuietly(Socket socket) {
        if (socket == null) {
            return;
        }
        try {
            socket.close();
        } catch (IOException ignore) {
            // 닫기 실패는 무시한다
            return;
        }
    }
}
