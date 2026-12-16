package ch.ksfx.services;

import org.springframework.boot.webmvc.autoconfigure.WebMvcRegistrations;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Spring 5 matched "/admin/timeseries/" against a mapping "/admin/timeseries" (trailing slash
 * match); Spring 7 dropped that option. Many links and redirects in the templates rely on it, so
 * every mapping without a trailing slash also gets its "/" variant registered.
 */
@Configuration
public class TrailingSlashMappingConfig
{
    @Bean
    public WebMvcRegistrations trailingSlashMappingRegistrations()
    {
        return new WebMvcRegistrations()
        {
            @Override
            public RequestMappingHandlerMapping getRequestMappingHandlerMapping()
            {
                return new RequestMappingHandlerMapping()
                {
                    @Override
                    protected RequestMappingInfo getMappingForMethod(Method method, Class<?> handlerType)
                    {
                        RequestMappingInfo info = super.getMappingForMethod(method, handlerType);

                        if (info == null) {
                            return null;
                        }

                        Set<String> patterns = info.getPatternValues();
                        Set<String> withSlash = new LinkedHashSet<>(patterns);

                        for (String pattern : patterns) {
                            if (!pattern.isEmpty() && !pattern.endsWith("/") && !pattern.endsWith("**")) {
                                withSlash.add(pattern + "/");
                            }
                        }

                        if (withSlash.size() == patterns.size()) {
                            return info;
                        }

                        return info.mutate().paths(withSlash.toArray(new String[0])).build();
                    }
                };
            }
        };
    }
}
