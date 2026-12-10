// 취약점(D-066): 반입한 오프라인 번들(OSV)로 본 CVE. 우리 시스템에 걸린 것(라이브러리 좌표·버전 → 근거 파일:줄·모듈)과
// 번들 전체 검색(CVE 번호·패키지·낱말, 우리 시스템이 걸렸는지). 결과에는 늘 데이터 기준일을 보인다.
// 지난 번들 대비(D-068): serve --vuln-prev 로 띄우면 새로 걸림·바뀜·해소와 사유.
// 예외 목록(D-070): serve --vuln-exceptions 로 띄우면 받아들인 것은 "예외 처리됨" 카드로 따로, 만료된 것은 다시 표에.
// 예외 고치기(D-078): --vuln-exceptions-writable 이면 걸린 CVE 옆에서 바로 추가·연장·수정·삭제 — 같은 파일에 쓰고 이력을 남긴다.
import { tr } from "../i18n";
import { Fragment, useState } from "react";
import {
  api,
  type ExceptionList,
  type BundleAdvisory,
  type ChangeKind,
  type Severity,
  type VulnChange,
  type VulnException,
  type VulnHit,
  type Vulns as VulnsT,
} from "../api";
import { go } from "../router";
import { Card, Loc, Status, useLoad } from "../ui";
import { type Editing, ExceptionEditor, ExceptionFiles, rowFor } from "./VulnExceptions";

const SEVERITIES: Severity[] = ["CRITICAL", "HIGH", "MEDIUM", "LOW"];
const SEV_LABEL: Record<string, string> = { CRITICAL: tr("치명"), HIGH: tr("높음"), MEDIUM: tr("중간"), LOW: tr("낮음"), UNKNOWN: tr("모름") };
const CHANGE_LABEL: Record<ChangeKind, string> = { NEW: tr("새로 걸림"), CHANGED: tr("바뀜"), RESOLVED: tr("해소") };
const CHANGE_TONE: Record<ChangeKind, string> = { NEW: "eol-VULNERABLE", CHANGED: "warn", RESOLVED: "ok" };

export function SeverityBadge({ s }: { s: string }) {
  return <span className={`badge sev-${s}`}>{SEV_LABEL[s] ?? s}</span>;
}

export function Vulns({ scope, q, severity }: { scope: string; q?: string; severity?: string }) {
  const [text, setText] = useState(q ?? "");
  // 예외를 고치면 tick 을 올려 판정·목록을 다시 부른다
  const [tick, setTick] = useState(0);
  const [editing, setEditing] = useState<Editing | null>(null);
  const data = useLoad(`${scope}|${q ?? ""}|${severity ?? ""}|${tick}`, () =>
    api<VulnsT>("vulns", { scope, q, severity, limit: 500 }),
  );
  const exl = useLoad(`exc|${tick}`, () => api<ExceptionList>("vuln-exceptions"));
  const v = data.data;
  const ex = exl.data;
  const edit: EditCtx = {
    ex,
    editing,
    setEditing,
    changed: () => {
      setEditing(null);
      setTick((t) => t + 1);
    },
    reload: () => setTick((t) => t + 1),
  };
  const nav = (p: { scope?: string; q?: string; severity?: string }) =>
    go("vulns", { scope: p.scope ?? scope, q: p.q ?? q, severity: p.severity ?? severity });
  return (
    <div className="stack-v">
      <form
        className="searchbar"
        onSubmit={(e) => {
          e.preventDefault();
          go("vulns", { scope, q: text.trim() || undefined, severity });
        }}
      >
        <input
          value={text}
          onChange={(e) => setText(e.target.value)}
          placeholder={tr("CVE-2021-44228 · GHSA-… · jackson-databind · log4j · 낱말(deserialization)")}
        />
        <button type="submit">{tr("찾기")}</button>
      </form>
      <div className="toolbar wrap">
        <div className="seg">
          <button className={scope !== "bundle" ? "on" : undefined} onClick={() => nav({ scope: "system" })}>
            {tr("우리 시스템에 걸린 것")}
          </button>
          <button className={scope === "bundle" ? "on" : undefined} onClick={() => nav({ scope: "bundle" })}>
            {tr("번들 전체에서 찾기")}
          </button>
          <button className={scope === "changes" ? "on" : undefined} onClick={() => nav({ scope: "changes" })}>
            {tr("지난 번들 대비")}
          </button>
        </div>
        <label>
          {tr("심각도")}{" "}
          <select
            value={severity ?? ""}
            onChange={(e) => go("vulns", { scope, q, severity: e.target.value || undefined })}
          >
            <option value="">{tr("전부")}</option>
            {SEVERITIES.map((s) => (
              <option key={s} value={s}>
                {SEV_LABEL[s]} {tr("이상")}
              </option>
            ))}
          </select>
        </label>
        <span className="spacer" />
        {v?.loaded && (
          <span className="muted small" title={tr("만든 날 {0} · 번들 공지 {bundleSize}줄", { "0": v.built ?? "-", bundleSize: v.bundleSize })}>
            {v.previous && (
              <>
                {tr("지난 기준일")} <b>{v.previous.asOf}</b> →{" "}
              </>
            )}
            {tr("데이터 기준일")} <b>{v.asOf}</b> · {v.source}
          </span>
        )}
      </div>
      <Status state={data} />
      {v && !v.loaded && <div className="notice">{v.hint}</div>}
      {v?.loaded && v.jarHashes && <JarHashNote h={v.jarHashes} />}
      {v?.loaded && v.scope === "system" && <ExpiringCard v={v} edit={edit} />}
      {v?.loaded && v.scope === "system" && <SystemHits v={v} edit={edit} />}
      {v?.loaded && v.scope === "system" && v.exceptionsLoaded && <ExceptedHits v={v} edit={edit} />}
      {v?.loaded && v.scope === "system" && ex?.configured && <ExceptionFiles ex={ex} edit={edit} />}
      {v?.loaded && v.scope === "bundle" && <BundleHits v={v} />}
      {v?.loaded && v.scope === "changes" && !v.previousLoaded && <div className="notice">{v.hint}</div>}
      {v?.loaded && v.scope === "changes" && v.previousLoaded && <ChangeHits v={v} />}
    </div>
  );
}

