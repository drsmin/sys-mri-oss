// 패턴 검토 대기열(FR-83·84): 표준 패턴에서 벗어난 거래와, 거래 하나의 기대 단계 대 관측 단계·어긋남·판정 근거.
import { tr } from "../i18n";
import { createColumnHelper } from "@tanstack/react-table";
import { api, type FlowDetail, type Queue, type QueueItem, type TransactionDetail } from "../api";
import { DataTable } from "../components/DataTable";
import { go, href } from "../router";
import { Card, Loc, PathTail, RulesChip, Status, useLoad } from "../ui";

const REASON: Record<string, string> = {
  UNCLASSIFIED: tr("미분류"),
  LOW_RATE: tr("일치율 낮음"),
  MISSING_REQUIRED: tr("필수 단계 누락"),
};

const col = createColumnHelper<QueueItem>();

export function Review({ entry }: { entry?: string }) {
  const queue = useLoad("queue", () => api<Queue>("review-queue", { limit: 200 }));
  const tx = useLoad(entry ?? null, () => api<TransactionDetail>("transaction", { entry }));
  const q = queue.data;
  const columns = [
    col.accessor("name", {
      header: tr("거래(화면)"),
      cell: (c) => (
        <div>
          <div>{c.getValue()}</div>
          <PathTail text={c.row.original.entry.replace(/^[a-z]+:/, "")} />
        </div>
      ),
    }),
    col.accessor("pattern", { header: tr("패턴"), cell: (c) => c.getValue() ?? <span className="warn-text">{tr("없음")}</span> }),
    col.accessor("rate", { header: tr("일치율"), cell: (c) => <Rate rate={c.getValue()} threshold={q?.threshold ?? 80} /> }),
    col.accessor("reasons", {
      header: tr("사유"),
      enableSorting: false,
      cell: (c) =>
        c.getValue().map((r) => (
          <span key={r} className="badge warn">
            {REASON[r] ?? r}
          </span>
        )),
    }),
    col.accessor("deviations", { header: tr("어긋난 단계"), enableSorting: false, cell: (c) => c.getValue().join(", ") }),
    col.accessor("tables", { header: tr("테이블"), enableSorting: false, cell: (c) => c.getValue().map(short).join(", ") }),
  ];
  return (
    <div className="stack-v">
      <Status state={queue} />
      {q && (
        <Card
          title={tr("검토 대기열 {total} / 거래 {ofTransactions}", { total: q.total, ofTransactions: q.ofTransactions })}
          right={
            <span className="muted small">
              {tr("임계값")} {q.threshold}% <RulesChip rules={q.rules} />
            </span>
          }
        >
          <DataTable
            data={q.items}
            columns={columns}
            rowKey={(i) => i.entry}
            selected={entry}
            onRowClick={(i) => go("review", { entry: i.entry })}
          />
          <div className="muted small hint">
            {tr("처리는 사람이 CLI 로 한다:")} <code>{tr("sysmri review approve <진입점>")}</code>{tr("(허용 변형) ·")}{" "}
            <code>{tr("review register <패턴id>")}</code>{tr("(새 정식 패턴) ·")} <code>{tr("review except <진입점>")}</code>{tr("(의도된 비정형)")}
          </div>
        </Card>
      )}
      {entry && <Status state={tx} />}
      {tx.data && <TransactionView t={tx.data} threshold={q?.threshold ?? 80} />}
    </div>
  );
}

function TransactionView({ t, threshold }: { t: TransactionDetail; threshold: number }) {
  return (
    <Card
      title={`${t.name} — ${t.pattern ?? tr("미분류")} · ${t.match}`}
      right={
        <span className="row">
          <Rate rate={t.rate} threshold={threshold} />
          <a className="button" href={href("flow", { entry: t.entry })}>
            {tr("흐름 맵 →")}
          </a>
        </span>
      }
    >
      <div className="muted small mono">{t.entry}</div>
      {t.flows.map((f, i) => (
        <FlowCompare key={i} f={f} />
      ))}
    </Card>
  );
}

function FlowCompare({ f }: { f: FlowDetail }) {
  const missing = new Set(f.deviations.filter((d) => d.type === "MISSING").map((d) => d.stage));
  const observed = f.observed.split(" > ");
  const expected = f.expected?.split(" > ") ?? [];
  return (
    <div className="flow-compare">
      <div className="muted small">
        {tr("경로")} {f.paths}{tr("개")}{f.codes.length ? tr(" · 거래코드 {0}", { "0": f.codes.join(", ") }) : ""}
        {f.patternName ? ` · ${f.pattern} ${f.patternName}` : ""}
      </div>
      {expected.length > 0 && (
        <div className="stages">
          <span className="stages-label">{tr("기대")}</span>
          {expected.map((s, i) => (
            <span key={i} className={`stage ${missing.has(s.replace(/\?$/, "")) ? "missing" : ""}`}>
              {s}
            </span>
          ))}
        </div>
      )}
      <div className="stages">
        <span className="stages-label">{tr("관측")}</span>
        {observed.map((s, i) => (
          <span key={i} className={`stage ${expected.length && !expected.includes(s) ? "extra" : "ok"}`}>
            {s}
          </span>
        ))}
      </div>
      {f.deviations.length > 0 && (
        <ul className="deviations">
          {f.deviations.map((d, i) => (
            <li key={i}>
              <span className="badge warn">{d.type === "MISSING" ? tr("누락") : d.type === "EXTRA" ? tr("추가") : d.type}</span>{" "}
              {d.stage} {d.location && <Loc location={d.location} />}
            </li>
          ))}
        </ul>
      )}
      <table className="grid compact">
        <thead>
          <tr>
            <th>{tr("단계")}</th>
            <th>{tr("노드")}</th>
            <th>{tr("판정 근거")}</th>
            <th>{tr("위치")}</th>
          </tr>
        </thead>
        <tbody>
          {f.steps.map((s, i) => (
            <tr key={i}>
              <td className="mono strong">{s.stage}</td>
              <td className="mono small">{s.node}</td>
              <td className="muted small">{s.basis}</td>
              <td>
                <Loc location={s.location} title={s.stage} />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

function Rate({ rate, threshold }: { rate: number; threshold: number }) {
  return (
    <span className="rate" title={tr("임계값 {threshold}%", { threshold })}>
      <span className="rate-track">
        <span className={`rate-bar ${rate < threshold ? "low" : ""}`} style={{ width: `${rate}%` }} />
      </span>
      <span className="mono">{rate}%</span>
    </span>
  );
}

function short(s: string) {
  return s.replace(/^table:/, "");
}
