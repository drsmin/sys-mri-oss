package com.vbank.inquiry.common;

import java.util.Map;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.stereotype.Component;

/**
 * SqlSessionTemplate 의 쓰기 호출에 감사 컬럼 값(UPT_USER_ID)을 넣는다. 로그인 정보가 없으면 ANONYMOUS — 컨트롤러 코드만 보면 안 보이는
 * 동작이다(분석 난관: 현대화하면서 빠뜨리기 쉽다).
 */
@Aspect
@Component
public class AuditAspect {

  @Before("execution(public int org.mybatis.spring.SqlSessionTemplate.update(String, Object))")
  @SuppressWarnings("unchecked")
  public void audit(JoinPoint jp) {
    Object param = jp.getArgs()[1];
    if (param instanceof Map) {
      Map<String, Object> m = (Map<String, Object>) param;
      if (m.get("uptUserId") == null) {
        m.put("uptUserId", "ANONYMOUS");
      }
    }
  }
}