/** 예외 고치기 상태(화면 하나에 편집 칸 하나). */
export interface EditCtx {
  ex?: ExceptionList;
  editing: Editing | null;
  setEditing: (e: Editing | null) => void;
  changed: () => void;
  reload: () => void;
}

const rowKey = (h: VulnHit) => `${h.advisory}|${h.coord}|${h.location}`;

/** 걸린 CVE 옆 단추: 예외 없으면 "예외 추가", 만료된 예외면 "연장". */
function HitAction({ h, edit }: { h: VulnHit; edit: EditCtx }) {
  if (!edit.ex?.writable) return null;
  const key = rowKey(h);
  const row = h.exception ? rowFor(edit.ex, h.exception.source) : undefined;
  if (row) {
    return (
      <button className="small" onClick={() => edit.setEditing({ key, action: "extend", row })}>
        {tr("연장")}
      </button>
    );
  }
  return (
    <button className="small" onClick={() => edit.setEditing({ key, action: "add", hit: h })}>
      {tr("예외 추가")}
    </button>
  );
}

function EditorRow({ k, cols, edit }: { k: string; cols: number; edit: EditCtx }) {
  if (!edit.editing || edit.editing.key !== k || !edit.ex) return null;
  return (
    <tr className="edit-row">
      <td colSpan={cols}>
        <ExceptionEditor ex={edit.ex} editing={edit.editing} edit={edit} />
      </td>
    </tr>
  );
}

