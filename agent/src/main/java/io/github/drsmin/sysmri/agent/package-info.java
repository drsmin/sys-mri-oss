/**
 * 현대화 에이전트(FR-50~52, D-026). 난이도 점수(D-025)로 거래 하나를 고르고, 그래프에서 그 거래의 분석 묶음(흐름·원본 소스·SQL·테이블)을 모아
 * 브리프를 쓰고, 생성기({@link io.github.drsmin.sysmri.agent.CodeGenerator})가 낸 새 코드를 컴파일해 원본과 같은 DB·같은 입력으로
 * 돌려 비교한다(차등 특성 검증). 다르면 차이를 생성기에 되돌려 최대 3회 고친다(FR-51). core 만 알고, 원본·새 코드는 실행 때 받은 클래스패스로 따로 띄운
 * 클래스로더에서 돈다.
 */
package io.github.drsmin.sysmri.agent;
