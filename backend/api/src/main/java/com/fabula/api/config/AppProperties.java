package com.fabula.api.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application settings (application.yml, overridable with environment variables).
 *
 * @param minClientVersion  mobile clients sending a lower X-Client-Version get 426
 * @param webAppUrl         base URL of the web frontend, used in invitation and password reset links
 * @param corsOrigins       comma-separated allowed browser origins, or *
 * @param mailFrom          sender address of system emails
 * @param authRateLimitPerMinute max login/registration/reset requests per minute per IP
 * @param appSecret         HMAC secret for short-lived login tickets
 */
@ConfigurationProperties(prefix = "fabula")
public record AppProperties(
        String minClientVersion,
        String webAppUrl,
        String corsOrigins,
        String mailFrom,
        int authRateLimitPerMinute,
        String appSecret) {}
