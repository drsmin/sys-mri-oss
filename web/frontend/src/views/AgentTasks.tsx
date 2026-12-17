// 작업 카드(D-152): 작업 지시서(D-125)를 웹에서 — 분야·중요도·상태로 거르고, 카드마다 프롬프트 복사·판단 기록, 지난 스냅샷과 견줘 해소 표시.
import { ko, tr } from "../i18n";
import { useEffect, useState } from "react";
import { api, WriteError } from "../api";
import { decide, fixPlan, pick, splitDecision, type FixPlanAnswer, type FixTask } from "../agentWork";
import { go } from "../router";
import { Card, EmptyState, Loc, Status, useLoad } from "../ui";
import { LEVELS } from "./Findings";
import { Tile } from "./Size";

export interface TaskFilter {
  area?: string;
  level?: string;
  prev?: string;
  status?: string;
  q?: string;
  id?: string;
}

const AREA_LABEL: Record<string, string> = {
  sast: tr("코드 보안"),
  privacy: tr("개인정보"),
  vuln: tr("라이브러리 취약점"),
  sql: tr("SQL 튜닝"),
  batch: tr("배치"),
  infra: tr("인프라"),
  quality: tr("품질"),
  agent: tr("LLM 에이전트"),
};

const STATUS_LABEL: Record<string, string> = {
  new: tr("새로"),
  open: tr("남음"),
  changed: tr("근거 바뀜"),
  decided: tr("판단 끝남"),
  human: tr("사람 확인 대기"),
};

const LEVEL_TONE: Record<string, string> = { [ko("높음")]: "sev-HIGH", [ko("중간")]: "sev-MEDIUM", [ko("참고")]: "sev-LOW" };
const KINDS = [ko("오탐"), ko("받아들임"), ko("사람 확인 필요"), ko("못 고침")];

interface Snapshots {
  current: string;
  defaultBase: string | null;
  snapshots: { id: string; current: boolean }[];
}

export function AgentTasks({ filter }: { filter: TaskFilter }) {
  const { area, level, prev, status, q, id } = filter;
  const [version, setVersion] = useState(0);
  const data = useLoad(`plan:${area}:${level}:${prev}:${version}`, () => fixPlan({ area, level, prev }));
  const snaps = useLoad("snapshots", () => api<Snapshots>("snapshots"));
  const [text, setText] = useState(q ?? "");
  useEffect(() => setText(q ?? ""), [q]);
  const nav = (o: TaskFilter) => go("agent", { tab: "tasks", area, level, prev, status, q, id, ...o });
  const d = data.data;
  const shown = d ? pick(d.tasks, status ?? "", q ?? "") : [];
  const sel = d?.tasks.find((t) => t.id === id);
  const others = (snaps.data?.snapshots ?? []).filter((s) => !s.current);
  return (
    <>
      <Status state={data} />
      {d && <Kpis d={d} />}
      {d && (
        <div className={`cols main-side ${sel ? "" : "idle"}`}>
          <Card
            title={tr("작업 {n}", { n: shown.length }) + (shown.length !== d.tasks.length ? ` / ${d.tasks.length}` : "")}
            right={
              <form
                className="toolbar wrap"
                onSubmit={(e) => {
                  e.preventDefault();
                  nav({ q: text.trim() || undefined });
                }}
              >
                <select aria-label={tr("분야")} value={area ?? ""} onChange={(e) => nav({ area: e.target.value || undefined, id: undefined })}>
                  <option value="">{tr("분야 전부")}</option>
                  {Object.entries(d.summary.byArea).map(([a, n]) => (
                    <option key={a} value={a}>
                      {AREA_LABEL[a] ?? a} ({n})
                    </option>
                  ))}
                </select>
                <select aria-label={tr("중요도")} value={level ?? ""} onChange={(e) => nav({ level: e.target.value || undefined, id: undefined })}>
                  <option value="">{tr("중요도 전부")}</option>
                  {LEVELS.map((l) => (
                    <option key={l} value={l}>
                      {tr(l)} {tr("이상")}
                    </option>
                  ))}
                </select>
                <select aria-label={tr("상태")} value={status ?? ""} onChange={(e) => nav({ status: e.target.value || undefined })}>
                  <option value="">{tr("상태 전부")}</option>
                  <option value="todo">{tr("고칠 일")}</option>
                  {Object.entries(STATUS_LABEL).map(([k, l]) => (
                    <option key={k} value={k}>
                      {l}
                    </option>
                  ))}
                </select>
                <select aria-label={tr("견줄 스냅샷")} title={tr("견줄 스냅샷 — 그 뒤로 사라진 작업이 해소")} value={prev ?? ""} onChange={(e) => nav({ prev: e.target.value || undefined })}>
                  <option value="">{snaps.data?.defaultBase ? tr("지난 분석과 견줌") : tr("견주지 않음")}</option>
                  <option value="none">{tr("견주지 않음")}</option>
                  {others.map((s) => (
                    <option key={s.id} value={s.id}>
                      {tr("{id} 과 견줌", { id: s.id })}
                    </option>
                  ))}
                </select>
                <input value={text} onChange={(e) => setText(e.target.value)} placeholder={tr("ID·파일·근거 낱말")} />
                <button type="submit">{tr("거르기")}</button>
              </form>
            }
          >
            {d.tasks.length === 0 ? (
              <EmptyState icon="✓" title={tr("고칠 작업이 없다")} hint={tr("분석 소견이 없거나 거르기에 걸린 것이 없다.")} />
            ) : (
              <TaskTable tasks={shown} selected={id} onPick={(t) => nav({ id: t.id === id ? undefined : t.id })} />
            )}
          </Card>
          {sel ? (
            <TaskDetail key={sel.id} t={sel} d={d} onSaved={() => setVersion((v) => v + 1)} />
          ) : (
            <Card title={tr("카드")}>
              <div className="muted small">{tr("왼쪽에서 작업을 고르면 프롬프트·판단 기록이 여기 보인다.")}</div>
            </Card>
          )}
        </div>
      )}
      {d && d.resolved.length > 0 && (
        <details className="card">
          <summary>{tr("해소된 작업 {n} — {prev} 뒤로 사라진 것", { n: d.resolved.length, prev: d.previousSnapshot ?? "" })}</summary>
          <ul className="small">
            {d.resolved.map((r) => (
              <li key={r.id}>
                <span className="badge low">{tr("해소")}</span> <span className="mono">{r.id}</span> {r.title} · <span className="mono muted">{r.location}</span>
              </li>
            ))}
          </ul>
        </details>
      )}
    </>
  );
}

