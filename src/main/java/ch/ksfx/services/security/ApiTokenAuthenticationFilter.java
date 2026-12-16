package ch.ksfx.services.security;

import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Populates the SecurityContext for /api/** requests from an "Authorization: Bearer &lt;token&gt;"
 * header, delegating the actual check to {@link ApiClientAuthenticationProvider} via the shared
 * AuthenticationManager - unlike the older /agentic/api/** controllers, which check tokens inline
 * per-request and bypass Spring Security's authentication machinery entirely.
 *
 * Never writes the response itself: on a missing/invalid token it just leaves the context empty and
 * continues the chain, letting WebSecurityConfig's anyRequest().authenticated() plus
 * ApiUnauthorizedEntryPoint produce the 401.
 */
public class ApiTokenAuthenticationFilter extends OncePerRequestFilter
{
    private final AuthenticationManager authenticationManager;
    private final RequestMatcher apiMatcher = PathPatternRequestMatcher.withDefaults().matcher("/api/**");

    public ApiTokenAuthenticationFilter(AuthenticationManager authenticationManager)
    {
        this.authenticationManager = authenticationManager;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException
    {
        if (!apiMatcher.matches(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring("Bearer ".length()).trim();

            try {
                Authentication authentication = authenticationManager.authenticate(new ApiClientAuthenticationToken(token));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (AuthenticationException ignored) {
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }
}
