package com.finops.reconciliation.batch;

import com.finops.common.config.MdcTaskDecorator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.launch.JobLauncher;
import org.springframework.batch.core.launch.support.TaskExecutorJobLauncher;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.batch.BatchTaskExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Asynchronous execution configuration providing an MDC-propagating {@link ThreadPoolTaskExecutor}
 * and a non-blocking Spring Batch {@link JobLauncher} backed by that executor.
 */
@Slf4j
@Configuration
public class AsyncConfig {

    @Value("${finops.async.core-pool-size:4}")
    private int corePoolSize;

    @Value("${finops.async.max-pool-size:8}")
    private int maxPoolSize;

    @Value("${finops.async.queue-capacity:100}")
    private int queueCapacity;

    @Value("${finops.async.await-termination-seconds:30}")
    private int awaitTerminationSeconds;

    /**
     * Primary application and batch {@link ThreadPoolTaskExecutor} equipped with
     * {@link MdcTaskDecorator} so correlation IDs flow across async boundaries.
     */
    @Primary
    @BatchTaskExecutor
    @Bean(name = {"applicationTaskExecutor", "batchTaskExecutor"})
    public ThreadPoolTaskExecutor applicationTaskExecutor(MdcTaskDecorator mdcTaskDecorator) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("finops-async-");
        executor.setTaskDecorator(mdcTaskDecorator);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(awaitTerminationSeconds);
        executor.initialize();

        log.info("Initialized MDC-aware ThreadPoolTaskExecutor (corePoolSize={}, maxPoolSize={}, queueCapacity={})",
                corePoolSize, maxPoolSize, queueCapacity);
        return executor;
    }

    /**
     * Asynchronous {@link JobLauncher} executing Spring Batch jobs on the MDC-propagating thread pool.
     */
    @Primary
    @Bean(name = "asyncJobLauncher")
    public JobLauncher asyncJobLauncher(
            JobRepository jobRepository,
            @Qualifier("applicationTaskExecutor") TaskExecutor taskExecutor) throws Exception {
        TaskExecutorJobLauncher jobLauncher = new TaskExecutorJobLauncher();
        jobLauncher.setJobRepository(jobRepository);
        jobLauncher.setTaskExecutor(taskExecutor);
        jobLauncher.afterPropertiesSet();

        log.info("Initialized async TaskExecutorJobLauncher with MDC-aware TaskExecutor");
        return jobLauncher;
    }
}
