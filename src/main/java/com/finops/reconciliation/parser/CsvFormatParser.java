package com.finops.reconciliation.parser;

import com.finops.reconciliation.dto.SettlementCsvRow;

import java.util.List;

/**
 * Strategy interface for parsing raw CSV lines from a settlement export format
 * into typed {@link SettlementCsvRow} records.
 */
public interface CsvFormatParser {

    /**
     * Returns the identifier of the CSV format handled by this parser.
     */
    String formatName();

    /**
     * Returns the canonical expected header columns in order.
     */
    List<String> expectedHeaders();

    /**
     * Checks whether the given CSV header line matches this parser's format.
     */
    boolean supportsHeader(String headerLine);

    /**
     * Parses a single 1-indexed CSV data line into a {@link SettlementCsvRow}.
     *
     * @param rowNumber 1-based CSV line/row number
     * @param csvLine   raw CSV line
     * @return parsed {@link SettlementCsvRow}
     */
    SettlementCsvRow parse(int rowNumber, String csvLine);
}
