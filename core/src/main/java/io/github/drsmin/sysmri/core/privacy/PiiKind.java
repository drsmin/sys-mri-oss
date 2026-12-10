package io.github.drsmin.sysmri.core.privacy;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 개인정보 종류(D-120). 이름 사전은 컬럼·필드·변수 이름을 {@code _} 로 가른 소문자 낱말 줄({@code cust_jumin_no})에 건다 — 낱말 경계라야
 * {@code classname} 의 {@code ssn} 같은 헛것을 피한다. 주석 사전은 DDL 컬럼 주석({@code COMMENT ON COLUMN}·MySQL
 * {@code COMMENT})에 건다. 기준 파일 {@code privacy.name.<종류>} 가 이름 정규식을 더한다.
 */
public enum PiiKind {
  RRN(
      "rrn",
      "주민등록번호",
      Category.UNIQUE,
      "jumin\\w*|jmno|jmn_no|rrn|rrno|ssn|rsdnt(?:_?reg)?_?no|rsdt_?no|resident(?:_?reg(?:istration)?)?_?(?:no|num|number)"
          + "|res_?reg_?no|ihidnum|idnt_?no",
      "주민(?:등록)?번호"),
  ALIEN(
      "alien",
      "외국인등록번호",
      Category.UNIQUE,
      "frgnr_?(?:reg_?)?no|frgn_?reg_?no|alien_?(?:reg_?)?(?:no|num|number)|foreigner_?(?:reg_?)?(?:no|num|number)",
      "외국인\\s*등록\\s*번호"),
  PASSPORT(
      "passport",
      "여권번호",
      Category.UNIQUE,
      "(?:passport|psprt|pspt)(?:_?(?:no|num|number))?",
      "여권\\s*번호"),
  DRIVER(
      "driver",
      "운전면허번호",
      Category.UNIQUE,
      "(?:drv|driver|drvr|dl)_?(?:lic|license|licence|lcns)_?(?:no|num|number)|driver_?licen[cs]e|drvlic_?no|dvlic_?no",
      "운전\\s*면허\\s*번호|면허\\s*번호"),
  CARD(
      "card",
      "카드번호",
      Category.FINANCE,
      "(?:card|crd|cc)_?(?:no|num|number|nmbr)|credit_?card(?:_?(?:no|num|number))?",
      "카드\\s*번호"),
  ACCOUNT(
      "account",
      "계좌번호",
      Category.FINANCE,
      "(?:acct|acnt|account|acc|bnkb|bank_?acct|dpst_?acct|pay_?acct|rfnd_?acct|wdrw_?acct)_?(?:no|num|number|nmbr)"
          + "|acno|actno|bank_?account",
      "계좌\\s*번호|통장\\s*번호|계좌"),
  PHONE(
      "phone",
      "전화번호",
      Category.GENERAL,
      "(?:phone|telephone|mobile|tel|telno|mbltel|mbl_?tel|cphn|celph|mphn|mbtl|cellphone|hndphn|handphone)(?:_?(?:no|num|number|nbr))?"
          + "|(?:hp|cell|cel|mbl|mob)_?(?:no|num|number|nbr|tel)",
      "전화\\s*번호|휴대\\s*(?:폰|전화)|핸드폰|연락처"),
  EMAIL(
      "email",
      "이메일",
      Category.GENERAL,
      "e_?mail(?:_?addr(?:ess)?)?|eml(?:_?addr)?|mail_?addr(?:ess)?",
      "이메일|전자\\s*우편|메일\\s*주소"),
  ADDRESS(
      "address",
      "주소",
      Category.GENERAL,
      "(?:addr|address|adres|adr)(?:_?(?:\\d|dtl|detail|bas|base|road|jibun|lot))?|(?:road|jibun|dtl|home|hm|wrk|ofc)_?addr",
      "(?<!메일\\s?|IP\\s?|이메일\\s?)주소"),
  NAME(
      "name",
      "성명",
      Category.GENERAL,
      "(?:user|usr)_(?:nm|name)|usr_?nm|user_?nm|(?:cust|mbr|member|emp|empl|client|holder|ownr|owner|dpsr|dpstr|rcvr|rcpt|recv|sndr|payer|payee|cstmr|clnt"
          + "|insrd|pers|person|kor|eng|real|full|acct_?holder|dpst|nm_?kor)_?(?:nm|name)|fullname|realname",
      "성명|고객\\s*명|이름|예금주|수취인\\s*명|가입자\\s*명"),
  BIRTH(
      "birth",
      "생년월일",
      Category.GENERAL,
      "birth\\w*|brth\\w*|brdt|bday|dob|bthdy|birthday",
      "생년\\s*월일|생일");

  /** 개인정보 분류. */
  public enum Category {
    /** 고유식별정보(개인정보보호법 제24조) — 저장할 때 암호화 대상. */
    UNIQUE("고유식별정보"),
    /** 카드·계좌번호 — 금융거래·신용정보로 암호화 저장·표시제한 대상으로 본다. */
    FINANCE("금융정보"),
    /** 그 밖의 개인정보 — 화면·출력 표시제한(마스킹) 대상. */
    GENERAL("일반 개인정보");

    private final String label;

    Category(String label) {
      this.label = label;
    }

    public String label() {
      return label;
    }
  }

  /** 낱말이 이것으로 끝나면 개인정보 값이 아니라 그것에 딸린 코드·여부·건수다({@code email_yn}·{@code tel_cd}). */
  static final Pattern NOT_VALUE =
      Pattern.compile(
          "_(?:cd|code|type|tp|yn|flag|flg|div|gb|se|cnt|count|len|size|chk|check|agree|agr|agre|rcv_?yn|use|stat|status"
              + "|valid|vrfy|auth|cert|seq|id|key)$");

  /** 주석이 이것을 담으면 값이 아니라 딸린 정보다(수신 여부·구분 코드). */
  static final Pattern NOT_VALUE_COMMENT = Pattern.compile("여부|코드|구분|유형|동의|건수|일시");

  private final String id;
  private final String label;
  private final Category category;
  private final Pattern name;
  private final Pattern comment;

  PiiKind(String id, String label, Category category, String name, String comment) {
    this.id = id;
    this.label = label;
    this.category = category;
    this.name = word(name);
    this.comment = Pattern.compile(comment);
  }

  /** 낱말 줄 전체에서 낱말 경계로 찾는 패턴. */
  static Pattern word(String regex) {
    return Pattern.compile("(?:^|_)(?:" + regex + ")(?:_|$)");
  }

  public String id() {
    return id;
  }

  public String label() {
    return label;
  }

  public Category category() {
    return category;
  }

  /** 저장 때 암호화를 보는 종류(고유식별정보·금융정보). */
  public boolean encrypt() {
    return category != Category.GENERAL;
  }

  Pattern namePattern() {
    return name;
  }

  Pattern commentPattern() {
    return comment;
  }

  public static PiiKind of(String id) {
    for (PiiKind k : values()) {
      if (k.id.equals(id) || k.name().equalsIgnoreCase(id)) {
        return k;
      }
    }
    throw new IllegalArgumentException(
        "모르는 개인정보 종류: " + id + " (있는 것: " + String.join(", ", ids()) + ")");
  }

  public static List<String> ids() {
    return Arrays.stream(values()).map(PiiKind::id).toList();
  }
}
