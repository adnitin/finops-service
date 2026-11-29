package com.finops.reconciliation.batch;

import com.finops.common.exception.BusinessRuleViolationException;
import com.finops.ingestion.storage.StorageService;
import com.finops.reconciliation.dto.SettlementCsvRow;
import com.finops.reconciliation.parser.CsvFormatParser;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.SkipListener;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.launch.support.RunIdIncrementer;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.file.FlatFileItemReader;
import org.springframework.batch.item.file.FlatFileParseException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.transaction.PlatformTransactionManager;

import java.nio.charset.StandardCharsets;

/**
 * Spring Batch job and step configuration for fault-tolerant B2B settlement CSV reconciliation.
 * Configures a {@link StepScope} {@link FlatFileItemReader}, chunk size 200, skip limit 500,
 * financial rule processor, multi-table ledger writer, and discrepancy/completion listeners.
 */
@Slf4j
@Configuration
public class BatchConfig {

    private static final String ERROR_INVALID_CSV_HEADER = "INVALID_CSV_HEADER";

    @Value("${finops.batch.chunk-size:200}")
    private int chunkSize;

    @Value("${finops.batch.skip-limit:500}")
    private int skipLimit;

    /**
     * Step-scoped {@link FlatFileItemReader} resolving the staged CSV resource from job parameters,
     * validating the CSV header row, and mapping each data row via {@link CsvFormatParser}.
     */
    @Bean
    @StepScope
    public FlatFileItemReader<SettlementCsvRow> settlementCsvItemReader(
            @Value("#{jobParameters['stagedRelativePath']}") String stagedRelativePath,
            @Value("#{jobParameters['stagedPath']}") String stagedPath,
            StorageService storageService,
            CsvFormatParser csvFormatParser) {

        Resource csvResource = resolveCsvResource(stagedRelativePath, stagedPath, storageService);
        log.info("Configured step-scoped FlatFileItemReader for resource={}, parser={}",
                csvResource.getDescription(), csvFormatParser.formatName());

        FlatFileItemReader<SettlementCsvRow> reader = new FlatFileItemReader<>();
        reader.setName("settlementCsvItemReader");
        reader.setResource(csvResource);
        reader.setEncoding(StandardCharsets.UTF_8.name());
        reader.setStrict(true);
        reader.setLinesToSkip(1);
        reader.setSkippedLinesCallback(headerLine -> {
            if (!csvFormatParser.supportsHeader(headerLine)) {
                log.error("Unsupported CSV header detected for parser {}: '{}'",
                        csvFormatParser.formatName(), headerLine);
                throw new BusinessRuleViolationException(
                        ERROR_INVALID_CSV_HEADER,
                        "CSV header does not match expected format " + csvFormatParser.formatName()
                );
            }
            log.debug("Validated CSV header for format {}", csvFormatParser.formatName());
        });
        reader.setLineMapper((line, lineNumber) -> {
            try {
                return csvFormatParser.parse(lineNumber, line);
            } catch (BusinessRuleViolationException ex) {
                throw new FlatFileParseException(ex.getMessage(), ex, line, lineNumber);
            }
        });
        return reader;
    }

    /**
     * Fault-tolerant chunk-oriented reconciliation step with chunkSize=200 and skipLimit=500.
     */
    @Bean
    public Step reconciliationStep(
            JobRepository jobRepository,
            PlatformTransactionManager transactionManager,
            FlatFileItemReader<SettlementCsvRow> settlementCsvItemReader,
            FinancialRuleProcessor financialRuleProcessor,
            MultiTableLedgerWriter multiTableLedgerWriter,
            ReconciliationSkipListener reconciliationSkipListener) {

        log.info("Registering reconciliationStep (chunkSize={}, skipLimit={})", chunkSize, skipLimit);

        return new StepBuilder("reconciliationStep", jobRepository)
                .<SettlementCsvRow, EnrichedSettlementBundle>chunk(chunkSize, transactionManager)
                .reader(settlementCsvItemReader)
                .processor(financialRuleProcessor)
                .writer(multiTableLedgerWriter)
                .faultTolerant()
                .skipLimit(skipLimit)
                .skip(FlatFileParseException.class)
                .skip(BusinessRuleViolationException.class)
                .listener((SkipListener<SettlementCsvRow, EnrichedSettlementBundle>) reconciliationSkipListener)
                .listener((Object) reconciliationSkipListener)
                .listener((Object) multiTableLedgerWriter)
                .build();
    }

    /**
     * Primary Spring Batch {@link Job} executing {@link #reconciliationStep} with completion auditing.
     */
    @Bean
    public Job reconciliationJob(
            JobRepository jobRepository,
            Step reconciliationStep,
            BatchJobCompletionListener batchJobCompletionListener) {

        log.info("Registering reconciliationJob with BatchJobCompletionListener");

        return new JobBuilder("reconciliationJob", jobRepository)
                .incrementer(new RunIdIncrementer())
                .listener(batchJobCompletionListener)
                .start(reconciliationStep)
                .build();
    }

    private Resource resolveCsvResource(
            String stagedRelativePath,
            String stagedPath,
            StorageService storageService) {

        if (stagedRelativePath != null && !stagedRelativePath.isBlank()) {
            log.debug("Resolving staged CSV via StorageService relativePath={}", stagedRelativePath);
            return storageService.loadAsResource(stagedRelativePath);
        }
        if (stagedPath != null && !stagedPath.isBlank()) {
            log.debug("Resolving staged CSV via FileSystemResource stagedPath={}", stagedPath);
            return new FileSystemResource(stagedPath);
        }
        throw new IllegalStateException(
                "Job parameter 'stagedRelativePath' or 'stagedPath' is required for settlementCsvItemReader."
        );
    }
}
