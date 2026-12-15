// 명령어 없이 쓰는 실행 화면(D-139): 소스 폴더 고르기 → 옵션 체크 → 분석·결과서 저장 → 웹 화면·파일 열기.
// 체크 하나가 sysmri 명령줄 옵션 하나에 대응하고, 진행 칸에 실제로 돈 명령을 그대로 보여 준다(터미널에서 같은 일을 할 때 참고).
import { tr } from "../i18n";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { chooseSystem } from "../api";
import {
  browse,
  cancelRun,
  defaultChoice,
  elapsed,
  fileUrl,
  FORMAT_LABEL,
  ID_PATTERN,
  idFrom,
  launchJob,
  launchState,
  openFolder,
  progress,
  SET_LABEL,
  size,
  STATE_TEXT,
  STEP_LABEL,
  submitRun,
  viewable,
  type Browse,
  type Choice,
  type LaunchFile,
  type LaunchJob,
  type LaunchState,
} from "../launch";
import { Card, Status, useLoad } from "../ui";

const POLL_MS = 1500;

/** 그 시스템의 웹 화면으로 옮긴다(화면마다 담아 둔 결과를 버리게 다시 불러온다). */
function openSystem(id: string, hash = "#/summary") {
  chooseSystem(id);
  const u = new URL(window.location.href);
  u.searchParams.set("system", id);
  u.hash = hash;
  window.location.assign(u.toString());
}

export function Run({ empty }: { empty?: boolean }) {
  const [reload, setReload] = useState(0);
  const loaded = useLoad(`launch-${reload}`, launchState);
  const d = loaded.data;
  if (d && !d.enabled) return <div className="notice">{tr("실행 화면은 sysmri ui(반입본은 start.cmd 를 인자 없이)로 띄웠을 때만 쓴다.")}</div>;
  return (
    <div className="stack-v run">
      <div className="toolbar wrap">
        <h1 className="title">{tr("새 분석")}</h1>
        <span className="muted small">
          {tr("소스 폴더를 고르고 옵션을 체크한 뒤 분석을 누른다. 결과는 작업 폴더에 시스템마다 남고, 끝나면 웹 화면에서 바로 본다.")}
        </span>
      </div>
      {empty && <div className="notice">{tr("아직 분석한 시스템이 없다 — 먼저 소스 폴더를 골라 분석한다. 예제로 해 보려면 \"찾아보기\"의 sample 폴더를 고른다.")}</div>}
      <Status state={loaded} />
      {d?.error && <div className="notice error">{d.error}</div>}
      {d?.enabled && <RunForm state={d} onChanged={() => setReload((n) => n + 1)} />}
    </div>
  );
}

