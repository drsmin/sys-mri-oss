# 지난 분석 판 (D-074)

`edits.tsv` 는 벤치 앱을 "6개월 전" 가상 판으로 되돌리는 편집이다: 계좌 개설 화면(XML B형·채널 컨트롤러) 없음 · jackson-databind 2.4.6 ·
지금은 없어진 메모 테이블 SQL. 사본에 걸어 지난 판을 만들고 지금 판과 견주면 `../expected/mri-diff.tsv` 가 나와야 한다(AC-40).

    python3 docs/verification/mri-prev.py benchmark build/mri-diff-prev/benchmark
    sysmri mri-diff --src benchmark --prev build/mri-diff-prev/benchmark --prev-date 2026-05-29
