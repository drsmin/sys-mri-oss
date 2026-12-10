package io.github.drsmin.sysmri.core.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.drsmin.sysmri.core.model.CodeGraph;
import io.github.drsmin.sysmri.core.model.CodeNode;
import io.github.drsmin.sysmri.core.mri.MriCriteria;
import io.github.drsmin.sysmri.core.tuning.Certainty;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** 인프라·설정(D-122) core: YAML 펼치기, Dockerfile·K8s·compose·Spring·XML·코드 사실, 규칙·기준 키. */
class InfraTest {

  private static final UnaryOperator<String> SAME = v -> v;

  static final String DOCKERFILE =
      """
      FROM maven:3.9-eclipse-temurin-17 AS build
      ARG NEXUS_TOKEN=abc123
      RUN mvn -q package
      FROM eclipse-temurin:latest
      ENV DB_PASSWORD=s3cret JAVA_OPTS="-Xmx900m"
      COPY --from=build /app.jar /app.jar
      ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar /app.jar"]
      """;

  static final String K8S =
      """
      apiVersion: apps/v1
      kind: Deployment
      metadata:
        name: bank-api
      spec:
        replicas: 1
        template:
          spec:
            hostNetwork: true
            containers:
            - name: app
              image: registry.local/bank-api:1.4.2
              env:
              - name: SPRING_DATASOURCE_PASSWORD
                value: "plainpw"
              - name: JAVA_TOOL_OPTIONS
                value: "-Xmx1g -XX:+UseG1GC"
              - name: API_TOKEN
                valueFrom:
                  secretKeyRef: {name: s, key: t}
              resources:
                limits:
                  memory: 1Gi
              securityContext:
                privileged: true
            - name: sidecar
              image: busybox
              readinessProbe:
                exec:
                  command: [cat, /tmp/ok]
      ---
      apiVersion: autoscaling/v2
      kind: HorizontalPodAutoscaler
      metadata:
        name: other
      spec:
        scaleTargetRef:
          name: other-api
      """;

  static final String BOOT_PROD =
      """
      spring:
        datasource:
          hikari:
            maximum-pool-size: 200
            minimum-idle: 300
            connection-timeout: 0
            max-lifetime: 0
        jpa:
          hibernate:
            ddl-auto: update
      server:
        tomcat:
          threads:
            max: 4000
        servlet:
          session:
            timeout: -1
      feign:
        client:
          config:
            default:
              read-timeout: 0
      """;

  static final String SPRING_XML =
      """
      <beans>
        <!-- <bean id="old" class="org.apache.commons.dbcp.BasicDataSource"/> -->
        <bean id="dataSource" class="org.apache.commons.dbcp.BasicDataSource" destroy-method="close">
          <property name="maxActive" value="${jdbc.maxActive}"/>
          <property name="password" value="never-read"/>
        </bean>
      </beans>
      """;

  static final String JEUS =
      """
      <domain><resources><data-source><database>
        <data-source-id>ds1</data-source-id>
        <export-name>jdbc/bank</export-name>
        <connection-pool>
          <pooling><min>5</min><max>80</max></pooling>
          <wait-free-connection><enable-wait>true</enable-wait><wait-time>60000</wait-time></wait-free-connection>
        </connection-pool>
      </database></data-source></resources></domain>
      """;

  static List<CodeNode> facts() {
    List<CodeNode> n = new ArrayList<>();
    n.addAll(InfraFiles.scan("app/Dockerfile", DOCKERFILE));
    n.addAll(InfraFiles.scan("deploy/k8s/bank-api.yaml", K8S));
    n.addAll(
        InfraFiles.scan(
            "docker-compose.yml",
            "services:\n  db:\n    image: postgres\n    environment:\n      POSTGRES_PASSWORD: example\n"));
    n.addAll(InfraSpring.scan("java", "src/main/resources/application-prod.yml", BOOT_PROD, SAME));
    n.addAll(
        InfraSpring.scan(
            "java",
            "src/main/resources/application-local.properties",
            "spring.jpa.hibernate.ddl-auto=create\n",
            SAME));
    n.addAll(
        InfraXml.scan(
            "java",
            "src/main/resources/context-datasource.xml",
            SPRING_XML.replaceAll("(?s)<!--.*?-->", ""),
            v -> v.replace("${jdbc.maxActive}", "20")));
    n.addAll(InfraXml.scan("java", "jeus/domain.xml", JEUS, SAME));
    n.addAll(
        InfraCode.java(
            "java",
            "src/main/java/a/Client.java",
            "class C { RestTemplate t = new RestTemplate(); }"));
    n.addAll(
        InfraCode.python(
            "python",
            "app/fetch.py",
            "import requests\nr = requests.get(url)\nok = requests.post(url, json=b, timeout=5)\n"));
    return n;
  }