function RunForm({ state, onChanged }: { state: LaunchState; onChanged: () => void }) {
  const [c, setC] = useState<Choice>(() => ({ ...defaultChoice(state.last), src: "" }));
  const [idTouched, setIdTouched] = useState(false);
  const [job, setJob] = useState<LaunchJob | null>(() => state.jobs?.[0] ?? null);
  const [error, setError] = useState<string | null>(null);
  const [picker, setPicker] = useState<null | { mode: "dir" | "file"; field: keyof Choice; start?: string }>(null);
  const set = <K extends keyof Choice>(k: K, v: Choice[K]) => setC((x) => ({ ...x, [k]: v }));

  const setSrc = (src: string) => {
    setC((x) => ({ ...x, src, system: idTouched ? x.system : src ? idFrom(src) : "" }));
  };

  // 돌고 있는 작업을 되풀이해 묻는다. 끝나면 목록(분석해 둔 시스템)을 새로 읽는다
  useEffect(() => {
    if (!job || job.finished) return;
    const t = window.setTimeout(() => {
      launchJob(job.id).then(
        (j) => {
          setJob(j);
          if (j.finished) onChanged();
        },
        (e: Error) => setError(e.message),
      );
    }, POLL_MS);
    return () => window.clearTimeout(t);
  }, [job, onChanged]);

  // 처음 열 때 돌고 있는 작업이 있으면 그 로그까지 읽는다
  useEffect(() => {
    if (job && !job.log) launchJob(job.id).then(setJob, () => undefined);
    // 한 번만
  }, []);

  const start = async () => {
    setError(null);
    try {
      setJob(await submitRun(c));
    } catch (e) {
      setError((e as Error).message);
    }
  };

  const running = !!job && !job.finished;
  const idOk = !c.system || ID_PATTERN.test(c.system);
  const llmOk = !c.llm || !!c.llmModel?.trim();
  return (
    <>
      <Card title={tr("① 소스 폴더")}>
        <div className="run-row">
          <input
            className="run-path"
            placeholder={tr("예: D:\\src\\bank-core — 붙여 넣거나 찾아보기로 고른다")}
            value={c.src}
            onChange={(e) => setSrc(e.target.value)}
          />
          <button onClick={() => setPicker({ mode: "dir", field: "src", start: c.src })}>{tr("찾아보기…")}</button>
        </div>
        {state.recent && state.recent.length > 0 && (
          <div className="run-recent">
            <span className="muted small">{tr("최근")}</span>
            {state.recent.map((r) => (
              <button key={r} className="chip" title={r} onClick={() => setSrc(r)}>
                {r.length > 48 ? "…" + r.slice(-46) : r}
              </button>
            ))}
          </div>
        )}
        <div className="run-row">
          <label className="run-field">
            {tr("시스템 id(영문)")}
            <input
              value={c.system ?? ""}
              onChange={(e) => {
                setIdTouched(true);
                set("system", e.target.value);
              }}
              className={idOk ? undefined : "invalid"}
              title={tr("스냅샷 저장 열쇠 — 같은 id 로 다시 분석하면 지난 분석과 비교한다")}
            />
          </label>
          <label className="run-field">
            {tr("보일 이름(선택)")}
            <input value={c.name ?? ""} placeholder={tr("예: 여신 코어")} onChange={(e) => set("name", e.target.value)} />
          </label>
        </div>
        {!idOk && <div className="notice error">{tr("시스템 id 는 영문·숫자로 시작하고 영문·숫자·._- 만 쓴다.")}</div>}
      </Card>

      <Card title={tr("② 분석 옵션")}>
        <div className="run-checks">
          <Check on={c.git} set={(v) => set("git", v)} label={tr("형상(git) 이력으로 기여도·담당 분석")} hint="--git" />
          <Check on={c.anonymize} set={(v) => set("anonymize", v)} label={tr("사람 이름 익명화")} hint="--anonymize" />
          <Check on={c.compare} set={(v) => set("compare", v)} label={tr("같은 시스템 지난 분석과 비교")} hint="--prev-snapshot" />
          <Check on={Boolean(c.spotbugs)} set={(v) => set("spotbugs", v)} label={tr("SpotBugs + FindSecBugs 로 보안 흐름 보강(컴파일된 클래스 필요)")} hint="--spotbugs" />
        </div>
        <details className="run-more">
          <summary>{tr("기준·자료 파일(선택)")}</summary>
          <PathField c={c} k="vuln" label={tr("CVE 번들")} hint="--vuln" placeholder={state.defaults?.vuln ? tr("비우면 반입본 기본 번들") : "sysmri-vuln.tsv.gz"} pick={setPicker} set={set} />
          <PathField c={c} k="vulnExceptions" label={tr("CVE 예외 목록")} hint="--vuln-exceptions" pick={setPicker} set={set} />
          <PathField c={c} k="criteria" label={tr("결과서 기준 파일")} hint="--criteria" pick={setPicker} set={set} />
          <PathField c={c} k="groupNames" label={tr("업무명 대응표")} hint="--group-names" pick={setPicker} set={set} />
          <PathField c={c} k="sqlStats" label={tr("SQL 실측(AWR·EXPLAIN·CSV)")} hint="--sql-stats" pick={setPicker} set={set} />
          <PathField c={c} k="ddl" label={tr("DDL(인덱스 확인)")} hint="--ddl" pick={setPicker} set={set} />
          <PathField c={c} k="coverage" label={tr("테스트 커버리지")} hint="--coverage" pick={setPicker} set={set} />
          <PathField c={c} k="sarif" label={tr("외부 보안 점검 결과(SARIF·SonarQube·CSV)")} hint="--sarif" pick={setPicker} set={set} />
          <PathField c={c} k="batchHistory" label={tr("배치 실행 이력")} hint="--batch-history" pick={setPicker} set={set} />
          <PathField c={c} k="authors" label={tr("작성자 별칭 표")} hint="--authors" pick={setPicker} set={set} />
          <PathField c={c} k="commitAuthors" label={tr("커밋 작성자 표(MR 스쿼시 바로잡기)")} hint="--commit-authors" pick={setPicker} set={set} />
        </details>
      </Card>

      <Card title={tr("③ 저장할 결과")}>
        <div className="run-group">
          <span className="run-label">{tr("결과서")}</span>
          {(state.formats ?? []).map((f) => (
            <Check key={f} on={c.formats.includes(f)} set={(v) => set("formats", toggle(c.formats, f, v))} label={FORMAT_LABEL[f] ?? f} />
          ))}
          <label className="run-field inline">
            {tr("분량")}
            <select value={c.detail ?? "auto"} onChange={(e) => set("detail", e.target.value)}>
              <option value="auto">{tr("자동")}</option>
              <option value="summary">{tr("요약")}</option>
              <option value="standard">{tr("표준")}</option>
              <option value="full">{tr("전부")}</option>
            </select>
          </label>
          <label className="run-field inline">
            {tr("작성 기관")}
            <input value={c.org ?? ""} onChange={(e) => set("org", e.target.value)} />
          </label>
        </div>
        <div className="run-group">
          <span className="run-label">{tr("분석 세트 파일")}</span>
          {(state.sets ?? []).map((s) => (
            <Check key={s} on={c.sets.includes(s)} set={(v) => set("sets", toggle(c.sets, s, v))} label={SET_LABEL[s] ?? s} />
          ))}
        </div>
        <p className="muted small">{tr("웹 화면에서는 고르지 않은 분석도 모두 볼 수 있다 — 여기서 고르는 것은 파일로 남길 것이다.")}</p>
      </Card>

      <Card title={tr("④ LLM 으로 SQL 개선 제안(선택)")}>
        <div className="run-checks">
          <Check on={!!c.llm} set={(v) => set("llm", v ? "openrouter" : "")} label={tr("소견 붙은 SQL 을 LLM 에게 고쳐 쓰게 하기(검증 전 제안)")} hint="sql-tuning --llm" />
        </div>
        {c.llm && (
          <div className="run-row wrap">
            <div className="seg">
              <button className={c.llm === "openrouter" ? "on" : undefined} onClick={() => set("llm", "openrouter")}>
                OpenRouter
              </button>
              <button className={c.llm === "openai" ? "on" : undefined} onClick={() => set("llm", "openai")}>
                {tr("OpenAI 형식(사내 게이트웨이·vLLM·Ollama)")}
              </button>
            </div>
            <label className="run-field">
              {tr("주소(…/v1, 비우면 기본)")}
              <input value={c.llmBaseUrl ?? ""} placeholder={c.llm === "openai" ? "http://llm.intra:8000/v1" : "https://openrouter.ai/api/v1"} onChange={(e) => set("llmBaseUrl", e.target.value)} />
            </label>
            <label className="run-field">
              {tr("모델")}
              <input value={c.llmModel ?? ""} placeholder="baidu/ernie-5.5-flash-preview:free" onChange={(e) => set("llmModel", e.target.value)} />
            </label>
            <label className="run-field">
              {tr("API 키(저장하지 않음)")}
              <input
                type="password"
                autoComplete="off"
                value={c.llmKey ?? ""}
                placeholder={(c.llm === "openai" ? state.defaults?.openaiKey : state.defaults?.openrouterKey) ? tr("비우면 환경 변수 키") : ""}
                onChange={(e) => set("llmKey", e.target.value)}
              />
            </label>
          </div>
        )}
      </Card>

      <div className="run-go">
        <button className="primary big" disabled={!c.src.trim() || !idOk || !llmOk || running} onClick={start}>
          {running ? tr("분석 중…") : tr("분석 시작")}
        </button>
        <span className="muted small">{tr("작업 폴더: {path}", { path: state.workspace ?? "" })}</span>
        <button className="small" onClick={() => openFolder().catch((e: Error) => setError(e.message))}>
          {tr("작업 폴더 열기")}
        </button>
      </div>
      {error && <div className="notice error">{error}</div>}
      {job && <JobCard job={job} onCancel={() => cancelRun(job.id).then(setJob, (e: Error) => setError(e.message))} />}
      {state.systems && state.systems.length > 0 && (
        <SystemsCard
          state={state}
          onReuse={(src, system, name) => {
            setIdTouched(true);
            setC((x) => ({ ...x, src, system, name: name ?? "" }));
            window.scrollTo({ top: 0, behavior: "smooth" });
          }}
          onError={setError}
        />
      )}
      {picker && (
        <FolderPicker
          mode={picker.mode}
          start={picker.start}
          places={state.places ?? []}
          onClose={() => setPicker(null)}
          onPick={(p) => {
            if (picker.field === "src") setSrc(p);
            else set(picker.field, p as never);
            setPicker(null);
          }}
        />
      )}
    </>
  );
}

