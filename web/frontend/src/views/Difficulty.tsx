// 현대화 난이도(FR-110~114, UC-15): 거래·모듈 × 구성 요소 히트맵과 현대화 순서. 행을 누르면 항목별 근거.
// 점수는 서버(core DifficultyScorer)가 가중치 파일로 계산한 결정론 값 — 화면은 보여 주기만 한다.
import { tr } from "../i18n";
import { currentTheme, useTheme, type Theme } from "../theme";
import { api, apiUrl, type Components, type ComponentKey, type Difficulty as DifficultyT, type DifficultyOne } from "../api";
import { go, href } from "../router";
import { Card, Loc, PathTail, Status, useLoad } from "../ui";

const COMPONENTS: { key: ComponentKey; label: string }[] = [
  { key: "complexity", label: tr("복잡도") },
  { key: "irregularity", label: tr("비정형") },
  { key: "dependency", label: tr("의존성") },
  { key: "debt", label: tr("기술 부채") },
];

// 순차 색(한 색상, 옅음 → 짙음): 0~100 을 7칸으로. 숫자는 늘 칸 안에 글자로 쓴다(색만으로 읽게 하지 않는다).
const RAMP = ["#eef5fe", "#cce3fd", "#9dc8f7", "#6aabf1", "#338ced", "#2370cd", "#0f4a96"];
/** 다크 모드(D-132): 쉬움 = 바탕에 가깝게 어둡고, 어려움 = 밝은 파랑. */
const RAMP_DARK = ["#18212e", "#1a2d47", "#1e3c63", "#244f84", "#2d66aa", "#4b86d4", "#8dbbf7"];

export function heatColor(v: number, theme: Theme = currentTheme()): { background: string; color: string } {
  const i = Math.max(0, Math.min(RAMP.length - 1, Math.floor((v / 100) * RAMP.length)));
  if (theme === "dark") return { background: RAMP_DARK[i], color: i >= 5 ? "#0f141b" : "#e3e8ef" };
  return { background: RAMP[i], color: i >= 4 ? "#ffffff" : "#1d2430" };
}

export interface DifficultyParams {
  scope: string;
  entry?: string;
}

export function Difficulty(p: DifficultyParams) {
  useTheme(); // 칸 색을 다시 칠한다
  const module = p.scope === "module";
  const list = useLoad(`difficulty-${p.scope}`, () =>
    api<DifficultyT>("difficulty", { scope: module ? "module" : "transaction", limit: 200 }),
  );
  const one = useLoad(p.entry ? `difficulty-one-${p.entry}` : null, () => api<DifficultyOne>("difficulty", { entry: p.entry }));
  const d = list.data;
  return (
    <div className="stack-v">
      <div className="toolbar wrap">
        <div className="seg">
          <button className={!module ? "on" : undefined} onClick={() => go("difficulty", { scope: "transaction", entry: p.entry })}>
            {tr("거래별")}
          </button>
          <button className={module ? "on" : undefined} onClick={() => go("difficulty", { scope: "module", entry: p.entry })}>
            {tr("모듈별")}
          </button>
        </div>
        <Legend />
        <span className="spacer" />
        <a className="button" href={apiUrl("difficulty/export", { format: "xlsx" })} download>
          {tr("엑셀")}
        </a>
        <a className="button" href={apiUrl("difficulty/export", { format: "csv", scope: module ? "module" : "transaction" })} download>
          CSV
        </a>
      </div>
      <Status state={list} />
      {d && (
        <div className="kpis">
          <div className="kpi">
            <div className="kpi-label">{tr("시스템 난이도")}</div>
            <div className="kpi-value">{d.systemScore}</div>
            <div className="kpi-note">{tr("0~100 · 높을수록 어렵다")}</div>
          </div>
          {COMPONENTS.map((c) => (
            <div className="kpi" key={c.key}>
              <div className="kpi-label">{c.label} {tr("평균")}</div>
              <div className="kpi-value">{d.systemComponents[c.key]}</div>
            </div>
          ))}
          <div className="kpi">
            <div className="kpi-label">{tr("가중치")}</div>
            <div className="kpi-note mono">{d.weights}</div>
            <div className="kpi-note">{d.formula.total}</div>
          </div>
        </div>
      )}
      {d && (
        <div className={`cols main-side ${p.entry ? "" : "idle"}`}>
          <Card
            title={module ? tr("모듈 {total}개 — 점수 낮은 순", { total: d.total }) : tr("현대화 순서 — 거래 {total}개, 쉬운 것부터", { total: d.total })}
            right={<span className="muted small">{d.formula.order}</span>}
          >
            <div className="table-wrap tall">
              {module ? <ModuleHeat d={d} /> : <TxHeat d={d} selected={p.entry} />}
            </div>
          </Card>
          <Card title={tr("근거")}>
            {!p.entry && <div className="muted">{tr("거래를 누르면 점수를 만든 항목(개수 × 단위, 상한)이 보인다.")}</div>}
            {p.entry && <Status state={one} />}
            {one.data && <Detail one={one.data} />}
          </Card>
        </div>
      )}
    </div>
  );
}

function Legend() {
  return (
    <span className="heat-legend small" aria-label={tr("색 범례: 0 쉬움에서 100 어려움")}>
      <span className="muted">{tr("쉬움 0")}</span>
      {(currentTheme() === "dark" ? RAMP_DARK : RAMP).map((c) => (
        <span key={c} className="heat-swatch" style={{ background: c }} />
      ))}
      <span className="muted">{tr("100 어려움")}</span>
    </span>
  );
}

