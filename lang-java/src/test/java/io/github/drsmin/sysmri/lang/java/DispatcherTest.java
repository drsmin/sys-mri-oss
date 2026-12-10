package io.github.drsmin.sysmri.lang.java;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.drsmin.sysmri.core.model.CodeEdge;
import io.github.drsmin.sysmri.core.model.EdgeKind;
import io.github.drsmin.sysmri.core.spi.LanguageAnalyzer;
import io.github.drsmin.sysmri.core.spi.SourceFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * 다형성 해석(D-018): 인터페이스·추상 메서드 호출 → 구현 메서드, 근거와 신뢰도. 벤치마크는 XML ref·설정값 ref 만 쓰므로 나머지 변형을 여기서 고정한다.
 */
class DispatcherTest {

  private static final String IFACE = "p/Fee.java";
  private static final String IFACE_SRC =
      "package p; public interface Fee { long calc(long amt); }";
  private static final String STD = "p/StdFee.java";
  private static final String STD_SRC =
      "package p; public class StdFee implements Fee { public long calc(long amt) { return 1; } }";
  private static final String VIP = "p/VipFee.java";
  private static final String VIP_SRC =
      "package p; public class VipFee implements Fee { public long calc(long amt) { return 0; } }";

  private static LanguageAnalyzer.Result analyze(String... pathAndSource) {
    LanguageAnalyzer.Pipeline<JavaAnalyzer.Parsed> pipeline = new JavaAnalyzer().pipeline();
    List<JavaAnalyzer.Parsed> parsed = new ArrayList<>();
    for (int i = 0; i < pathAndSource.length; i += 2) {
      parsed.add(pipeline.parse(new SourceFile(pathAndSource[i], pathAndSource[i + 1])));
    }
    return pipeline.link(parsed);
  }

  /** Caller#go 에서 나가는 CALLS: 대상 → (dispatch, confidence, bean). 인터페이스 메서드로 가는 엣지는 "-". */
  private static Map<String, String> dispatch(LanguageAnalyzer.Result r) {
    Map<String, String> out = new TreeMap<>();
    for (CodeEdge e : r.edges()) {
      if (e.kind() == EdgeKind.CALLS && e.from().equals("java:p.Caller#go")) {
        Map<String, String> a = e.attributes();
        out.put(
            e.to().substring("java:p.".length()),
            a.containsKey("java.dispatch")
                ? a.get("java.dispatch")
                    + "/"
                    + a.get("confidence")
                    + (a.containsKey("java.bean") ? "/" + a.get("java.bean") : "")
                : "-");
      }
    }
    return out;
  }

  @Test
  void Qualifier_와_Resource_name_은_그_빈으로_고른다() {
    var r =
        analyze(
            IFACE,
            IFACE_SRC,
            STD,
            "package p; import org.springframework.stereotype.Service; @Service(\"stdFee\") "
                + STD_SRC.substring("package p; ".length()),
            VIP,
            "package p; @org.springframework.stereotype.Service "
                + VIP_SRC.substring("package p; ".length()),
            "p/Caller.java",
            """
            package p;
            public class Caller {
                @javax.annotation.Resource(name = "vipFee") private Fee fee;
                void go() { fee.calc(1); }
            }
            """);
    assertThat(dispatch(r))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("Fee#calc", "-", "VipFee#calc", "injected/high/vipFee"));

