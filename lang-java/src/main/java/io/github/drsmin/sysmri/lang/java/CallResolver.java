package io.github.drsmin.sysmri.lang.java;

import io.github.drsmin.sysmri.lang.java.JavaModel.CallSite;
import io.github.drsmin.sysmri.lang.java.JavaModel.FieldRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.Implicit;
import io.github.drsmin.sysmri.lang.java.JavaModel.NameRef;
import io.github.drsmin.sysmri.lang.java.JavaModel.ParsedFile;
import io.github.drsmin.sysmri.lang.java.JavaModel.Receiver;
import io.github.drsmin.sysmri.lang.java.JavaModel.ResultOf;
import io.github.drsmin.sysmri.lang.java.JavaModel.Super;
import io.github.drsmin.sysmri.lang.java.JavaModel.This;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeDecl;
import io.github.drsmin.sysmri.lang.java.JavaModel.TypeRef;
import io.github.drsmin.sysmri.lang.java.TypeIndex.Target;
import java.util.List;

/**
 * 호출 지점 → 소스 안의 대상 메서드. 정적 타입만 본다: 인터페이스·상위 타입으로 부르면 그 선언으로 잇고, 구현체 연결은 하지 않는다(리플렉션· 스프링 빈 주입은 다른
 * 엣지 몫). 대상이 라이브러리면 빈 목록.
 */
final class CallResolver {

  private final TypeIndex index;

  CallResolver(TypeIndex index) {
    this.index = index;
  }

  List<Target> resolve(CallSite call, TypeDecl from) {
    Receiver r = call.receiver();
    if (r instanceof Implicit) {
      return implicit(call, from);
    }
    if (r instanceof Super) {
      for (String sup : index.supertypes(from.fqcn())) {
        List<Target> found = index.methods(sup, call.name(), call.argCount());
        if (!found.isEmpty()) {
          return found;
        }
      }
      return List.of();
    }
    String owner = typeOf(r, from);
    return owner == null ? List.of() : index.methods(owner, call.name(), call.argCount());
  }

  /** 수신자 없는 호출: 자기 타입(상속 포함) → 바깥 타입 → 정적 import. */
  private List<Target> implicit(CallSite call, TypeDecl from) {
    for (TypeDecl t = from; t != null; t = index.type(t.outer())) {
      List<Target> found = index.methods(t.fqcn(), call.name(), call.argCount());
      if (!found.isEmpty()) {
        return found;
      }
    }
    ParsedFile file = index.fileOf(from.fqcn());
    String declaring = file.staticImports().get(call.name());
    if (declaring != null) {
      return index.methods(declaring, call.name(), call.argCount());
    }
    String wildcards = file.staticImports().get("*");
    if (wildcards != null) {
      for (String type : wildcards.split(",")) {
        List<Target> found = index.methods(type, call.name(), call.argCount());
        if (!found.isEmpty()) {
          return found;
        }
      }
    }
    return List.of();
  }

  /** 수신자 식의 정적 타입(FQCN). 소스 밖이면 null. */
  private String typeOf(Receiver r, TypeDecl from) {
    return switch (r) {
      case This t -> from.fqcn();
      case TypeRef t -> index.resolve(t.name(), from);
      case NameRef n -> nameType(n.name(), from);
      case FieldRef f -> fieldRefType(f, from);
      case ResultOf c -> returnType(c.call(), from);
      default -> null;
    };
  }

  /** {@code x.foo()} 의 x: 필드(자기·상위·바깥 타입)면 그 선언 타입, 아니면 타입 이름(정적 호출). */
  private String nameType(String name, TypeDecl from) {
    for (TypeDecl t = from; t != null; t = index.type(t.outer())) {
      if (index.hasField(t.fqcn(), name)) {
        return index.fieldType(t.fqcn(), name);
      }
    }
    return index.resolve(name, from);
  }

  private String fieldRefType(FieldRef f, TypeDecl from) {
    String owner = typeOf(f.owner(), from);
    if (owner != null && index.hasField(owner, f.field())) {
      return index.fieldType(owner, f.field());
    }
    String qualified = qualifiedName(f);
    return qualified == null ? null : index.resolve(qualified, from);
  }

  /** {@code a.b.C} 처럼 이름만 이어진 식이면 점 표기 이름, 아니면 null. */
  private static String qualifiedName(Receiver r) {
    if (r instanceof NameRef n) {
      return n.name();
    }
    if (r instanceof FieldRef f) {
      String head = qualifiedName(f.owner());
      return head == null ? null : head + "." + f.field();
    }
    return null;
  }

  private String returnType(CallSite call, TypeDecl from) {
    List<Target> targets = resolve(call, from);
    if (targets.isEmpty() || targets.get(0).method().returnType() == null) {
      return null;
    }
    Target first = targets.get(0);
    return index.resolve(first.method().returnType(), first.owner());
  }
}
