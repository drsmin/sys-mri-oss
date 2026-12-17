// 프롬프트 묶음(D-155): 거래별·소견별로 코드 에이전트에 하나씩 붙여 넣을 Markdown — 미리 보기·복사·md 하나 또는 zip 묶음 내려받기.
import { ko, tr } from "../i18n";
import { useEffect, useState } from "react";
import { pickPrompts, promptUrl, prompts, promptsZipUrl, type PromptRow, type PromptUnit } from "../agentWork";
import { go } from "../router";
import { Card, EmptyState, Status, useLoad } from "../ui";
import { MarkdownLite } from "../components/MarkdownLite";
import { LEVELS } from "./Findings";
import { Tile } from "./Size";

export interface PromptFilter {
  unit?: string;
  level?: string;
  q?: string;
  id?: string;
}

const LEVEL_TONE: Record<string, string> = { [ko("높음")]: "sev-HIGH", [ko("중간")]: "sev-MEDIUM", [ko("참고")]: "sev-LOW" };

export function AgentPrompts({ filter }: { filter: PromptFilter }) {
  const unit: PromptUnit = filter.unit === "finding" ? "finding" : "transaction";
  const { level, q, id } = filter;
  const data = useLoad(`prompts:${unit}:${level}`, () => prompts({ unit, level }));
  const [text, setText] = useState(q ?? "");
  useEffect(() => setText(q ?? ""), [q]);
  const nav = (o: PromptFilter) => go("agent", { tab: "prompts", unit, level, q, id, ...o });
  const d = data.data;
  const shown = d ? pickPrompts(d.prompts, q ?? "") : [];
  const sel = shown.find((p) => p.id === id) ?? shown[0];
  return (
    <>
      <Status state={data} />
      {d && (
        <div className="kpis">
          <Tile label={tr("거래별 프롬프트")} value={String(d.summary.transactions)} note={tr("그 거래 경로의 소견을 한 번에")} />
          <Tile
            label={tr("AS-IS 회귀 테스트")}
            value={unit === "transaction" ? String(d.summary.withAsis) : "—"}
            note={unit === "transaction" ? tr("있는 거래 — 없으면 asis-tests 로 먼저 고정") : tr("거래별에서 본다")}
            tone={unit === "transaction" && d.summary.withAsis < d.summary.transactions ? "warn" : undefined}
          />
          <Tile label={tr("소견별 프롬프트")} value={String(d.summary.findings)} note={tr("고칠 소견 하나씩(판단 끝난 것 뺌)")} />
          <Tile label={tr("묶음")} value="zip" note={tr("README·prompts.json·md 전부")} />
        </div>
      )}
      {d && (
        <div className="cols main-side">
          <Card
            title={tr("프롬프트 {n}", { n: shown.length }) + (shown.length !== d.prompts.length ? ` / ${d.prompts.length}` : "")}
            right={
              <form
                className="toolbar wrap"
                onSubmit={(e) => {
                  e.preventDefault();
                  nav({ q: text.trim() || undefined, id: undefined });
                }}
              >
                <div className="seg">
                  {(["transaction", "finding"] as PromptUnit[]).map((u) => (
                    <button type="button" key={u} className={u === unit ? "on" : undefined} onClick={() => nav({ unit: u, id: undefined })}>
                      {u === "transaction" ? tr("거래별") : tr("소견별")}
                    </button>
                  ))}
                </div>
                <select aria-label={tr("중요도")} value={level ?? ""} onChange={(e) => nav({ level: e.target.value || undefined, id: undefined })}>
                  <option value="">{tr("중요도 전부")}</option>
                  {LEVELS.map((l) => (
                    <option key={l} value={l}>
                      {tr(l)} {tr("이상")}
                    </option>
                  ))}
                </select>
                <input value={text} onChange={(e) => setText(e.target.value)} placeholder={tr("ID·거래·파일 낱말")} />
                <button type="submit">{tr("거르기")}</button>
                <a className="button" href={promptsZipUrl({ level })} download>
                  {tr("묶음 zip 내려받기")}
                </a>
              </form>
            }
          >
            {d.prompts.length === 0 ? (
              <EmptyState icon="✓" title={tr("만들 프롬프트가 없다")} hint={tr("고칠 소견이 없거나 거르기에 걸린 것이 없다.")} />
            ) : (
              <PromptTable rows={shown} selected={sel?.id} onPick={(p) => nav({ id: p.id })} />
            )}
          </Card>
          {sel ? <PromptView key={sel.kind + sel.id} p={sel} /> : <Card title={tr("미리 보기")}>{tr("왼쪽에서 프롬프트를 고른다.")}</Card>}
        </div>
      )}
    </>
  );
}

