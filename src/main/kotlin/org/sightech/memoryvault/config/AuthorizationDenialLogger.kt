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
        // Only method-security denials; HTTP filter denials (e.g. anonymous requests) are not logged here.
        val source = event.source as? MethodInvocation ?: return
        val principal = runCatching { event.authentication.get()?.name }.getOrNull() ?: "unknown"
        val target = "${source.method.declaringClass.simpleName}.${source.method.name}"
        log.warn("Access denied principal={} target={}", principal, target)
    }
}