function toggle(list: string[], v: string, on: boolean): string[] {
  return on ? [...list.filter((x) => x !== v), v] : list.filter((x) => x !== v);
}

function Check({ on, set, label, hint }: { on: boolean; set: (v: boolean) => void; label: string; hint?: string }) {
  return (
    <label className="run-check" title={hint}>
      <input type="checkbox" checked={on} onChange={(e) => set(e.target.checked)} /> {label}
      {hint && <code className="run-hint">{hint}</code>}
    </label>
  );
}

type PathKey = "criteria" | "groupNames" | "vuln" | "vulnExceptions" | "sqlStats" | "ddl" | "coverage" | "sarif" | "batchHistory" | "authors" | "commitAuthors";

function PathField(props: {
  c: Choice;
  k: PathKey;
  label: string;
  hint: string;
  placeholder?: string;
  pick: (p: { mode: "dir" | "file"; field: keyof Choice; start?: string }) => void;
  set: <K extends keyof Choice>(k: K, v: Choice[K]) => void;
}) {
  const { c, k } = props;
  const v = (c[k] as string | undefined) ?? "";
  return (
    <div className="run-row">
      <label className="run-field grow">
        <span>
          {props.label} <code className="run-hint">{props.hint}</code>
        </span>
        <input value={v} placeholder={props.placeholder} onChange={(e) => props.set(k, e.target.value)} />
      </label>
      <button onClick={() => props.pick({ mode: "file", field: k, start: v ? parentOf(v) : c.src })}>{tr("찾아보기…")}</button>
      {v && (
        <button className="small" onClick={() => props.set(k, "")}>
          {tr("비우기")}
        </button>
      )}
    </div>
  );
}

