package com.finops.common.config;

import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.task.TaskDecorator;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Spring {@link TaskDecorator} that captures the calling thread's SLF4J {@link MDC} context
 * and restores it on async worker threads before executing the task, clearing it afterwards.
 */
@Slf4j
@Component
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        Map<String, String> contextMap = MDC.getCopyOfContextMap();
        boolean hasContext = contextMap != null && !contextMap.isEmpty();
        log.debug("Decorating async task with MDC context (hasContext={})", hasContext);
        return () -> {
            Map<String, String> previousContextMap = MDC.getCopyOfContextMap();
            try {
                if (contextMap != null) {
                    MDC.setContextMap(contextMap);
                } else {
                    MDC.clear();
                }
                log.debug("Starting async task execution");
                runnable.run();
            } finally {
                log.debug("Completed async task execution; restoring worker MDC context");
                if (previousContextMap != null) {
                    MDC.setContextMap(previousContextMap);
                } else {
                    MDC.clear();
                }
            }
        };
    }
}
