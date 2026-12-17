// 지침 파일 미리 보기(D-152)·프롬프트 묶음(D-155)용 작은 Markdown 그리기 — sys-mri 가 쓰는 모양만(제목·표·목록·체크 칸·인용·문단·
// 울타리 코드·`코드`·**굵게**·HTML 주석).
// 라이브러리를 들이지 않는다(내부망 반입본 크기). 모르는 줄은 문단으로 보인다.
import type { ReactNode } from "react";

/** 줄 안: `코드`·**굵게**. */
export function inline(text: string): ReactNode[] {
  const out: ReactNode[] = [];
  const re = /(`[^`]+`|\*\*[^*]+\*\*)/g;
  let last = 0;
  let m: RegExpExecArray | null;
  let i = 0;
  while ((m = re.exec(text))) {
    if (m.index > last) out.push(text.slice(last, m.index));
    const s = m[0];
    out.push(s.startsWith("`") ? <code key={i++}>{s.slice(1, -1)}</code> : <strong key={i++}>{s.slice(2, -2)}</strong>);
    last = m.index + s.length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

/** 표 줄 → 칸(\| 는 칸 안 글자). */
export function cells(line: string): string[] {
  return line
    .trim()
    .replace(/^\||\|$/g, "")
    .split(/(?<!\\)\|/)
    .map((c) => c.trim().replace(/\\\|/g, "|"));
}

export function MarkdownLite({ text, id }: { text: string; id?: (heading: string) => string }) {
  const lines = text.split("\n");
  const blocks: ReactNode[] = [];
  let k = 0;
  for (let i = 0; i < lines.length; ) {
    const l = lines[i];
    if (!l.trim() || /^<!--.*-->$/.test(l.trim())) {
      i++;
      continue;
    }
    const fence = /^(```|~~~~)/.exec(l);
    if (fence) {
      const body: string[] = [];
      i++;
      while (i < lines.length && !lines[i].startsWith(fence[1])) body.push(lines[i++]);
      i++;
      blocks.push(<pre key={k++} className="md-raw">{body.join("\n")}</pre>);
      continue;
    }
    const h = /^(#{1,4}) (.*)$/.exec(l);
    if (h) {
      const level = h[1].length;
      const body = inline(h[2]);
      const anchor = id?.(h[2]);
      blocks.push(level <= 1 ? <h2 key={k++} id={anchor}>{body}</h2> : level === 2 ? <h3 key={k++} id={anchor}>{body}</h3> : <h4 key={k++} id={anchor}>{body}</h4>);
      i++;
      continue;
    }
    if (l.startsWith("|")) {
      const rows: string[][] = [];
      while (i < lines.length && lines[i].startsWith("|")) {
        if (!/^\|[\s:|-]+\|$/.test(lines[i].trim())) rows.push(cells(lines[i]));
        i++;
      }
      const [head, ...body] = rows;
      blocks.push(
        <div className="table-wrap" key={k++}>
          <table className="grid compact">
            <thead>
              <tr>{head.map((c, j) => <th key={j}>{inline(c)}</th>)}</tr>
            </thead>
            <tbody>
              {body.map((r, n) => (
                <tr key={n}>{r.map((c, j) => <td key={j} className={/^\d+$/.test(c) ? "num" : "small breakable"}>{inline(c)}</td>)}</tr>
              ))}
            </tbody>
          </table>
        </div>,
      );
      continue;
    }
    if (/^(- |\d+\. )/.test(l)) {
      const ordered = /^\d+\. /.test(l);
      const items: string[] = [];
      while (i < lines.length && (/^(- |\d+\. )/.test(lines[i]) || (/^ {2}\S/.test(lines[i]) && items.length))) {
        if (/^ {2}\S/.test(lines[i])) items[items.length - 1] += "\n" + lines[i].trim();
        else items.push(lines[i].replace(/^(- |\d+\. )/, "").replace(/^\[ \] /, "☐ ").replace(/^\[x\] /i, "☑ "));
        i++;
      }
      const lis = items.map((it, n) => (
        <li key={n}>
          {it.split("\n").map((part, j) => (j === 0 ? <span key={j}>{inline(part)}</span> : <div key={j} className="small muted">{inline(part)}</div>))}
        </li>
      ));
      blocks.push(ordered ? <ol key={k++}>{lis}</ol> : <ul key={k++}>{lis}</ul>);
      continue;
    }
    if (l.startsWith("> ")) {
      blocks.push(<blockquote key={k++}>{inline(l.slice(2))}</blockquote>);
      i++;
      continue;
    }
    if (l.startsWith("<!--") || l.startsWith("@")) {
      blocks.push(<pre key={k++} className="md-raw">{l}</pre>);
      i++;
      continue;
    }
    blocks.push(<p key={k++}>{inline(l)}</p>);
    i++;
  }
  return <div className="md-lite">{blocks}</div>;
}
