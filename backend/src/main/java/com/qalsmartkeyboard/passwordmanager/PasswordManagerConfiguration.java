package com.qalsmartkeyboard.passwordmanager;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Binds {@code qal.password-manager.*}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PasswordManagerProperties.class)
class PasswordManagerConfiguration {
}
