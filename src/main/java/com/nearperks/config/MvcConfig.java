package com.nearperks.config;

import com.nearperks.utils.LoginInterceptor;
import com.nearperks.utils.RefreshTokenInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import javax.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.servlet.HandlerInterceptor;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

@Configuration
public class MvcConfig implements WebMvcConfigurer {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Value("${nearperks.admin-key:}")
    private String adminKey;

    @Override
    public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String method = request.getMethod();
                if ("GET".equals(method) || "HEAD".equals(method)) return true;
                if (!adminKey.isEmpty() && adminKey.equals(request.getHeader("X-Admin-Key"))) return true;
                response.setStatus(403);
                return false;
            }
        }).addPathPatterns("/shop/**", "/voucher/**", "/shop-type/**").order(-1);
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                response.setHeader("Cache-Control", "no-store");
                if (!adminKey.isEmpty() && adminKey.equals(request.getHeader("X-Admin-Key"))) return true;
                response.setStatus(403);
                return false;
            }
        }).addPathPatterns("/ops/**").order(-1);
        registry.addInterceptor(new LoginInterceptor())
                .addPathPatterns("/voucher-order/**", "/user/**").excludePathPatterns(
                        "/user/code",
                        "/user/login",
                        "/shop/**",
                        "/shop-type/**",
                        "/voucher/**"
                ).order(1);

        registry.addInterceptor(new RefreshTokenInterceptor(stringRedisTemplate)).order(0);
    }
}