function parentOf(p: string): string {
  const i = Math.max(p.lastIndexOf("/"), p.lastIndexOf("\\"));
  return i > 0 ? p.slice(0, i) : p;
}

function JobCard({ job, onCancel }: { job: LaunchJob; onCancel: () => void }) {
  const logRef = useRef<HTMLPreElement>(null);
  useEffect(() => {
    const el = logRef.current;
    if (el) el.scrollTop = el.scrollHeight;
  }, [job.log?.length]);
  const pct = progress(job);
  return (
    <Card
      title={tr("진행: {name}", { name: job.name })}
      right={
        <div className="toolbar">
          <span className={`badge run-${job.state}`}>{STATE_TEXT[job.state]}</span>
          <span className="muted small">{elapsed(job.elapsedMs)}</span>
          {!job.finished && (
            <button className="small" onClick={onCancel}>
              {tr("멈추기")}
            </button>
          )}
          {viewable(job) && (
            <button className="primary" onClick={() => openSystem(job.system)}>
              {tr("웹 화면에서 보기")}
            </button>
          )}
        </div>
      }
    >
      <div className="run-bar" role="progressbar" aria-valuenow={pct}>
        <span style={{ width: `${pct}%` }} />
      </div>
      {job.message && <div className="notice error">{job.message}</div>}
      <ol className="run-steps">
        {job.steps.map((s, i) => (
          <li key={i} className={`run-step run-${s.state}`}>
            <span className="run-icon">{ICON[s.state]}</span>
            <span className="run-step-name">{STEP_LABEL[s.key] ?? s.label}</span>
            <span className="muted small">{STATE_TEXT[s.state]}</span>
            <span className="muted small">{elapsed(s.elapsedMs)}</span>
            <details>
              <summary className="muted small">{tr("명령")}</summary>
              <code className="run-cmd">{s.command}</code>
            </details>
          </li>
        ))}
      </ol>
      {job.log && job.log.length > 0 && (
        <details open={!job.finished || job.state === "failed"}>
          <summary className="muted small">{tr("로그(마지막 {n}줄)", { n: job.log.length })}</summary>
          <pre ref={logRef} className="run-log">
            {job.log.join("\n")}
          </pre>
        </details>
      )}
      {job.files && job.files.length > 0 && <Files system={job.system} files={job.files} folder />}
    </Card>
  );
}

