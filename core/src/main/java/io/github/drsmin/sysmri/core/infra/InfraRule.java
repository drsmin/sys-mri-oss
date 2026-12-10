package io.github.drsmin.sysmri.core.infra;

import java.util.Arrays;
import java.util.List;

/**
 * 인프라·설정 점검 규칙(D-122). 소견을 낼지·확인 수준은 코드가, 중요도·끄기는 결과서 기준 파일({@code infra.<id>.level[.<갈래>]}·{@code
 * .off})이 정한다.
 */
public enum InfraRule {
  IMAGE_ROOT(
      "image.root",
      "컨테이너를 root 로 실행",
      "Dockerfile 에 USER 가 없거나 root 라서, 또는 K8s 보안 컨텍스트가 root 실행을 막지 않아 컨테이너 프로세스가 root 로 돈다. 앱 취약점 하나가 컨테이너 탈출·노드 장악으로 이어진다.",
      "Dockerfile 에 전용 사용자(USER 1000 등)를 두고, K8s 는 securityContext.runAsNonRoot: true·runAsUser 를 준다."),
  IMAGE_TAG(
      "image.tag",
      "이미지 태그 고정 안 함",
      "이미지를 latest 나 태그 없이 받는다. 배포 때마다 다른 이미지가 올라올 수 있어 재현·롤백이 안 되고, 검증하지 않은 기반 이미지가 운영에 들어간다.",
      "버전 태그(eclipse-temurin:17.0.10_7-jre)나 다이제스트(@sha256:…)로 고정하고, 기반 이미지 갱신은 변경 관리로 올린다."),
  SECRET_ENV(
      "secret.env",
      "비밀값을 환경 변수에 글자 그대로",
      "비밀번호·토큰·키를 Dockerfile ENV/ARG·K8s env value·compose environment 에 글자 그대로 적었다. 이미지 이력(docker history)·저장소·매니페스트를 볼 수 있는 사람은 누구나 본다.",
      "K8s Secret(valueFrom.secretKeyRef)·외부 비밀 저장소(Vault 등)·빌드 비밀(--secret)로 옮기고, 이미 노출된 값은 바꾼다."),
  HEALTH_PROBE(
      "health.probe",
      "준비·생존 확인 없음",
      "준비 프로브(readiness)가 없으면 기동 중이거나 DB 연결 전인 파드로 요청이 들어가고, 생존 프로브(liveness)가 없으면 멈춘(교착·메모리 부족) 프로세스를 다시 띄우지 않는다.",
      "readinessProbe 는 앱 준비(Spring Boot /actuator/health/readiness), livenessProbe 는 프로세스 생존만 보게 두고, 기동이 느리면 startupProbe 를 더한다."),
  RESOURCES_LIMIT(
      "resources.limit",
      "자원 한도·요청 없음",
      "메모리 한도(limits.memory)가 없으면 한 파드가 노드 메모리를 다 써 다른 파드까지 쫓겨나고, 요청(requests)이 없으면 스케줄러가 자리를 모른 채 배치해 혼잡한 노드에 몰린다.",
      "실측 사용량으로 requests 를 잡고 memory limits 를 둔다(JVM 이면 힙 + 메타스페이스·스레드·직접 메모리 여유)."),
  CONTAINER_PRIVILEGE(
      "container.privilege",
      "특권·호스트 자원 사용",
      "privileged·allowPrivilegeEscalation: true·hostNetwork·hostPID·hostPath·network_mode: host 는 컨테이너 격리를 풀어 호스트 자원에 바로 닿는다.",
      "꼭 필요한 권한(capabilities)만 더하고, 호스트 경로 대신 볼륨·PVC, 호스트 네트워크 대신 서비스·포트를 쓴다."),
  JVM_MEMORY(
      "jvm.memory",
      "JVM 힙과 컨테이너 메모리 한도가 맞지 않다",
      "-Xmx 가 컨테이너 메모리 한도에 가깝거나 넘으면 힙 밖 메모리(메타스페이스·스레드 스택·직접 버퍼)를 더해 한도를 넘어 OOMKilled 로 죽는다. 힙 설정이 없으면 JVM 은 한도의 25% 만 힙으로 써 메모리를 놀린다. 컨테이너 인식을 끄면 노드 전체 메모리를 기준으로 잡는다.",
      "힙은 -XX:MaxRAMPercentage=60~75 로 한도에 비례해 잡거나, -Xmx 를 한도의 70~80% 아래로 두고(기준 infra.jvm.heap.ratio), -XX:-UseContainerSupport 는 뺀다."),
  REPLICAS_SINGLE(
      "replicas.single",
      "복제본 하나",
      "Deployment·StatefulSet 복제본이 1 이고 자동 확장(HPA)도 없어, 그 파드가 재시작·노드 교체·배포되는 동안 서비스가 멈춘다.",
      "복제본 2 이상과 PodDisruptionBudget, 노드 분산(topologySpreadConstraints)을 두거나 HPA 로 최소 2 를 잡는다."),
  POOL_SIZE(
      "pool.size",
      "커넥션 풀 크기",
      "풀 최대가 너무 크면(기준 infra.pool.max) 서버 수 × 최대가 DB 세션 한도를 넘고 DB 가 문맥 전환으로 느려진다. 최소 유휴가 최대보다 크면 설정이 틀렸다. WAS 스레드가 풀보다 훨씬 많으면(기준 infra.pool.threads.ratio) 요청 스레드가 연결을 기다리며 쌓인다.",
      "DB 세션 한도 ÷ 서버 수 안에서 실측 동시 사용량에 맞추고(대개 수십 이하), 스레드 수와 함께 조정한다."),
  POOL_WAIT(
      "pool.wait",
      "커넥션 대기 시간 제한 없음·김",
      "풀이 다 찼을 때 연결을 기다리는 시간이 없거나(maxWait -1·0, commons-dbcp·dbcp2 기본 -1, c3p0 기본 0) 길면, DB 가 느려질 때 요청 스레드가 끝없이 묶여 WAS 전체가 멈춘다(장애 전파).",
      "maxWait(connectionTimeout)를 수 초~30초(기준 infra.pool.wait.seconds)로 두고, 시간 초과는 빨리 실패시켜 상위에서 처리한다."),
  POOL_VALIDATION(
      "pool.validation",
      "연결 검증 없음",
      "검증 쿼리·대여 시 검사가 없는 풀(commons-dbcp 1·Tomcat JDBC·c3p0·JEUS·WebLogic 기본)은 DB 재기동·방화벽이 끊은 죽은 연결을 그대로 내줘 첫 요청이 오류로 끝난다.",
      "validationQuery(select 1 from dual)와 testOnBorrow 또는 testWhileIdle, JEUS check-query, WebLogic test-connections-on-reserve 를 켠다."),
  POOL_LIFETIME(
      "pool.lifetime",
      "연결 수명·유휴 점검",
      "연결 수명이 무한(Hikari maxLifetime 0)이거나 방화벽·DB 유휴 끊김 시간(기준 infra.firewall.idle.minutes)보다 길면, 오래 쉰 연결이 중간 장비에서 끊겨 다음 사용 때 오류·대기가 난다. 유휴 연결 정리(evictor)가 없어도 같다.",
      "maxLifetime 을 방화벽 유휴 시간보다 몇 분 짧게, dbcp 는 timeBetweenEvictionRunsMillis·minEvictableIdleTimeMillis·testWhileIdle 을 둔다."),
  TIMEOUT_CONFIG(
      "timeout.config",
      "서버·세션·문장 시간 제한",
      "연결·읽기 시간 제한이 0·-1(무한)이면 느린 상대가 스레드를 끝없이 잡는다. 세션 시간이 무한이거나 길면 세션이 메모리에 쌓이고 탈취된 세션이 오래 산다. DB 를 쓰는데 문장·트랜잭션 시간 제한이 어디에도 없으면 잠금 대기·느린 SQL 이 요청을 끝없이 붙든다.",
      "외부 호출·서버 연결은 수 초~수십 초, 세션은 업무 기준(기준 infra.session.minutes), 문장은 MyBatis defaultStatementTimeout·spring.transaction.default-timeout 으로 상한을 둔다."),
  TIMEOUT_HTTP(
      "timeout.http",
      "HTTP 클라이언트 시간 제한 없음",
      "시간 제한 없이 만든 HTTP 클라이언트(new RestTemplate()·HttpURLConnection·java.net.http·requests 의 timeout 없는 호출)는 상대가 응답하지 않으면 스레드가 끝없이 기다린다. 대외 연계 하나가 느려지면 WAS 스레드가 바닥나 전체 장애가 된다.",
      "연결·읽기 시간 제한을 꼭 준다(RestTemplateBuilder.setConnectTimeout·setReadTimeout, requests.get(url, timeout=(3, 10))). 대외 연계는 회로 차단기(Resilience4j)도 검토한다."),
  CONFIG_PROD(
      "config.prod",
      "운영에 남으면 위험한 설정",
      "spring.jpa.hibernate.ddl-auto 가 create·update 면 기동할 때 운영 스키마를 바꾸거나 지운다. show-sql 은 모든 SQL 을 표준 출력에 남겨 성능을 깎고 값이 로그로 샌다.",
      "운영 프로필은 ddl-auto: none(또는 validate)·show-sql: false 로 두고, 스키마 변경은 Flyway·Liquibase·DBA 배포로 한다.");

  private final String id;
  private final String title;
  private final String why;
  private final String advice;

  InfraRule(String id, String title, String why, String advice) {
    this.id = id;
    this.title = title;
    this.why = why;
    this.advice = advice;
  }

  public String id() {
    return id;
  }

  public String title() {
    return title;
  }

  public String why() {
    return why;
  }

  public String advice() {
    return advice;
  }

  public static InfraRule of(String id) {
    for (InfraRule r : values()) {
      if (r.id.equals(id)) {
        return r;
      }
    }
    throw new IllegalArgumentException(
        "모르는 인프라 규칙: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(InfraRule::id).toList();
  }
}
