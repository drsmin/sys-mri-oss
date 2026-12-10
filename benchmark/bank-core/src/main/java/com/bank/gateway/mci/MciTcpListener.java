package com.bank.gateway.mci;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;

import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;

/**
 * MCI TCP 수신기. 길이부(8) + 공통 헤더(50) + 개별부 고정길이 전문을 받아,
 * 헤더의 인터페이스 ID 로 mci-interface.xml 을 찾아 서비스를 리플렉션 호출한다.
 * 빈 정의는 context-service.xml (init-method="start"). 응답 개별부: 반환값이 Map 이고 rspLayout 이 있으면 그 레이아웃으로 조립, 아니면 문자열 그대로.
 *
 * 분석기 주의: 서비스로 가는 정적 호출은 없다. 연결은 mci-interface.xml(protocol="tcp")에만 있다.
 */
public class MciTcpListener implements ApplicationContextAware, Runnable {

    private static final int HEADER_LENGTH = 50;

    private ApplicationContext applicationContext;

    private MciInterfaceTable interfaceTable;

    private int port;

    private volatile boolean running;

    public void setApplicationContext(ApplicationContext ctx) throws BeansException {
        this.applicationContext = ctx;
    }

    public void setInterfaceTable(MciInterfaceTable interfaceTable) {
        this.interfaceTable = interfaceTable;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public void start() {
        running = true;
        Thread t = new Thread(this, "mci-tcp-listener");
        t.setDaemon(true);
        t.start();
    }

    public void run() {
        ServerSocket server = null;
        try {
            server = new ServerSocket(port);
            while (running) {
                Socket socket = server.accept();
                try {
                    handle(socket);
                } finally {
                    socket.close();
                }
            }
        } catch (IOException e) {
            running = false;
        }
    }

    private void handle(Socket socket) throws IOException {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        byte[] len = new byte[8];
        in.readFully(len);
        byte[] data = new byte[Integer.parseInt(new String(len, "US-ASCII").trim())];
        in.readFully(data);

        String interfaceId = new String(data, 0, 10, "US-ASCII").trim();
        String rspCode = "00";
        String rspBody = "";
        try {
            String[] target = interfaceTable.find(interfaceId);
            Map input = TelegramLayout.load(target[2]).parse(data, HEADER_LENGTH);
            Object bean = applicationContext.getBean(target[0]);
            Method method = bean.getClass().getMethod(target[1], new Class[] {Map.class});
            Object out = method.invoke(bean, new Object[] {input});
            rspBody = out instanceof Map && target[3].length() > 0 ? TelegramLayout.load(target[3]).format((Map) out) : out == null ? "" : String.valueOf(out);
        } catch (Exception e) {
            rspCode = "99";
        }
        reply(socket.getOutputStream(), data, rspCode, rspBody);
    }

    /** 요청 헤더를 그대로 돌려주되 응답코드(43~44)만 바꾼다. */
    private void reply(OutputStream os, byte[] reqData, String rspCode, String body) throws IOException {
        byte[] header = new byte[HEADER_LENGTH];
        System.arraycopy(reqData, 0, header, 0, HEADER_LENGTH);
        byte[] code = rspCode.getBytes("US-ASCII");
        header[43] = code[0];
        header[44] = code[1];
        byte[] bodyBytes = body.getBytes(TelegramLayout.CHARSET);
        String len = String.valueOf(100000000L + HEADER_LENGTH + bodyBytes.length).substring(1);
        os.write(len.getBytes("US-ASCII"));
        os.write(header);
        os.write(bodyBytes);
        os.flush();
    }
}
