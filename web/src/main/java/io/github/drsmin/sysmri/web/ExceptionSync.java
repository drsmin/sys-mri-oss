package io.github.drsmin.sysmri.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** {@code /api/*} 요청마다 예외 목록 파일이 바뀌었는지 본다(D-078) — 파일이 원본이라 손으로 고쳐도 다음 요청부터 반영된다. */
class ExceptionSync implements WebMvcConfigurer {

  private final ExceptionFiles files;

  ExceptionSync(ExceptionFiles files) {
    this.files = files;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(
            new HandlerInterceptor() {
              @Override
              public boolean preHandle(
                  HttpServletRequest req, HttpServletResponse res, Object handler) {
                files.sync();
                return true;
              }
            })
        .addPathPatterns("/api/**");
  }
}
