"""벤치 앱 사본에 benchmark/mri-prev/edits.tsv 를 걸어 지난 분석 판(D-074)을 만든다. 사용: python3 mri-prev.py <벤치 루트> <출력 폴더>"""
import shutil
import sys
from pathlib import Path

src, out = Path(sys.argv[1]), Path(sys.argv[2])
if out.exists():
    shutil.rmtree(out)
shutil.copytree(src, out, ignore=shutil.ignore_patterns("mri-prev", "expected", "vuln-sample"))
for line in (src / "mri-prev" / "edits.tsv").read_text(encoding="utf-8").splitlines():
    if not line.strip() or line.startswith("#"):
        continue
    cols = line.split("\t")
    target = out / cols[1]
    if cols[0] == "delete":
        target.unlink()
    elif cols[0] == "replace":
        text = target.read_text(encoding="utf-8")
        old, new = cols[2].replace("\\n", "\n"), cols[3].replace("\\n", "\n")
        if text.count(old) != 1:
            sys.exit(f"{cols[1]}: 찾을 글이 한 번이 아니다: {old!r}")
        target.write_text(text.replace(old, new, 1), encoding="utf-8")
    else:
        sys.exit("모르는 op: " + cols[0])
