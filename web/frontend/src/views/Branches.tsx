// 브랜치 분석(D-130): 원문 git 저장소의 브랜치·태그·커밋을 골라 서버가 백그라운드로 분석해 같은 저장소에 스냅샷으로 둔다.
// 끝나면 그 스냅샷을 시스템 고르개로 열거나(<시스템>@<스냅샷>) 지금 스냅샷과 비교한다.
import { tr } from "../i18n";
import { useEffect, useState } from "react";
import { chooseSystem } from "../api";
import { href } from "../router";
import {
  anyRunning,
  filterRefs,
  KIND_TEXT,
  looksLikeSha,
  revisionJobs,
  revisions,
  STATE_LABEL,
  submitRevision,
  type GitRef,
  type RefKind,
  type RevisionJob,
  type Revisions,
} from "../revisions";
import { Card, EmptyState, Status, useLoad } from "../ui";

const POLL_MS = 2000;
const MAX_ROWS = 150;

/** 다른 시스템(브랜치 스냅샷 포함)으로 옮겨 그 화면을 연다 — 화면마다 담아 둔 결과를 버리게 다시 불러온다. */
function openSystem(id: string, hash: string) {
  chooseSystem(id);
  const u = new URL(window.location.href);
  u.searchParams.set("system", id);
  u.hash = hash;
  window.location.assign(u.toString());
}

function when(iso: string | null | undefined): string {
  return iso ? iso.replace("T", " ").slice(0, 16) : "";
}

export function Branches() {
  const [reload, setReload] = useState(0);
  const loaded = useLoad(`revisions-${reload}`, revisions);
  const [jobs, setJobs] = useState<RevisionJob[] | undefined>(undefined);
  const [kind, setKind] = useState<RefKind | "">("");
  const [q, setQ] = useState("");
  const [commit, setCommit] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [sending, setSending] = useState<string | null>(null);
  const d = loaded.data;

  useEffect(() => setJobs(d?.jobs), [d]);

  // 돌고 있는 작업이 있으면 되풀이해 묻는다. 하나라도 끝나면 목록(분석해 둔 스냅샷)을 새로 읽는다
  useEffect(() => {
    if (!anyRunning(jobs)) return;
    const t = window.setTimeout(() => {
      revisionJobs().then(
        (r) => {
          const before = jobs?.filter((j) => !j.finished).map((j) => j.id) ?? [];
          setJobs(r.jobs);
          if (r.jobs?.some((j) => j.finished && before.includes(j.id))) setReload((n) => n + 1);
        },
        (e: Error) => setError(e.message),
      );
    }, POLL_MS);
    return () => window.clearTimeout(t);
  }, [jobs]);

  const submit = async (rev: string, force = false) => {
    setError(null);
    setSending(rev);
    try {
      const job = await submitRevision(rev, force);
      setJobs((js) => [job, ...(js ?? []).filter((j) => j.id !== job.id)]);
      if (job.finished) setReload((n) => n + 1);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setSending(null);
    }
  };

  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <h1 className="title">{tr("브랜치 분석")}</h1>
        <span className="muted small">
          {tr("고른 브랜치·태그·커밋을 서버가 작업 폴더에 따로 꺼내 분석한다(원본 작업 트리는 그대로). 결과는 같은 저장소에 git-이름-커밋 스냅샷으로 남아 스냅샷 비교에서도 고를 수 있다.")}
        </span>
      </div>
      <Status state={loaded} />
      {error && <div className="notice error">{error}</div>}
      {d && !d.enabled && (
        <EmptyState
          icon="⑂"
          title={tr("브랜치 분석이 꺼져 있습니다")}
          hint={tr("서버를 브랜치 분석을 켜고 띄우면 여기서 브랜치·태그·커밋을 골라 분석할 수 있습니다.")}
          detail={d.hint}
        />
      )}
      {d?.enabled && d.available === false && <div className="notice error">{d.hint}</div>}
      {d?.enabled && d.available && (
        <>
          <RepoLine d={d} />
          {d.hint && <div className="notice">{d.hint}</div>}
          {jobs && jobs.length > 0 && <JobsCard jobs={jobs} system={d.system!} current={d.current!} />}
          <Card
            title={tr("브랜치·태그")}
            right={
              <div className="toolbar">
                <div className="seg">
                  {(["", "branch", "remote", "tag"] as const).map((k) => (
                    <button key={k || "all"} className={kind === k ? "on" : undefined} onClick={() => setKind(k)}>
                      {k ? KIND_TEXT[k] : tr("전부")}
                    </button>
                  ))}
                </div>
                <input placeholder={tr("이름·제목·커밋으로 거르기")} value={q} onChange={(e) => setQ(e.target.value)} />
              </div>
            }
          >
            <RefTable
              refs={d.refs ?? []}
              kind={kind}
              q={q}
              head={d.repo?.head}
              writable={d.writable}
              sending={sending}
              onAnalyze={submit}
              system={d.system!}
            />
            {d.truncated && <p className="muted small">{tr("최근 커밋 순으로 앞부분만 실었다 — 오래된 것은 커밋 해시로 맡긴다.")}</p>}
          </Card>
          <Card title={tr("커밋으로 맡기기")}>
            <div className="toolbar">
              <input
                placeholder={tr("커밋 해시(7자 이상)")}
                value={commit}
                onChange={(e) => setCommit(e.target.value)}
                disabled={!d.writable}
              />
              <button
                className="primary"
                disabled={!d.writable || !looksLikeSha(commit) || sending !== null}
                onClick={() => submit(commit.trim())}
              >
                {tr("분석")}
              </button>
              <span className="muted small">{tr("목록에 없는 리비전은 16진 커밋 해시로만 받는다.")}</span>
            </div>
          </Card>
          {d.saved && d.saved.length > 0 && <SavedCard d={d} />}
        </>
      )}
    </div>
  );
}

