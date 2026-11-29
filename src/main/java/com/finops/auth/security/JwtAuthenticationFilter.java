package com.finops.auth.security;

import com.finops.auth.entity.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.MalformedJwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

import java.io.IOException;
import java.util.List;

/**
 * Spring Security filter that extracts and validates Bearer JWT tokens using {@link JwtTokenFactory}.
 * Maps {@link AuthStage#STAGE_1} (password verified) to {@code ROLE_PRE_AUTH} and
 * {@link AuthStage#STAGE_2} (2FA verified) to the token's {@code role} claim, delegating any
 * {@link JwtException} to {@link HandlerExceptionResolver}.
 */
@Slf4j
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String ROLE_PRE_AUTH = "ROLE_PRE_AUTH";

    private final JwtTokenFactory jwtTokenFactory;
    private final HandlerExceptionResolver handlerExceptionResolver;

    public JwtAuthenticationFilter(
            JwtTokenFactory jwtTokenFactory,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver) {
        this.jwtTokenFactory = jwtTokenFactory;
        this.handlerExceptionResolver = handlerExceptionResolver;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            log.debug("No Bearer Authorization header on {} {}; skipping JWT authentication",
                    request.getMethod(), request.getRequestURI());
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(BEARER_PREFIX.length()).trim();
        try {
            Claims claims = jwtTokenFactory.parseClaims(token);
            String username = jwtTokenFactory.extractUsername(claims);
            if (username == null || username.isBlank()) {
                throw new MalformedJwtException("JWT token is missing subject");
            }

            AuthStage stage = jwtTokenFactory.extractAuthStage(claims);
            Role role = jwtTokenFactory.extractRole(claims);

            String authorityName = (stage == AuthStage.STAGE_1) ? ROLE_PRE_AUTH : role.name();
            GrantedAuthority authority = new SimpleGrantedAuthority(authorityName);

            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(username, null, List.of(authority));
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);

                log.debug("Authenticated user={} on {} {} (stage={}, authority={})",
                        username, request.getMethod(), request.getRequestURI(), stage, authorityName);
            }

            filterChain.doFilter(request, response);
        } catch (JwtException ex) {
            SecurityContextHolder.clearContext();
            log.warn("Delegating JwtException on {} {} to HandlerExceptionResolver: {}",
                    request.getMethod(), request.getRequestURI(), ex.getMessage());
            handlerExceptionResolver.resolveException(request, response, null, ex);
        }
    }
}
