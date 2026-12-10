import java.io.File;
import org.apache.catalina.startup.Tomcat;

/** 업그레이드 전 채널(Spring 4.3·javax) 을 내장 Tomcat 9 에 web.xml 그대로 올린다. 실행: LegacyTomcat <포트> <webapp 폴더> */
public class LegacyTomcat {
  public static void main(String[] args) throws Exception {
    Tomcat t = new Tomcat();
    t.setPort(Integer.parseInt(args[0]));
    t.setBaseDir(new File(args[1]).getParentFile().getAbsolutePath() + "/tomcat");
    t.getConnector();
    t.addWebapp("", new File(args[1]).getAbsolutePath());
    t.start();
    t.getServer().await();
  }
}