const ICON: Record<string, string> = { queued: "○", running: "◐", done: "✓", warned: "!", failed: "✕", cancelled: "■", skipped: "–" };

function Files({ system, files, folder }: { system: string; files: LaunchFile[]; folder?: boolean }) {
  const [error, setError] = useState<string | null>(null);
  return (
    <div className="run-files">
      {files.map((f) => (
        <a key={f.name} className="chip" href={fileUrl(system, f.name)} download={f.name} title={size(f.size)}>
          ⬇ {f.name}
        </a>
      ))}
      {folder && (
        <button className="small" onClick={() => openFolder(system).catch((e: Error) => setError(e.message))}>
          {tr("결과 폴더 열기")}
        </button>
      )}
      {error && <span className="notice error">{error}</span>}
    </div>
  );
}

function SystemsCard({
  state,
  onReuse,
  onError,
}: {
  state: LaunchState;
  onReuse: (src: string, system: string, name?: string) => void;
  onError: (m: string) => void;
}) {
  return (
    <Card title={tr("분석해 둔 시스템")}>
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("시스템")}</th>
            <th>{tr("소스 폴더")}</th>
            <th>{tr("마지막 분석")}</th>
            <th>{tr("결과 파일")}</th>
            <th />
          </tr>
        </thead>
        <tbody>
          {state.systems!.map((s) => (
            <tr key={s.id}>
              <td>
                <b>{s.name ?? s.id}</b>
                {s.name && s.name !== s.id && <div className="muted small">{s.id}</div>}
              </td>
              <td className="mono small">{s.src}</td>
              <td className="small">{s.finished?.replace("T", " ").slice(0, 16)}</td>
              <td>
                <Files system={s.id} files={s.files} />
              </td>
              <td className="run-actions">
                <button className="primary small" onClick={() => openSystem(s.id)}>
                  {tr("열기")}
                </button>
                <button className="small" onClick={() => openFolder(s.id).catch((e: Error) => onError(e.message))}>
                  {tr("폴더")}
                </button>
                <button className="small" onClick={() => onReuse(s.src, s.id, s.name)}>
                  {tr("다시 분석")}
                </button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  );
}

/** 서버 쪽 폴더 고르기(이 컴퓨터의 폴더). 파일 모드면 파일을 누르면 고른다. */
function FolderPicker({
  mode,
  start,
  places,
  onPick,
  onClose,
}: {
  mode: "dir" | "file";
  start?: string;
  places: string[];
  onPick: (p: string) => void;
  onClose: () => void;
}) {
  const [path, setPath] = useState(start ?? "");
  const [typed, setTyped] = useState(start ?? "");
  const [data, setData] = useState<Browse | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    let alive = true;
    browse(path).then(
      (b) => {
        if (!alive) return;
        setData(b);
        setTyped(b.path);
        setError(null);
      },
      (e: Error) => {
        if (!alive) return;
        setError(e.message);
        if (path) setPath("");
      },
    );
    return () => {
      alive = false;
    };
  }, [path]);
  const entries = (data?.entries ?? []).filter((e) => mode === "file" || e.kind !== "file");
  return (
    <Modal onClose={onClose} title={mode === "dir" ? tr("소스 폴더 고르기") : tr("파일 고르기")}>
      <div className="run-row">
        <button className="small" disabled={!data?.path} onClick={() => setPath(data?.parent ?? "")}>
          {tr("↑ 위로")}
        </button>
        <button className="small" onClick={() => setPath("")}>
          {tr("드라이브")}
        </button>
        <input className="run-path" value={typed} onChange={(e) => setTyped(e.target.value)} onKeyDown={(e) => e.key === "Enter" && setPath(typed)} />
        <button className="small" onClick={() => setPath(typed)}>
          {tr("이동")}
        </button>
      </div>
      {error && <div className="notice error">{error}</div>}
      {data?.denied && <div className="notice">{tr("이 폴더는 읽을 권한이 없다.")}</div>}
      <ul className="run-browse">
        {entries.map((e) => (
          <li key={e.path}>
            <button
              className={`run-entry kind-${e.kind}`}
              title={e.path}
              onClick={() => (e.kind === "file" ? onPick(e.path) : setPath(e.path))}
            >
              {ENTRY_ICON[e.kind]} {e.name}
              {e.kind === "git" && <span className="badge">git</span>}
              {places.includes(e.path) && e.kind === "place" && <span className="muted small"> {e.path}</span>}
            </button>
          </li>
        ))}
        {data && entries.length === 0 && <li className="muted small">{tr("비어 있다")}</li>}
      </ul>
      {data?.truncated && <p className="muted small">{tr("앞 500개만 보인다 — 경로를 직접 적는다.")}</p>}
      <div className="run-row end">
        {mode === "dir" && (
          <button className="primary" disabled={!data?.path} onClick={() => onPick(data!.path)}>
            {tr("이 폴더 선택")}
          </button>
        )}
        <button onClick={onClose}>{tr("닫기")}</button>
      </div>
    </Modal>
  );
}

const ENTRY_ICON: Record<string, string> = { drive: "💽", home: "🏠", place: "📌", dir: "📁", git: "📁", file: "📄" };

function Modal({ title, children, onClose }: { title: string; children: ReactNode; onClose: () => void }) {
  useEffect(() => {
    const k = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    window.addEventListener("keydown", k);
    return () => window.removeEventListener("keydown", k);
  }, [onClose]);
  return (
    <div className="modal-back" onClick={onClose}>
      <div className="modal" role="dialog" aria-label={title} onClick={(e) => e.stopPropagation()}>
        <h2>{title}</h2>
        {children}
      </div>
    </div>
  );
}