function SystemHits({ v, edit }: { v: VulnsT; edit: EditCtx }) {
  const items = (v.items ?? []) as VulnHit[];
  const w = edit.ex?.writable === true;
  const cols = w ? 8 : 7;
  return (
    <Card
      title={tr("우리 시스템에 걸린 취약점 {total}건", { total: v.total })}
      right={
        <span className="small">
          {Object.entries(v.bySeverity ?? {}).map(([s, n]) => (
            <span key={s}>
              <SeverityBadge s={s} />
              {n}{" "}
            </span>
          ))}
          {v.modules?.length ? <span className="muted"> {tr("· 모듈")} {v.modules.join(", ")}</span> : null}
        </span>
      }
    >
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("심각도")}</th>
            <th>CVE</th>
            <th>{tr("라이브러리")}</th>
            <th>{tr("버전")}</th>
            <th>{tr("고친 버전")}</th>
            <th>{tr("모듈")}</th>
            <th>{tr("근거")}</th>
            {w && <th>{tr("예외")}</th>}
          </tr>
        </thead>
        <tbody>
          {items.map((h) => (
            <Fragment key={rowKey(h)}>
            <tr>
              <td>
                <SeverityBadge s={h.severity} />
              </td>
              <td>
                <div className="mono">{h.id}</div>
                <div className="muted small" title={h.summary}>
                  {h.advisory !== h.id ? h.advisory + " · " : ""}
                  {h.summary}
                </div>
              </td>
              <td className="mono small">
                {h.coord}
                {!h.exact && (
                  <span className="badge warn" title={tr("groupId 없이 artifactId 만으로 맞춘 추정 — 근거를 확인한다")}>
                    {tr("추정")}
                  </span>
                )}
                {h.exception && <ExpiredBadge x={h.exception} />}
              </td>
              <td className="mono">{h.version}</td>
              <td className="mono">{h.fixed ? tr("{fixed} 이상", { fixed: h.fixed }) : "—"}</td>
              <td className="nowrap">{h.module}</td>
              <td>
                <Loc location={h.location} title={h.stack} />
              </td>
              {w && (
                <td className="nowrap">
                  <HitAction h={h} edit={edit} />
                </td>
              )}
            </tr>
            <EditorRow k={rowKey(h)} cols={cols} edit={edit} />
            </Fragment>
          ))}
          {items.length === 0 && (
            <tr>
              <td colSpan={cols} className="muted center">
                {tr("걸린 취약점이 없다(번들 기준일")} {v.asOf})
              </td>
            </tr>
          )}
        </tbody>
      </table>
    </Card>
  );
}

function ExpiredBadge({ x }: { x: VulnException }) {
  return (
    <span
      className="badge eol-VULNERABLE"
      title={tr("예외 만료 {expires} · 승인 {approver} · {reason} ({source}) — 다시 검토한다", { expires: x.expires, approver: x.approver, reason: x.reason, source: x.source })}
    >
      {tr("예외 만료")}
    </span>
  );
}

function JarHashNote({ h }: { h: NonNullable<VulnsT["jarHashes"]> }) {
  return (
    <div className="muted small">
      {tr("jar SHA-1 대응표")}{h.loaded ? tr(" {hashes}개로 좌표 확인 {resolved}곳", { hashes: h.hashes, resolved: h.resolved }) : tr(" 없음")}
      {h.guessed > 0 && (
        <>
          {" "}
          {tr("· groupId 추정으로 남은 jar")} <b>{h.guessed}</b>{tr("곳 —")} <span className="mono">sysmri jar-hashes</span> {tr("로 목록을 뽑아 대응표를 만든다")}
        </>
      )}
    </div>
  );
}

/** 모듈 범위 예외(D-080)면 그 모듈 이름. */
export function ScopeBadge({ x }: { x?: VulnException }) {
  if (!x?.modules?.length) return null;
  return (
    <span className="badge" title={tr("이 모듈(경로 앞부분) 근거만 가리는 예외")}>
      {x.modules.join(", ")}{tr("만")}
    </span>
  );
}

/**
 * 곧 만료되거나 이미 만료된 은행 예외(D-080). 정기 실행은 CLI --fail-on-expiring 종료 코드로 알리고, 화면은 맨 위 카드로 보인다.
 * 쓰기가 켜져 있으면 줄마다 바로 연장.
 */
function ExpiringCard({ v, edit }: { v: VulnsT; edit: EditCtx }) {
  const e = v.exceptions;
  const soon = e?.expiring ?? [];
  const lapsed = e?.lapsed ?? [];
  if (soon.length === 0 && lapsed.length === 0) return null;
  const w = edit.ex?.writable === true;
  const cols = w ? 7 : 6;
  const line = (x: VulnException, kind: "soon" | "lapsed") => {
    const key = `expiring|${x.source}`;
    const row = edit.ex ? rowFor(edit.ex, x.source) : undefined;
    return (
      <Fragment key={key}>
        <tr>
          <td>
            {kind === "soon" ? (
              <span className="badge warn">{x.daysLeft}{tr("일 남음")}</span>
            ) : (
              <span className="badge eol-VULNERABLE">{tr("만료")}</span>
            )}
          </td>
          <td className="mono nowrap">{x.id}</td>
          <td className="mono small">{x.target}</td>
          <td className="mono nowrap">{x.expires}</td>
          <td className="nowrap">{x.approver}</td>
          <td className="small" title={x.source}>
            {kind === "soon" ? tr("가리는 근거 {0}곳", { "0": x.covers ?? 0 }) : tr("다시 보이는 근거 {0}곳", { "0": x.covers ?? 0 })}
          </td>
          {w && (
            <td className="nowrap">
              {row && (
                <button className="small" onClick={() => edit.setEditing({ key, action: "extend", row })}>
                  {tr("연장")}
                </button>
              )}
            </td>
          )}
        </tr>
        <EditorRow k={key} cols={cols} edit={edit} />
      </Fragment>
    );
  };
  return (
    <Card
      title={tr("예외 만료 임박 {length}줄{1}", { length: soon.length, "1": lapsed.length ? tr(" · 만료 {n}줄", { n: lapsed.length }) : "" })}
      right={
        <span className="small muted">
          {tr("기준일")} {e?.today}{tr("부터")} {e?.soonDays ?? 30}{tr("일 안 · 정기 실행은")} <span className="mono">--fail-on-expiring</span>
        </span>
      }
    >
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("상태")}</th>
            <th>CVE</th>
            <th>{tr("대상")}</th>
            <th>{tr("만료일")}</th>
            <th>{tr("승인자")}</th>
            <th>{tr("영향")}</th>
            {w && <th>{tr("예외")}</th>}
          </tr>
        </thead>
        <tbody>
          {soon.map((x) => line(x, "soon"))}
          {lapsed.map((x) => line(x, "lapsed"))}
        </tbody>
      </table>
    </Card>
  );
}