function PromptTable({ rows, selected, onPick }: { rows: PromptRow[]; selected?: string; onPick: (p: PromptRow) => void }) {
  if (rows.length === 0) return <div className="muted small">{tr("맞는 프롬프트가 없다.")}</div>;
  return (
    <div className="table-wrap tall">
      <table className="grid compact findings">
        <thead>
          <tr>
            <th>{tr("중요도")}</th>
            <th>{tr("프롬프트")}</th>
            <th className="num">{tr("소견")}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((p) => (
            <tr key={p.kind + p.id} className={`clickable ${p.id === selected ? "selected" : ""}`} onClick={() => onPick(p)}>
              <td className="nowrap">
                <span className={`badge ${LEVEL_TONE[p.level] ?? ""}`}>{tr(p.level)}</span>
                {p.certainty && <div className={`small ${p.certainty.startsWith(ko("확정")) ? "cert-sure" : "cert-guess"}`}>{tr(p.certainty)}</div>}
              </td>
              <td className="finding-title">
                {p.kind === "transaction" && (
                  <span className={`badge ${p.asis.length ? "low" : "st-human"}`} title={p.asis.join(", ")}>
                    {p.asis.length ? tr("회귀 테스트 있음") : tr("회귀 테스트 없음")}
                  </span>
                )}{" "}
                {p.title}
                <div className="muted small mono">{p.file}</div>
              </td>
              <td className="num">{p.tasks.length}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function PromptView({ p }: { p: PromptRow }) {
  const [raw, setRaw] = useState(false);
  const [copied, setCopied] = useState(false);
  const copy = () =>
    navigator.clipboard?.writeText(p.markdown).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  const name = p.file.slice(p.file.lastIndexOf("/") + 1);
  return (
    <div className="stack-v">
      <Card
        title={p.title}
        right={
          <div className="toolbar wrap">
            <button className="small" onClick={() => setRaw(!raw)}>
              {raw ? tr("보기 좋게") : tr("원문")}
            </button>
            <button className="small" onClick={copy}>
              {copied ? tr("복사됨") : tr("프롬프트 복사")}
            </button>
            <a className="button" href={promptUrl(p.kind, p.id)} download={name}>
              {tr("md 내려받기")}
            </a>
          </div>
        }
      >
        <div className="muted small mono">
          {p.file} · {tr("{n}줄", { n: p.lines })} · {tr("관련 파일 {n}", { n: p.files.length })}
        </div>
        {raw ? <pre className="md-raw tall">{p.markdown}</pre> : <MarkdownLite text={p.markdown} />}
      </Card>
      <Card title={tr("쓰는 법")}>
        <ol className="small">
          <li>{tr("저장소 루트에 \"지침 파일\" 탭의 AGENTS.md 를 먼저 둔다.")}</li>
          <li>{tr("프롬프트 하나를 통째로 복사해 코드 에이전트에 붙여 넣는다. 거래별은 그 거래의 소견을 한 번에, 소견별은 하나씩 맡긴다.")}</li>
          <li>{tr("에이전트의 끝 보고 줄(ID: 판단 — 이유)은 \"작업 카드\" 탭의 판단으로 적고, 다시 분석해 해소를 본다.")}</li>
        </ol>
      </Card>
    </div>
  );
}
