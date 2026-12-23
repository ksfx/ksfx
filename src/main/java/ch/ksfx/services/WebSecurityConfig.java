package ch.ksfx.services;

import ch.ksfx.services.security.EbeanPersistentTokenRepository;
import org.springframework.security.web.authentication.rememberme.CookieTheftException;
import org.springframework.security.web.authentication.rememberme.InvalidCookieException;
import org.springframework.security.web.authentication.rememberme.PersistentTokenBasedRememberMeServices;
import org.springframework.security.core.userdetails.UserDetails;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.security.web.util.matcher.NegatedRequestMatcher;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

import ch.ksfx.dao.ApiClientDAO;
import ch.ksfx.services.security.ApiClientAuthenticationProvider;
import ch.ksfx.services.security.ApiTokenAuthenticationFilter;
import ch.ksfx.services.security.ApiUnauthorizedEntryPoint;
import ch.ksfx.services.user.KsfxUserDetailsService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.RememberMeAuthenticationProvider;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.firewall.HttpFirewall;
import org.springframework.security.web.firewall.StrictHttpFirewall;

@Configuration
@EnableWebSecurity
public class WebSecurityConfig
{
    /** "Angemeldet bleiben" lasts 30 days - and is renewed on every use, so a daily user is never logged out. */
    static final int REMEMBER_ME_SECONDS = 30 * 24 * 60 * 60;

    // Only ties the RememberMeAuthenticationToken to its provider inside this JVM; the persistent
    // tokens are validated against the database, so a fresh value per start is fine (restarts keep working).
    private static final String REMEMBER_ME_KEY = java.util.UUID.randomUUID().toString();

    @Autowired
    private KsfxUserDetailsService ksfxUserDetailsService;

    @Autowired
    private EbeanPersistentTokenRepository persistentTokenRepository;