function RepoLine({ d }: { d: Revisions }) {
  const r = d.repo!;
  return (
    <div className="notice">
      {tr("저장소")} <code>{r.top}</code>
      {r.prefix && (
        <>
          {" "}
          {tr("· 원문 루트")} <code>{r.prefix}</code>
        </>
      )}{" "}
      {tr("· 지금 체크아웃")} <b>{r.headRef || tr("(분리된 HEAD)")}</b> {r.head.slice(0, 8)} {tr("· 지금 스냅샷")} <b>{d.current}</b>
      {!d.writable && <span className="muted"> {tr("— 보기만 된다")}</span>}
    </div>
  );
}

function RefTable(p: {
  refs: GitRef[];
  kind: RefKind | "";
  q: string;
  head?: string;
  writable: boolean;
  sending: string | null;
  system: string;
  onAnalyze: (rev: string, force?: boolean) => void;
}) {
  const rows = filterRefs(p.refs, p.kind, p.q);
  if (rows.length === 0) return <div className="muted">{tr("맞는 브랜치·태그가 없다.")}</div>;
  return (
    <table className="grid compact">
      <thead>
        <tr>
          <th>{tr("종류")}</th>
          <th>{tr("이름")}</th>
          <th>{tr("커밋")}</th>
          <th>{tr("날짜")}</th>
          <th>{tr("제목")}</th>
          <th />
        </tr>
      </thead>
      <tbody>
        {rows.slice(0, MAX_ROWS).map((r) => (
          <tr key={`${r.kind}:${r.name}`}>
            <td>{KIND_TEXT[r.kind]}</td>
            <td>
              <b>{r.name}</b> {p.head === r.sha && <span className="badge">HEAD</span>}
            </td>
            <td>
              <code>{r.sha.slice(0, 8)}</code>
            </td>
            <td className="nowrap">{when(r.date)}</td>
            <td className="muted">{r.subject}</td>
            <td className="nowrap">
              {r.snapshot ? (
                <>
                  <button className="small" onClick={() => openSystem(`${p.system}@${r.snapshot}`, "#/summary")}>
                    {tr("열기")}
                  </button>{" "}
                  <button
                    className="small"
                    disabled={!p.writable || p.sending !== null}
                    title={tr("같은 커밋을 다시 분석한다(규칙을 바꿨을 때)")}
                    onClick={() => p.onAnalyze(r.name, true)}
                  >
                    {tr("다시")}
                  </button>
                </>
              ) : (
                <button
                  className="small primary"
                  disabled={!p.writable || p.sending !== null}
                  onClick={() => p.onAnalyze(r.name)}
                >
                  {p.sending === r.name ? tr("맡기는 중…") : tr("분석")}
                </button>
              )}
            </td>
          </tr>
        ))}
      </tbody>
      {rows.length > MAX_ROWS && (
        <tfoot>
          <tr>
            <td colSpan={6} className="muted small">
              {rows.length}{tr("개 중")} {MAX_ROWS}{tr("개 — 거르기로 좁힌다")}
            </td>
          </tr>
        </tfoot>
      )}
    </table>
  );
}

