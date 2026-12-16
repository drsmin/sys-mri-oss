// 시스템 요약: 규모 · 기술 스택(지원 종료 표시) · 거래 패턴 분포.
import { LOCALE, tr } from "../i18n";
import { api, apiUrl, KIND_LABEL, type MriDiff, type MriTrend, type Patterns, type Stack, type Status as StatusT } from "../api";
import { href } from "../router";
import { Card, Loc, RulesChip, Status, useLoad } from "../ui";

const EOL_LABEL: Record<string, string> = { EOL: tr("지원 종료"), VULNERABLE: tr("취약"), LEGACY: tr("구식") };

const CATEGORY: Record<string, string> = {
  LANGUAGE: tr("언어"),
  FRAMEWORK: tr("프레임워크"),
  PERSISTENCE: tr("영속성"),
  DBMS: "DBMS",
  DBMS_DRIVER: tr("DB 드라이버"),
  CONNECTION_POOL: tr("커넥션 풀"),
  MIDDLEWARE: tr("미들웨어"),
  SERVLET: tr("서블릿"),
  SCREEN: tr("화면 기술"),
  LIBRARY: tr("라이브러리"),
  BUILD: tr("빌드"),
  WAS: "WAS",
};

export function Summary() {
  const status = useLoad("status", () => api<StatusT>("status"));
  const stack = useLoad("stack", () => api<Stack>("stack", { evidenceLimit: 1 }));
  const patterns = useLoad("patterns", () => api<Patterns>("patterns"));
  const diff = useLoad("mri-diff", () => api<MriDiff>("mri-diff"));
  const trend = useLoad("mri-trend", () => api<MriTrend>("mri-trend"));
  const s = status.data;
  return (
    <div className="stack-v">
      <div className="toolbar">
        <span className="muted small">{tr("시스템 분석(MRI) 결과서 — 표지·종합 소견·스택·구조·흐름·패턴·CRUD·난이도")}</span>
        <a className="button" href={apiUrl("mri-report", { format: "pdf" })} download>
          {tr("결과서 PDF")}
        </a>
        <a className="button" href={apiUrl("mri-report", { format: "html" })} target="_blank" rel="noreferrer">
          {tr("인쇄용 HTML")}
        </a>
        <a className="button" href={apiUrl("mri-report", { format: "xlsx" })} download>
          {tr("전체 표 xlsx")}
        </a>
      </div>
      <Status state={status} />
      {s && (
        <div className="kpis">
          <Kpi label={tr("화면·URL")} value={s.nodesByKind.ENTRYPOINT ?? 0} note={tr("업무 흐름 맵에서 보기 →")} link={href("flow")} />
          <Kpi label={tr("메서드")} value={s.nodesByKind.FUNCTION ?? 0} note={tr("타입 {types}개", { types: s.nodesByKind.TYPE ?? 0 })} />
          <Kpi label="SQL" value={s.nodesByKind.QUERY ?? 0} note={tr("파일·모듈 {files}개에서", { files: s.nodesByKind.CONTAINER ?? 0 })} />
          <Kpi label={tr("테이블")} value={s.nodesByKind.TABLE ?? 0} note={tr("영향도에서 보기 →")} link={href("impact")} />
          <Kpi
            label={tr("후보 연결(낮음)")}
            value={s.edgesByConfidence.low ?? 0}
            note={tr("엣지 {edges}개 중", { edges: s.edges })}
            tone={(s.edgesByConfidence.low ?? 0) > 0 ? "warn" : undefined}
          />
          {patterns.data && (
            <Kpi
              label={tr("검토 대기 거래")}
              value={patterns.data.reviewQueue}
              note={tr("거래 {transactions}개 중 · 비정형 {irregularPercent}%", { transactions: patterns.data.transactions, irregularPercent: patterns.data.irregularPercent })}
              tone={patterns.data.reviewQueue > 0 ? "warn" : undefined}
              link={href("review")}
            />
          )}
        </div>
      )}
      <div className="cols">
        <Card
          title={tr("기술 스택")}
          right={
            stack.data && (
              <span className="muted small">
                {tr("지원 종료 목록 기준일")} {stack.data.eolAsOf.join(", ")}
                {stack.data.vulnAsOf && (
                  <>
                    {" · "}
                    <a href={href("vulns")}>{tr("취약점")} {stack.data.vulnCount ?? 0}{tr("건")}</a> {tr("(데이터 기준일")} {stack.data.vulnAsOf})
                    <ExpiringBadge s={stack.data} />
                  </>
                )}
              </span>
            )
          }
        >
          <Status state={stack} />
          {stack.data?.warnings && stack.data.warnings.length > 0 && (
            <div className="notice warn-box">
              {stack.data.warnings.map((w) => (
                <div key={w}>⚠ {w}</div>
              ))}
            </div>
          )}
          {stack.data && <StackTable stack={stack.data} />}
        </Card>
        <Card title={tr("거래 패턴 분포")} right={patterns.data && <RulesChip rules={patterns.data.rules} />}>
          <Status state={patterns} />
          {patterns.data && <PatternBars p={patterns.data} />}
        </Card>
      </div>
      {diff.data?.available && <DiffCard d={diff.data} />}
      {trend.data?.available && <TrendCard t={trend.data} />}
      <div className="cols">
        <Card title={tr("모듈 의존 구조도")} right={<span className="muted small">{tr("결과서 4장과 같은 그림 · 색 = 난이도")}</span>}>
          <Figure name="modules" alt={tr("모듈 의존 구조도")} />
        </Card>
        <Card title={tr("거래 흐름 지도")} right={<span className="muted small">{tr("채널 → 연계 → 백엔드 → DB · 선 = 거래 수")}</span>}>
          <Figure name="flows" alt={tr("거래 흐름 지도")} />
        </Card>
      </div>
      {s && (
        <div className="muted small">
          {tr("시스템")} {s.system} {tr("· 스냅샷")} {s.snapshot} {tr("· 노드")} {s.nodes} {tr("· 엣지")} {s.edges} ·{" "}
          {Object.entries(s.nodesByKind)
            .map(([k, v]) => `${KIND_LABEL[k] ?? k} ${v}`)
            .join(" · ")}
          {!s.sourceAvailable && tr(" · 원문 루트 없음(--root 로 띄우면 원문 보기가 켜진다)")}
        </div>
      )}
    </div>
  );
}