  static Infra run() {
    return Infra.of(new CodeGraph(facts(), List.of()), InfraConfig.defaults());
  }

  private static List<String> rules(Infra in) {
    return in.findings().stream()
        .map(f -> f.rule().id() + (f.variant().isEmpty() ? "" : "(" + f.variant() + ")"))
        .toList();
  }

  @Test
  void yamlFlattensListsAndDocs() {
    List<List<YamlLite.Entry>> docs = YamlLite.docs(K8S);
    assertThat(docs).hasSize(2);
    Map<String, String> m = new java.util.LinkedHashMap<>();
    docs.get(0).forEach(e -> m.put(e.path(), e.value()));
    assertThat(m)
        .containsEntry("spec.template.spec.containers[0].image", "registry.local/bank-api:1.4.2")
        .containsEntry("spec.template.spec.containers[0].env[1].value", "-Xmx1g -XX:+UseG1GC")
        .containsEntry("spec.template.spec.containers[1].name", "sidecar")
        .containsEntry("spec.template.spec.containers[0].resources.limits.memory", "1Gi");
    assertThat(YamlLite.flat("a: 'x # y' # c\nb: |\n  one\n  two\nc: 3\n"))
        .extracting(YamlLite.Entry::value)
        .containsExactly("x # y", "one\ntwo", "3");
  }

  @Test
  void unitsReadQuantitiesAndDurations() {
    assertThat(InfraUnits.megabytes("1Gi")).isEqualTo(1024);
    assertThat(InfraUnits.megabytes("512Mi")).isEqualTo(512);
    assertThat(InfraUnits.xmx("-Xms1g -Xmx2g")).isEqualTo(2048);
    assertThat(InfraUnits.millis("30s", "ms")).isEqualTo(30_000L);
    assertThat(InfraUnits.millis("1800", "s")).isEqualTo(1_800_000L);
    assertThat(InfraUnits.millis("PT1M", "ms")).isEqualTo(60_000L);
    assertThat(InfraUnits.millis("-1", "ms")).isEqualTo(-1L);
  }

  @Test
  void dockerfileLastStageAndSecretsFromAllStages() {
    CodeNode d = InfraFiles.scan("app/Dockerfile", DOCKERFILE).get(0);
    assertThat(d.attributes())
        .containsEntry(InfraFact.IMAGE, "eclipse-temurin:latest")
        .containsEntry(InfraFact.XMX, "900")
        .containsEntry(InfraFact.JAVA, "true")
        .doesNotContainKey(InfraFact.USER);
    assertThat(d.attributes().get(InfraFact.SECRETS))
        .contains("ARG NEXUS_TOKEN@2", "ENV DB_PASSWORD@5");
    assertThat(d.attributes().toString()).doesNotContain("s3cret").doesNotContain("abc123");
  }