function Kpis({ d }: { d: FixPlanAnswer }) {
  const s = d.summary;
  const high = s.byLevel?.[ko("높음")] ?? 0;
  return (
    <div className="kpis">
      <Tile label={tr("고칠 일")} value={String(s.open)} note={LEVELS.map((l) => `${tr(l)} ${s.byLevel?.[l] ?? 0}`).join(" · ")} tone={high > 0 ? "warn" : undefined} />
      <Tile label={tr("판단")} value={String(s.decided + s.human)} note={tr("판단 끝남 {0} · 사람 확인 대기 {1}", { "0": s.decided, "1": s.human })} />
      <Tile
        label={tr("지난 스냅샷 대비")}
        value={s.previous ? String(s.previous.resolved) : "—"}
        note={s.previous ? tr("해소 · 새로 {0} · 근거 바뀜 {1} ({2})", { "0": s.previous.new, "1": s.previous.changed, "2": d.previousSnapshot ?? "" }) : tr("견줄 스냅샷을 고르면 해소가 보인다")}
      />
      <Tile label={tr("판단 기록")} value={d.decisions.writable ? tr("켜짐") : tr("보기만")} note={d.decisions.file ?? d.decisions.hint ?? ""} />
    </div>
  );
}

function TaskTable({ tasks, selected, onPick }: { tasks: FixTask[]; selected?: string; onPick: (t: FixTask) => void }) {
  if (tasks.length === 0) return <div className="muted small">{tr("맞는 작업이 없다.")}</div>;
  return (
    <div className="table-wrap tall">
      <table className="grid compact findings">
        <thead>
          <tr>
            <th>{tr("중요도")}</th>
            <th>{tr("작업")}</th>
            <th>{tr("위치")}</th>
          </tr>
        </thead>
        <tbody>
          {tasks.map((t) => (
            <tr key={t.id} className={`clickable ${t.id === selected ? "selected" : ""}`} onClick={() => onPick(t)}>
              <td className="nowrap">
                <span className={`badge ${LEVEL_TONE[t.level] ?? ""}`}>{tr(t.level)}</span>
                <div className={`small ${t.certainty.startsWith(ko("확정")) ? "cert-sure" : "cert-guess"}`}>{tr(t.certainty)}</div>
              </td>
              <td className="finding-title">
                {t.status && t.status !== "open" && <span className={`badge st-${t.status}`}>{STATUS_LABEL[t.status] ?? t.status}</span>} {t.title}
                <div className="muted small mono">
                  {AREA_LABEL[t.area] ?? t.area} · {t.id}
                </div>
              </td>
              <td className="nowrap" onClick={(e) => e.stopPropagation()}>
                {t.path ? <Loc location={t.line > 0 ? `${t.path}:${t.line}` : t.path} title={t.title} /> : <span className="muted">—</span>}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function TaskDetail({ t, d, onSaved }: { t: FixTask; d: FixPlanAnswer; onSaved: () => void }) {
  const [shownKind, shownWhy] = splitDecision(t.decision);
  const [kind, setKind] = useState(KINDS.find((k) => k === shownKind || tr(k) === shownKind) ?? "");
  const [why, setWhy] = useState(shownWhy);
  const [msg, setMsg] = useState<string>();
  const [copied, setCopied] = useState(false);
  const copy = () =>
    navigator.clipboard?.writeText(t.prompt ?? "").then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  const save = (k: string) =>
    decide({ id: t.id, kind: k, reason: why, version: d.decisions.version }).then(
      () => {
        setMsg(k ? tr("적었다") : tr("지웠다"));
        onSaved();
      },
      (e: WriteError) => setMsg(e.conflict ? tr("그사이 다른 판단이 적혔다 — 새로 불러온다") : e.message),
    );
  return (
    <div className="stack-v">
      <Card title={t.title} right={<span className={`badge ${LEVEL_TONE[t.level] ?? ""}`}>{tr(t.level)}</span>}>
        <dl className="kv small">
          <dt>{tr("ID")}</dt>
          <dd className="mono">{t.id}</dd>
          <dt>{tr("위치")}</dt>
          <dd>{t.path ? <Loc location={t.line > 0 ? `${t.path}:${t.line}` : t.path} title={t.title} /> : "—"}</dd>
          {t.anchor && (
            <>
              <dt>{tr("찾을 줄")}</dt>
              <dd className="mono breakable">{t.anchor}</dd>
            </>
          )}
          <dt>{tr("근거")}</dt>
          <dd className="breakable">{t.evidence}</dd>
          <dt>{tr("왜 문제")}</dt>
          <dd>{t.why}</dd>
          <dt>{tr("수정 방향")}</dt>
          <dd>{t.advice}</dd>
          <dt>{tr("확인")}</dt>
          <dd className="mono breakable">{t.verify.cli}</dd>
        </dl>
      </Card>
      <Card
        title={tr("프롬프트")}
        right={
          <button className="small" onClick={copy} disabled={!t.prompt}>
            {copied ? tr("복사됨") : tr("프롬프트 복사")}
          </button>
        }
      >
        <pre className="md-raw prompt">{t.prompt}</pre>
      </Card>
      <Card title={tr("판단")}>
        {t.decision && <div className="small">{tr("지금: {d}", { d: t.decision })}</div>}
        {d.decisions.writable ? (
          <div className="stack-v">
            <div className="toolbar wrap">
              <select aria-label={tr("판단")} value={kind} onChange={(e) => setKind(e.target.value)}>
                <option value="">{tr("판단 고르기")}</option>
                {KINDS.map((k) => (
                  <option key={k} value={k}>
                    {tr(k)}
                  </option>
                ))}
              </select>
              <input value={why} onChange={(e) => setWhy(e.target.value)} placeholder={tr("이유")} className="grow" />
            </div>
            <div className="toolbar">
              <button disabled={!kind} onClick={() => save(kind)}>
                {tr("적기")}
              </button>
              {t.decision && (
                <button className="small" onClick={() => save("")}>
                  {tr("판단 지우기")}
                </button>
              )}
              {msg && <span className="muted small">{msg}</span>}
            </div>
            <div className="muted small">{tr("오탐·받아들임은 판단 끝남, 사람 확인 필요·못 고침은 사람 확인 대기로 남는다. 같은 파일을 fix-plan --decisions 로도 쓴다.")}</div>
          </div>
        ) : (
          <div className="muted small">{d.decisions.hint}</div>
        )}
      </Card>
    </div>
  );
}