function ExceptedHits({ v, edit }: { v: VulnsT; edit: EditCtx }) {
  const items = v.excepted ?? [];
  const e = v.exceptions;
  const w = edit.ex?.writable === true;
  const cols = w ? 9 : 8;
  return (
    <Card
      title={tr("예외 처리됨 {0}건", { "0": v.exceptedTotal ?? 0 })}
      right={
        <span className="small muted">
          {tr("예외 목록")} {e?.entries}{tr("줄 · 만료 판정")} {e?.today}
          {e?.expired ? tr(" · 만료돼 다시 보이는 것 {expired}", { expired: e.expired }) : ""}
          {e?.expiresSoon ? tr(" · {0}일 안 만료 {expiresSoon}", { "0": e.soonDays ?? 30, expiresSoon: e.expiresSoon }) : ""}
        </span>
      }
    >
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("심각도")}</th>
            <th>CVE</th>
            <th>{tr("라이브러리")}</th>
            <th>{tr("버전")}</th>
            <th>{tr("승인자")}</th>
            <th>{tr("만료일")}</th>
            <th>{tr("사유")}</th>
            <th>{tr("근거")}</th>
            {w && <th>{tr("예외")}</th>}
          </tr>
        </thead>
        <tbody>
          {items.map((h) => (
            <Fragment key={rowKey(h)}>
            <tr>
              <td>
                <SeverityBadge s={h.severity} />
              </td>
              <td className="mono nowrap">{h.id}</td>
              <td className="mono small">
                {h.coord}
                <ScopeBadge x={h.exception} />
              </td>
              <td className="mono">{h.version}</td>
              <td className="nowrap">{h.exception?.approver}</td>
              <td className="nowrap mono">
                {h.exception?.expires}
                {h.exception?.expiresSoon && <span className="badge warn">{h.exception.daysLeft}{tr("일 남음")}</span>}
              </td>
              <td className="small" title={h.exception?.source}>
                {h.exception?.reason}
              </td>
              <td>
                <Loc location={h.location} title={h.stack} />
              </td>
              {w && (
                <td className="nowrap">
                  <HitAction h={h} edit={edit} />
                </td>
              )}
            </tr>
            <EditorRow k={rowKey(h)} cols={cols} edit={edit} />
            </Fragment>
          ))}
          {items.length === 0 && (
            <tr>
              <td colSpan={cols} className="muted center">
                {tr("예외로 가린 취약점이 없다")}
              </td>
            </tr>
          )}
        </tbody>
      </table>
      {e && e.unused.length > 0 && (
        <div className="notice small">
          {tr("어느 취약점에도 붙지 않은 예외")} {e.unused.length}{tr("줄(이미 고쳤거나 오타):")}{" "}
          {e.unused.map((u) => `${u.id} ${u.target} (${u.source})`).join(" · ")}
        </div>
      )}
    </Card>
  );
}