  @Test
  void rulesOverAllFacts() {
    Infra in = run();
    assertThat(rules(in))
        .contains(
            "image.root(docker)",
            "image.tag(latest)",
            "secret.env(docker)",
            "secret.env(k8s)",
            "secret.env(compose)",
            "image.tag(compose)",
            "container.privilege(privileged)",
            "container.privilege(host)",
            "jvm.memory(over)",
            "replicas.single",
            "health.probe(readiness)",
            "health.probe(liveness)",
            "resources.limit(requests)",
            "resources.limit(memory)",
            "pool.size(large)",
            "pool.size(invalid)",
            "pool.size(threads)",
            "pool.wait(infinite)",
            "pool.wait(default)",
            "pool.wait(long)",
            "pool.validation",
            "pool.lifetime(infinite)",
            "pool.lifetime(evict)",
            "timeout.config(infinite)",
            "timeout.config(session)",
            "timeout.config(query)",
            "timeout.http(java)",
            "timeout.http(python)",
            "config.prod(ddl)");
    // local 프로필은 뺀다, 시간 제한 있는 requests 호출은 걸리지 않는다
    assertThat(in.skipped()).isEqualTo(1);
    assertThat(in.findings().stream().filter(f -> f.rule() == InfraRule.TIMEOUT_HTTP)).hasSize(2);
    InfraFinding over =
        in.findings().stream().filter(f -> f.variant().equals("over")).findFirst().orElseThrow();
    assertThat(over.level()).isEqualTo("높음");
    assertThat(over.certainty()).isEqualTo(Certainty.STATEMENT);
    assertThat(over.evidence()).contains("-Xmx1024m", "1024MB");
    // 사이드카는 이미지 태그 없음, 준비 프로브는 있다
    assertThat(
            in.findings().stream()
                .filter(f -> f.target().endsWith("sidecar"))
                .map(f -> f.rule().id() + "(" + f.variant() + ")"))
        .contains("image.tag(none)")
        .doesNotContain("health.probe(readiness)");
    // 비밀값은 근거에 값이 남지 않는다
    assertThat(InfraMaps.findingRows(in).toString())
        .doesNotContain("plainpw")
        .doesNotContain("s3cret");
    // dbcp 자리 표시자 풀림
    assertThat(InfraMaps.poolRows(in).toString()).contains("commons-dbcp", "20");
  }

  @Test
  void k8sNonRootClosesDockerRootAndPlaceholdersAreNotSecrets() {
    List<CodeNode> n = new ArrayList<>(InfraFiles.scan("Dockerfile", "FROM alpine:3.20\n"));
    n.addAll(
        InfraFiles.scan(
            "k.yaml",
            "apiVersion: v1\nkind: Pod\nmetadata:\n  name: p\nspec:\n  securityContext:\n    runAsNonRoot: true\n"
                + "  containers:\n  - name: c\n    image: a:1\n    env:\n    - name: GOOGLE_API_KEY\n      value: GOOGLE_API_KEY_VAL\n"
                + "    - name: DB_SECRET_NAME\n      value: prod-db\n"));
    assertThat(
            InfraFiles.scan(
                "t/templates/d.yaml", "apiVersion: v1\nkind: Pod\nspec: {{ .Values.x }}\n"))
        .isEmpty();
    Infra in = Infra.of(new CodeGraph(n, List.of()), InfraConfig.defaults());
    assertThat(rules(in))
        .doesNotContain("image.root(docker)")
        .noneMatch(r -> r.startsWith("secret.env"));
  }

  @Test
  void answerFilterAndCriteriaKeys() {
    Infra in = run();
    Map<String, Object> a = InfraMaps.answer(in, new InfraMaps.Filter("pool.wait", "", "", ""), 10);
    assertThat((List<?>) a.get("findings")).hasSize(3);
    assertThat(a.get("certaintyNote")).isNotNull();
    assertThat(InfraMaps.sheets(in)).hasSize(5);
    MriCriteria k =
        MriCriteria.parse(
            "format = sysmri-mri-criteria/1\ninfra.pool.wait.off = true\ninfra.pool.max = 300\ninfra.skip.profiles = local,prod\n",
            "t");
    Infra off = Infra.of(new CodeGraph(facts(), List.of()), InfraConfig.of(k));
    assertThat(rules(off))
        .noneMatch(r -> r.startsWith("pool.wait"))
        .doesNotContain("config.prod(ddl)");
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\ninfra.pool.nope.level = 높음\n", "t"))
        .hasMessageContaining("infra.pool.nope");
    assertThatThrownBy(
            () ->
                MriCriteria.parse(
                    "format = sysmri-mri-criteria/1\ninfra.pool.wait.level = 아주\n", "t"))
        .hasMessageContaining("중 하나");
  }
}
