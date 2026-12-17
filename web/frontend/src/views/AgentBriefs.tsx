// 현대화 브리프(D-156): 거래 하나를 Boot 3 로 옮기는 지침서 — 현대화 순서 목록·미리 보기·복사·md 하나 또는 zip 묶음 내려받기.
import { tr } from "../i18n";
import { useEffect, useState } from "react";
import { briefUrl, briefs, briefsZipUrl, pickBriefs, type BriefRow } from "../agentWork";
import { go } from "../router";
import { Card, EmptyState, Status, useLoad } from "../ui";
import { MarkdownLite } from "../components/MarkdownLite";
import { Tile } from "./Size";

export interface BriefFilter {
  q?: string;
  id?: string;
}

export function AgentBriefs({ filter }: { filter: BriefFilter }) {
  const { q, id } = filter;
  const data = useLoad("briefs", () => briefs());
  const [text, setText] = useState(q ?? "");
  useEffect(() => setText(q ?? ""), [q]);
  const nav = (o: BriefFilter) => go("agent", { tab: "briefs", q, id, ...o });
  const d = data.data;
  const shown = d ? pickBriefs(d.briefs, q ?? "") : [];
  const sel = shown.find((b) => b.id === id) ?? shown[0];
  return (
    <>
      <Status state={data} />
      {d && (
        <div className="kpis">
          <Tile label={tr("거래 브리프")} value={String(d.summary.shown)} note={tr("현대화 순서(난이도 낮은 것부터)")} />
          <Tile label={tr("빠른 성과 후보")} value={String(d.summary.quickWins)} note={tr("점수·의존성이 모두 낮은 거래")} />
          <Tile
            label={tr("AS-IS 회귀 테스트")}
            value={String(d.summary.withAsis)}
            note={tr("있는 거래 — 없으면 asis-tests 로 먼저 고정")}
            tone={d.summary.withAsis < d.summary.shown ? "warn" : undefined}
          />
          <Tile label={tr("쓰기 거래")} value={String(d.summary.write)} note={tr("트랜잭션 경계·되돌림까지 같게")} />
        </div>
      )}
      {d && (
        <div className="cols main-side">
          <Card
            title={tr("브리프 {n}", { n: shown.length }) + (shown.length !== d.briefs.length ? ` / ${d.briefs.length}` : "")}
            right={
              <form
                className="toolbar wrap"
                onSubmit={(e) => {
                  e.preventDefault();
                  nav({ q: text.trim() || undefined, id: undefined });
                }}
              >
                <input value={text} onChange={(e) => setText(e.target.value)} placeholder={tr("거래·파일·패키지 낱말")} />
                <button type="submit">{tr("거르기")}</button>
                <a className="button" href={briefsZipUrl()} download>
                  {tr("묶음 zip 내려받기")}
                </a>
              </form>
            }
          >
            {d.briefs.length === 0 ? (
              <EmptyState icon="✓" title={tr("옮길 거래가 없다")} hint={tr("분석에서 거래(진입점 → 테이블 흐름)를 찾지 못했다.")} />
            ) : (
              <BriefTable rows={shown} selected={sel?.id} onPick={(b) => nav({ id: b.id })} />
            )}
          </Card>
          {sel ? <BriefView key={sel.id} b={sel} /> : <Card title={tr("미리 보기")}>{tr("왼쪽에서 거래를 고른다.")}</Card>}
        </div>
      )}
    </>
  );
}

function BriefTable({ rows, selected, onPick }: { rows: BriefRow[]; selected?: string; onPick: (b: BriefRow) => void }) {
  if (rows.length === 0) return <div className="muted small">{tr("맞는 거래가 없다.")}</div>;
  return (
    <div className="table-wrap tall">
      <table className="grid compact findings">
        <thead>
          <tr>
            <th className="num">{tr("순서")}</th>
            <th>{tr("거래")}</th>
            <th className="num">{tr("난이도")}</th>
            <th className="num">{tr("바꿀 것")}</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((b) => (
            <tr key={b.id + b.file} className={`clickable ${b.id === selected ? "selected" : ""}`} onClick={() => onPick(b)}>
              <td className="num">{b.rank > 0 ? b.rank : "—"}</td>
              <td className="finding-title">
                <span className={`badge ${b.write ? "sev-MEDIUM" : "low"}`}>{b.write ? tr("쓰기") : tr("읽기")}</span>{" "}
                <span className={`badge ${b.asis.length ? "low" : "st-human"}`} title={b.asis.join(", ")}>
                  {b.asis.length ? tr("회귀 테스트 있음") : tr("회귀 테스트 없음")}
                </span>{" "}
                {b.quickWin && <span className="badge low">{tr("빠른 성과")}</span>} {b.title}
                <div className="muted small mono">
                  {b.id} · {b.persistence === "mybatis" ? "MyBatis 3" : "JdbcClient"} · {b.package}
                </div>
              </td>
              <td className="num">{b.score >= 0 ? b.score : "—"}</td>
              <td className="num">{b.shifts.length}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function BriefView({ b }: { b: BriefRow }) {
  const [raw, setRaw] = useState(false);
  const [copied, setCopied] = useState(false);
  const copy = () =>
    navigator.clipboard?.writeText(b.markdown).then(() => {
      setCopied(true);
      setTimeout(() => setCopied(false), 1500);
    });
  const name = b.file.slice(b.file.lastIndexOf("/") + 1);
  return (
    <div className="stack-v">
      <Card
        title={b.title}
        right={
          <div className="toolbar wrap">
            <button className="small" onClick={() => setRaw(!raw)}>
              {raw ? tr("보기 좋게") : tr("원문")}
            </button>
            <button className="small" onClick={copy}>
              {copied ? tr("복사됨") : tr("브리프 복사")}
            </button>
            <a className="button" href={briefUrl(b.id)} download={name}>
              {tr("md 내려받기")}
            </a>
          </div>
        }
      >
        <div className="muted small mono">
          {b.file} · {tr("{n}줄", { n: b.lines })} · {tr("관련 파일 {n}", { n: b.files.length })}
        </div>
        {raw ? <pre className="md-raw tall">{b.markdown}</pre> : <MarkdownLite text={b.markdown} />}
      </Card>
      <Card title={tr("쓰는 법")}>
        <ol className="small">
          <li>{tr("순서가 앞선 거래부터 — 첫 거래로 방법을 굳힌 뒤 같은 틀로 넓힌다.")}</li>
          <li>{tr("브리프 첫 단계대로 AS-IS 회귀 테스트로 지금 동작부터 고정한다.")}</li>
          <li>{tr("사람이 따라 옮기거나, 저장소 루트에 AGENTS.md 를 두고 브리프를 통째로 코드 에이전트에 붙여 넣는다. \"후\" 코드는 틀이라 사람이 검토한다.")}</li>
          <li>{tr("AS-IS 기록으로 만든 TO-BE 테스트(tobe-tests)가 모두 통과하면 그 거래가 끝난다.")}</li>
        </ol>
      </Card>
    </div>
  );
}
