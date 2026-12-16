package ch.ksfx.services;

import ch.ksfx.services.project.NoProjectInterceptor;
import ch.ksfx.services.agentic.AgenticApiAccessInterceptor;
import org.springframework.boot.web.server.MimeMappings;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.servlet.server.ConfigurableServletWebServerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurerAdapter;

@Configuration
public class MvcConfig implements WebMvcConfigurer
{
    private final AgenticApiAccessInterceptor agenticApiAccessInterceptor;
    private final NoProjectInterceptor noProjectInterceptor;
    private final DisplayModeInterceptor displayModeInterceptor;

    public MvcConfig(AgenticApiAccessInterceptor agenticApiAccessInterceptor, NoProjectInterceptor noProjectInterceptor, DisplayModeInterceptor displayModeInterceptor)
    {
        this.agenticApiAccessInterceptor = agenticApiAccessInterceptor;
        this.noProjectInterceptor = noProjectInterceptor;
        this.displayModeInterceptor = displayModeInterceptor;
    }

    /** The web app manifest (static/images/site.webmanifest) with its proper type - Tomcat does not know the extension. */
    @Bean
    public WebServerFactoryCustomizer<ConfigurableServletWebServerFactory> webManifestMimeType()
    {
        return factory -> {
            MimeMappings mappings = new MimeMappings(MimeMappings.DEFAULT);
            mappings.add("webmanifest", "application/manifest+json");
            factory.setMimeMappings(mappings);
        };
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry)
    {
        // "/home" and "/login" are handler methods in PublicPagesController now ("/" is
        // HomeController): view controllers bypass @ControllerAdvice, so those pages had no
        // instance banner attributes.
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry)
    {
        registry.addInterceptor(agenticApiAccessInterceptor).addPathPatterns("/agentic/api/**");
        // Bright/dark mode from the cookie into the session, for every page a browser renders.
        registry.addInterceptor(displayModeInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/images/**", "/styles/**", "/script/**", "/vendor/**", "/agentic/api/**", "/api/**");
        // Everything a browser user reaches, except what works without a project: the page itself,
        // login/logout, the display-mode toggle, static files, the public publication viewer and
        // both APIs (agents and API clients are not users).
        registry.addInterceptor(noProjectInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/noproject", "/user/**", "/ports/ask", "/login", "/logout", "/toggledisplaymode", "/images/**", "/styles/**", "/script/**", "/vendor/**",
                        "/publishing/publicationviewer/**", "/agentic/api/**", "/api/**", "/error");
    }

}
