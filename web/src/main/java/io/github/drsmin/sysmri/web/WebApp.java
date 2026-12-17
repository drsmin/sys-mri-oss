package io.github.drsmin.sysmri.web;

import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Import;

/** Spring 구성. 컴포넌트 스캔 없이 쓰는 빈만 들인다(시작이 빠르고 무엇이 뜨는지 한눈에 보인다). */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import({
  ApiController.class,
  ReportController.class,
  MriController.class,
  ApiErrors.class,
  ExceptionController.class,
  AuthController.class,
  SystemController.class,
  RevisionController.class,
  LaunchController.class,
  AgentWorkController.class,
  ExceptionSync.class,
  EnglishAnswers.class
})
class WebApp {}