    // Derived from the session cookie's name, so instances on the same domain (e.g. KSFX_TEST vs
    // production) do not overwrite each other's remember-me cookie.
    @org.springframework.beans.factory.annotation.Value("${server.servlet.session.cookie.name:JSESSIONID}")
    private String sessionCookieName;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, AuthenticationManager authenticationManager) throws Exception
    {
        http
                .authenticationManager(authenticationManager)
                .authorizeHttpRequests(auth -> auth
                        // Spring Security 6+ authorizes every dispatch, not just the original request.
                        // Forwards and async dispatches (SSE streams) were already checked as the
                        // request they belong to - as with the old authorizeRequests().
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ASYNC).permitAll()
                        .requestMatchers("/", "/home","/toggledisplaymode", "/sw.js", "/offline.html", "/images/**", "/styles/**", "/script/**", "/publishing/publicationviewer/**", "/agentic/api/**", "/ports/ask").permitAll()
                        // Spring Boot's error page: the container forwards every failed request here, and
                        // that forward runs through this chain again - protected, an anonymous visitor's
                        // error became "please log in" with /error as the post-login target (status 999).
                        .requestMatchers("/error").permitAll()
                        // Project-level admin pages (code libs, dashboard) stay open to every
                        // member - the controllers apply the membership level; the personal pages (profile,
                        // password) live under /user/** outside /admin. Everything else under the
                        // Admin menu is an instance concern: role ADMIN only (membership concept, step 2).
                        .requestMatchers("/admin/codelib/**", "/admin/dashboardmanager/**").authenticated()
                        .requestMatchers("/admin/**", "/dataexplorer/**", "/informationretrieval/**", "/apiclients/**", "/noteviewer/**").hasAuthority("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .permitAll())
                .logout(logout -> logout
                        .logoutSuccessUrl("/")
                        .permitAll())
                // /agentic/api/** is the agent self-service scheduling API, called via curl from
                // inside the headless Claude CLI's Bash tool - no browser session/CSRF token
                // available to it, so it's permitAll() above and does its own bearer-token check
                // in AgentScheduleApiController instead. /api/** is the newer, Spring-Security-
                // integrated bearer-token API (see ApiTokenAuthenticationFilter /
                // ApiClientAuthenticationProvider below) - it's NOT permitAll above, it relies on
                // anyRequest().authenticated() plus that filter/provider instead - but its callers
                // are equally token-only, so it needs the same CSRF exemption.
                // The publication viewer is public and accepts posted forms (contact forms, small
                // sites hosted as publications) from visitors who have no session or token.
                .csrf(csrf -> csrf
                        .ignoringRequestMatchers("/agentic/api/**", "/api/**", "/publishing/publicationviewer/**"))
                // Only real page navigations (GET with Accept: text/html) enter the saved-request
                // cache. Background requests - the chat sidebar polls /agentic/status every 2.5s,
                // plus ports status, SSE streams, favicon - used to overwrite the cache while the
                // session was expired, so the post-login redirect landed on a raw JSON endpoint
                // instead of the page the user actually wanted.
                .requestCache(cache -> cache
                        .requestCache(htmlNavigationRequestCache()))
                // "Angemeldet bleiben": sessions die with every restart/deploy; the persistent
                // remember-me cookie re-authenticates silently (checkbox on the login form, on by
                // default). Logout removes the user's tokens via the same services.
                .rememberMe(rememberMe -> rememberMe
                        .key(REMEMBER_ME_KEY)
                        .rememberMeServices(rememberMeServices()))
                .exceptionHandling(exceptions -> exceptions
                        // Explicit catch-all as well as the /api/** mapping - registering ANY mapping here
                        // replaces the implicit default (normally auto-derived from formLogin's login page)
                        // with a DelegatingAuthenticationEntryPoint that has no fallback unless one is given
                        // explicitly, so without this line every other unauthenticated request in the app
                        // (not just /api/**) would get the JSON 401 too instead of being redirected to
                        // /login. Order matters - DelegatingAuthenticationEntryPoint uses the first matching
                        // entry, so the specific /api/** mapping must come before this catch-all.
                        .defaultAuthenticationEntryPointFor(apiUnauthorizedEntryPoint(), PathPatternRequestMatcher.withDefaults().matcher("/api/**"))
                        // Non-navigation requests (no text/html in Accept - XHR polls, fetches, SSE) get a
                        // clean 401 instead of the redirect-to-login HTML, so client scripts can detect the
                        // expired session (agentic-chat.js stops its poll) rather than choking on a login
                        // page served as JSON.
                        .defaultAuthenticationEntryPointFor(apiUnauthorizedEntryPoint(), new NegatedRequestMatcher(HTML_NAVIGATION))
                        .defaultAuthenticationEntryPointFor(loginUrlAuthenticationEntryPoint(), AnyRequestMatcher.INSTANCE))
                .addFilterBefore(new ApiTokenAuthenticationFilter(authenticationManager), UsernamePasswordAuthenticationFilter.class)
                .headers(headers -> headers
                        .frameOptions(frameOptions -> frameOptions.sameOrigin()));

        return http.build();
    }

    @Bean
    public WebSecurityCustomizer webSecurityCustomizer()
    {
        return web -> web.httpFirewall(allowUrlEncodedSlashHttpFirewall());
    }

    /**
     * Users (form login), "Angemeldet bleiben" cookies and API clients (bearer tokens on /api/**).
     * The remember-me provider has to be listed here: with an explicit AuthenticationManager the
     * one rememberMe() would register is not used, and the auto-login was rejected.
     */
    @Bean
    public AuthenticationManager authenticationManager(DaoAuthenticationProvider authenticationProvider, ApiClientAuthenticationProvider apiClientAuthenticationProvider)
    {
        return new ProviderManager(authenticationProvider, new RememberMeAuthenticationProvider(REMEMBER_ME_KEY), apiClientAuthenticationProvider);
    }

    @Bean
    public DaoAuthenticationProvider authenticationProvider(KsfxUserDetailsService ksfxUserDetailsService)
    {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        System.out.println("Encrypted Password: " + encoder.encode("12345"));

        DaoAuthenticationProvider authProvider = new DaoAuthenticationProvider(ksfxUserDetailsService);
        authProvider.setPasswordEncoder(encoder);

        return authProvider;
    }

    @Bean
    public ApiClientAuthenticationProvider apiClientAuthenticationProvider(ApiClientDAO apiClientDAO)
    {
        return new ApiClientAuthenticationProvider(apiClientDAO);
    }

    /** A browser navigating to a page - as opposed to XHR/fetch/SSE/image requests. */
    private static final RequestMatcher HTML_NAVIGATION = request -> {
        String accept = request.getHeader("Accept");

        return "GET".equalsIgnoreCase(request.getMethod()) && accept != null && accept.contains("text/html");
    };

    /**
     * Pages worth returning to after the login: navigations, but never the error page - neither
     * the container's error forward nor /error itself, which without a pending error renders as
     * status 999.
     */
    private static final RequestMatcher LOGIN_TARGET = request -> HTML_NAVIGATION.matches(request)
            && request.getDispatcherType() != DispatcherType.ERROR
            && !"/error".equals(request.getServletPath());

    @Bean
    public PersistentTokenBasedRememberMeServices rememberMeServices()
    {
        PersistentTokenBasedRememberMeServices services = new PersistentTokenBasedRememberMeServices(REMEMBER_ME_KEY, ksfxUserDetailsService, persistentTokenRepository) {
            /**
             * A cookie with an outdated token (Spring calls that "theft" - in practice mostly two
             * requests racing with the same cookie) is rethrown by autoLogin and escaped the filter
             * chain as a 500. As an InvalidCookieException it is handled like any other bad cookie:
             * cookie cancelled, request continues anonymously -> the normal login redirect. Spring
             * has already removed the user's tokens at this point, as before.
             */
            @Override
            protected UserDetails processAutoLoginCookie(String[] cookieTokens, HttpServletRequest request, HttpServletResponse response)
            {
                try {
                    return super.processAutoLoginCookie(cookieTokens, request, response);
                } catch (CookieTheftException e) {
                    throw new InvalidCookieException(e.getMessage());
                }
            }
        };
        services.setTokenValiditySeconds(REMEMBER_ME_SECONDS);
        services.setCookieName(sessionCookieName + "_REMEMBER");
        services.setParameter("remember-me");

        return services;
    }

    @Bean
    public HttpSessionRequestCache htmlNavigationRequestCache()
    {
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setRequestMatcher(LOGIN_TARGET);
        // Spring Security 6+ appends "?continue" to the post-login redirect by default; keep the plain URL.
        requestCache.setMatchingRequestParameterName(null);

        return requestCache;
    }

    @Bean
    public ApiUnauthorizedEntryPoint apiUnauthorizedEntryPoint()
    {
        return new ApiUnauthorizedEntryPoint();
    }

    @Bean
    public AuthenticationEntryPoint loginUrlAuthenticationEntryPoint()
    {
        return new LoginUrlAuthenticationEntryPoint("/login");
    }

    @Bean
    public HttpFirewall allowUrlEncodedSlashHttpFirewall() {
        StrictHttpFirewall firewall = new StrictHttpFirewall();
        firewall.setAllowUrlEncodedSlash(true);
        firewall.setAllowUrlEncodedPercent(true);
        firewall.setAllowBackSlash(true);
        firewall.setAllowUrlEncodedSlash(true);
        firewall.setAllowSemicolon(true);
        firewall.setAllowUrlEncodedDoubleSlash(true);

        return firewall;
    }
}
