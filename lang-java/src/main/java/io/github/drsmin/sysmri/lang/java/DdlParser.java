package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.core.spi.SourceFile;
import io.github.drsmin.sysmri.lang.java.WebModel.DdlScript;
import io.github.drsmin.sysmri.lang.java.WebModel.TableDecl;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code .sql} 스크립트에서 테이블·뷰 선언({@code CREATE TABLE|VIEW})과 시퀀스 이름을 읽는다. TABLE 노드의 위치가 되고, 시퀀스는 테이블
 * 후보에서 뺀다(D-017). DML 이 섞여 있어도 선언만 본다.
 */
final class DdlParser {

  private static final Pattern CREATE =
      Pattern.compile(
          "\\bCREATE\\s+(?:OR\\s+REPLACE\\s+)?(?:GLOBAL\\s+TEMPORARY\\s+|FORCE\\s+|NOFORCE\\s+)?"
              + "(TABLE|VIEW|SEQUENCE)\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?"
              + "([\"\\w$#]+(?:\\.[\"\\w$#]+)?)",
          Pattern.CASE_INSENSITIVE);
  private static final Pattern COMMENTS = Pattern.compile("--[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);

  private DdlParser() {}

  static DdlScript parse(SourceFile file) {
    String text = JspParser.mask(file.content(), COMMENTS);
    int[] lines = XmlLite.lineStarts(text);
    List<TableDecl> tables = new ArrayList<>();
    Set<String> sequences = new LinkedHashSet<>();
    Matcher m = CREATE.matcher(text);
    while (m.find()) {
      String kind = m.group(1).toUpperCase(Locale.ROOT);
      String name = SqlTables.normalize(m.group(2));
      if (kind.equals("SEQUENCE")) {
        sequences.add(name.substring(name.lastIndexOf('.') + 1));
      } else {
        tables.add(
            new TableDecl(name, XmlLite.lineOf(lines, m.start()), kind.toLowerCase(Locale.ROOT)));
      }
    }
    return new DdlScript(
        file.path(),
        tables,
        sequences,
        io.github.drsmin.sysmri.core.privacy.PiiDdl.parse(file.content())); // 컬럼 타입·주석(D-120)
  }
}
