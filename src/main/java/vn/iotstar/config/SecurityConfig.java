package vn.iotstar.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import vn.iotstar.repository.SupportUserRepository;

import java.net.URI;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final SupportUserRepository supportUserRepository;
    private final ObjectMapper objectMapper;

    public SecurityConfig(SupportUserRepository supportUserRepository, ObjectMapper objectMapper) {
        this.supportUserRepository = supportUserRepository;
        this.objectMapper = objectMapper;
    }

    @Bean
    public UserDetailsService userDetailsService() {
        return email -> supportUserRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new UsernameNotFoundException("Không tìm thấy nhân viên với email: " + email));
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf
                        .ignoringRequestMatchers("/ws/**", "/ws-native/**", "/api/support/**")
                )
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/",
                                "/support",
                                "/login",
                                "/css/**",
                                "/js/**",
                                "/images/**",
                                "/favicon.ico",
                                "/ws/**",
                                "/ws-native/**",
                                "/api/support/**",
                                "/error"
                        ).permitAll()
                        .requestMatchers("/agent", "/agent/**", "/api/agent/**")
                        .hasAnyRole("AGENT", "ADMIN")
                        .anyRequest().authenticated()
                )
                .formLogin(form -> form
                        .loginPage("/login")
                        .loginProcessingUrl("/login")
                        .usernameParameter("email")
                        .passwordParameter("password")
                        .defaultSuccessUrl("/agent", true)
                        .failureUrl("/login?error=true")
                        .permitAll()
                )
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessUrl("/login?logout=true")
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll()
                )
                .exceptionHandling(ex -> ex
                        .defaultAuthenticationEntryPointFor(
                                (request, response, authException) -> {
                                    ProblemDetail detail = ProblemDetail.forStatusAndDetail(
                                            HttpStatus.UNAUTHORIZED,
                                            "Vui lòng đăng nhập tài khoản nhân viên CSKH"
                                    );
                                    detail.setInstance(URI.create(request.getRequestURI()));
                                    response.setStatus(HttpStatus.UNAUTHORIZED.value());
                                    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                                    response.setCharacterEncoding("UTF-8");
                                    objectMapper.writeValue(response.getWriter(), detail);
                                },
                                new AntPathRequestMatcher("/api/**")
                        )
                        .defaultAuthenticationEntryPointFor(
                                new LoginUrlAuthenticationEntryPoint("/login"),
                                new AntPathRequestMatcher("/**")
                        )
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            if (request.getRequestURI().startsWith("/api/")) {
                                ProblemDetail detail = ProblemDetail.forStatusAndDetail(
                                        HttpStatus.FORBIDDEN,
                                        "Bạn không có quyền thực hiện thao tác này"
                                );
                                detail.setInstance(URI.create(request.getRequestURI()));
                                response.setStatus(HttpStatus.FORBIDDEN.value());
                                response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                                response.setCharacterEncoding("UTF-8");
                                objectMapper.writeValue(response.getWriter(), detail);
                            } else {
                                response.sendError(HttpStatus.FORBIDDEN.value());
                            }
                        })
                )
                .build();
    }
}
