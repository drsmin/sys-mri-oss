"""sysmri agent-eval 평가 세트를 LangGraph 그래프로 다시 돌려 LangSmith 런 JSON 을 남긴다(D-116).

튜닝(모델 교체·프롬프트 변경) 뒤 이 스크립트로 같은 입력을 다시 돌리고, 나온 파일을
`sysmri agent-eval --cases cases.json --agent-trace runs.json` 으로 기준과 견준다.

    python run_eval.py cases.json --graph my_agent.graph:graph --out runs.json
        [--path src] [--context my_agent.context:Context] [--context-arg model=openai/gpt-5.4-mini]
        [--config '{"configurable": {"model": "..."}}'] [--only c001,c003] [--recursion-limit 25] [--pause 0]

- 케이스마다 앞 대화(history) + 사용자 말(input)을 {"messages": [...]} 로 넣는다. 상태 모양이 다르면 build_input() 을 고친다.
- 루트 런 메타데이터에 eval_case(케이스 id)·thread_id·turn 을 싣는다 — sysmri 가 이것으로 케이스를 정확히 맞춘다.
- 실행이 실패해도 트레이스는 남긴다(실패도 비교 대상이다).
- 필요한 것: langchain-core(그래프가 쓰는 판). 네트워크·키는 그래프가 원래 쓰던 그대로.
"""

import argparse
import asyncio
import importlib
import json
import sys
import time

from langchain_core.tracers.base import AsyncBaseTracer


class Collect(AsyncBaseTracer):
    """끝난 루트 런(자식 포함)을 모은다 — LangChainTracer 가 LangSmith 로 보내는 것과 같은 Run 객체."""

    def __init__(self):
        super().__init__()
        self.roots = []

    async def _persist_run(self, run):
        self.roots.append(run)


def flatten(run, out):
    d = run.model_dump(mode="json", exclude={"child_runs"}) if hasattr(run, "model_dump") else run.dict(exclude={"child_runs"})
    out.append(d)
    for c in run.child_runs:
        flatten(c, out)


def load(ref):
    module, _, attr = ref.partition(":")
    obj = importlib.import_module(module)
    for part in (attr or "graph").split("."):
        obj = getattr(obj, part)
    return obj


def build_input(case):
    """케이스 → 그래프 입력. 메시지 상태(MessagesState 등)가 아니면 여기를 고친다."""
    messages = [{"role": "assistant" if m["role"] == "ai" else m["role"], "content": m["content"]}
                for m in case.get("history", [])]
    messages.append({"role": "user", "content": case["input"]})
    return {"messages": messages}


async def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("cases")
    p.add_argument("--graph", required=True, help="모듈:속성 (예 react_agent.graph:graph)")
    p.add_argument("--out", default="runs.json")
    p.add_argument("--path", action="append", default=[], help="sys.path 에 더할 폴더")
    p.add_argument("--context", help="런타임 컨텍스트 클래스 모듈:이름(LangGraph context_schema)")
    p.add_argument("--context-arg", action="append", default=[], help="컨텍스트 인자 키=값")
    p.add_argument("--config", default="{}", help="RunnableConfig JSON(configurable 등)")
    p.add_argument("--only", help="이 케이스 id 만(쉼표)")
    p.add_argument("--recursion-limit", type=int, default=25)
    p.add_argument("--pause", type=float, default=0, help="케이스 사이 쉬는 초(무료 모델 요청 제한)")
    a = p.parse_args()

    sys.path[:0] = a.path
    with open(a.cases, encoding="utf-8") as f:
        data = json.load(f)
    if data.get("format") != "sysmri-eval/1":
        sys.exit("평가 세트(sysmri-eval/1)가 아니다: " + a.cases)
    graph = load(a.graph)
    kwargs = {}
    if a.context:
        ctx_args = dict(kv.split("=", 1) for kv in a.context_arg)
        kwargs["context"] = load(a.context)(**ctx_args)
    only = set(a.only.split(",")) if a.only else None

    tracer = Collect()
    ok = failed = 0
    for case in data["cases"]:
        if case.get("skip") or (only and case["id"] not in only):
            continue
        cfg = json.loads(a.config)
        cfg.setdefault("callbacks", []).append(tracer)
        cfg["metadata"] = {**cfg.get("metadata", {}), "eval_case": case["id"],
                           "thread_id": case.get("thread", ""), "turn": case.get("turn", "")}
        cfg["recursion_limit"] = a.recursion_limit
        cfg.setdefault("run_name", case.get("agent") or None)
        if cfg["run_name"] is None:
            del cfg["run_name"]
        started = time.time()
        try:
            await graph.ainvoke(build_input(case), cfg, **kwargs)
            ok += 1
            print(case["id"], "ok", "%.1fs" % (time.time() - started), file=sys.stderr)
        except Exception as e:  # 트레이스는 남는다
            failed += 1
            print(case["id"], "error", type(e).__name__, e, file=sys.stderr)
        if a.pause:
            await asyncio.sleep(a.pause)

    runs = []
    for r in tracer.roots:
        flatten(r, runs)
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump(runs, f, ensure_ascii=False, indent=1, default=str)
    print("케이스 %d 성공 · %d 실패 → %s (런 %d)" % (ok, failed, a.out, len(runs)), file=sys.stderr)


if __name__ == "__main__":
    asyncio.run(main())