function Kpi({ label, value, note, tone, link }: { label: string; value: number; note?: string; tone?: "warn"; link?: string }) {
  const body = (
    <>
      <div className="kpi-label">{label}</div>
      <div className="kpi-value">{value.toLocaleString(LOCALE)}</div>
      {note && <div className="kpi-note">{note}</div>}
    </>
  );
  return link ? (
    <a className={`kpi ${tone ?? ""}`} href={link}>
      {body}
    </a>
  ) : (
    <div className={`kpi ${tone ?? ""}`}>{body}</div>
  );
}

function StackTable({ stack }: { stack: Stack }) {
  return (
    <table className="grid compact">
      <thead>
        <tr>
          <th>{tr("분류")}</th>
          <th>{tr("항목")}</th>
          <th>{tr("버전")}</th>
          <th>{tr("상태")}</th>
          <th>{tr("근거")}</th>
        </tr>
      </thead>
      <tbody>
        {stack.items.map((it) => {
          return (
            <tr key={`${it.category}|${it.name}`}>
              <td className="muted nowrap">{CATEGORY[it.category] ?? it.category}</td>
              <td>{it.name}</td>
              <td className="mono">{it.versions.join(", ") || "—"}</td>
              <td>
                {it.eol?.length ? (
                  it.eol.map((e) => (
                    <span key={e.version + e.status} className={`badge eol-${e.status}`} title={e.note}>
                      {EOL_LABEL[e.status] ?? e.status}
                      {e.since && e.since !== "-" ? ` ${e.since}` : ""}
                    </span>
                  ))
                ) : (
                  <span className="muted">—</span>
                )}
              </td>
              <td>
                {it.evidence[0] ? <Loc location={it.evidence[0].location} title={it.name} /> : "—"}
                {it.evidenceTotal > 1 && <span className="muted small"> {tr("외")} {it.evidenceTotal - 1}</span>}
              </td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

function PatternBars({ p }: { p: Patterns }) {
  const rows = [
    ...p.patterns.map((x) => ({ key: x.id, label: `${x.id} ${x.name}`, sub: x.stages, n: x.transactions, rate: x.averageRate })),
    { key: "none", label: tr("미분류"), sub: tr("어느 정식 패턴에도 맞지 않음"), n: p.unclassified.length, rate: -1 },
  ];
  const max = Math.max(1, ...rows.map((r) => r.n));
  // 0건 정식 패턴은 접는다(D-146) — 다른 언어 패턴까지 다 나와 카드 절반을 채웠다
  const shown = rows.filter((r) => r.n > 0 || r.key === "none");
  const zero = rows.filter((r) => r.n === 0 && r.key !== "none");
  const bar = (r: (typeof rows)[number]) => (
    <div key={r.key} className={`bar-row ${r.n === 0 ? "zero" : ""}`}>
      <div className="bar-label">
        <div>{r.label}</div>
        <div className="muted small mono">{r.sub}</div>
      </div>
      <div className="bar-track">
        <div className={`bar ${r.key === "none" ? "bar-warn" : ""}`} style={{ width: `${(r.n / max) * 100}%` }} />
      </div>
      <div className="bar-value">
        {r.n}{tr("건")}{r.rate >= 0 && r.n > 0 ? <span className="muted small"> {tr("· 평균")} {r.rate}%</span> : null}
      </div>
    </div>
  );
  return (
    <div className="bars">
      {shown.map(bar)}
      {zero.length > 0 && (
        <details className="zero-patterns">
          <summary className="muted small">{tr("0건 패턴 {n}개 보기", { n: zero.length })}</summary>
          {zero.map(bar)}
        </details>
      )}
      <div className="muted small">
        {tr("일치율")} {p.threshold}{tr("% 미만·필수 단계 누락·미분류는")} <a href={href("review")}>{tr("검토 대기열")}</a>{tr("로 간다.")}
      </div>
    </div>
  );
}

// 결과서 그림(D-073)을 그대로: 서버가 결과서와 같은 SVG 를 준다.
function Figure({ name, alt }: { name: string; alt: string }) {
  return (
    <div className="mri-figure">
      <img src={apiUrl("mri-figure", { name })} alt={alt} />
    </div>
  );
}

const TREND_TX_SHOWN = 10;

// 여러 회차 추이(D-077): 결과서 "분석 추이" 장의 그림 그대로 + 회차·규칙 판 바뀜 + 지표 값 표 + 거래 난이도 추이(D-079, 앞 10건).

function TrendCard({ t }: { t: MriTrend }) {
  const rounds = t.rounds ?? [];
  const breaks = rounds.filter((r) => r.ruleGaps && r.ruleGaps.length > 0);
  const txs = (t.transactions ?? []).slice(0, TREND_TX_SHOWN);
  const txTotal = t.transactionsTotal ?? txs.length;
  return (
    <Card
      title={tr("분석 추이")}
      right={
        <span className="muted small">
          {rounds.length}{tr("회차 ·")} {rounds[0]?.column} ~ {rounds[rounds.length - 1]?.column} {tr("· 값은 그 회차 결과서 그대로")}
        </span>
      }
    >
      {breaks.length > 0 && (
        <p className="warn-text small">
          {tr("규칙 판이 앞 회차와 다른 회차:")}{" "}
          {breaks
            .map((r) => tr("{round}회차({1})", { round: r.round, "1": (r.ruleGaps ?? []).map((g) => g.rule).join("·") }))
            .join(" · ")}
          {tr(". 그림의 주황 점선 — 그 사이 변화에는 규칙 탓도 섞일 수 있다.")}
        </p>
      )}
      <Figure name="trend" alt={tr("주요 지표 추이")} />
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("지표")}</th>
            {rounds.map((r) => (
              <th key={r.round}>{r.column}</th>
            ))}
            <th>{tr("처음 대비")}</th>
          </tr>
        </thead>
        <tbody>
          {(t.series ?? []).map((s) => (
            <tr key={s.name}>
              <td>{s.name}</td>
              {s.values.map((v, i) => (
                <td key={i} className="mono">
                  {v}
                </td>
              ))}
              <td className="mono">{tr(s.delta)}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {txs.length > 0 && (
        <>
          <h4>
            {tr("거래 난이도 추이")}{" "}
            <span className="muted small">
              {tr("마지막 회차 점수 높은 순")}
              {txTotal > txs.length ? tr(" · 앞 {length}건(전체 {txTotal}건은 결과서 xlsx)", { length: txs.length, txTotal }) : ""}
            </span>
          </h4>
          <table className="grid compact">
            <thead>
              <tr>
                <th>{tr("거래")}</th>
                {rounds.map((r) => (
                  <th key={r.round}>{r.column}</th>
                ))}
                <th>{tr("처음 대비")}</th>
                <th>{tr("등급")}</th>
              </tr>
            </thead>
            <tbody>
              {txs.map((x) => (
                <tr key={x.key}>
                  <td title={x.key}>{x.name}</td>
                  {x.values.map((v, i) => (
                    <td key={i} className="mono" title={x.grades[i]}>
                      {v}
                    </td>
                  ))}
                  <td className="mono">{tr(x.delta)}</td>
                  <td>{x.gradeChange}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </Card>
  );
}

const KIND_CLASS: Record<string, string> = { 추가: "ok", 삭제: "warn", 변경: "" };

// 지난 분석 대비(D-074): 지표 변화 · 분야별 수 · 항목 변화(앞 12건, 전체는 결과서 xlsx).
export function DiffCard({ d }: { d: MriDiff }) {
  const changes = d.changes ?? [];
  return (
    <Card
      title={tr("지난 분석 대비")}
      right={
        <span className="muted small">
          {tr("지난")} {d.previous} {tr("→ 이번")} {d.current} ·{" "}
          {d.method === "digest" ? tr("지난 결과서 요지와 비교") : tr("같은 규칙으로 다시 계산")}
        </span>
      }
    >
      {d.ruleGaps && d.ruleGaps.length > 0 && (
        <p className="warn-text small">
          {tr("규칙 판이 달라 다시 계산할 수 없다(")}
          {d.ruleGaps.map((g) => `${g.rule}: ${g.previous} → ${g.current}`).join(" · ")}).{" "}
          {(d.ruleAffectedAreas ?? []).join("·")} {tr("변화에는 규칙 탓도 섞일 수 있다 — 원문 변화만 보려면 지난 .db 로 비교한다.")}
        </p>
      )}
      <div className="kpis">
        {(d.metrics ?? []).map((m) => (
          <div key={m.label} className={`kpi ${m.delta !== "같음" ? "warn" : ""}`}>
            <div className="kpi-label">{m.label}</div>
            <div className="kpi-value">{m.after}</div>
            <div className="kpi-note">
              {tr("지난")} {m.before} · {tr(m.delta)}
            </div>
          </div>
        ))}
      </div>
      {changes.length === 0 ? (
        <div className="notice">{tr("지난 분석과 달라진 항목이 없다.")}</div>
      ) : (
        <div className="stack-v">
          <table className="grid compact diff-areas">
            <thead>
              <tr>
                <th>{tr("분야")}</th>
                <th>{tr("추가")}</th>
                <th>{tr("삭제")}</th>
                <th>{tr("변경")}</th>
              </tr>
            </thead>
            <tbody>
              {(d.areas ?? []).map((a) => (
                <tr key={a.area}>
                  <td>{a.area}</td>
                  <td className="mono">{a.added}</td>
                  <td className="mono">{a.removed}</td>
                  <td className="mono">{a.changed}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <table className="grid compact">
            <thead>
              <tr>
                <th>{tr("분야")}</th>
                <th>{tr("구분")}</th>
                <th>{tr("항목")}</th>
                <th>{tr("지난 → 이번")}</th>
              </tr>
            </thead>
            <tbody>
              {changes.slice(0, 12).map((c, i) => (
                <tr key={i}>
                  <td className="muted nowrap">{c.area}</td>
                  <td>
                    <span className={`badge ${KIND_CLASS[c.kind] ?? ""}`}>{c.kind}</span>
                  </td>
                  <td>{c.item}</td>
                  <td className="small diff-values">
                    {c.before || "—"} → {c.after || "—"}
                  </td>
                </tr>
              ))}
              {changes.length > 12 && (
                <tr>
                  <td colSpan={4} className="muted small">
                    {tr("외")} {changes.length - 12}{tr("건 — 전체는 결과서 xlsx 의 \"지난 분석 대비\" 시트")}
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        </div>
      )}
    </Card>
  );
}

/** 은행 예외가 곧 만료되거나 이미 만료됐으면 배지(D-080). 누르면 취약점 탭의 만료 임박 카드로. */
export function ExpiringBadge({ s }: { s: Stack }) {
  const soon = s.exceptionsExpiring ?? 0;
  const lapsed = s.exceptionsLapsed ?? 0;
  if (soon === 0 && lapsed === 0) return null;
  return (
    <>
      {" "}
      <a href={href("vulns")} className="badge warn" title={tr("은행 예외 목록 — 만료일 전에 다시 검토한다")}>
        {soon > 0 && tr("예외 {soon}줄 {expiringDays}일 안 만료", { soon, expiringDays: s.expiringDays })}
        {soon > 0 && lapsed > 0 && " · "}
        {lapsed > 0 && tr("만료 {lapsed}줄", { lapsed })}
      </a>
    </>
  );
}
