package com.tcs.backnegocio.security;

import com.tcs.backnegocio.entity.Usuario;
import com.tcs.backnegocio.repository.UsuarioRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.http.HttpMethod;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;
    private final UsuarioRepository usuarioRepository;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {

        String requestUri = request.getRequestURI();
        String method = request.getMethod();
        
        // libera requisições OPTIONS (preflight do CORS)
        if ("OPTIONS".equalsIgnoreCase(method)) {
            log.debug("Requisição OPTIONS (preflight CORS): {}", requestUri);
            response.setStatus(HttpServletResponse.SC_OK);
            return;
        }

        String authHeader = request.getHeader("Authorization");
        log.debug("Processando requisição: {} {}", method, requestUri);
        log.debug("Authorization header presente: {}", authHeader != null);
        
        if (authHeader != null) {
            log.debug("Authorization header iniciado com Bearer: {}", authHeader.startsWith("Bearer "));
        }

        // sem token -> continua a requisição
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            log.debug("Sem token JWT válido para: {} {}", method, requestUri);
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7);
        log.debug("Token extraído, comprimento: {}", token.length());

        // token inválido -> continua sem autenticação
        if (!jwtUtil.isTokenValid(token)) {
            log.warn("Token JWT inválido para: {} {}", method, requestUri);
            filterChain.doFilter(request, response);
            return;
        }

        log.debug("Token JWT válido");
        String email = jwtUtil.extractEmail(token);
        log.debug("Email extraído do token: {}", email);

        if (email != null
                && SecurityContextHolder.getContext().getAuthentication() == null) {

            Usuario usuario =
                    usuarioRepository.findByEmailAndAtivoTrue(email)
                            .orElse(null);

            if (usuario != null) {

                List<SimpleGrantedAuthority> authorities = new ArrayList<>();

                if (Boolean.TRUE.equals(usuario.getAdmSistema())) {
                    authorities.add(new SimpleGrantedAuthority("ROLE_ADM"));
                }

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(
                                email,
                                null,
                                authorities
                        );

                authentication.setDetails(
                        new WebAuthenticationDetailsSource()
                                .buildDetails(request)
                );

                SecurityContextHolder.getContext()
                        .setAuthentication(authentication);
                
                log.info("Autenticação JWT setada para: {} com roles: {}", email, authorities);
            } else {
                log.warn("Usuário não encontrado ou inativo: {}", email);
            }
        }

        filterChain.doFilter(request, response);
    }
}