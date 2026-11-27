package com.freelancehub.notification.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Propriétés d'envoi ({@code freelancehub.mail}), lues même quand écouteurs et tâches planifiées sont désactivés. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MailProperties.class)
class MailConfiguration {}