function compareHref(current: string, snapshot: string) {
  return href("diff", { base: current, head: snapshot });
}

function JobsCard({ jobs, system, current }: { jobs: RevisionJob[]; system: string; current: string }) {
  return (
    <Card title={tr("분석 작업")} right={anyRunning(jobs) ? <span className="muted small">{tr("2초마다 새로 본다")}</span> : undefined}>
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("리비전")}</th>
            <th>{tr("상태")}</th>
            <th>{tr("스냅샷")}</th>
            <th>{tr("크기")}</th>
            <th>{tr("시각")}</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {jobs.map((j) => (
            <tr key={j.id}>
              <td>
                {KIND_TEXT[j.kind]} <b>{j.rev}</b> <code>{j.sha.slice(0, 8)}</code>
                {j.by && <span className="muted small"> · {j.by}</span>}
              </td>
              <td>
                <span className={`badge ${j.state === "failed" ? "conf-low" : j.state === "done" ? "conf-high" : ""}`}>
                  {STATE_LABEL[j.state]}
                </span>
                {j.reused && <span className="muted small"> {tr("이미 분석해 둔 것")}</span>}
                {j.message && j.state === "failed" && <div className="warn-text small">{j.message}</div>}
              </td>
              <td>
                <code>{j.snapshot}</code>
              </td>
              <td className="nowrap">{j.nodes !== undefined ? tr("노드 {nodes} · 연결 {edges}", { nodes: j.nodes, edges: j.edges }) : ""}</td>
              <td className="nowrap">{when(j.finishedAt ?? j.created)}</td>
              <td className="nowrap">
                {j.open && (
                  <>
                    <button className="small primary" onClick={() => openSystem(j.open!, "#/summary")}>
                      {tr("열기")}
                    </button>{" "}
                    <button className="small" onClick={() => openSystem(system, compareHref(current, j.snapshot))}>
                      {tr("지금과 비교")}
                    </button>
                  </>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  );
}

function SavedCard({ d }: { d: Revisions }) {
  return (
    <Card title={tr("분석해 둔 브랜치 스냅샷")} right={<span className="muted small">{tr("서버를 다시 띄워도 저장소에 남는다")}</span>}>
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("스냅샷")}</th>
            <th>{tr("저장")}</th>
            <th>{tr("크기")}</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {d.saved!.map((s) => (
            <tr key={s.snapshot}>
              <td>
                <code>{s.snapshot}</code>
              </td>
              <td className="nowrap">{when(s.savedAt)}</td>
              <td className="nowrap">
                {tr("노드")} {s.nodes} {tr("· 연결")} {s.edges}
              </td>
              <td className="nowrap">
                <button className="small" onClick={() => openSystem(s.open, "#/summary")}>
                  {tr("열기")}
                </button>{" "}
                <button className="small" onClick={() => openSystem(d.system!, compareHref(d.current!, s.snapshot))}>
                  {tr("지금과 비교")}
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  );
}
