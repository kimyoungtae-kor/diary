package com.pdsdiary;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
class PdsSecurity {
    private static final String NEED_LOGIN = "로그인이 필요합니다.";
    private static final String LOGIN_ERROR = "아이디 또는 비밀번호를 확인해 주세요.";
    private static final String STORAGE_ERROR = "저장소와 통신할 수 없습니다. 잠시 후 다시 시도해 주세요.";

    @Bean
    PasswordEncoder accountPasswords() {
        return new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    }

    @Bean
    SecurityFilterChain securityFilterChain(
        HttpSecurity http, PdsAccounts accounts, PasswordEncoder passwords, ObjectMapper json,
        @Value("${server.servlet.session.cookie.name:PDS_SESSION}") String sessionCookie
    ) throws Exception {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(accounts);
        provider.setPasswordEncoder(passwords);

        return http
            .authenticationManager(new ProviderManager(provider))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/health", "/api/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                .requestMatchers("/api/**").authenticated()
                .anyRequest().permitAll())
            .requestCache(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionFixation(fixation -> fixation.changeSessionId()))
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint((request, response, failure) ->
                    writeJson(json, response, 401, Map.of("message", NEED_LOGIN)))
                .accessDeniedHandler((request, response, failure) ->
                    writeJson(json, response, 403, Map.of("message", "요청을 확인할 수 없습니다."))))
            .formLogin(login -> login
                .loginPage("/")
                .loginProcessingUrl("/api/auth/login")
                .successHandler((request, response, authentication) ->
                    writeJson(json, response, 200, Map.of("loginId", authentication.getName())))
                .failureHandler((request, response, failure) -> {
                    if (failure instanceof InternalAuthenticationServiceException) {
                        writeJson(json, response, 503, Map.of("message", STORAGE_ERROR));
                    } else {
                        writeJson(json, response, 401, Map.of("message", LOGIN_ERROR));
                    }
                }))
            .logout(logout -> logout
                .logoutUrl("/api/auth/logout")
                .invalidateHttpSession(true)
                .clearAuthentication(true)
                .deleteCookies(sessionCookie)
                .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204)))
            .addFilterAfter(new CurrentAccountFilter(accounts, json), SecurityContextHolderFilter.class)
            .addFilterBefore(new LoginFormFilter(json), UsernamePasswordAuthenticationFilter.class)
            .build();
    }

    private static void writeJson(ObjectMapper json, HttpServletResponse response, int status, Map<String, String> body)
        throws IOException {
        response.setStatus(status);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        json.writeValue(response.getOutputStream(), body);
    }

    private static final class LoginFormFilter extends OncePerRequestFilter {
        private final ObjectMapper json;

        LoginFormFilter(ObjectMapper json) {
            this.json = json;
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !"POST".equals(request.getMethod()) || !"/api/auth/login".equals(request.getServletPath());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
            if (request.getQueryString() != null || !isFormContent(request.getContentType())) {
                writeJson(json, response, 400, Map.of("message", "로그인 요청 형식을 확인해 주세요."));
                return;
            }
            if (!PdsAccounts.validPassword(request.getParameter("password"))) {
                writeJson(json, response, 401, Map.of("message", LOGIN_ERROR));
                return;
            }
            chain.doFilter(request, response);
        }

        private static boolean isFormContent(String contentType) {
            try {
                return contentType != null &&
                    MediaType.APPLICATION_FORM_URLENCODED.includes(MediaType.parseMediaType(contentType));
            } catch (InvalidMediaTypeException invalid) {
                return false;
            }
        }
    }

    private static final class CurrentAccountFilter extends OncePerRequestFilter {
        private final PdsAccounts accounts;
        private final ObjectMapper json;

        CurrentAccountFilter(PdsAccounts accounts, ObjectMapper json) {
            this.accounts = accounts;
            this.json = json;
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            String path = request.getServletPath();
            return !path.startsWith("/api/") || "/api/health".equals(path);
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof PdsPrincipal principal) {
                try {
                    if (!accounts.isCurrent(principal)) {
                        HttpSession session = request.getSession(false);
                        if (session != null) session.invalidate();
                        SecurityContextHolder.clearContext();
                        writeJson(json, response, 401, Map.of("message", NEED_LOGIN));
                        return;
                    }
                } catch (DataAccessException failure) {
                    writeJson(json, response, 503, Map.of("message", STORAGE_ERROR));
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
