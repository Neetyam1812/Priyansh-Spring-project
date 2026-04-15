package com.smartportal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    // H-3 FIX: externalized upload directory
    @Value("${app.upload.dir}")
    private String uploadDir;

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // Ensure trailing separator for proper resource resolution
        String location = uploadDir.endsWith("/") || uploadDir.endsWith("\\")
                ? uploadDir : uploadDir + "/";
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations("file:" + location);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SessionInterceptor())
                .addPathPatterns("/admin/**", "/user/**",
                                 "/government/**", "/company/**")
                .excludePathPatterns(
                    // Public pages
                    "/", "/index", "/about", "/contact",
                    // Auth pages
                    "/login", "/signup", "/logout",
                    "/forgot-password", "/verify-otp", "/reset-password",
                    // Public listings
                    "/auction", "/auctions", "/tender", "/tenders",
                    // Static resources
                    "/uploads/**", "/css/**", "/js/**", "/images/**",
                    // API endpoints
                    "/api/**"
                );
    }
}