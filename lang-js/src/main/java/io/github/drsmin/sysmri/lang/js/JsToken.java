package io.github.drsmin.sysmri.lang.js;

/**
 * 토큰 하나(D-111).
 *
 * @param kind 종류
 * @param text 낱말·기호·문자열 값(따옴표 뗀 것). 템플릿 문자열은 {@code ${식}} 을 {@code {식}} 으로 바꾼 값. JSX 여는 태그는 태그 이름
 *     (조각 {@code <>} 은 빈 값), JSX 속성은 속성 이름
 * @param line 줄(1부터)
 * @param nl 앞 토큰과 줄이 바뀌었나(자동 세미콜론 추정용)
 */
record JsToken(Kind kind, String text, int line, boolean nl) {

  enum Kind {
    IDENT,
    STRING,
    TEMPLATE,
    NUMBER,
    PUNCT,
    REGEX,
    /** JSX 요소 시작({@code <Foo}). */
    JSX_OPEN,
    /** JSX 속성 이름. 값이 있으면 다음 토큰이 STRING 이거나 {@code { … }} 식. */
    JSX_ATTR,
    /** JSX 요소 끝({@code />} 또는 {@code </Foo>}). */
    JSX_END
  }

  boolean is(String s) {
    return (kind == Kind.PUNCT || kind == Kind.IDENT) && text.equals(s);
  }

  boolean ident() {
    return kind == Kind.IDENT;
  }

  boolean literal() {
    return kind == Kind.STRING || kind == Kind.TEMPLATE;
  }
}