function BundleHits({ v }: { v: VulnsT }) {
  const items = (v.items ?? []) as BundleAdvisory[];
  return (
    <Card title={tr("번들에서 찾은 공지 {total}건{1}", { total: v.total, "1": (v.total ?? 0) > items.length ? tr(" (앞 {n}건)", { n: items.length }) : "" })}>
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("심각도")}</th>
            <th>CVE</th>
            <th>{tr("패키지")}</th>
            <th>{tr("영향 버전")}</th>
            <th>{tr("우리 시스템")}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((a) => (
            <tr key={`${a.advisory}|${a.package}`}>
              <td>
                <SeverityBadge s={a.severity} />
              </td>
              <td>
                <div className="mono">{a.id}</div>
                <div className="muted small">{a.summary}</div>
              </td>
              <td className="mono small">{a.package}</td>
              <td className="mono small">{a.affected.join(" · ")}</td>
              <td>
                {a.affectsSystem ? (
                  <div>
                    {a.excepted ? (
                      <span className="badge ok" title={tr("은행 예외 목록으로 받아들인 것")}>
                        {tr("예외 처리됨")}
                      </span>
                    ) : (
                      <span className="badge eol-VULNERABLE">{tr("영향 있음")}</span>
                    )}
                    <span className="small">{a.modules?.join(", ")}</span>
                    {a.systemHits?.map((h) => {
                      const [ver, loc] = h.split(" @ ");
                      return (
                        <div key={h} className="small">
                          <span className="mono">{ver}</span> <Loc location={loc} />
                        </div>
                      );
                    })}
                  </div>
                ) : (
                  <span className="muted">{tr("없음")}</span>
                )}
              </td>
            </tr>
          ))}
          {items.length === 0 && (
            <tr>
              <td colSpan={5} className="muted center">
                {tr("번들에 맞는 공지가 없다(기준일")} {v.asOf})
              </td>
            </tr>
          )}
        </tbody>
      </table>
    </Card>
  );
}

function ChangeHits({ v }: { v: VulnsT }) {
  const items = (v.items ?? []) as VulnChange[];
  const c = v.counts;
  const a = v.advisoryCounts;
  return (
    <Card
      title={tr("지난 번들({asOf}) 대비 바뀐 근거 {total}곳", { asOf: v.previous?.asOf, total: v.total })}
      right={
        <span className="small">
          {(["NEW", "CHANGED", "RESOLVED"] as ChangeKind[]).map((k) => (
            <span key={k} title={tr("서로 다른 공지 {0}건", { "0": a?.[k] ?? 0 })}>
              <span className={`badge ${CHANGE_TONE[k]}`}>{CHANGE_LABEL[k]}</span>
              {c?.[k] ?? 0}{" "}
            </span>
          ))}
          <span className="muted">{tr("· 그대로")} {c?.UNCHANGED ?? 0}</span>
        </span>
      }
    >
      {v.previous?.reversed && (
        <div className="notice">{tr("지난 번들의 기준일이 이번 것보다 늦다 — --vuln 과 --vuln-prev 를 바꿔 준 것 아닌가")}</div>
      )}
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("구분")}</th>
            <th>{tr("심각도")}</th>
            <th>CVE</th>
            <th>{tr("라이브러리")}</th>
            <th>{tr("버전")}</th>
            <th>{tr("고친 버전")}</th>
            <th>{tr("사유")}</th>
            <th>{tr("근거")}</th>
          </tr>
        </thead>
        <tbody>
          {items.map((h) => (
            <tr key={`${h.change}|${h.advisory}|${h.coord}|${h.location}`}>
              <td className="nowrap">
                <span className={`badge ${CHANGE_TONE[h.change]}`}>{CHANGE_LABEL[h.change]}</span>
              </td>
              <td className="nowrap">
                {h.beforeSeverity && h.beforeSeverity !== h.severity && (
                  <>
                    <SeverityBadge s={h.beforeSeverity} />→
                  </>
                )}
                <SeverityBadge s={h.severity} />
              </td>
              <td>
                <div className="mono">{h.id}</div>
                <div className="muted small" title={h.summary}>
                  {h.summary}
                </div>
              </td>
              <td className="mono small">{h.coord}</td>
              <td className="mono">{h.version}</td>
              <td className="mono">{h.change !== "RESOLVED" && h.fixed ? tr("{fixed} 이상", { fixed: h.fixed }) : "—"}</td>
              <td className="small">{h.reason}</td>
              <td>
                <Loc location={h.location} title={`${h.stack} · ${h.module}`} />
              </td>
            </tr>
          ))}
          {items.length === 0 && (
            <tr>
              <td colSpan={8} className="muted center">
                {tr("두 번들 사이에 바뀐 것이 없다")}
              </td>
            </tr>
          )}
        </tbody>
      </table>
    </Card>
  );
}
