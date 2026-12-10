package io.github.drsmin.sysmri.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * LLM 생성기(FR-54, D-027). 첫 시도는 브리프를, 다음 시도는 에이전트가 준 피드백(컴파일 오류·원본과 다른 케이스)을 같은 대화에 이어 보낸다 — 모델이 자기
 * 지난 답을 보고 고친다. 응답의 {@code <file>} 블록을 지난 시도 파일 위에 덮어 쓴다(바뀐 파일만 내도 된다). 통과 판정은 하지 않는다.
 *
 * <p>녹화: {@code transcript} 폴더에 시도마다 {@code attempt-n/}(풀어 낸 파일 전부)·{@code
 * attempt-n.response.md}(응답 원문)· {@code attempt-n.usage.json} 을 남긴다. 그 폴더를 {@link
 * DirectoryGenerator} 에 주면 LLM 없이 같은 시도를 다시 돌린다.
 */
public final class LlmGenerator implements CodeGenerator {

  /** 시도마다 같은 시스템 지시(캐시 대상). 대상 스택·검증 규칙은 브리프의 "생성 규칙"에 있다. */
  static final String SYSTEM =
      String.join(
          "\n",
          "당신은 은행 레거시 Java 거래를 같은 동작의 현대 코드로 옮기는 개발자다.",
          "브리프의 특성 케이스는 원본을 실제로 돌려 얻은 결과다. 새 코드는 모든 케이스에서 같은 결과를 내야 하고, 검증은 자동으로 한다.",
          "원본 소스가 정답이다: SQL 의 고정 조건·정렬, 서비스의 trim·기본값·오류 코드 같은 업무 규칙을 빠뜨리지 않는다.",
          "응답은 파일 블록만 낸다. 파일마다 <file path=\"src/main/java/…\"> 와 </file> 로 감싸고, 블록 밖에는 가정이나 메모를 짧게만 쓴다.",
          "피드백을 받으면 원인을 고친 파일만 다시 내도 된다(같은 경로는 덮어 쓴다). 컴파일 오류가 있으면 그것부터 고친다.");

  private final ChatModel model;
  private final Path transcript;
  private final String system;
  private final List<ChatTurn> turns = new ArrayList<>();
  private final Map<String, String> files = new LinkedHashMap<>();

  /**
   * @param model 부를 모델
   * @param transcript 녹화 폴더. null 이면 남기지 않는다
   */
  public LlmGenerator(ChatModel model, Path transcript) {
    this(model, transcript, SYSTEM);
  }

  /**
   * @param system 시스템 지시 — 거래가 아닌 일(채널 업그레이드 보정 {@link ChannelRepair#SYSTEM} 등)에 쓸 때
   */
  public LlmGenerator(ChatModel model, Path transcript, String system) {
    this.model = model;
    this.transcript = transcript;
    this.system = system;
  }

  @Override
  public Optional<GeneratedCode> generate(GenerationRequest request) throws IOException {
    if (request.attempt() == 1) {
      turns.clear();
      files.clear();
      turns.add(ChatTurn.user(request.brief()));
    } else {
      turns.add(ChatTurn.user(feedbackTurn(request)));
    }
    ChatReply reply = model.reply(system, List.copyOf(turns));
    turns.add(ChatTurn.assistant(reply.text()));
    Map<String, String> parsed = FileBlocks.parse(reply.text());
    files.putAll(parsed);
    record(request.attempt(), reply);
    if (reply.refused()) {
      return Optional.empty();
    }
    String note =
        model.name()
            + " · 응답 파일 "
            + parsed.size()
            + "개 · 출력 "
            + reply.outputTokens()
            + " 토큰"
            + (reply.truncated() ? " · 출력 상한에 걸려 잘림" : "");
    return Optional.of(new GeneratedCode(files, note));
  }

  static String feedbackTurn(GenerationRequest r) {
    return "시도 " + (r.attempt() - 1) + " 를 검증했더니 통과하지 못했다. 원인을 찾아 고친 파일을 다시 낸다.\n\n" + r.feedback();
  }

  private void record(int n, ChatReply reply) throws IOException {
    if (transcript == null) {
      return;
    }
    Path dir = transcript.resolve("attempt-" + n);
    for (Map.Entry<String, String> e : files.entrySet()) {
      Path f = dir.resolve(e.getKey()).normalize();
      if (!f.startsWith(dir)) {
        throw new IllegalArgumentException("생성 파일 경로가 폴더 밖을 가리킨다: " + e.getKey());
      }
      Files.createDirectories(f.getParent());
      Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
    }
    Files.createDirectories(transcript);
    Files.writeString(
        transcript.resolve("attempt-" + n + ".response.md"), reply.text(), StandardCharsets.UTF_8);
    Map<String, Object> usage = new LinkedHashMap<>();
    usage.put("model", reply.model());
    usage.put("stopReason", reply.stopReason());
    usage.put("inputTokens", reply.inputTokens());
    usage.put("cacheReadTokens", reply.cacheReadTokens());
    usage.put("outputTokens", reply.outputTokens());
    Files.writeString(
        transcript.resolve("attempt-" + n + ".usage.json"),
        AgentJson.write(usage) + "\n",
        StandardCharsets.UTF_8);
  }

  @Override
  public String name() {
    return "llm:" + model.name();
  }
}
