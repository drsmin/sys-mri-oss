package io.github.drsmin.sysmri.agent;
import java.nio.file.*;
/**
 * jndi-war/check.sh 용: 원본 모듈(JNDI 판)을 읽어 모은 프로젝트의 운영 설정·context.xml 을 에이전트와 같은 코드로 다시 쓴다(D-067).
 * 셋째 인자부터는 모듈 밖 WAS 설정 파일·폴더(D-072, was.config 와 같은 뜻).
 */
public class JndiGen {
  public static void main(String[] a) throws Exception {
    java.util.List<Path> was = java.util.Arrays.stream(a).skip(2).map(Path::of).toList();
    LegacyJndi.Plan p = LegacyJndi.read(Path.of(a[0]), was);
    Path out = Path.of(a[1]);
    Files.createDirectories(out.resolve(ProjectBuild.PROD_CONFIG).getParent());
    Files.writeString(out.resolve(ProjectBuild.PROD_CONFIG), ProjectBuild.prodConfig(p));
    String ctx = LegacyJndi.contextXml(p); // WAS 전역 이름이면 틀 없음
    if (ctx != null) {
      Files.createDirectories(out.resolve(LegacyJndi.CONTEXT_XML).getParent());
      Files.writeString(out.resolve(LegacyJndi.CONTEXT_XML), ctx);
    }
  }
}
