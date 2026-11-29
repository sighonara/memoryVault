package org.sightech.memoryvault.config

import org.aopalliance.intercept.MethodInvocation
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.security.authorization.event.AuthorizationDeniedEvent
import org.springframework.stereotype.Component

/** Logs method-security denials with the caller and the secured method. Arguments are never logged. */
@Component
class AuthorizationDenialLogger {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun onDenied(event: AuthorizationDeniedEvent<*>) {
        val principal = runCatching { event.authentication.get()?.name }.getOrNull() ?: "unknown"
        val source = event.source
        val target = if (source is MethodInvocation) {
            "${source.method.declaringClass.simpleName}.${source.method.name}"
        } else {
            source?.javaClass?.simpleName ?: "unknown"
        }
        log.warn("Access denied principal={} target={}", principal, target)
    }
}
