package com.boaglio.ask;

import java.time.Clock;
import java.util.Locale;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AbstractLocaleResolver;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AskApplication {

    static final Locale PORTUGUESE = Locale.of("pt", "BR");

    public static void main(String[] args) {
        SpringApplication.run(AskApplication.class, args);
    }

    /** A bean, so that the tests don't depend on the time of the day. */
    @Bean
    Clock clock() {
        return Clock.systemDefaultZone();
    }

    /** The language comes from the URL, as in the blog: /en/ is English, everything else is Portuguese. */
    @Bean
    LocaleResolver localeResolver() {
        return new AbstractLocaleResolver() {
            @Override
            public Locale resolveLocale(HttpServletRequest request) {
                return request.getRequestURI().startsWith("/en/") ? Locale.ENGLISH : PORTUGUESE;
            }

            @Override
            public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale) {
                throw new UnsupportedOperationException("the language is in the URL");
            }
        };
    }
}
