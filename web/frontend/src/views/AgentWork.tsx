// 에이전트 작업(D-152): 코드 에이전트에게 줄 것을 한 화면에 — 지침 파일(AGENTS.md·CLAUDE.md)과 작업 카드(작업 지시서 D-125).
// 화면 안 탭은 AGENT_TABS 표 한 곳에 둔다. 다음 단계(작업 단위 프롬프트 묶음·현대화 브리프)는 여기에 한 줄씩 더한다.
import { tr } from "../i18n";
import { useState } from "react";
import { guide, guideDownloadUrl, type GuideFile } from "../agentWork";
import { go } from "../router";
import { Card, EmptyState, Status, useLoad } from "../ui";
import { MarkdownLite } from "../components/MarkdownLite";
import { Tile } from "./Size";
import { AgentTasks, type TaskFilter } from "./AgentTasks";
import { AgentPrompts } from "./AgentPrompts";
import { AgentBriefs } from "./AgentBriefs";

export type AgentTab = "guide" | "tasks" | "prompts" | "briefs";

/** 화면 안 탭 — 뒤 단계는 여기에 더한다. */
const AGENT_TABS: { key: AgentTab; label: string; blurb: string }[] = [
  { key: "guide", label: tr("지침 파일"), blurb: tr("리포 루트에 두면 코드 에이전트가 먼저 읽는 파일 — 구조·거래 흐름·위험 구역·빌드/시험·건드리지 않을 곳") },
  { key: "tasks", label: tr("작업 카드"), blurb: tr("분석 소견을 고칠 순서대로 작업 하나씩 — 카드마다 붙여 넣을 프롬프트와 판단 기록") },
  { key: "prompts", label: tr("프롬프트 묶음"), blurb: tr("거래별·소견별로 에이전트에 하나씩 맡길 Markdown — 목표·관련 파일·회귀 테스트·완료 기준, zip 으로 한 번에") },
  { key: "briefs", label: tr("현대화 브리프"), blurb: tr("거래 하나를 Boot 3 로 옮기는 지침서 — 지금 구조·바꿀 것·목표 구조·이 거래 원문으로 만든 전후 예시·순서·완료 기준") },
];

export function AgentWork({ tab, file, filter }: { tab?: string; file?: string; filter: TaskFilter & { unit?: string } }) {
  const cur = AGENT_TABS.find((t) => t.key === tab) ?? AGENT_TABS[0];
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <h1 className="title">{tr("에이전트 작업")}</h1>
        <div className="seg">
          {AGENT_TABS.map((t) => (
            <button key={t.key} className={t.key === cur.key ? "on" : undefined} onClick={() => go("agent", { tab: t.key })}>
              {t.label}
            </button>
          ))}
        </div>
        <span className="muted small">{cur.blurb}</span>
      </div>
      {cur.key === "guide" && <GuideTab file={file === "claude" ? "claude" : "agents"} />}
      {cur.key === "tasks" && <AgentTasks filter={filter} />}
      {cur.key === "prompts" && <AgentPrompts filter={{ unit: filter.unit, level: filter.level, q: filter.q, id: filter.id }} />}
      {cur.key === "briefs" && <AgentBriefs filter={{ q: filter.q, id: filter.id }} />}
    </div>
  );
}

const NO_TOUCH_LABEL: Record<string, string> = {
  output: tr("산출물"),
  secret: tr("비밀값"),
  codes: tr("거래코드"),
  schema: tr("테이블"),
  urls: tr("URL"),
};

function GuideTab({ file }: { file: GuideFile }) {
  const data = useLoad("guide:" + file, () => guide(file));
  const [raw, setRaw] = useState(false);
  const [copied, setCopied] = useState(false);
  const d = data.data;
  const copy = () => {
    if (!d) return;
    navigator.clipboard?.writeText(d.markdown).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  };
  const anchor = (h: string) => "g-" + h.replace(/[^\w\uac00-\ud7a3]+/g, "-");
  return (
    <>
      <Status state={data} />
      {d && (
        <div className="kpis">
          <Tile label={tr("고칠 소견")} value={String(d.openTotal)} note={tr("높음 {0}", { "0": d.high })} tone={d.high > 0 ? "warn" : undefined} />
          <Tile
            label={tr("빌드·시험 명령")}
            value={String(d.commands.length)}
            note={d.commands.length === 0 ? tr("못 찾음 — 사람이 적는 곳에") : d.measured ? tr("원문 빌드 파일에서") : tr("원문 없이 짐작")}
          />
          <Tile
            label={tr("건드리지 않을 곳")}
            value={String(Object.keys(d.noTouch).length)}
            note={Object.entries(d.noTouch).map(([k, n]) => `${NO_TOUCH_LABEL[k] ?? k} ${n}`).join(" · ") || "—"}
          />
          <Tile label={tr("위험 구역")} value={String(d.hotspots + d.hard)} note={tr("소견 몰린 파일 {0} · 어려운 거래 {1}", { "0": d.hotspots, "1": d.hard })} />
        </div>
      )}
      {d && (
        <div className="cols main-side">
          <Card
            title={tr("{file} 미리 보기", { file: d.file })}
            right={
              <div className="toolbar wrap">
                <div className="seg">
                  {(["agents", "claude"] as GuideFile[]).map((f) => (
                    <button key={f} className={f === file ? "on" : undefined} onClick={() => go("agent", { tab: "guide", file: f })}>
                      {f === "agents" ? "AGENTS.md" : "CLAUDE.md"}
                    </button>
                  ))}
                </div>
                <button className="small" onClick={() => setRaw(!raw)}>
                  {raw ? tr("보기 좋게") : tr("원문")}
                </button>
                <button className="small" onClick={copy}>
                  {copied ? tr("복사됨") : tr("복사")}
                </button>
                <a className="button" href={guideDownloadUrl(file)} download={d.file}>
                  {tr("내려받기")}
                </a>
              </div>
            }
          >
            {raw ? <pre className="md-raw tall">{d.markdown}</pre> : <MarkdownLite text={d.markdown} id={anchor} />}
          </Card>
          <div className="stack-v">
            <Card title={tr("목차")}>
              <ol className="toc small">
                {d.sections.map((s) => (
                  <li key={s}>
                    <a
                      href={"#g"}
                      onClick={(e) => {
                        e.preventDefault();
                        document.getElementById(anchor(s))?.scrollIntoView({ behavior: "smooth", block: "start" });
                      }}
                    >
                      {s.replace(/^\d+\.\s*/, "")}
                    </a>
                  </li>
                ))}
              </ol>
              <div className="muted small">{tr("{n}줄", { n: d.lines })}</div>
            </Card>
            <Card title={tr("쓰는 법")}>
              <ol className="small">
                <li>{tr("내려받아 저장소 맨 위(루트)에 둔다. AGENTS.md 는 대부분의 코드 에이전트가, CLAUDE.md 는 Claude Code 가 읽는다.")}</li>
                <li>{tr("팀 규칙은 맨 아래 \"사람이 적는 곳\" 에 적는다. sysmri agent-guide 로 다시 만들어도 그 부분은 남는다.")}</li>
                <li>{tr("소견을 고칠 때는 \"작업 카드\" 탭에서 카드 하나씩 프롬프트를 복사해 맡긴다.")}</li>
              </ol>
            </Card>
          </div>
        </div>
      )}
      {d && d.markdown.length === 0 && <EmptyState title={tr("지침 파일을 만들지 못했다")} />}
    </>
  );
}
