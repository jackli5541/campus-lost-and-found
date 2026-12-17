package edu.campus.lostfound.identity;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campus.lostfound.common.ApiFailure;
import edu.campus.lostfound.common.ApiResponses;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Configuration
class SecurityConfiguration {
    private static final Set<String> PREAUTH = Set.of("/api/v1/auth/challenges", "/api/v1/auth/register",
            "/api/v1/auth/login");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    @Bean
    SecurityFilterChain security(HttpSecurity http, IdentityService identity, ObjectMapper json,
                                 @Value("${app.origin}") String allowedOrigin) throws Exception {
        return http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeFailure(json, request, response, ApiFailure.authRequired()))
                        .accessDeniedHandler((request, response, exception) ->
                                writeFailure(json, request, response, new ApiFailure(403, "FORBIDDEN", "无法执行此操作"))))
                .addFilterBefore(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                                    FilterChain chain) throws ServletException, IOException {
                        String id = UUID.randomUUID().toString();
                        request.setAttribute(ApiResponses.REQUEST_ID, id);
                        response.setHeader("X-Request-Id", id);
                        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                        boolean write = !SAFE_METHODS.contains(request.getMethod());
                        boolean preauth = write && PREAUTH.contains(request.getServletPath());
                        try {
                            if (write && !allowedOrigin.equals(request.getHeader(HttpHeaders.ORIGIN))) {
                                throw new ApiFailure(403, "ORIGIN_INVALID", "请求来源无效");
                            }
                            if (!preauth) {
                                var actor = identity.actor(IdentityCookies.read(request, IdentityCookies.SESSION));
                                if (actor.isPresent()) {
                                    var current = actor.get();
                                    if (write) {
                                        verifyCsrf(request, current.csrfToken());
                                    }
                                    var authentication = UsernamePasswordAuthenticationToken.authenticated(
                                            current, null, List.of());
                                    SecurityContextHolder.getContext().setAuthentication(authentication);
                                }
                            }
                        } catch (ApiFailure failure) {
                            writeFailure(json, request, response, failure);
                            return;
                        } catch (DataAccessException exception) {
                            writeFailure(json, request, response,
                                    new ApiFailure(503, "SERVICE_UNAVAILABLE", "服务暂时不可用，请稍后重试"));
                            return;
                        }
                        chain.doFilter(request, response);
                    }
                }, AnonymousAuthenticationFilter.class)
                .authorizeHttpRequests(routes -> routes
                        .requestMatchers(HttpMethod.POST, PREAUTH.toArray(String[]::new)).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/items", "/api/v1/items/{id}", "/api/v1/items/{id}/comments",
                                "/api/v1/notices", "/api/v1/notices/{id}",
                                "/api/v1/catalog/categories", "/api/v1/catalog/areas", "/api/v1/map/points",
                                "/api/v1/media/{id}/content").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/api/v1/media/{id}/content").permitAll()
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().permitAll())
                .build();
    }

    private static void verifyCsrf(HttpServletRequest request, String expected) {
        String csrf = request.getHeader("X-CSRF-Token");
        if (!AuthTokens.valid(csrf) || !MessageDigest.isEqual(AuthTokens.hash(expected), AuthTokens.hash(csrf))) {
            throw new ApiFailure(403, "CSRF_INVALID", "会话校验失败，请刷新后重试");
        }
    }

    private static void writeFailure(ObjectMapper json, HttpServletRequest request, HttpServletResponse response,
                                     ApiFailure error) throws IOException {
        response.setStatus(error.status());
        response.setContentType("application/json;charset=UTF-8");
        json.writeValue(response.getOutputStream(), ApiResponses.failure(request, error));
    }
}
