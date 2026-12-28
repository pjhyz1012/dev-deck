package io.devdeck;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Map;

@SpringBootApplication
@RestController
public class DevDeck {
    public static void main(String[] args) {
        SpringApplication.run(DevDeck.class, args);
    }

    @Bean
    UserDetailsService account(@Value("${deck.user}") String name, @Value("${deck.password}") String password) {
        if (!name.matches("[a-zA-Z0-9_.-]{1,64}") || password.isBlank() || password.length() < 12 ||
                password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Check DECK_USER and DECK_PASSWORD (12+ characters, max 72 bytes)");
        }
        return new InMemoryUserDetailsManager(User.withUsername(name)
                .password("{bcrypt}" + new BCryptPasswordEncoder(12).encode(password)).roles("OWNER").build());
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(a -> a
                .requestMatchers("/api/session", "/api/health").permitAll()
                .requestMatchers("/api/**").authenticated().anyRequest().permitAll())
            .requestCache(c -> c.disable())
            .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives(
                "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; " +
                "object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")))
            .exceptionHandling(e -> e.authenticationEntryPoint((q,r,x) -> r.setStatus(401)))
            .formLogin(f -> f.loginPage("/").loginProcessingUrl("/api/login")
                .successHandler((q,r,a) -> r.setStatus(204))
                .failureHandler((q,r,e) -> r.setStatus(401)).permitAll())
            .logout(l -> l.logoutUrl("/api/logout").logoutSuccessHandler((q,r,a) -> r.setStatus(204)))
            .build();
    }

    @GetMapping("/api/session")
    Map<String,String> session(Principal user, CsrfToken csrf) {
        return Map.of("username", user == null ? "" : user.getName(), "token", csrf.getToken());
    }

    @GetMapping("/api/health")
    Map<String,String> health() {
        return Map.of("status","UP");
    }
}