function HeatCell({ v, label, strong }: { v: number; label: string; strong?: boolean }) {
  return (
    <td className={`center heat ${strong ? "strong" : ""}`} style={heatColor(v)} title={`${label} ${v}`}>
      {v}
    </td>
  );
}

function HeatHead() {
  return (
    <>
      <th className="center">{tr("총점")}</th>
      {COMPONENTS.map((c) => (
        <th key={c.key} className="center nowrap">
          {c.label}
        </th>
      ))}
    </>
  );
}

function cells(score: number, comp: Components) {
  return (
    <>
      <HeatCell v={score} label={tr("총점")} strong />
      {COMPONENTS.map((c) => (
        <HeatCell key={c.key} v={comp[c.key]} label={c.label} />
      ))}
    </>
  );
}

function TxHeat({ d, selected }: { d: DifficultyT; selected?: string }) {
  return (
    <table className="grid matrix heatmap">
      <thead>
        <tr>
          <th className="center nowrap">{tr("순서")}</th>
          <th className="sticky-col">{tr("거래(진입점)")}</th>
          <HeatHead />
          <th>{tr("패턴")}</th>
        </tr>
      </thead>
      <tbody>
        {(d.transactions ?? []).map((t) => (
          <tr
            key={t.entry}
            className={`clickable ${selected === t.entry ? "on" : ""}`}
            onClick={() => go("difficulty", { scope: "transaction", entry: t.entry })}
          >
            <td className="center">{t.rank}</td>
            <td className="sticky-col">
              {t.name} {t.quickWin && <span className="badge ok">{tr("빠른 성과")}</span>}
              <PathTail text={t.entry} />
            </td>
            {cells(t.score, t.components)}
            <td className="small">
              {t.pattern ? `${t.pattern} ${t.match === "FULL" ? tr("정형") : t.match} ${t.rate}%` : <span className="badge warn">{tr("미분류")}</span>}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function ModuleHeat({ d }: { d: DifficultyT }) {
  return (
    <table className="grid matrix heatmap">
      <thead>
        <tr>
          <th className="sticky-col">{tr("모듈")}</th>
          <HeatHead />
          <th className="center">{tr("거래")}</th>
          <th className="center">{tr("범위")}</th>
        </tr>
      </thead>
      <tbody>
        {(d.modules ?? []).map((m) => (
          <tr key={m.module}>
            <td className="sticky-col">
              <span className="mono">{m.module}</span> {m.shared && <span className="badge warn">{tr("공유 — 영향 큼")}</span>}
            </td>
            {cells(m.score, m.components)}
            <td className="center">{m.transactions}</td>
            <td className="center small">
              {m.min}~{m.max}
            </td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

function Detail({ one }: { one: DifficultyOne }) {
  const t = one.transaction;
  return (
    <div className="stack-v">
      <div>
        <strong>{t.name}</strong> <span className="muted">{tr("총점")}</span> <strong>{t.score}</strong>{" "}
        <span className="muted small">
          {tr("· 순서")} {t.rank}/{one.transactionCount}
        </span>
        {t.quickWin && <span className="badge ok">{tr("빠른 성과")}</span>}
        <div className="small">
          <Loc location={t.location} title={t.name} /> · <a href={href("review", { entry: t.entry })}>{tr("패턴 검토")}</a> ·{" "}
          <a href={href("flow", { entry: t.entry })}>{tr("흐름 맵")}</a>
        </div>
        <div className="small muted">
          {tr("모듈")} <span className="mono">{t.modules.join(", ")}</span>
        </div>
      </div>
      {COMPONENTS.map((c) => {
        const fs = (t.factors ?? []).filter((f) => f.component === c.key && f.count > 0);
        return (
          <div key={c.key}>
            <div className="factor-head">
              <span>{c.label}</span>
              <span className="fbar">
                <span style={{ width: `${t.components[c.key]}%` }} />
              </span>
              <strong>{t.components[c.key]}</strong>
            </div>
            {fs.length === 0 && <div className="muted small">{tr("해당 없음")}</div>}
            {fs.length > 0 && (
              <table className="grid compact">
                <tbody>
                  {fs.map((f) => (
                    <tr key={f.key}>
                      <td className="nowrap">{f.label}</td>
                      <td className="center nowrap">{f.key === "irregularity.mismatch" ? `${f.count}%p` : tr("{count}개", { count: f.count })}</td>
                      <td className="center">+{f.points}</td>
                      <td className="small mono">{(f.detail ?? []).map(short).join(", ")}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        );
      })}
      {(t.notes ?? []).map((n) => (
        <div key={n} className="small warn-text">
          ※ {n}
        </div>
      ))}
      <div className="muted small">
        {tr("가중치")} {one.weights} · {one.formula.total} · {one.formula.component}
      </div>
    </div>
  );
}

/** 근거 표 줄이기: 패키지를 빼고 클래스#메서드, 접두(table:·sqlmap:)도 뺀다. 전체 id 는 툴팁 대신 패턴 검토·흐름 맵에 있다. */
export function short(id: string): string {
  const bare = id.replace(/^(java|table|sqlmap|jsp|ria|xscr|file):/, "");
  const hash = bare.indexOf("#");
  if (id.startsWith("java:") && hash > 0) {
    const cls = bare.slice(0, hash);
    return cls.slice(cls.lastIndexOf(".") + 1) + bare.slice(hash);
  }
  return bare;
}