    var q =
        analyze(
            IFACE,
            IFACE_SRC,
            STD,
            "package p; @org.springframework.stereotype.Component(\"stdFee\") "
                + STD_SRC.substring("package p; ".length()),
            VIP,
            "package p; @org.springframework.stereotype.Component "
                + VIP_SRC.substring("package p; ".length()),
            "p/Caller.java",
            """
            package p;
            public class Caller {
                @Autowired @Qualifier("stdFee") private Fee fee;
                void go() { this.fee.calc(1); }
            }
            """);
    assertThat(dispatch(q)).containsEntry("StdFee#calc", "injected/high/stdFee").hasSize(2);
  }

  @Test
  void Autowired_는_필드_이름_빈_다음에_타입이_맞는_빈이_하나일_때만_고른다() {
    String caller =
        """
        package p;
        public class Caller {
            @Autowired private Fee vipFee;
            void go() { vipFee.calc(1); }
        }
        """;
    var byName =
        analyze(
            IFACE,
            IFACE_SRC,
            STD,
            "package p; @org.springframework.stereotype.Component " + STD_SRC.substring(11),
            VIP,
            "package p; @org.springframework.stereotype.Component " + VIP_SRC.substring(11),
            "p/Caller.java",
            caller);
    assertThat(dispatch(byName)).containsEntry("VipFee#calc", "injected/high/vipFee").hasSize(2);

    var byType =
        analyze(
            IFACE,
            IFACE_SRC,
            STD,
            "package p; @org.springframework.stereotype.Component " + STD_SRC.substring(11),
            VIP,
            VIP_SRC, // 빈이 아니다
            "p/Caller.java",
            caller);
    assertThat(dispatch(byType)).containsEntry("StdFee#calc", "injected/high/stdFee").hasSize(2);
  }

  @Test
  void 주입_정보가_없으면_구현_하나는_medium_여럿은_low_후보로_모두_잇는다() {
    String caller =
        "package p; public class Caller { private Fee fee; void go() { fee.calc(1); } }";
    var single = analyze(IFACE, IFACE_SRC, STD, STD_SRC, "p/Caller.java", caller);
    assertThat(dispatch(single))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of("Fee#calc", "-", "StdFee#calc", "single/medium"));

    var many = analyze(IFACE, IFACE_SRC, STD, STD_SRC, VIP, VIP_SRC, "p/Caller.java", caller);
    assertThat(dispatch(many))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "Fee#calc", "-",
                "StdFee#calc", "candidate/low",
                "VipFee#calc", "candidate/low"));
    assertThat(many.edges())
        .filteredOn(e -> e.kind() == EdgeKind.CALLS && e.to().equals("java:p.VipFee#calc"))
        .singleElement()
        .satisfies(
            e ->
                assertThat(e.attributes())
                    .containsEntry("java.candidates", "2")
                    .containsEntry("java.via", "java:p.Fee#calc")
                    .containsEntry("location", "p/Caller.java:1"));
  }

  @Test
  void XML_주입은_호출한_클래스의_빈_속성을_보고_p_네임스페이스와_ref_요소도_읽는다() {
    String caller =
        "package p; public class Caller { private Fee fee; void go() { fee.calc(1); } }";
    var pns =
        analyze(
            IFACE,
            IFACE_SRC,
            STD,
            STD_SRC,
            VIP,
            VIP_SRC,
            "p/Caller.java",
            caller,
            "m/src/main/resources/ctx.xml",
            """
            <beans xmlns:p="http://www.springframework.org/schema/p">
              <bean id="caller" class="p.Caller" p:fee-ref="vip"/>
              <bean id="vip" class="p.VipFee"/>
              <bean id="std" class="p.StdFee"/>
              <bean id="other" class="p.Other"><property name="fee" ref="std"/></bean>
            </beans>
            """);
    assertThat(dispatch(pns)).containsEntry("VipFee#calc", "injected/high/vip").hasSize(2);

    var refElement =
        analyze(
            IFACE,
            IFACE_SRC,
            STD,
            STD_SRC,
            VIP,
            VIP_SRC,
            "p/Caller.java",
            caller,
            "m/src/main/resources/ctx.xml",
            """
            <beans>
              <bean id="caller" class="p.Caller"><property name="fee"><ref bean="std"/></property></bean>
              <bean id="std" class="p.StdFee"/>
            </beans>
            """);
    assertThat(dispatch(refElement)).containsEntry("StdFee#calc", "injected/high/std").hasSize(2);
  }

  @Test
  void 추상_클래스의_템플릿_메서드는_하위_구현으로_잇고_상속받은_구현은_한_번만_센다() {
    var r =
        analyze(
            "p/Job.java",
            "package p; public abstract class Job { void go() { step(); } protected abstract void step(); }",
            "p/A.java",
            "package p; public class A extends Job { protected void step() {} }",
            "p/B.java",
            "package p; public class B extends A {}");
    assertThat(r.edges())
        .filteredOn(e -> e.kind() == EdgeKind.CALLS && e.from().equals("java:p.Job#go"))
        .extracting(e -> e.to() + " " + e.attributes().get("java.dispatch"))
        .containsExactlyInAnyOrder("java:p.Job#step null", "java:p.A#step single");
  }

  @Test
  void 인터페이스_정적_메서드와_구체_클래스_호출은_다형성으로_보지_않는다() {
    var r =
        analyze(
            "p/Util.java",
            "package p; public interface Util { static void help() {} }",
            "p/Impl.java",
            "package p; public class Impl implements Util {}",
            "p/Caller.java",
            "package p; public class Caller { private StdFee fee; void go() { Util.help(); fee.calc(1); } }",
            STD,
            STD_SRC,
            IFACE,
            IFACE_SRC);
    assertThat(dispatch(r))
        .containsExactlyInAnyOrderEntriesOf(Map.of("Util#help", "-", "StdFee#calc", "-"));
  }
}
