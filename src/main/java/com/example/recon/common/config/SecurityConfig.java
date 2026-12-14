package com.example.recon.common.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.DelegatingAuthenticationEntryPoint;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.util.LinkedHashMap;
import java.util.Set;

/**
 * 권한 정책 (#21)
 *
 * | 대상                                   | 비로그인          | USER | ADMIN |
 * |----------------------------------------|-------------------|------|-------|
 * | /login, /signup, /actuator/health      | 허용              | 허용 | 허용  |
 * | GET /api/**  (조회)                    | 401               | 허용 | 허용  |
 * | /actuator/prometheus (설정으로 켬)     | 401               | 403  | 허용  |
 * | POST/PATCH/... /api/** (업로드, 실행, 상태 변경) | 401     | 403  | 허용  |
 * | 화면 (/dashboard, /mismatches ...)     | 로그인 페이지 이동 | 허용 | 허용  |
 *
 * - 상태를 바꾸는 요청은 CSRF 토큰이 필요하다. 다만 /api/** 를 세션 없이 HTTP Basic 으로 부르면 필요 없다. (curl -u admin:비밀번호)
 * - 화면은 세션 로그인(폼)이고, 화면의 fetch 는 헤더(partials/header)에서 토큰을 붙인다. (#116)
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        RequestMatcher apiRequest = request -> request.getRequestURI().startsWith("/api/")
                || request.getRequestURI().startsWith("/actuator/");

        // 비로그인 접근: API 는 401, 화면은 로그인 페이지로 이동
        LinkedHashMap<RequestMatcher, AuthenticationEntryPoint> entryPoints = new LinkedHashMap<>();
        entryPoints.put(apiRequest, new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED));
        DelegatingAuthenticationEntryPoint entryPoint = new DelegatingAuthenticationEntryPoint(entryPoints);
        entryPoint.setDefaultEntryPoint(new LoginUrlAuthenticationEntryPoint("/login"));

        http
                .csrf(csrf -> csrf.requireCsrfProtectionMatcher(SecurityConfig::needsCsrfToken))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/login", "/signup", "/error").permitAll()
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/**").hasAnyRole("USER", "ADMIN")
                        .requestMatchers("/api/**").hasRole("ADMIN")
                        .requestMatchers("/upload").hasRole("ADMIN")
                        .anyRequest().hasAnyRole("USER", "ADMIN"))
                .formLogin(form -> form.loginPage("/login").defaultSuccessUrl("/dashboard", true).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                .httpBasic(Customizer.withDefaults())
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint));
        return http.build();
    }

    /**
     * 브라우저는 세션 쿠키와 기억해 둔 Basic 인증을 자동으로 보낸다. 그래서 브라우저 요청(Origin 있음)이나
     * 세션으로 로그인한 요청은 /api/** 라도 토큰을 요구하고, curl 처럼 직접 인증 정보를 넣는 호출은 요구하지 않는다.
     */
    private static boolean needsCsrfToken(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return false;
        }
        if (!request.getRequestURI().startsWith("/api/")) {
            return true;
        }
        if (request.getHeader("Origin") != null) {
            return true; // 브라우저 요청. 기억해 둔 Basic 인증이 다른 사이트의 요청에 붙을 수 있다
        }
        HttpSession session = request.getSession(false);
        return session != null
                && session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY) != null;
    }

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
}
